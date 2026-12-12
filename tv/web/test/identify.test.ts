/** Identify / Fix Match UI (demo): Details' More menu, the Identify sheet, Unmatch, the card menu; hidden when not allowed. */
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { demoRows } from "../src/demo";
import { canMatchTitle, matchAllowed, primeMatchCaps, resetMatchCaps } from "../src/identify";
import { onLibraryChanged } from "../src/libraryEvents";
import type { MediaItem } from "../src/model";
import { detailsScreen } from "../src/screens/details";
import { menuOptions } from "../src/ui/cardMenu";
import { Store } from "../src/store";

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

function demoApp(): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?demo");
  app.reset({ el: document.createElement("div"), action: () => false });
  return { app, root };
}

/** A demo movie on both servers (Plex + Jellyfin copies). */
function twoCopies(): MediaItem {
  const all = demoRows().map((r) => r.items).reduce((a, b) => a.concat(b), [] as MediaItem[]);
  const t = all.filter((i) => i.type === "movie" && (i.versions ?? []).length === 2)[0];
  expect(t).toBeDefined();
  return t;
}

const texts = (root: HTMLElement, sel: string) => Array.prototype.map.call(root.querySelectorAll(sel), (e: HTMLElement) => (e.textContent ?? "").replace(/\s+/g, " ").trim()) as string[];
const focused = (root: HTMLElement) => root.querySelector(".focused") as HTMLElement | null;

describe("Details: ⋯ More → Identify (demo)", () => {
  it("More opens Identify / Refresh metadata / Unmatch; Identify searches, picks, applies on both servers", async () => {
    const { app, root } = demoApp();
    let changes = 0;
    onLibraryChanged(() => { changes++; });
    const title = twoCopies();
    app.push(detailsScreen(app, title));
    await tick(10);
    const more = root.querySelector('[data-role="more"]') as HTMLElement;
    expect(more).not.toBeNull();
    expect(more.getAttribute("aria-label")).toBe("More");
    // focus the More button with the remote: it sits on the actions row
    while (focused(root) !== more) app.dispatch("right", false);
    app.dispatch("ok", false);
    expect(texts(root, ".cmenu-row")).toEqual(["Identify…", "Refresh metadata", "Unmatch", "Delete…"]); // ?demo: may delete too
    app.dispatch("ok", false); // Identify…
    expect(root.querySelector(".cmenu")).toBeNull();
    const sheet = root.querySelector(".idf-layer") as HTMLElement;
    expect(sheet).not.toBeNull();
    expect(sheet.querySelector(".sheet-title")?.textContent).toBe("Identify");
    expect(sheet.querySelector(".sheet-sub")?.textContent).toBe(`${title.title} (${title.year}) · on Plex and Jellyfin`);
    expect((sheet.querySelector(".idf-field input") as HTMLInputElement).value).toBe(`${title.title} (${title.year})`);
    expect(sheet.querySelector(".idf-status")?.textContent).toBe("Searching on Jellyfin…"); // the lead: its candidates carry ids
    await tick(400);
    // candidates: poster, name, year · source · id, overview; the first is focused
    expect(texts(sheet, ".idf-cand b")).toEqual([title.title, `${title.title}: Director's Cut`, `The ${title.title.replace(/^The /, "")} Story`]);
    expect(texts(sheet, ".idf-cand .idf-sub")[0]).toBe(`${title.year} · TheMovieDb · tt9000101`);
    expect(focused(root)?.classList.contains("idf-cand")).toBe(true);
    // Up reaches the search row (field + Search)
    app.dispatch("up", false);
    expect(focused(root)?.classList.contains("idf-field")).toBe(true);
    app.dispatch("down", false);
    app.dispatch("ok", false); // pick → confirm
    expect(sheet.querySelector(".idf-confirm")?.textContent).toBe(`Match “${title.title} (${title.year})” to ${title.title} (${title.year}) on Plex and Jellyfin?`);
    expect(focused(root)?.textContent).toBe("Apply");
    app.dispatch("ok", false);
    expect(sheet.querySelector(".idf-status")?.textContent).toBe("Applying on Plex and Jellyfin…");
    await tick(1500); // Plex apply, then Jellyfin search + apply
    expect(sheet.querySelector(".idf-results")?.getAttribute("data-line")).toBe("Plex ✓ · Jellyfin ✓");
    expect(texts(sheet, ".idf-res")).toEqual(["Plex✓", "Jellyfin✓"]);
    expect(sheet.querySelector(".idf-done")?.textContent).toBe("Matched");
    expect(changes).toBe(1); // caches dropped
    expect(focused(root)?.textContent).toBe("Done");
    app.dispatch("ok", false);
    await tick(20);
    // a fresh Details for the reloaded title
    expect(root.querySelector(".details-screen")).not.toBeNull();
    expect(root.querySelector(".idf-layer.in")).toBeNull();
    app.dispatch("back", false);
  });

  it("Unmatch asks first; Cancel closes, Unmatch runs on every server; Back closes the sheet, not Details", async () => {
    const { app, root } = demoApp();
    app.push(detailsScreen(app, twoCopies()));
    await tick(10);
    const more = root.querySelector('[data-role="more"]') as HTMLElement;
    while (focused(root) !== more) app.dispatch("right", false);
    app.dispatch("ok", false);
    app.dispatch("down", false);
    app.dispatch("down", false);
    app.dispatch("ok", false); // Unmatch
    const sheet = root.querySelector(".idf-layer") as HTMLElement;
    expect(sheet.querySelector(".idf-confirm")?.textContent).toContain("Clear the match of");
    expect(focused(root)?.textContent).toBe("Unmatch");
    app.dispatch("back", false);
    expect(root.querySelector(".idf-layer.in")).toBeNull();
    expect(root.querySelector(".details-screen")).not.toBeNull();
    expect(focused(root)).toBe(more); // back on More
    // again, and run it
    app.dispatch("ok", false);
    app.dispatch("down", false);
    app.dispatch("down", false);
    app.dispatch("ok", false);
    app.dispatch("ok", false);
    await tick(900);
    expect(root.querySelector(".idf-layer.in .idf-results")?.getAttribute("data-line")).toBe("Plex ✓ · Jellyfin ✓");
    expect(root.querySelector(".idf-layer.in .idf-done")?.textContent).toBe("Unmatched");
    app.dispatch("back", false);
  });

  it("Refresh metadata runs at once and shows each server's result", async () => {
    const { app, root } = demoApp();
    app.push(detailsScreen(app, twoCopies()));
    await tick(10);
    const more = root.querySelector('[data-role="more"]') as HTMLElement;
    while (focused(root) !== more) app.dispatch("right", false);
    app.dispatch("ok", false);
    app.dispatch("down", false);
    app.dispatch("ok", false);
    expect(root.querySelector(".idf-layer.in .idf-status")?.textContent).toBe("Refreshing on Plex and Jellyfin…");
    await tick(900);
    expect(root.querySelector(".idf-layer.in .idf-done")?.textContent).toBe("Metadata refreshed");
    app.dispatch("back", false);
  });

  it("a pasted id searches by id; typing keeps the keyboard and the list updates", async () => {
    const { app, root } = demoApp();
    app.push(detailsScreen(app, twoCopies()));
    await tick(10);
    const more = root.querySelector('[data-role="more"]') as HTMLElement;
    while (focused(root) !== more) app.dispatch("right", false);
    app.dispatch("ok", false);
    app.dispatch("ok", false);
    await tick(400);
    const input = root.querySelector(".idf-field input") as HTMLInputElement;
    input.focus();
    input.value = "tt1234567";
    input.dispatchEvent(new Event("input"));
    input.dispatchEvent(new KeyboardEvent("keydown", { keyCode: 13, bubbles: true }));
    await tick(400);
    expect(texts(root, ".idf-cand .idf-sub")[0]).toContain("tt1234567");
    app.dispatch("back", false);
  });
});

describe("card menu entries and who sees them", () => {
  it("menuOptions: the three match entries for movies / shows when allowed, never on episodes", () => {
    const it = (o: Partial<MediaItem>): MediaItem => ({ key: "k", kind: "plex", serverId: "s", serverName: "S", id: "1", type: "movie", title: "T", providerIds: {}, ...o });
    const ids = (x: MediaItem, place: "home" | "grid" | "episodes", m: boolean) => menuOptions(x, place, m).map((o) => o.id);
    expect(ids(it({}), "grid", true)).toEqual(["play", "details", "watched", "identify", "refresh", "unmatch"]);
    expect(ids(it({ type: "show" }), "grid", true)).toEqual(["details", "watched", "identify", "refresh", "unmatch"]);
    expect(ids(it({ type: "episode" }), "home", true)).toEqual(["play", "details", "watched"]); // no show id
    expect(ids(it({ type: "episode", seriesId: "9" }), "home", true)).toEqual(["play", "details", "watched", "identify", "refresh", "unmatch"]);
    expect(ids(it({ type: "episode" }), "episodes", true)).toEqual(["play", "watched"]);
    expect(ids(it({}), "grid", false)).toEqual(["play", "details", "watched"]);
  });

  afterEach(() => { vi.unstubAllGlobals(); resetMatchCaps(); });

  it("signed in: hidden until the servers answer, then only where the user is an admin / the owner", async () => {
    const kv = new Map<string, string>();
    const store = new Store({ getItem: (k) => kv.get(k) ?? null, setItem: (k, v) => void kv.set(k, v), removeItem: (k) => void kv.delete(k) });
    store.save({ kind: "jellyfin", baseUrl: "http://jf", token: "t", userId: "u", serverId: "s1", serverName: "Media Room", userName: "u" });
    store.save({ kind: "plex", baseUrl: "http://plex", token: "p", machineId: "m1", serverName: "Home Server", userName: "u" });
    const app = new App(document.createElement("div"), "");
    (app as unknown as { store: Store }).store = store;
    vi.stubGlobal("fetch", (url: string) => {
      if (url.indexOf("http://jf/Users/u") === 0) return Promise.resolve(new Response(JSON.stringify({ Policy: { IsAdministrator: false } })));
      if (url.indexOf("http://plex/:/prefs") === 0) return Promise.resolve(new Response(JSON.stringify({ MediaContainer: {} })));
      return Promise.resolve(new Response("", { status: 404 }));
    });
    const jf: MediaItem = { key: "jellyfin:s1:a", kind: "jellyfin", serverId: "s1", serverName: "Media Room", id: "a", type: "movie", title: "T", providerIds: { imdb: "tt1234567" } };
    const px: MediaItem = { ...jf, key: "plex:m1:1", kind: "plex", serverId: "m1", id: "1" };
    expect(canMatchTitle(app, jf)).toBe(false); // not asked yet
    await primeMatchCaps(app);
    expect(matchAllowed(app, "jellyfin:s1")).toBe(false);
    expect(matchAllowed(app, "plex:m1")).toBe(true);
    expect(canMatchTitle(app, jf)).toBe(false); // Jellyfin user isn't an admin: hidden
    expect(canMatchTitle(app, px)).toBe(true);
    expect(canMatchTitle(app, { ...jf, versions: [jf, px] })).toBe(true); // Plex may: shown, Jellyfin gets a clear error
    // an episode card (Continue Watching) acts on its show
    expect(canMatchTitle(app, { ...px, type: "episode", seriesId: "9", seriesTitle: "Dark" })).toBe(true);
    expect(canMatchTitle(app, { ...px, type: "episode" })).toBe(false); // no show id
  });
});
