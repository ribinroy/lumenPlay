/**
 * Approving another device's Jellyfin Quick Connect code (Android core JellyfinAuth.approveQuickConnect
 * + Settings → Servers → Jellyfin → "Sign in a device"), with fetch faked — never a real server.
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { approveQuickConnect } from "../src/api/jellyfin";
import { settingsScreen } from "../src/screens/settings";
import type { JellyfinLikeConfig } from "../src/store";

const BASE = "https://jf.example.com";
const ID = { product: "LumenPlay", version: "test", deviceName: "Test", deviceId: "dev-1" };
const TOKEN = "SECRET-TEST-TOKEN";
const text = (t: string, status = 200) => new Response(t, { status });
const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

interface Call { url: string; init: RequestInit }
function fake(answer: (url: string, init: RequestInit) => Response | Promise<Response>): Call[] {
  const calls: Call[] = [];
  vi.stubGlobal("fetch", async (url: string, init: RequestInit = {}) => { calls.push({ url, init }); return answer(url, init); });
  return calls;
}
const header = (c: Call, name: string) => (c.init.headers as Record<string, string>)[name];

afterEach(() => { vi.unstubAllGlobals(); localStorage.clear(); });

describe("approveQuickConnect (api/jellyfin.ts)", () => {
  it("approves with the user's token and the cleaned code; never follows a redirect", async () => {
    const calls = fake(() => text("true"));
    expect(await approveQuickConnect(BASE, ID, TOKEN, " 482 913\n")).toEqual({ outcome: "approved", status: 200 });
    expect(calls).toHaveLength(1);
    expect(calls[0].url).toBe(`${BASE}/QuickConnect/Authorize?code=482913`);
    expect(calls[0].init.method).toBe("POST");
    expect(header(calls[0], "Authorization")).toContain(`Token="${TOKEN}"`);
    expect(header(calls[0], "X-Emby-Token")).toBe(TOKEN);
    // the token never follows a redirect to another host (http.redirectMode)
    expect(calls[0].init.redirect).toBe("error");
  });

  it("unknown / expired code: 404, or a 200 that isn't true", async () => {
    fake(() => text("", 404));
    expect((await approveQuickConnect(BASE, ID, TOKEN, "000000")).outcome).toBe("unknown_code");
    fake(() => text("false"));
    expect((await approveQuickConnect(BASE, ID, TOKEN, "000000")).outcome).toBe("unknown_code");
  });

  it("a 401 asks /QuickConnect/Enabled: off = disabled, on = signed out", async () => {
    let calls = fake((url) => (url.indexOf("/QuickConnect/Enabled") >= 0 ? text("false") : text("Quick connect is disabled", 401)));
    expect((await approveQuickConnect(BASE, ID, TOKEN, "123456")).outcome).toBe("disabled");
    expect(calls.map((c) => c.url)).toEqual([`${BASE}/QuickConnect/Authorize?code=123456`, `${BASE}/QuickConnect/Enabled`]);
    calls = fake((url) => (url.indexOf("/QuickConnect/Enabled") >= 0 ? text("true") : text("", 401)));
    expect((await approveQuickConnect(BASE, ID, TOKEN, "123456")).outcome).toBe("signed_out");
    expect(calls).toHaveLength(2);
  });

  it("403, 500, no answer, empty code", async () => {
    fake(() => text("", 403));
    expect((await approveQuickConnect(BASE, ID, TOKEN, "123456")).outcome).toBe("not_allowed");
    fake(() => text("Error processing request.", 500));
    expect(await approveQuickConnect(BASE, ID, TOKEN, "123456")).toEqual({ outcome: "failed", status: 500 });
    fake(() => { throw new TypeError("Failed to fetch"); });
    expect((await approveQuickConnect(BASE, ID, TOKEN, "123456")).outcome).toBe("network");
    const calls = fake(() => text("true"));
    expect((await approveQuickConnect(BASE, ID, TOKEN, " - ")).outcome).toBe("empty");
    expect(calls).toHaveLength(0);
  });
});

describe("Settings → Servers → Jellyfin → Sign in a device", () => {
  const jf: JellyfinLikeConfig = { kind: "jellyfin", baseUrl: BASE, token: TOKEN, userId: "u1", serverId: "srv1", serverName: "Thia", userName: "Ribin" };

  async function open(): Promise<{ root: HTMLElement; app: App; authorize: string[] }> {
    const authorize: string[] = [];
    fake((url) => {
      if (url.indexOf("/QuickConnect/Authorize") >= 0) { authorize.push(url); return url.indexOf("code=111111") >= 0 ? text("", 404) : text("true"); }
      throw new TypeError("network"); // the pane's health check: unreachable is fine here
    });
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "");
    app.store.save(jf);
    app.reset(settingsScreen(app, "servers"));
    await tick(20);
    return { root, app, authorize };
  }
  const button = (root: HTMLElement, label: string) =>
    Array.prototype.filter.call(root.querySelectorAll(".pill-btn"), (b: Element) => b.textContent === label)[0] as HTMLElement | undefined;

  it("the Jellyfin card offers it; the sheet approves the typed code, then says the device is signed in", async () => {
    const { root, app, authorize } = await open();
    const btn = button(root, "Sign in a device");
    expect(btn).toBeTruthy();
    // between Change server and Sign out, as on Android TV
    expect(Array.prototype.map.call(btn!.parentElement!.children, (b: Element) => b.textContent)).toEqual(["Change server", "Sign in a device", "Sign out"]);
    app.click(btn!);
    const panel = root.querySelector(".sheet-panel") as HTMLElement;
    expect(panel.querySelector(".sheet-title")?.textContent).toBe("Sign in another device");
    expect(panel.querySelector(".sheet-sub")?.textContent).toContain("It signs in as Ribin.");
    const input = panel.querySelector("input") as HTMLInputElement;
    expect(input.getAttribute("inputmode")).toBe("numeric");

    // a wrong code: the error line, the sheet stays
    input.value = "111111";
    app.click(button(panel, "Approve")!);
    await tick(20);
    expect(panel.querySelector(".sheet-error")?.textContent).toBe("That code isn't valid or has expired. Check it, or get a new one on the other device.");

    input.value = "482 913";
    app.click(button(panel, "Approve")!);
    await tick(20);
    expect(authorize[authorize.length - 1]).toBe(`${BASE}/QuickConnect/Authorize?code=482913`);
    expect(panel.querySelector(".qc-done b")?.textContent).toBe("Device signed in");
    expect(button(panel, "Done")!.classList.contains("focused")).toBe(true);
    root.remove();
  });

  it("Plex and Emby cards don't offer it", async () => {
    fake(() => { throw new TypeError("network"); });
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "");
    app.store.save({ ...jf, kind: "emby" });
    app.reset(settingsScreen(app, "servers"));
    await tick(20);
    expect(button(root, "Sign out")).toBeTruthy();
    expect(button(root, "Sign in a device")).toBeUndefined();
    root.remove();
  });
});
