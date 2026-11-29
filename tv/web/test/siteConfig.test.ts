import { afterEach, describe, expect, it } from "vitest";
import { App } from "../src/app";
import { welcomeScreen } from "../src/screens/onboarding";
import { ALL_KINDS, parseSiteConfig, setSiteConfig } from "../src/siteConfig";

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

function demoApp(): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  return { app: new App(root, "?demo"), root };
}

afterEach(() => setSiteConfig(null));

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
    expect(buttons).toEqual(["Get a new code"]);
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
});
