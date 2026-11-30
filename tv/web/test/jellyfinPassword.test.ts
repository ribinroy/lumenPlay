import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { welcomeScreen } from "../src/screens/onboarding";

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));
const reply = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { "Content-Type": "application/json" } });

afterEach(() => { vi.unstubAllGlobals(); localStorage.clear(); });

describe("Jellyfin user name + password (every platform, no site limits)", () => {
  it("no server known yet: the sheet asks for the address too, then signs in", async () => {
    const bodies: string[] = [];
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      if (url === "http://192.168.0.20:8096/System/Info/Public") return reply({ Id: "srv1", ServerName: "Thia", ProductName: "Jellyfin Server" });
      if (url === "http://192.168.0.20:8096/Users/AuthenticateByName") {
        bodies.push(String(init?.body));
        return reply({ AccessToken: "tok", ServerId: "srv1", User: { Id: "u1", Name: "Ribin" } });
      }
      throw new TypeError("network"); // plex.tv, scans: unreachable
    });
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "");
    app.reset(welcomeScreen(app));
    expect(root.querySelector(".opt-jellyfin .opt-text")?.textContent).toContain("password");
    app.click(root.querySelector(".opt-jellyfin") as HTMLElement);
    await tick(20);
    const btn = Array.prototype.filter.call(root.querySelectorAll(".codes-bottom .lumen-btn"), (b: Element) => b.textContent === "Use a password")[0] as HTMLElement;
    expect(btn).toBeTruthy();
    app.click(btn);
    const inputs = root.querySelectorAll<HTMLInputElement>(".sheet-panel input");
    expect(inputs).toHaveLength(3);
    inputs[0].value = "192.168.0.20:8096"; inputs[1].value = "ribin"; inputs[2].value = "secret";
    app.click(Array.prototype.filter.call(root.querySelectorAll(".sheet-panel .pill-btn"), (b: Element) => b.textContent === "Sign in")[0] as HTMLElement);
    await tick(20);
    expect(JSON.parse(bodies[0])).toEqual({ Username: "ribin", Pw: "secret" });
    const saved = app.store.servers().filter((s) => s.kind === "jellyfin")[0];
    expect(saved).toMatchObject({ baseUrl: "http://192.168.0.20:8096", token: "tok", userName: "Ribin" });
    expect(JSON.stringify(saved)).not.toContain("secret");
    // the Jellyfin pane shows it signed in; Plex can finish later
    expect(root.querySelector(".pane-jellyfin .success")).not.toBeNull();
    expect(root.querySelector(".codes-bottom")?.textContent).toContain("Continue to Home");
  });

  it("an Emby address is turned away", async () => {
    vi.stubGlobal("fetch", async (url: string) => {
      if (url.endsWith("/System/Info/Public")) return reply({ Id: "e", ServerName: "Emby", ProductName: "Emby Server" });
      throw new TypeError("network");
    });
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "");
    app.reset(welcomeScreen(app));
    app.click(root.querySelector(".opt-jellyfin") as HTMLElement);
    await tick(20);
    app.click(Array.prototype.filter.call(root.querySelectorAll(".codes-bottom .lumen-btn"), (b: Element) => b.textContent === "Use a password")[0] as HTMLElement);
    const inputs = root.querySelectorAll<HTMLInputElement>(".sheet-panel input");
    inputs[0].value = "10.0.0.5:8096"; inputs[1].value = "u"; inputs[2].value = "p";
    app.click(Array.prototype.filter.call(root.querySelectorAll(".sheet-panel .pill-btn"), (b: Element) => b.textContent === "Sign in")[0] as HTMLElement);
    await tick(20);
    expect(root.querySelector(".sheet-panel .sheet-error")?.textContent).toContain("Emby");
    expect(app.store.servers()).toHaveLength(0);
  });
});
