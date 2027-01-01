/**
 * Home loads as you go (homeLoad.ts loadHome with a LoadGate, homeLoadWindow.ts; Android
 * HomeLazyLoadTest): the rows on screen + 2 with titles first, the window following focus, the
 * rest once input rests; rows not loaded yet are skeleton rows focus can land on.
 */
import { afterEach, describe, expect, it } from "vitest";
import { App } from "../src/app";
import type { Library } from "../src/browse";
import { loadHome, type HomeSource, type LoadGate, type LoadStep } from "../src/homeLoad";
import { libraryKey } from "../src/homeRows";
import { noteInput } from "../src/idle";
import type { Row } from "../src/library";
import type { MediaItem } from "../src/model";
import { homeScreen } from "../src/screens/home";

const flush = async (n = 6) => { for (let i = 0; i < n; i++) await new Promise((r) => setTimeout(r, 0)); };
const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

const libs: Library[] = [1, 2, 3, 4, 5, 6, 7, 8].map((n) => ({ kind: "plex", serverId: "p", serverName: "P", id: `${n}`, title: `L${n}`, type: "movies" }));
const libKeys = libs.map((l) => libraryKey(l));
const keys = ["continue_watching", "up_next", "recently_added"].concat(libKeys);
const title = (id: string, extra: Partial<MediaItem> = {}): MediaItem =>
  ({ key: `plex:p:${id}`, kind: "plex", serverId: "p", serverName: "P", id, type: "movie", title: id, providerIds: {}, ...extra });

/** Library 2 is empty, Up Next has nothing; records the library rows asked for. */
function source(calls: string[]): HomeSource {
  const none = () => Promise.resolve([] as never[]);
  return {
    kind: "plex", serverId: "p",
    libraries: () => Promise.resolve(libs),
    watching: () => Promise.resolve({ cw: [title("cw", { positionMs: 5_000, durationMs: 1_000_000, lastPlayedAt: 1 })], next: [] }),
    recentlyAdded: () => Promise.resolve([title("new", { addedAt: 1 })]),
    libraryItems: (lib) => { calls.push(lib.id); return Promise.resolve(lib.id === "2" ? [] : [title(`t${lib.id}`)]); },
    randomItems: () => Promise.resolve({ items: [], total: 0 }),
    genres: none, genreItems: none, collections: none, collectionItems: none, favourites: none, onNow: none, watchlist: none, matchWatchlist: none,
  };
}

function gate() {
  let wake: (() => void) | null = null;
  const g = {
    focus: null as string | null,
    idle: false,
    poke() { const w = wake; wake = null; if (w) w(); },
    gate: null as unknown as LoadGate,
  };
  g.gate = { focus: () => g.focus, visible: () => 3, idle: () => g.idle, changed: () => new Promise<void>((r) => { wake = r; }) };
  return g;
}

describe("loadHome with a gate (load as you go)", () => {
  it("the screen + 2 rows with titles first, skeletons below; the rest once input rests", async () => {
    const calls: string[] = [];
    const g = gate();
    const steps: Array<{ rows: Row[]; done: boolean; step?: LoadStep }> = [];
    const done = loadHome([source(calls)], keys, { nextUp: {}, watchedAnywhere: false, gate: g.gate }, (rows, d, step) => steps.push({ rows, done: d, step }));
    await flush();
    // Continue Watching, Recently Added, L1, L3, L4 have titles (Up Next and L2 are empty: they don't count)
    expect(calls).toEqual(["1", "2", "3", "4"]);
    const last = steps[steps.length - 1];
    expect(last.done).toBe(false);
    expect(last.step && last.step.settled).toBe(true);
    expect(last.step && last.step.pending).toEqual(libKeys.slice(4));
    expect(last.rows.map((r) => r.id)).toEqual(["continue_watching", "recently_added", libKeys[0], libKeys[2], libKeys[3]]);
    // the first step: every row a skeleton (nothing on screen yet)
    expect(steps[0].step && steps[0].step.pending).toEqual(keys);
    g.idle = true;
    g.poke();
    const rows = await done;
    expect(calls).toEqual(["1", "2", "3", "4", "5", "6", "7", "8"]);
    expect(steps[steps.length - 1].done).toBe(true);
    expect(rows.length).toBe(9);
  });

  it("the window follows focus; rows above it and cached rows below wait", async () => {
    const calls: string[] = [];
    const g = gate();
    void loadHome([source(calls)], keys, { nextUp: {}, watchedAnywhere: false, gate: g.gate });
    await flush();
    g.focus = libKeys[2]; // moved down onto L3: L3…L7 make the window
    g.poke();
    await flush();
    expect(calls).toEqual(["1", "2", "3", "4", "5", "6", "7"]);
    g.idle = true;
    g.poke();
    await flush();
    expect(calls.length).toBe(8);
  });

  it("cached rows show until their refresh lands, in window order; skeletons only for the rows still unknown", async () => {
    const calls: string[] = [];
    const g = gate();
    const cached = ["continue_watching", "recently_added"].concat(libKeys.slice(0, 5)).map((id) => ({ id, title: id, items: [title(`old-${id}`)] }) as Row);
    const steps: Array<{ rows: Row[]; step?: LoadStep }> = [];
    void loadHome([source(calls)], keys, { nextUp: {}, watchedAnywhere: false, gate: g.gate, previous: cached, unknown: libKeys.slice(5) },
      (rows, _d, step) => steps.push({ rows, step }));
    await flush();
    expect(steps[0].step && steps[0].step.pending).toEqual(libKeys.slice(5));
    expect(calls).toEqual(["1", "2", "3", "4"]);
    const last = steps[steps.length - 1];
    const byId: Record<string, Row> = {};
    for (const r of last.rows) byId[r.id] = r;
    expect(byId[libKeys[3]].items[0].id).toBe("t4"); // refreshed
    expect(byId[libKeys[4]].items[0].id).toBe(`old-${libKeys[4]}`); // below the window: still the cached row
    expect(byId[libKeys[1]]).toBeUndefined(); // L2 turned out empty
  });
});

describe("Home screen: skeleton rows below the window fill in as focus moves down (demo)", () => {
  afterEach(() => { try { localStorage.clear(); } catch { /* none */ } });

  it("rows past the window are skeletons; moving down onto them loads them", async () => {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.store.setSettings({
      syncProgress: true,
      homeRows: [
        { key: "continue_watching", enabled: true }, { key: "up_next", enabled: true }, { key: "recently_added", enabled: true },
        { key: "movies", enabled: true }, { key: "shows", enabled: true }, { key: "collections", enabled: true },
        { key: "favourites", enabled: true }, { key: "genre:Comedy", enabled: true }, { key: "genre:Drama", enabled: true },
      ],
    });
    noteInput(); // the user is around: the rows below the window wait
    app.reset(homeScreen(app));
    await tick(1200);
    const pending = () => Array.prototype.map.call(root.querySelectorAll(".home .row-pending .row-holder"), (e: HTMLElement) => e.getAttribute("data-row")) as string[];
    const loadedHeads = () => root.querySelectorAll(".home .row:not(.row-pending) .row-head b").length;
    // (Up Next is in Continue Watching: one row)
    expect(loadedHeads()).toBe(4);
    expect(pending()).toEqual(["collections", "favourites", "genre:Comedy", "genre:Drama"]);
    for (let i = 0; i < 4; i++) app.dispatch("down", false);
    // focus is on the Collections skeleton row (Up / Down work on it like any row)
    expect(root.querySelector(".home .row-holder.focused")?.getAttribute("data-row")).toBe("collections");
    await tick(1200);
    // the window from Collections: every row below is in now, and focus is on its first card
    expect(pending()).toEqual([]);
    expect(root.querySelector(".home .pcard.focused")?.getAttribute("data-row")).toBe("collections");
    root.remove();
  });
});
