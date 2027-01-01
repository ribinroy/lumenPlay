/** Phones: the cover swiped to another song, the bar pulled up into Now playing, and the controls in two lines. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App, type Screen } from "../src/app";
import { memoryKids, useKids } from "../src/kidsState";
import { ARRIVE_MS } from "../src/music/arrive";
import { installMusicBar, type MusicBar } from "../src/music/bar";
import type { Track } from "../src/music/model";
import { nowPlayingScreen } from "../src/music/nowPlaying";
import { RESTART_MS } from "../src/music/player";
import { installMusic, music } from "../src/music/store";

class FakeAudio {
  src = ""; volume = 1; muted = false; preload = ""; currentTime = 0; duration = 100; ended = false;
  onplaying: (() => void) | null = null;
  play(): Promise<void> { this.onplaying?.(); return Promise.resolve(); }
  pause(): void { /* */ } load(): void { /* */ } removeAttribute(): void { /* */ } addEventListener(_: string, fn: () => void): void { fn(); }
}
const wait = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms));
const song = (i: number, kind: "plex" | "jellyfin" = "plex"): Track => ({ type: "track", refs: [{ kind, serverId: `demo-${kind}`, id: `harbour-songs/${i}` }], title: `T${i}`, artist: "A", album: "B", art: `cover:c${i}`, durationMs: 100_000 });

let app: App, bar: MusicBar, home: Screen;
const p = (): ReturnType<typeof music>["player"] => music(app).player;
const np = (): HTMLElement => document.querySelector(".np:not(.np-gone)") as HTMLElement;
const cover = (): HTMLElement => np().querySelector(".np-art:not(.np-near)") as HTMLElement;
const art = (e: Element | null): string | null => e && e.getAttribute("data-art");

/** A finger: down on [el], through [way], up (or taken away). [ms]: between two places; [rest]: before it is lifted. */
async function finger(el: Element, way: Array<[number, number]>, o: { at?: [number, number]; ms?: number; rest?: number; end?: "pointerup" | "pointercancel" | null } = {}): Promise<void> {
  const [x, y] = o.at || [180, 300];
  const send = (type: string, dx: number, dy: number): void => { el.dispatchEvent(new PointerEvent(type, { bubbles: true, cancelable: true, pointerId: 7, pointerType: "touch", isPrimary: true, clientX: x + dx, clientY: y + dy })); };
  send("pointerdown", 0, 0);
  for (const [dx, dy] of way) { await wait(o.ms ?? 10); send("pointermove", dx, dy); }
  if (o.rest) await wait(o.rest);
  const [dx, dy] = way[way.length - 1];
  if (o.end !== null) send(o.end || "pointerup", dx, dy);
}
const LEFT: Array<[number, number]> = [[-15, 1], [-60, 3], [-140, 4]], RIGHT = LEFT.map(([x, y]): [number, number] => [-x, y]);
const slow = { rest: 110 };

beforeEach(async () => {
  useKids(memoryKids()); localStorage.clear(); vi.stubGlobal("Audio", FakeAudio); URL.createObjectURL = () => "blob:x";
  vi.spyOn(HTMLElement.prototype, "offsetWidth", "get").mockReturnValue(300);
  Object.defineProperty(window, "innerWidth", { value: 360, configurable: true });
  document.documentElement.className = "m m-phone m-portrait";
  document.body.innerHTML = "<div id=r></div>";
  app = new App(document.getElementById("r")!, "?demo");
  home = { el: document.createElement("div"), action: () => false };
  app.reset(home);
  installMusic(app, { stopForPlayback: vi.fn(), unblock: vi.fn() }, () => undefined);
  bar = installMusicBar(app);
  p().play([0, 1, 2, 3].map((i) => song(i)), 1, false);
  await wait(10);
});
afterEach(() => { useKids(null); vi.unstubAllGlobals(); vi.restoreAllMocks(); document.documentElement.className = ""; });

describe("the cover", () => {
  beforeEach(() => { app.push(nowPlayingScreen(app)); });

  it("to the left is the next song, to the right the one before, also late in the song", async () => {
    await finger(cover(), LEFT, slow);
    expect([p().track!.title, np().querySelector(".np-title")!.textContent, art(cover())]).toEqual(["T2", "T2", "cover:c2@960"]);
    p().seek(RESTART_MS * 10);
    await finger(cover(), RIGHT, slow);
    expect(p().track!.title).toBe("T1");
  });
  it("follows the finger from where it began to move, with the neighbour beside it, and the picture doesn't roll on top", async () => {
    await finger(cover(), LEFT, { ...slow, end: null });
    expect(cover().style.getPropertyValue("--sx")).toBe("-125px");
    expect(Array.from(np().querySelectorAll(".np-near")).map((e) => art(e)).sort()).toEqual(["cover:c0@960", "cover:c2@960"]);
    const coming = np().querySelector('.np-near[data-art="cover:c2@960"]')!;
    window.dispatchEvent(new PointerEvent("pointerup", { pointerId: 7, clientX: 40, clientY: 304 }));
    expect([cover() === coming, np().querySelectorAll(".mu-pic-in, .mu-pic-out").length]).toEqual([true, 0]);
    await wait(450);
    expect([np().querySelector(".np-moving"), cover().style.getPropertyValue("--sx")]).toEqual([null, ""]);
  });
  it("a short slow one springs back; a short quick one counts", async () => {
    await finger(cover(), [[-15, 0], [-50, 0]], slow);
    expect(p().track!.title).toBe("T1");
    await finger(cover(), [[-15, 0], [-50, 0]]);
    expect(p().track!.title).toBe("T2");
  });
  it("the last song without repeat springs back, with repeat it goes round", async () => {
    p().jump(3);
    await finger(cover(), LEFT);
    expect(p().track!.title).toBe("T3");
    p().cycleRepeat();
    await finger(cover(), LEFT);
    expect(p().track!.title).toBe("T0");
  });
  it("three quick ones are three songs, and one cover is left", async () => {
    p().jump(0);
    for (let i = 0; i < 3; i++) await finger(cover(), LEFT, { ms: 5 });
    expect(p().track!.title).toBe("T3");
    await wait(450);
    expect([np().querySelectorAll(".np-art:not(.np-near)").length, art(cover())]).toEqual([1, "cover:c3@960"]);
  });
  it("down, from the edge, or taken away by the system: nothing", async () => {
    await finger(cover(), [[-4, 15], [-60, 120], [-160, 130]]);
    await finger(cover(), LEFT, { at: [350, 300] });
    await finger(cover(), LEFT, { end: "pointercancel" });
    expect(p().track!.title).toBe("T1");
  });
  it("paused: the other song plays, as with Next", async () => {
    p().pause();
    await finger(cover(), LEFT);
    expect([p().track!.title, p().on]).toEqual(["T2", true]);
  });
  it("the song ends under the finger: no second change", async () => {
    await finger(cover(), LEFT, { end: null });
    p().next();
    window.dispatchEvent(new PointerEvent("pointerup", { pointerId: 7, clientX: 40, clientY: 304 }));
    expect(p().track!.title).toBe("T2");
  });
  it("reduced motion: the song changes, nothing slides", async () => {
    document.documentElement.classList.add("lite");
    await finger(cover(), LEFT, { end: null });
    expect([np().querySelector(".np-moving"), cover().style.getPropertyValue("--sx")]).toEqual([null, ""]);
    window.dispatchEvent(new PointerEvent("pointerup", { pointerId: 7, clientX: 40, clientY: 304 }));
    expect([p().track!.title, art(cover())]).toEqual(["T2", "cover:c2@960"]);
  });
  it("not on a big screen", async () => {
    document.documentElement.className = "";
    await finger(cover(), LEFT);
    expect(p().track!.title).toBe("T1");
  });
});

describe("the controls", () => {
  const names = (sel: string): (string | null)[] => Array.from(np().querySelectorAll(`${sel} > [role=button]:not([data-disabled])`)).map((e) => e.getAttribute("aria-label"));
  it("two lines: heart, queue, shuffle and repeat above the seek line; previous, play, next below", () => {
    p().play([song(0, "jellyfin")], 0, false);
    app.push(nowPlayingScreen(app));
    expect(names(".np-above")).toEqual(["Add to favorites", "Queue", "Shuffle", "Repeat"]);
    expect(names(".mu-controls")).toEqual(["Previous", "Pause", "Next"]);
    expect(Array.from(np().querySelector(".np-under")!.children).map((e) => e.className)).toEqual(["np-names", "np-above", "mu-seek", "mu-controls"]);
  });
  it("a Plex song has no heart, and no hole", () => {
    app.push(nowPlayingScreen(app));
    expect(names(".np-above")).toEqual(["Queue", "Shuffle", "Repeat"]);
  });
  it("a big screen keeps its one line, also when the window grows", () => {
    p().play([song(0, "jellyfin")], 0, false);
    app.push(nowPlayingScreen(app));
    document.documentElement.className = "";
    window.dispatchEvent(new Event("resize"));
    expect(np().querySelector(".np-above")).toBe(null);
    expect(names(".mu-controls")).toEqual(["Add to favorites", "Shuffle", "Previous", "Pause", "Next", "Repeat", "Mute", "Stop"]);
  });
});

describe("the bar pulled up", () => {
  const UP: Array<[number, number]> = [[1, -15], [2, -80], [3, -200]];
  const from = { at: [100, 700] as [number, number] };
  beforeEach(() => { bar.el.getBoundingClientRect = () => ({ left: 8, top: 680, width: 344, height: 58, right: 352, bottom: 738 }) as DOMRect; });

  it("Now playing follows the finger, and is there once let go", async () => {
    await finger(bar.el.querySelector(".mu-bar-info")!, UP, { ...slow, ...from, end: null });
    expect([np().classList.contains("np-hand"), Number(np().style.getPropertyValue("--up")).toFixed(3), bar.shown]).toEqual([true, (200 / 680).toFixed(3), true]);
    window.dispatchEvent(new PointerEvent("pointerup", { pointerId: 7, clientX: 103, clientY: 500 }));
    await wait(ARRIVE_MS + 60);
    expect([app.top!.ownsMusic, bar.shown, home.el.isConnected, /np-(hand|sheet|far)/.test(np().className)]).toEqual([true, false, false, false]);
  });
  it("not far enough: it goes down and the bar is there", async () => {
    await finger(bar.el.querySelector(".mu-bar-info")!, [[0, -15], [0, -70]], { ...slow, ...from });
    expect([app.top, bar.shown]).toEqual([home, true]);
    await wait(ARRIVE_MS + 60);
    expect([document.querySelector(".np"), home.el.isConnected]).toEqual([null, true]);
  });
  it("from a button it opens too and presses nothing; a tap presses", async () => {
    const key = bar.el.querySelector<HTMLElement>('[data-do="next"]')!;
    await finger(key, UP, from);
    key.click();
    expect([app.top!.ownsMusic, p().track!.title]).toEqual([true, "T1"]);
    app.pop();
    await wait(80);
    await finger(key, [[1, 1]], from);
    key.click();
    expect([app.top, p().track!.title]).toEqual([home, "T2"]);
  });
  it("sideways does nothing, and isn't a tap either", async () => {
    const info = bar.el.querySelector<HTMLElement>(".mu-bar-info")!;
    await finger(info, [[15, -5], [90, -80], [120, -160]], from);
    info.click();
    expect([app.top, p().track!.title]).toEqual([home, "T1"]);
  });
  it("down still stops", async () => {
    await finger(bar.el.querySelector(".mu-bar-info")!, [[0, 15], [0, 60]], from);
    expect(p().queue.at).toBe(-1);
  });
  it("taken away by the system: the bar is there again", async () => {
    await finger(bar.el.querySelector(".mu-bar-info")!, UP, { ...from, end: "pointercancel" });
    expect([app.top, bar.shown]).toEqual([home, true]);
  });
  it("reduced motion: it opens once let go, without following", async () => {
    document.documentElement.classList.add("lite");
    await finger(bar.el.querySelector(".mu-bar-info")!, UP, { ...slow, ...from, end: null });
    expect(app.top).toBe(home);
    window.dispatchEvent(new PointerEvent("pointerup", { pointerId: 7, clientX: 103, clientY: 500 }));
    expect(app.top!.ownsMusic).toBe(true);
  });
});
