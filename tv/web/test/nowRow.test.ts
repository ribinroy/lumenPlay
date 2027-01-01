/** TVs: the "Now playing" row on the Music page: the shared rules, its stops, what it does to the mini player, to Back and to the page, and the line of the lyrics. */
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App, type Screen } from "../src/app";
import { memoryKids, useKids } from "../src/kidsState";
import { installMusicBar, type MusicBar } from "../src/music/bar";
import { fromText } from "../src/music/lyrics";
import type { Track } from "../src/music/model";
import { rowAsks, rowCount, rowLine, rowOnScreen, rowShows, rowWords, miniShows, staysStill } from "../src/music/nowRowRule";
import { installMusic, music } from "../src/music/store";
import { musicScreen } from "../src/screens/music";
import { h } from "../src/ui/dom";
import { Focus } from "../src/ui/focus";
import { installUpdateCard } from "../src/ui/updateCard";

const spec = JSON.parse(readFileSync(join(__dirname, "../../../spec/cases/now-row.json"), "utf8")) as Record<string, Array<Record<string, unknown> & { name: string; expect: unknown }>>;
describe("the shared cases", () => {
  const rules: Record<string, (c: never) => unknown> = {
    shows: rowShows, onScreen: rowOnScreen, mini: miniShows, still: staysStill, count: rowCount, words: rowWords, asks: rowAsks,
    line: (c: { text: string | null; at: number[] }) => { const l = c.text === null ? null : fromText(c.text); return c.at.map((ms) => rowLine(l, ms)); },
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
const wait = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms));
const song = (id: string, o: Partial<Track> = {}): Track => ({ type: "track", refs: [{ kind: "plex", serverId: "demo-plex", id }], title: id, artist: "A", album: "B", durationMs: 200_000, ...o });
const LIST = [song("paper-weather/2"), song("harbour-songs/1"), song("harbour-songs/2")];

let app: App, bar: MusicBar, home: Screen, page: Screen;
const row = (): HTMLElement => page.el.querySelector(".mu-now")!;
const box = (): HTMLElement => page.el.querySelector(".mu-scroll")!;
const shown = (): boolean => !row().classList.contains("off");
const lit = (): string => Array.from(document.querySelectorAll(".focused")).filter((e) => !e.closest(".np-gone")).map((e) => e.getAttribute("data-do") || e.getAttribute("data-view") || e.getAttribute("data-row")!).join(" ");
const press = (...keys: Parameters<App["dispatch"]>[0][]): string => { for (const k of keys) app.dispatch(k, false); return lit(); };
const start = (list = LIST, at = 0): void => music(app).player.play(list, at, false);
const line = (): string => Array.from(page.el.querySelectorAll(".mu-say:not(.out)")).map((e) => e.textContent).join("|");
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
afterEach(() => { useKids(null); vi.unstubAllGlobals(); document.documentElement.className = ""; });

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
  it("its stops: cover and names, under them the buttons from play on, then Jump back in; and back up", () => {
    start();
    expect([press("down"), press("right"), press("down"), press("right"), press("right")]).toEqual(["open", "open", "toggle", "next", "next"]);
    expect(press("left", "left", "left")).toBe("prev");
    expect(press("down")).toBe("quick~0");
    expect([press("up"), press("up"), press("up")]).toEqual(["toggle", "open", "start"]);
  });
  it("the buttons do what they say, and pausing keeps it", () => {
    start();
    press("down", "down", "ok");
    expect([music(app).player.on, shown(), row().querySelector('[data-do="toggle"]')!.getAttribute("aria-label")]).toEqual([false, true, "Play"]);
    press("right", "ok");
    expect([music(app).player.track!.title, row().querySelector(".mu-now-title")!.textContent, lit()]).toEqual(["harbour-songs/1", "harbour-songs/1", "next"]);
    expect(row().querySelector(".mu-now-where")!.textContent).toBe("2 of 3 · Next: harbour-songs/2");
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
    const text = row().querySelector(".mu-now-text")!, by = row().querySelector(".mu-now-by")!;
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
    press("down", "down", "down");
    expect([press("back"), app.top === page]).toEqual(["open", true]);
    press("back");
    expect(app.top === home).toBe(true);
  });
  it("from one of its buttons too the page's own Back is next", () => {
    start();
    press("down", "down", "back");
    expect(app.top === home).toBe(true);
  });
  it("scrolled away, Back goes to the mini player", () => {
    start();
    press("down", "down", "down");
    scroll(300);
    press("back");
    expect(bar.el.querySelector(".focused")).not.toBe(null);
  });
  it("an update card with the focus has Back first", async () => {
    start();
    press("down", "down", "down");
    const card = installUpdateCard(app, { version: "99.0.0", how: "tv" });
    vi.useFakeTimers({ now: Date.now() + 5000, toFake: ["Date"] });
    try {
      await card.check();
      await wait(400);
      expect(!!card.el.querySelector(".focused")).toBe(true);
      expect(press("back")).toBe("quick~0");
      expect(press("back")).toBe("open");
    } finally { vi.useRealTimers(); card.stop(); }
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
  it("Stop with the focus in it: on the chip; Undo brings it back with play", () => {
    start();
    press("down", "down");
    bar.stop();
    expect([shown(), lit()]).toEqual([false, "undo"]);
    expect([press("ok"), shown(), bar.shown]).toEqual(["toggle", true, false]);
    expect(press("up", "up")).toBe("start");
  });
  it("Undo let go: the chip", () => {
    start();
    press("down", "down");
    bar.stop();
    expect(press("back")).toBe("start");
  });
});

describe("the line of the lyrics", () => {
  const spyOn = (): ReturnType<typeof vi.spyOn> => vi.spyOn(music(app).sources.filter((s) => s.kind === "plex")[0], "lyrics");
  it("follows the song and a seek; paused it stays; another song's words go", async () => {
    const asks = spyOn();
    start([song("paper-weather/0"), song("paper-weather/1")]);
    await wait(20);
    expect([line(), asks.mock.calls.length]).toEqual(["", 1]); // (the first one comes after 4 s)
    music(app).player.seek(5000);
    expect(line()).toBe("Somebody folded the dark away");
    music(app).player.seek(60_000);
    const there = line();
    expect(there).not.toBe("");
    expect(page.el.querySelectorAll(".mu-say.out").length).toBeGreaterThan(0);
    music(app).player.pause();
    expect(line()).toBe(there);
    music(app).player.next();
    expect(line()).toBe("");
    await wait(20);
    expect([line(), asks.mock.calls.length]).toEqual(["", 2]); // (it has none: nothing is said)
  });
  it("is no stop, and asked for only while the row is on screen, once, and not again by Now playing", async () => {
    press("down", "down");
    scroll(600);
    const asks = spyOn();
    start([song("coastlines/2", { refs: [{ kind: "plex", serverId: "demo-plex", id: "northbound/1" }] })]);
    await wait(20);
    expect(asks.mock.calls.length).toBe(0);
    scroll(0);
    press("back", "ok");
    expect(app.top!.ownsMusic).toBe(true);
    await wait(20);
    expect(asks.mock.calls.length).toBe(1);
  });
  it("goes up by transform and opacity, two lines at most; calm: it only fades", () => {
    const css = readFileSync(join(__dirname, "../src/styles/music.css"), "utf8");
    expect(css).toMatch(/@keyframes mu-say-in \{ 0% \{ opacity: 0; transform: translateY\(44px\); \}/);
    expect(css).toContain("-webkit-line-clamp: 2");
    expect(css).toContain("html.lite .mu-say.in { animation: mu-fade-in");
  });
});
