import { describe, expect, it } from "vitest";
import { App } from "../src/app";
import type { MediaItem } from "../src/model";
import { browseScreen } from "../src/screens/browse";
import { homeScreen } from "../src/screens/home";
import { menuOptions } from "../src/ui/cardMenu";
import { HoldOk, holdOk, LONG_PRESS_MS, STALE_MS, type HoldClock } from "../src/ui/hold";
import { installPointer } from "../src/ui/pointer";

/** A hand-driven clock: [advance] runs the timers that come due. */
function fakeClock(): HoldClock & { advance(ms: number): void } {
  let t = 1_000_000;
  let timers: Array<{ at: number; fn: () => void; id: number }> = [];
  let ids = 0;
  return {
    now: () => t,
    set: (fn, ms) => { const id = ++ids; timers.push({ at: t + ms, fn, id }); return id; },
    clear: (id) => { timers = timers.filter((x) => x.id !== id); },
    advance(ms) {
      const end = t + ms;
      for (;;) {
        const due = timers.filter((x) => x.at <= end).sort((a, b) => a.at - b.at)[0];
        if (!due) break;
        timers = timers.filter((x) => x !== due);
        t = due.at;
        due.fn();
      }
      t = end;
    },
  };
}

function rig() {
  const clock = fakeClock();
  const hold = new HoldOk(clock);
  const log: string[] = [];
  /** One remote OK keydown as main.ts handles it: classify, then the screen's press. */
  const down = () => { const d = hold.keyDown(); if (d !== "drop") hold.press(() => log.push("click"), () => log.push("long"), d === "repeat"); return d; };
  return { clock, hold, log, down, up: () => hold.keyUp() };
}

describe("hold OK: long-press timing (Keys.kt SelectKeyState)", () => {
  it("a short press clicks on key-up, never long-presses", () => {
    const r = rig();
    expect(r.down()).toBe("fresh");
    r.clock.advance(LONG_PRESS_MS - 1);
    expect(r.log).toEqual([]); // nothing on keydown
    r.up();
    expect(r.log).toEqual(["click"]);
    r.clock.advance(1000);
    expect(r.log).toEqual(["click"]);
  });

  it("held ≥ 450 ms long-presses while still held; the key-up then does nothing", () => {
    const r = rig();
    r.down();
    r.clock.advance(LONG_PRESS_MS);
    expect(r.log).toEqual(["long"]);
    r.up();
    expect(r.log).toEqual(["long"]);
  });

  it("ignores the TV's auto-repeat keydowns (with or without e.repeat) and swallows the held key after a long press", () => {
    const r = rig();
    r.down();
    r.clock.advance(100);
    expect(r.down()).toBe("repeat"); // no key-up since: a repeat, the timer keeps running
    r.clock.advance(100);
    expect(r.down()).toBe("repeat");
    r.clock.advance(250); // 450 ms after the first keydown
    expect(r.log).toEqual(["long"]);
    // still held: these must not press the menu row that just took focus
    r.clock.advance(50);
    expect(r.down()).toBe("drop");
    r.clock.advance(50);
    expect(r.down()).toBe("drop");
    r.up();
    // the next real press is a fresh one again
    expect(r.down()).toBe("fresh");
    r.up();
    expect(r.log).toEqual(["long", "click"]);
  });

  it("a press marked repeat by the caller is ignored", () => {
    const r = rig();
    r.hold.keyDown();
    r.hold.press(() => r.log.push("click"), () => r.log.push("long"), true);
    r.clock.advance(1000);
    r.up();
    expect(r.log).toEqual([]);
  });

  it("without a held key (pointer click, ?keys= replay) a press is a click at once", () => {
    const r = rig();
    r.hold.press(() => r.log.push("click"), () => r.log.push("long"));
    expect(r.log).toEqual(["click"]);
  });

  it("recovers from a lost key-up", () => {
    const r = rig();
    r.down();
    r.clock.advance(LONG_PRESS_MS);
    expect(r.log).toEqual(["long"]);
    // the key-up never came: after STALE_MS of silence a keydown is fresh again
    r.clock.advance(STALE_MS + 1);
    expect(r.down()).toBe("fresh");
    r.up();
    expect(r.log).toEqual(["long", "click"]);
  });

  it("drops the pointer click that ends a long press, not later ones", () => {
    const r = rig();
    r.down();
    r.clock.advance(LONG_PRESS_MS);
    expect(r.hold.swallowClick()).toBe(true); // still held
    r.up();
    expect(r.hold.swallowClick()).toBe(true); // just released
    r.clock.advance(500);
    expect(r.hold.swallowClick()).toBe(false);
    r.hold.pointerReleased(); // a Magic Remote long click
    expect(r.hold.swallowClick()).toBe(true);
    r.clock.advance(500);
    expect(r.hold.swallowClick()).toBe(false);
  });
});

const item = (o: Partial<MediaItem>): MediaItem => ({ key: "k", kind: "jellyfin", serverId: "s", serverName: "S", id: "1", type: "movie", title: "T", providerIds: {}, ...o });
const labels = (it: MediaItem, place: Parameters<typeof menuOptions>[1]) =>
  menuOptions(it, place).map((o) => (o.enabled ? "" : "(off) ") + o.label + (o.hint ? ` · ${o.hint}` : ""));

describe("card menu entries per item type and server (HomeScreen.kt / BrowseScreen.kt menuFor)", () => {
  it("Plex: Mark as watched / unwatched too (scrobble / unscrobble), no read-only hint", () => {
    expect(labels(item({ kind: "plex" }), "home")).toEqual(["Play", "Details", "Mark as watched"]);
    expect(labels(item({ kind: "plex", positionMs: 60_000, durationMs: 600_000 }), "home"))
      .toEqual(["Resume", "Play from start", "Details", "Mark as watched"]);
    expect(labels(item({ kind: "plex", type: "show" }), "grid")).toEqual(["Details", "Mark as watched"]);
    expect(labels(item({ kind: "plex", type: "show", unwatched: 0 }), "grid")).toEqual(["Details", "Mark as unwatched"]);
    expect(labels(item({ kind: "plex", played: true }), "grid")).toEqual(["Play", "Details", "Mark as unwatched"]);
  });

  it("Jellyfin / Emby: Mark as watched / unwatched", () => {
    expect(labels(item({}), "grid")).toEqual(["Play", "Details", "Mark as watched"]);
    expect(labels(item({ kind: "emby", played: true }), "grid")).toEqual(["Play", "Details", "Mark as unwatched"]);
    expect(labels(item({ type: "episode", positionMs: 5, durationMs: 10 }), "home")).toEqual(["Resume", "Play from start", "Details", "Mark as watched"]);
    // a watched title with a stale resume point: plays from the start, no Resume
    expect(labels(item({ played: true, positionMs: 5 }), "home")).toEqual(["Play", "Details", "Mark as unwatched"]);
  });

  it("shows: Home plays them (next episode), the grids and Search only open Details", () => {
    expect(labels(item({ type: "show", unwatched: 4 }), "home")).toEqual(["Play", "Details", "Mark as watched"]);
    expect(labels(item({ type: "show", unwatched: 4 }), "grid")).toEqual(["Details", "Mark as watched"]);
    expect(labels(item({ type: "show", unwatched: 0 }), "grid")).toEqual(["Details", "Mark as unwatched"]);
  });

  it("Details' episode cards: no Details entry (that is the page)", () => {
    expect(labels(item({ type: "episode" }), "episodes")).toEqual(["Play", "Mark as watched"]);
    expect(labels(item({ type: "episode", kind: "plex", positionMs: 5, durationMs: 10 }), "episodes"))
      .toEqual(["Resume", "Play from start", "Mark as watched"]);
  });
});

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

function demoApp(): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  return { app: new App(root, "?demo"), root };
}

const rowTexts = (root: HTMLElement) => Array.prototype.map.call(root.querySelectorAll(".cmenu-row"), (r: HTMLElement) =>
  (r.hasAttribute("data-disabled") ? "(off) " : "") + (r.textContent ?? "").replace(/\s+/g, " ").trim()) as string[];

describe("card menu on screens (demo)", () => {
  it("Home: short OK opens Details, hold OK opens the menu; Back closes it; the held key can't press a row", async () => {
    const { app, root } = demoApp();
    app.reset(homeScreen(app));
    await tick(80);
    expect(root.querySelector(".home .pcard.focused")).not.toBeNull();
    // short press → Details (on key-up)
    holdOk.keyDown();
    app.dispatch("ok", false);
    expect(root.querySelector(".details-screen")).toBeNull();
    holdOk.keyUp();
    expect(root.querySelector(".details-screen")).not.toBeNull();
    app.dispatch("back", false);
    await tick(20);
    // hold → the menu (Continue Watching's first card: The Glass Orchard on Plex, in progress)
    holdOk.keyDown();
    app.dispatch("ok", false);
    await tick(LONG_PRESS_MS + 30);
    expect(root.querySelector(".cmenu")).not.toBeNull();
    expect(root.querySelector(".cmenu-titles b")?.textContent).toBe("The Glass Orchard");
    expect(rowTexts(root)).toEqual(["Resume", "Play from start", "Details", "Mark as watched", "Remove from favorites", "Identify…", "Refresh metadata", "Unmatch", "Delete…"]); // ?demo: a favorite on both servers; may change matches and delete
    expect(root.querySelector(".cmenu-row.focused")?.textContent).toBe("Resume");
    expect(root.querySelector(".home .pcard.focused")).toBeNull(); // the card settles under the scrim
    // the TV keeps repeating the held key: swallowed (no player opened)
    expect(holdOk.keyDown()).toBe("drop");
    holdOk.keyUp();
    // Up / Down stay inside
    for (let i = 0; i < 9; i++) app.dispatch("down", false);
    expect(root.querySelector(".cmenu-row.focused")?.textContent).toBe("Delete…");
    app.dispatch("back", false);
    expect(root.querySelector(".cmenu")).toBeNull();
    expect(root.querySelector(".home")).not.toBeNull(); // Back closed the menu, not Home
    expect(root.querySelector(".home .pcard.focused .pc-text b")?.textContent).toBe("The Glass Orchard");
  });

  it("Movies grid: Magic Remote long click opens the menu (its click dropped); Mark as watched updates the card", async () => {
    const { app, root } = demoApp();
    installPointer(app);
    app.reset({ el: document.createElement("div"), action: () => false });
    app.push(browseScreen(app, "movies"));
    await tick(450); // clear of the previous test's long press
    // a Jellyfin-only film
    const cards = Array.prototype.slice.call(root.querySelectorAll(".browse .pcard")) as HTMLElement[];
    const jf = cards.filter((c) => c.querySelectorAll(".pc-badge").length === 1 && !!c.querySelector(".pc-badge stop"))[0];
    expect(jf).toBeDefined();
    expect(jf.querySelector(".pc-watched")).toBeNull();
    const opts = { bubbles: true, button: 0 } as MouseEventInit;
    // a short click: Details
    jf.dispatchEvent(new MouseEvent("mousedown", opts));
    jf.dispatchEvent(new MouseEvent("mouseup", opts));
    jf.dispatchEvent(new MouseEvent("click", { ...opts, detail: 1 }));
    expect(root.querySelector(".details-screen")).not.toBeNull();
    app.dispatch("back", false);
    await tick(20);
    // a long click: the menu, and the click that ends it doesn't press a row
    jf.dispatchEvent(new MouseEvent("mousedown", opts));
    await tick(LONG_PRESS_MS + 30);
    expect(root.querySelector(".cmenu")).not.toBeNull();
    jf.dispatchEvent(new MouseEvent("mouseup", opts));
    jf.dispatchEvent(new MouseEvent("click", { ...opts, detail: 1 }));
    expect(root.querySelector(".cmenu")).not.toBeNull();
    expect(rowTexts(root)).toEqual(["Play", "Details", "Mark as watched", "Remove from favorites", "Identify…", "Refresh metadata", "Unmatch", "Delete…"]); // a demo Jellyfin favorite
    // pick Mark as watched with a pointer click on the row
    const mark = root.querySelectorAll(".cmenu-row")[2] as HTMLElement;
    await tick(450);
    mark.dispatchEvent(new MouseEvent("click", { ...opts, detail: 1 }));
    expect(root.querySelector(".cmenu")).toBeNull();
    await tick(20);
    const again = Array.prototype.slice.call(root.querySelectorAll(".browse .pcard")) as HTMLElement[];
    const title = jf.querySelector(".pc-text b")?.textContent;
    const now = again.filter((c) => c.querySelector(".pc-text b")?.textContent === title)[0];
    expect(now.querySelector(".pc-watched")).not.toBeNull();
    // and the menu now offers the way back
    holdOk.keyDown();
    app.dispatch("ok", false);
    await tick(LONG_PRESS_MS + 30);
    holdOk.keyUp();
    expect(rowTexts(root)).toEqual(["Play", "Details", "Mark as unwatched", "Remove from favorites", "Identify…", "Refresh metadata", "Unmatch", "Delete…"]);
    app.dispatch("back", false);
  });
});
