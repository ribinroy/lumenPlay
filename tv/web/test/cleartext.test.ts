/**
 * The cleartext guard (Android core CleartextGuard): a token / credential never goes over plain
 * http to a host that isn't on the home network. The host rules themselves are the shared spec
 * (spec/cases/cleartext-hosts.json, test/sharedSpec.test.ts). Fetch fakes only.
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { CLEARTEXT_MESSAGE, CleartextBlocked, cleartextAllowed, json, NetworkError, normalizeUrl, request, urlCarriesToken } from "../src/http";
import { reachableUri } from "../src/api/plex";
import { App } from "../src/app";
import { welcomeScreen } from "../src/screens/onboarding";

const id = { deviceId: "dev-1", product: "LumenPlay", version: "1", deviceName: "TV" };
const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));
const reply = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { "Content-Type": "application/json" } });

afterEach(() => { vi.unstubAllGlobals(); localStorage.clear(); });

describe("cleartext guard", () => {
  it("allows https anywhere and http only to home-network hosts", () => {
    expect(cleartextAllowed("https://jf.example.com/System/Info")).toBe(true);
    expect(cleartextAllowed("http://192.168.0.20:8096/x")).toBe(true);
    expect(cleartextAllowed("http://nas:32400/x")).toBe(true);
    expect(cleartextAllowed("http://[fe80::1]:8096/x")).toBe(true);
    expect(cleartextAllowed("http://jf.example.com/x")).toBe(false);
    expect(cleartextAllowed("http://203.0.113.5:32400/x")).toBe(false);
    expect(cleartextAllowed("http://192-168-0-20.0123abcd.plex.direct:32400/")).toBe(false);
  });

  it("sees tokens in the query string", () => {
    expect(urlCarriesToken("http://h/a?X-Plex-Token=t")).toBe(true);
    expect(urlCarriesToken("http://h/a?x=1&api_key=t")).toBe(true);
    expect(urlCarriesToken("http://h/a?ApiKey=t")).toBe(true);
    expect(urlCarriesToken("http://h/a?X-Plex-Token=")).toBe(false);
    expect(urlCarriesToken("http://h/a?q=api_key")).toBe(false);
  });

  it("refuses a token request over http to a public host before anything is sent", async () => {
    const fetch = vi.fn(async () => reply({}));
    vi.stubGlobal("fetch", fetch);
    for (const [url, req] of [
      ["http://jf.example.com/Users", { headers: { "X-Emby-Token": "tok" } }],
      ["http://jf.example.com/Items?api_key=tok", {}],
      ["http://203.0.113.5:32400/library?X-Plex-Token=tok", {}],
      ["http://jf.example.com/Users/AuthenticateByName", { method: "POST", body: "{}", secret: true }],
    ] as const) {
      const err = await json(url, req).catch((e: unknown) => e);
      expect(err).toBeInstanceOf(CleartextBlocked);
      expect(err).toBeInstanceOf(NetworkError); // unreachable, as on Android (an IOException)
      expect((err as Error).message).toContain("public host");
    }
    expect(fetch).not.toHaveBeenCalled();
  });

  it("lets token-free requests, https and the home network through", async () => {
    const fetch = vi.fn(async () => reply({}));
    vi.stubGlobal("fetch", fetch);
    await json("http://jf.example.com/System/Info/Public"); // no token: as before
    await json("https://jf.example.com/Users", { headers: { "X-Emby-Token": "tok" } });
    await request("http://192.168.0.20:32400/identity", { headers: { "X-Plex-Token": "tok" } });
    await request("http://nas.local:8096/Items?api_key=tok");
    expect(fetch).toHaveBeenCalledTimes(4);
  });

  it("normalizeUrl: no scheme = http on the home network, https elsewhere", () => {
    expect(normalizeUrl("192.168.0.20:8096")).toBe("http://192.168.0.20:8096");
    expect(normalizeUrl("nas:8096")).toBe("http://nas:8096");
    expect(normalizeUrl("jellyfin.home.arpa")).toBe("http://jellyfin.home.arpa");
    expect(normalizeUrl("jf.example.com/")).toBe("https://jf.example.com");
    expect(normalizeUrl("203.0.113.5:8920")).toBe("https://203.0.113.5:8920");
    expect(normalizeUrl("http://jf.example.com")).toBe("http://jf.example.com"); // typed: kept (and refused with a message)
  });

  it("Plex: a public http connection is never tried with the token", async () => {
    const seen: string[] = [];
    vi.stubGlobal("fetch", async (url: string) => { seen.push(url); return reply({}); });
    const choice = { name: "S", machineId: "m", token: "tok", uris: ["http://85.10.1.2:32400", "https://85-10-1-2.abc.plex.direct:32400", "http://192.168.0.5:32400"] };
    expect(await reachableUri(id, choice)).toBe("https://85-10-1-2.abc.plex.direct:32400");
    expect(seen).toEqual(["https://85-10-1-2.abc.plex.direct:32400/identity"]);
    expect(await reachableUri(id, { ...choice, uris: ["http://85.10.1.2:32400"] })).toBeNull();
    expect(seen).toHaveLength(1);
  });

  it("onboarding: a server answering on public http says why; the password is never sent", async () => {
    const fetch = vi.fn(async (url: string, _init?: RequestInit) => {
      if (url === "http://jf.example.com:8096/System/Info/Public") return reply({ Id: "s", ServerName: "Remote", ProductName: "Jellyfin Server" });
      throw new TypeError("network");
    });
    vi.stubGlobal("fetch", fetch);
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "");
    app.reset(welcomeScreen(app));
    app.click(root.querySelector(".opt-jellyfin") as HTMLElement);
    await tick(20);
    app.click(Array.prototype.filter.call(root.querySelectorAll(".codes-bottom .lumen-btn"), (b: Element) => b.textContent === "Use a password")[0] as HTMLElement);
    const inputs = root.querySelectorAll<HTMLInputElement>(".sheet-panel input");
    inputs[0].value = "http://jf.example.com:8096"; inputs[1].value = "u"; inputs[2].value = "p";
    const calls = fetch.mock.calls.length;
    app.click(Array.prototype.filter.call(root.querySelectorAll(".sheet-panel .pill-btn"), (b: Element) => b.textContent === "Sign in")[0] as HTMLElement);
    await tick(20);
    expect(root.querySelector(".sheet-panel .sheet-error")?.textContent).toBe(CLEARTEXT_MESSAGE);
    expect(fetch.mock.calls.slice(calls).map((c) => String(c[0])).filter((u) => u.indexOf("jf.example.com") >= 0)).toEqual(["http://jf.example.com:8096/System/Info/Public"]);
    expect(app.store.servers()).toHaveLength(0);
  });
});
