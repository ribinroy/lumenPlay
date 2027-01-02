/** TVs: the "Now playing" row on the Music page: the shared rules, its stops, what it does to the mini player, to Back and to the page, and the line of the lyrics. */
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App, type Screen } from "../src/app";
import { memoryKids, useKids } from "../src/kidsState";
import { installMusicBar, type MusicBar } from "../src/music/bar";
import { fromText } from "../src/music/lyrics";
import type { Track } from "../src/music/model";
import { rowAsks, rowCount, rowLarge, rowLines, rowMoves, rowOnScreen, rowShows, rowWords, miniShows, staysStill } from "../src/music/nowRowRule";
import { nowPlayingScreen } from "../src/music/nowPlaying";
import { installMusic, music } from "../src/music/store";
import { musicScreen } from "../src/screens/music";
import { h } from "../src/ui/dom";
import { Focus } from "../src/ui/focus";
import { installUpdateCard } from "../src/ui/updateCard";
import { fakeClock, wait } from "./clock";

const spec = JSON.parse(readFileSync(join(__dirname, "../../../spec/cases/now-row.json"), "utf8")) as Record<string, Array<Record<string, unknown> & { name: string; expect: unknown }>>;
describe("the shared cases", () => {
  const rules: Record<string, (c: never) => unknown> = {
    shows: rowShows, onScreen: rowOnScreen, mini: miniShows, still: staysStill, count: rowCount, words: rowWords, asks: rowAsks,
    moves: rowMoves, large: rowLarge,
    lines: (c: { text: string | null; at: number[] }) => { const l = c.text === null ? null : fromText(c.text); return c.at.map((ms) => rowLines(l, ms)); },
  };
  for (const k of Object.keys(rules)) for (const c of spec[k]) it(`${k}: ${c.name}`, () => expect(rules[k](c as never)).toEqual(c.expect));
});

let clockS = 0;
class FakeAudio {
  src = ""; volume = 1; muted = false; preload = ""; duration = 200; ended = false; private on: Record<string, () => void> = {};
  get currentTime(): number { return clockS; } set currentTime(v: number) { clockS = v; }
  play(): Promise<void> { setTimeout(() => this.on.playing && this.on.playing(), 0); return Promise.resolve(); }
  pause(): void { /* */ } load(): void { /* */ } removeAttribute(): void { /* */ } addEventListener(e: string, f: () => void): void { this.on[e] = f; }
}
const song = (id: string, o: Partial<Track> = {}): Track => ({ type: "track", refs: [{ kind: "plex", serverId: "demo-plex", id }], title: id, artist: "A", album: "B", durationMs: 200_000, ...o });
const LIST = [song("paper-weather/2"), song("harbour-songs/1"), song("harbour-songs/2")];

let app: App, bar: MusicBar, home: Screen, page: Screen;
const row = (): HTMLElement => page.el.querySelector(".mu-now")!;
const box = (): HTMLElement => page.el.querySelector(".mu-scroll")!;
const shown = (): boolean => !row().classList.contains("off");
const lit = (): string => Array.from(document.querySelectorAll(".focused")).filter((e) => !e.closest(".np-gone")).map((e) => e.getAttribute("data-do") || e.getAttribute("data-view") || e.getAttribute("data-row")!).join(" ");
const press = (...keys: Parameters<App["dispatch"]>[0][]): string => { for (const k of keys) app.dispatch(k, false); return lit(); };
const start = (list = LIST, at = 0): void => music(app).player.play(list, at, false);
/** The lines that stand there, the large one first; "-" before one that waits for room. */
const lines = (): string => Array.from(page.el.querySelectorAll(".mu-says:not(.off) > .mu-say:not(.out):not(.soon)")).map((e) => (e.classList.contains("wait") ? "-" : "") + e.textContent).join("|");
const large = (): string => (row().querySelector(".mu-now-card")!.classList.contains("words") ? "words" : "title");
/** jsdom measures nothing: the row 260 high at 120, the page 960 high. */
function measured(): void {
  const el = row(), body = page.el.querySelector<HTMLElement>(".mu-body")!;
  Object.defineProperty(el, "offsetTop", { get: () => 120 });
  Object.defineProperty(el, "offsetHeight", { get: () => (shown() ? 260 : 0) });
  Object.defineProperty(body, "offsetTop", { get: () => 120 + (shown() ? 260 : 0) });
  Object.defineProperty(box(), "clientHeight", { get: () => 960 });
}
const scroll = (y: number): void => { box().scrollTop = y; box().dispatchEvent(new Event("scroll")); };

beforeEach(async () => {
  fakeClock();
  clockS = 0;
  useKids(memoryKids()); localStorage.clear(); vi.stubGlobal("Audio", FakeAudio); URL.createObjectURL = () => "blob:x";
  document.documentElement.className = "";
  document.body.innerHTML = "<div id=r></div>";
  app = new App(document.getElementById("r")!, "?demo");
  installMusic(app, { stopForPlayback: vi.fn(), unblock: vi.fn() }, () => undefined);
  bar = installMusicBar(app);
  const cell = h("div", { "data-row": "home", text: "home" }), el = h("div", { class: "screen" }, cell), focus = new Focus(el);
  focus.set(cell);
  home = { el, tabPage: true, action: () => false };
  app.reset(home);
  page = musicScreen(app);
  app.push(page);
  measured();
  await wait(30);
});
afterEach(() => { vi.useRealTimers(); useKids(null); vi.unstubAllGlobals(); document.documentElement.className = ""; });

describe("the row", () => {
  it("is there with a song, also paused, on For you alone; gone after Stop", async () => {
    expect(shown()).toBe(false);
    start();
    expect([shown(), bar.shown, lit()]).toEqual([true, false, "start"]);
    music(app).player.pause();
    expect(shown()).toBe(true);
    press("right", "ok");
    expect([shown(), bar.shown]).toEqual([false, true]);
    press("left", "ok");
    expect([shown(), bar.shown]).toEqual([true, false]);
    music(app).player.stop();
    expect([shown(), bar.shown, lit()]).toEqual([false, false, "start"]);
  });
  it("is one stop between the chips and Jump back in", () => {
    start();
    expect([press("down"), press("right"), press("left"), press("down")]).toEqual(["open", "open", "open", "quick~0"]);
    expect([press("up"), press("up")]).toEqual(["open", "start"]);
    expect(row().querySelectorAll("[data-row], .mu-btn").length).toBe(1);
  });
  it("the remote's keys work on it; paused it says so", () => {
    start();
    press("down", "playpause");
    expect([music(app).player.on, shown(), row().classList.contains("paused")]).toEqual([false, true, true]);
    expect(row().querySelector(".mu-now-card")!.getAttribute("aria-label")).toBe("Now playing: paper-weather/2, A · B, paused");
    press("playpause");
    expect(row().classList.contains("paused")).toBe(false);
    music(app).player.next();
    expect([music(app).player.track!.title, lit()]).toEqual(["harbour-songs/1", "open"]);
    for (const n of Array.from(row().querySelectorAll(".mu-now-names"))) expect(n.querySelector(".mu-now-title")!.textContent).toBe("harbour-songs/1");
    expect(row().querySelector(".mu-now-where")!.textContent).toBe("2 of 3 · Next: harbour-songs/2");
  });
  it("Now playing opens on play / pause", () => {
    start();
    expect(press("down", "ok")).toBe("open toggle"); // (the page's, under it, and its own)
  });
  it("OK opens Now playing; a song changed there is right on the way back, and the focus where it was", () => {
    start();
    press("down", "ok");
    expect(app.top!.ownsMusic).toBe(true);
    music(app).player.next();
    press("back");
    expect([app.top === page, lit(), bar.shown, row().querySelector(".mu-now-title")!.textContent]).toEqual([true, "open", false, "harbour-songs/1"]);
  });
  it("Shuffle all: what is next, but no number; Down from any of the line above, and Up back to it", async () => {
    press("left", "ok");
    await wait(60);
    const words = row().querySelector(".mu-now-where")!.textContent!;
    expect([shown(), /^Next: ./.test(words)]).toEqual([true, true]);
    const line = Array.from(page.el.querySelectorAll<HTMLElement>('[data-row="chips"]')).filter((e) => e.style.display !== "none");
    expect(line.length).toBeGreaterThan(5);
    for (const e of line) {
      expect([press("down"), press("up")]).toEqual(["open", e.getAttribute("data-view") || "chips"]);
      expect(e.classList.contains("focused")).toBe(true);
      press("right");
    }
  });
  it("nobody and no album named: no empty line", () => {
    start([song("x", { artist: " ", album: "" }), song("y", { artist: "" })]);
    const text = row().querySelector(".mu-now-names")!, by = row().querySelector(".mu-now-by")!;
    expect([text.classList.contains("solo"), by.textContent]).toEqual([true, ""]);
    music(app).player.next();
    expect([text.classList.contains("solo"), by.textContent]).toEqual([false, "B"]);
  });
});

describe("the mini player and Back", () => {
  it("scrolled away the mini player is back, and hides again", () => {
    start();
    scroll(300);
    expect(bar.shown).toBe(true);
    scroll(0);
    expect(bar.shown).toBe(false);
  });
  it("first Back goes to its first stop, the second is the page's", () => {
    start();
    press("down", "down");
    expect([press("back"), app.top === page]).toEqual(["open", true]);
    press("back");
    expect(app.top === home).toBe(true);
  });
  it("from it the page's own Back is next", () => {
    start();
    press("down", "back");
    expect(app.top === home).toBe(true);
  });
  it("scrolled away, Back goes to the mini player", () => {
    start();
    press("down", "down");
    scroll(300);
    press("back");
    expect(bar.el.querySelector(".focused")).not.toBe(null);
  });
  it("an update card with the focus has Back first", async () => {
    start();
    press("down", "down");
    const card = installUpdateCard(app, { version: "99.0.0", how: "tv" });
    vi.setSystemTime(Date.now() + 5000);
    try {
      await card.check();
      await wait(400);
      expect(!!card.el.querySelector(".focused")).toBe(true);
      expect(press("back")).toBe("quick~0");
      expect(press("back")).toBe("open");
    } finally { card.stop(); }
  });
});

describe("coming and going", () => {
  it("moves neither the focus nor what is looked at", () => {
    press("down", "down");
    const was = lit();
    scroll(400);
    start();
    expect([box().scrollTop, lit()]).toEqual([660, was]);
    music(app).player.stop();
    expect([box().scrollTop, lit()]).toEqual([400, was]);
  });
  it("on the first cover, at the top of the page, too", () => {
    press("down");
    start();
    expect([box().scrollTop, lit()]).toEqual([260, "quick~0"]);
  });
  it("a song started on another page: back at the top, the row is there", () => {
    press("down");
    const other: Screen = { el: h("div", { class: "screen" }), action: () => false };
    app.push(other); start();
    press("back");
    expect([app.top === page, box().scrollTop, lit(), bar.shown]).toEqual([true, 0, "quick~0", false]);
  });
  it("Stop with the focus on it: the chip; Undo gives it back to the card", () => {
    start();
    press("down");
    bar.stop();
    expect([shown(), lit()]).toEqual([false, "undo"]);
    expect([press("ok"), shown(), bar.shown]).toEqual(["open", true, false]);
    expect(press("up")).toBe("start");
  });
  it("Undo let go: the chip", () => {
    start();
    press("down");
    bar.stop();
    expect(press("back")).toBe("start");
  });
});

describe("the cover's way to Now playing and back", () => {
  const box = (w: number, hh: number, x = 0, y = 0): DOMRect => ({ left: x, top: y, width: w, height: hh, right: x + w, bottom: y + hh, x, y } as DOMRect);
  const sizes = (): (() => void) => {
    const a = vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockImplementation(function (this: HTMLElement) { return this.classList.contains("mu-now-art") ? box(470, 288, 96, 290) : this.classList.contains("np-art") ? box(530, 530, 250, 160) : box(0, 0); });
    const b = vi.spyOn(HTMLElement.prototype, "offsetWidth", "get").mockImplementation(function (this: HTMLElement) { return this.classList.contains("np-art") ? 530 : 0; });
    return () => { a.mockRestore(); b.mockRestore(); };
  };
  it("has the card's cut at the card, its soft end too, and both are gone when it is there", async () => {
    const back = sizes();
    try {
      start();
      press("down", "ok");
      const np = app.top!.el, v = (n: string): number => parseFloat(np.style.getPropertyValue(n));
      expect([np.classList.contains("np-fly"), np.classList.contains("np-card"), np.querySelectorAll(".np-art > .np-melt").length]).toEqual([true, true, 1]);
      // (4 px less all around: the card's focus ring stays in sight)
      expect([(530 - 2 * v("--ft")) * v("--fs"), (530 - 2 * v("--fl")) * v("--fs"), v("--fr") * v("--fs")].map((n) => Math.round(n))).toEqual([280, 462, 22]);
      await wait(460);
      expect([np.classList.contains("np-card"), np.querySelectorAll(".np-melt").length]).toEqual([false, 0]);
      press("back");
      expect([np.classList.contains("np-card"), np.classList.contains("np-far"), np.querySelectorAll(".np-melt").length]).toEqual([true, true, 1]);
    } finally { back(); }
  });
  it("from the mini player it is whole; calm: nothing flies", async () => {
    const back = sizes();
    try {
      start();
      scroll(600);
      bar.place();
      app.push(nowPlayingScreen(app));
      expect([app.top!.el.classList.contains("np-card"), app.top!.el.querySelectorAll(".np-melt").length]).toEqual([false, 0]);
      app.pop();
      await wait(400);
      scroll(0);
      document.documentElement.classList.add("lite");
      bar.place();
      app.push(nowPlayingScreen(app));
      expect([app.top!.ownsMusic, app.top!.el.classList.contains("np-fade"), app.top!.el.classList.contains("np-card")]).toEqual([true, true, false]);
    } finally { back(); }
  });
  it("moves by transform, clip and opacity alone", () => {
    const css = readFileSync(join(__dirname, "../src/styles/music.css"), "utf8"), of = css.split("\n").filter((l) => l.includes(".np-card"));
    expect(of.join("\n")).toMatch(/np-far \.np-art > \* \{[^}]*clip-path: inset\(var\(--ft\) var\(--fl\) round var\(--fr\)\)/);
    expect(of.join("\n")).toMatch(/np-card \.np-art > \* \{[^}]*clip-path: inset\(0 0 round/); // (from its own edge: the sides arrive with top and bottom)
    for (const l of of) for (const t of Array.from(l.matchAll(/transition: ([^;]+);/g))) expect(t[1].replace(/\([^)]*\)/g, "").split(",").map((x) => x.trim().split(" ")[0]).every((x) => ["transform", "clip-path", "opacity"].includes(x))).toBe(true);
  });
});

describe("the lyrics", () => {
  const plex = () => music(app).sources.filter((s) => s.kind === "plex")[0];
  const spyOn = (): ReturnType<typeof vi.spyOn> => vi.spyOn(plex(), "lyrics");
  /** Lyrics of our own for song [id], after [ms]. */
  const sing = (text: string | null, ms = 0): void => { vi.spyOn(plex(), "lyrics").mockImplementation(() => new Promise((r) => setTimeout(() => r(text === null ? null : fromText(text)), ms))); };
  let n = 0;
  const fresh = (): Track => song(`own/${++n}`);
  it("the line and the coming one follow the song and a seek; another song's words go", async () => {
    const asks = spyOn();
    start([song("paper-weather/0"), song("paper-weather/1")]);
    await wait(20);
    expect([lines().split("|")[0], asks.mock.calls.length, large()]).toEqual(["♪", 1, "words"]); // (the first one comes after 4 s)
    music(app).player.seek(5000);
    expect(lines()).toBe("Somebody folded the dark away|And left the corner creased");
    expect(page.el.querySelectorAll(".mu-say.out").length).toBe(0); // (a seek: no running through them)
    music(app).player.pause();
    expect(lines()).toBe("Somebody folded the dark away|And left the corner creased");
    music(app).player.next();
    expect(lines()).toBe("");
    await wait(20);
    expect([lines(), asks.mock.calls.length, large()]).toEqual(["", 2, "title"]); // (it has none: its title stands there)
  });
  it("the time comes: the small line is the one that grows, the old one leaves, the next comes in small", async () => {
    sing("[00:00]one\n[00:10]two\n[00:20]three");
    start([fresh()]);
    await wait(30);
    const two = page.el.querySelector(".mu-say.next")!;
    clockS = 9.99; music(app).player.pause(); music(app).player.toggle();
    await wait(60);
    clockS = 10.01;
    await wait(60);
    expect([two.className, two.textContent, lines()]).toEqual(["mu-say now", "two", "two|three"]);
    expect(page.el.querySelector(".mu-say.out")!.textContent).toBe("one");
    clockS = 20.01; music(app).player.pause(); music(app).player.toggle();
    await wait(30);
    expect(lines()).toBe("three");
  });
  it("under a line of two there is no room for the coming one; it waits there", async () => {
    const tall = vi.spyOn(HTMLElement.prototype, "offsetHeight", "get").mockImplementation(function (this: HTMLElement) { return this.textContent === "a long one" ? 128 : 64; });
    try {
      sing("[00:00]a long one\n[00:10]two\n[00:20]three");
      start([fresh()]);
      await wait(30);
      expect(lines()).toBe("a long one|-two");
    } finally { tall.mockRestore(); }
  });
  it("calm: the lines only fade", async () => {
    document.documentElement.classList.add("lite");
    sing("[00:00]one\n[00:10]two");
    start([fresh()]);
    await wait(30);
    clockS = 10.01; music(app).player.pause(); music(app).player.toggle();
    await wait(30);
    expect([lines(), page.el.querySelectorAll(".mu-say.out").length]).toEqual(["two", 0]);
  });
  it("a change makes, measures and lays out nothing: all is ready and in its layer before", async () => {
    sing("[00:00]one\n[00:10]two\n[00:20]three\n[00:30]four");
    start([fresh()]);
    await wait(600);
    const group = page.el.querySelector(".mu-says")!, all = (): Element[] => Array.from(group.children), go = (): boolean => group.classList.contains("go");
    expect([all().map((e) => e.className.slice(7) + ":" + e.textContent), go()]).toEqual([["now:one", "next:two", "soon:three"], false]);
    clockS = 9.5; music(app).player.pause(); music(app).player.toggle(); // (half a second before it)
    await wait(190);
    expect(go()).toBe(false);
    await wait(20);
    expect(go()).toBe(true);
    const was = all(), read = vi.spyOn(HTMLElement.prototype, "offsetHeight", "get"), made = vi.spyOn(document, "createElement");
    try {
      clockS = 10.01;
      await wait(310);
      expect([all().map((e) => e.className.slice(7)), all().every((e, i) => e === was[i]), read.mock.calls.length, made.mock.calls.length]).toEqual([["out", "now", "next"], true, 0, 0]);
    } finally { read.mockRestore(); made.mockRestore(); }
    await wait(500);
    expect([go(), all().length]).toEqual([false, 2]);
    await wait(80);
    expect(all().map((e) => e.className.slice(7) + ":" + e.textContent)).toEqual(["now:two", "next:three", "soon:four"]);
  });
  it("quick lines, one after the other, still each have their turn", async () => {
    sing("[00:00]one\n[00:01]two\n[00:01.2]three\n[00:01.4]four\n[00:01.6]five");
    start([fresh()]);
    await wait(900);
    clockS = 0.9; music(app).player.pause(); music(app).player.toggle();
    await wait(0);
    const seen: string[] = [];
    for (let i = 0; i < 90; i++) { clockS = 0.9 + i / 100; await wait(10); if (seen[seen.length - 1] !== lines()) seen.push(lines()); }
    expect(seen).toEqual(["one|two", "two|three", "three|four", "four|five", "five"]);
    await wait(600);
    expect([page.el.querySelectorAll(".mu-say").length, page.el.querySelectorAll(".mu-says.go").length]).toEqual([1, 0]);
  });
  it("slow lyrics: the title after 700 ms, then the words", async () => {
    sing("[00:00]one", 900);
    start([fresh(), fresh()]);
    await wait(699);
    expect(large()).toBe("words");
    await wait(1);
    expect([large(), lines()]).toEqual(["title", ""]);
    await wait(199);
    expect(large()).toBe("title");
    await wait(1);
    expect([large(), lines()]).toEqual(["words", "one"]);
  });
  it("quick lyrics change nothing on the way", async () => {
    sing("[00:00]one", 699);
    start([fresh(), fresh()]);
    const seen: string[] = [];
    for (let i = 0; i < 100; i++) { await wait(10); seen.push(large()); }
    expect([Array.from(new Set(seen)), lines()]).toEqual([["words"], "one"]);
  });
  it("is asked for only while the row is on screen, once, and not again by Now playing", async () => {
    press("down", "down");
    scroll(600);
    const asks = spyOn();
    // not a song of the demo: one that "Shuffle all" happened to play above has its lyrics kept, and isn't asked for
    start([song("coastlines/2", { refs: [{ kind: "plex", serverId: "demo-plex", id: "only-here/1" }] })]);
    await wait(20);
    expect(asks.mock.calls.length).toBe(0);
    scroll(0);
    press("back", "ok");
    expect(app.top!.ownsMusic).toBe(true);
    await wait(20);
    expect(asks.mock.calls.length).toBe(1);
  });
  it("moves by transform and opacity; every line is laid out large, small it is only scaled", () => {
    const css = readFileSync(join(__dirname, "../src/styles/music.css"), "utf8");
    const of = (cls: string): string => new RegExp(`^\\.mu-say${cls}[^{]*\\{([^}]*)\\}`, "m").exec(css)![1];
    expect(of("\\.next")).toMatch(/transform: translateY\(72px\) scale\(\.5556\)/);
    expect([of("\\.now"), of("\\.next"), of("\\.soon")].join()).not.toMatch(/font-size|width|height|top/);
    expect(css).toContain("-webkit-line-clamp: 2; max-height: 136px; padding-bottom: 8px; margin-bottom: -8px");
  });
});
