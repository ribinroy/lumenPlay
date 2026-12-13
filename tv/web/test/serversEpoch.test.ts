/**
 * "The servers changed" (libraryEvents serversEpoch): sign-in / sign-out / server switch, a
 * server shown / hidden, a server offline / back. Search's result cache and saved results are
 * keyed by it, so results from the old servers are never shown again. Fetch fakes only.
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { serversEpoch } from "../src/libraryEvents";
import { failed, reachable, resetOffline } from "../src/serverOffline";
import { NetworkError } from "../src/http";
import { searchScreen } from "../src/screens/search";
import { openTab } from "../src/screens/tabs";
import { Store, type KV } from "../src/store";

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));
const reply = (o: unknown) => new Response(JSON.stringify(o), { status: 200, headers: { "Content-Type": "application/json" } });
const jf = (token: string) => ({ kind: "jellyfin" as const, baseUrl: "http://192.168.0.20:8096", token, userId: "u1", serverId: "s1", serverName: "Thia", userName: "Ribin" });

afterEach(() => { vi.unstubAllGlobals(); localStorage.clear(); resetOffline(); });

describe("servers epoch", () => {
  it("changes on save / remove, a server hidden or shown, offline / back — not on other settings", () => {
    const m = new Map<string, string>();
    const kv: KV = { getItem: (k) => m.get(k) ?? null, setItem: (k, v) => void m.set(k, v), removeItem: (k) => void m.delete(k) };
    const store = new Store(kv, null);
    let e = serversEpoch();
    const bumped = () => { const now = serversEpoch(); const b = now !== e; e = now; return b; };
    store.save(jf("t"));
    expect(bumped()).toBe(true);
    store.setSettings({ ...store.settings(), cardSize: "l" });
    expect(bumped()).toBe(false);
    store.setSettings({ ...store.settings(), hidden: ["jellyfin"] });
    expect(bumped()).toBe(true);
    store.setSettings({ ...store.settings(), hidden: ["jellyfin"], cardSize: "m" });
    expect(bumped()).toBe(false);
    store.setSettings({ ...store.settings(), hidden: [] });
    expect(bumped()).toBe(true);
    failed("jellyfin:s1", new NetworkError("connect", "x"));
    expect(bumped()).toBe(true);
    reachable("jellyfin:s1");
    expect(bumped()).toBe(true);
    store.remove("jellyfin");
    expect(bumped()).toBe(true);
  });
});

describe("Search results follow the servers", () => {
  it("a cached query is searched again after the sign-in changes", async () => {
    const searched: string[] = [];
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      const token = ((init?.headers ?? {}) as Record<string, string>)["X-Emby-Token"] ?? "";
      if (url.indexOf("searchTerm=") >= 0) searched.push(token);
      if (url.indexOf("IncludeItemTypes=Movie") >= 0) {
        return reply({ Items: [{ Id: token === "t1" ? "a" : "b", Name: token === "t1" ? "Glass Onion" : "Glass Houses", Type: "Movie" }] });
      }
      return reply({ Items: [] });
    });
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "");
    app.store.save(jf("t1"));
    const key = (label: string) => Array.prototype.filter.call(root.querySelectorAll(".skey"), (k: Element) => k.textContent === label)[0] as HTMLElement;
    const titles = () => Array.prototype.map.call(root.querySelectorAll(".srow .pcard"), (c: Element) => c.textContent ?? "").join("|");
    const typeGl = async () => {
      app.reset({ el: document.createElement("div"), action: () => false });
      app.push(searchScreen(app));
      await tick(10);
      app.click(key("g")); app.click(key("l"));
      await tick(600);
    };
    await typeGl();
    expect(searched.length).toBeGreaterThan(0);
    expect(titles()).toContain("Glass Onion");
    const first = searched.length;
    await typeGl(); // same servers: the cached results, no new search
    expect(searched.length).toBe(first);
    // another sign-in on that server: searched again, the old results never shown
    app.store.save(jf("t2"));
    await typeGl();
    expect(searched.length).toBeGreaterThan(first);
    expect(searched[searched.length - 1]).toBe("t2");
    expect(titles()).toContain("Glass Houses");
    expect(titles()).not.toContain("Glass Onion");
    // the Search tab's kept query (a tab switch): restored, but searched anew after a change
    app.reset({ el: document.createElement("div"), action: () => false });
    openTab(app, "search");
    await tick(10);
    app.click(key("g")); app.click(key("l"));
    await tick(600);
    app.click(root.querySelector('.search .nav-pill[data-tab="movies"]') as HTMLElement);
    await tick(20);
    expect(root.querySelector(".search")).toBeNull();
    app.store.save(jf("t1"));
    const before = searched.length;
    openTab(app, "search");
    await tick(600);
    expect(root.querySelector(".squery-text")?.textContent).toBe("gl");
    expect(searched.length).toBeGreaterThan(before);
    expect(titles()).toContain("Glass Onion");
    expect(titles()).not.toContain("Glass Houses");
    root.remove();
  });
});
