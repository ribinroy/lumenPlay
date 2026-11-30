import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { welcomeScreen } from "../src/screens/onboarding";
import { ALL_KINDS, parseSiteConfig, setSiteConfig } from "../src/siteConfig";

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

function demoApp(): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  return { app: new App(root, "?demo"), root };
}

afterEach(() => { setSiteConfig(null); vi.unstubAllGlobals(); localStorage.clear(); });

describe("site config (self-hosted web build)", () => {
  it("parses the container's settings; anything missing or invalid limits nothing", () => {
    expect(parseSiteConfig(undefined)).toEqual({ kinds: ALL_KINDS, jellyfinUrl: null });
    expect(parseSiteConfig({ servers: "", jellyfinUrl: "" })).toEqual({ kinds: ALL_KINDS, jellyfinUrl: null });
    expect(parseSiteConfig({ servers: "nope" }).kinds).toEqual(ALL_KINDS);
    expect(parseSiteConfig({ servers: " Emby, jellyfin " }).kinds).toEqual(["jellyfin", "emby"]);
    expect(parseSiteConfig({ servers: ["plex"] }).kinds).toEqual(["plex"]);
    expect(parseSiteConfig({ jellyfinUrl: "192.168.0.20:8096/" }).jellyfinUrl).toBe("http://192.168.0.20:8096");
  });

  it("Jellyfin only + fixed server: straight to the code, no picker, no Plex pane, no Back", async () => {
    setSiteConfig({ kinds: ["jellyfin"], jellyfinUrl: "http://192.168.0.20:8096" });
    const { app, root } = demoApp();
    app.reset(welcomeScreen(app));
    await tick(700);
    expect(root.querySelector(".welcome")).toBeNull();
    expect(root.querySelector(".pane-plex")).toBeNull();
    expect(root.querySelector(".panes.single .pane-jellyfin")).not.toBeNull();
    expect(root.querySelector(".server-chip")).toBeNull();
    expect(root.querySelectorAll(".pane-jellyfin .tiles span")).toHaveLength(6);
    const buttons = Array.prototype.map.call(root.querySelectorAll(".codes-bottom .lumen-btn"), (b: Element) => b.textContent);
    expect(buttons).toEqual(["Get a new code", "Use a password"]);
    app.dispatch("back", false);
    expect(root.querySelector(".pane-jellyfin")).not.toBeNull(); // nowhere to go back to
  });

  it("two kinds: the welcome page shows just those cards", () => {
    setSiteConfig({ kinds: ["jellyfin", "emby"], jellyfinUrl: null });
    const { app, root } = demoApp();
    app.reset(welcomeScreen(app));
    const kinds = Array.prototype.map.call(root.querySelectorAll(".opt"), (c: Element) => c.getAttribute("data-kind"));
    expect(kinds).toEqual(["jellyfin", "emby"]);
    expect(root.querySelector(".welcome-head p")?.textContent).toContain("Jellyfin or Emby");
  });

  it("fixed Jellyfin server: user name + password signs in too (the password isn't kept)", async () => {
    const URL = "http://192.168.0.20:8096";
    setSiteConfig({ kinds: ["jellyfin"], jellyfinUrl: URL });
    const calls: Array<{ url: string; body?: string }> = [];
    const reply = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { "Content-Type": "application/json" } });
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      calls.push({ url, body: init?.body as string | undefined });
      if (url.endsWith("/System/Info/Public")) return reply({ Id: "srv1", ServerName: "Thia", ProductName: "Jellyfin Server", Version: "10.10.0" });
      if (url.includes("/QuickConnect/Initiate")) return reply({ Secret: "s", Code: "123456" });
      if (url.includes("/QuickConnect/Connect")) return reply({ Authenticated: false });
      if (url.endsWith("/Users/AuthenticateByName")) {
        return JSON.parse(String(init?.body)).Pw === "right"
          ? reply({ AccessToken: "tok", ServerId: "srv1", User: { Id: "u1", Name: "Ribin" } })
          : reply({}, 401);
      }
      return reply({}, 404);
    });
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "");
    app.reset(welcomeScreen(app));
    await tick(50);
    const pass = Array.prototype.filter.call(root.querySelectorAll(".codes-bottom .lumen-btn"), (b: Element) => b.textContent === "Use a password")[0] as HTMLElement;
    app.click(pass);
    const inputs = root.querySelectorAll<HTMLInputElement>(".sheet-panel input");
    expect(inputs).toHaveLength(2);
    const submit = () => app.click(Array.prototype.filter.call(root.querySelectorAll(".sheet-panel .pill-btn"), (b: Element) => b.textContent === "Sign in")[0] as HTMLElement);
    inputs[0].value = "ribin"; inputs[1].value = "wrong";
    submit();
    await tick(20);
    expect(root.querySelector(".sheet-panel .sheet-error")?.textContent).toContain("Wrong user name or password");
    inputs[1].value = "right";
    submit();
    await tick(20);
    const saved = app.store.servers().filter((s) => s.kind === "jellyfin")[0];
    expect(saved).toMatchObject({ baseUrl: URL, token: "tok", userName: "Ribin", serverName: "Thia" });
    expect(JSON.stringify(saved)).not.toContain("right");
    expect(calls.some((c) => c.url === `${URL}/Users/AuthenticateByName`)).toBe(true);
  });
});
