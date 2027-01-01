/** Stop: the music ends, queue and saved queue go, the server hears it, Undo brings all back paused. And Now playing's way in and out. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App, type Screen } from "../src/app";
import { memoryKids, useKids } from "../src/kidsState";
import { KEY } from "../src/platform";
import { ARRIVE_MS } from "../src/music/arrive";
import { installMusicBar, type MusicBar } from "../src/music/bar";
import { musicKey } from "../src/music/keys";
import type { Track } from "../src/music/model";
import { nowPlayingScreen } from "../src/music/nowPlaying";
import { installMusic, music } from "../src/music/store";

class FakeAudio {
  src = ""; volume = 1; muted = false; preload = ""; currentTime = 0; duration = 100; ended = false;
  onplaying: (() => void) | null = null;
  play(): Promise<void> { this.onplaying?.(); return Promise.resolve(); }
  pause(): void { /* */ } load(): void { /* */ } removeAttribute(): void { /* */ } addEventListener(_: string, fn: () => void): void { fn(); }
}
const wait = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms));
const song = (i: number): Track => ({ type: "track", refs: [{ kind: "plex", serverId: "demo-plex", id: `harbour-songs/${i}` }], title: `T${i}`, artist: "A", album: "B", durationMs: 100_000 });
const saved = (): string[] => Object.keys(localStorage).filter((k) => /music\.(queue|place)/.test(k));

describe("stop", () => {
  let app: App, bar: MusicBar, page: Screen, note: () => HTMLElement;
  const undo = (): HTMLElement => document.querySelector(".mu-undo") as HTMLElement;
  beforeEach(async () => {
    useKids(memoryKids()); localStorage.clear(); vi.stubGlobal("Audio", FakeAudio); URL.createObjectURL = () => "blob:x";
    document.documentElement.className = "";
    document.body.innerHTML = "<div id=r></div>";
    app = new App(document.getElementById("r")!, "?demo");
    page = { el: document.createElement("div"), action: () => false };
    app.reset(page);
    installMusic(app, { stopForPlayback: vi.fn(), unblock: vi.fn() }, () => undefined);
    bar = installMusicBar(app);
    note = () => document.querySelector(".mu-stopped") as HTMLElement;
    window.dispatchEvent(new Event("pointerdown"));
    const p = music(app).player;
    p.play([song(0), song(1), song(2)], 1, false);
    await wait(10);
    p.seek(42_000);
  });
  afterEach(() => { useKids(null); vi.unstubAllGlobals(); });

  it("empties queue and saved queue and tells the server; Undo brings song and place back, paused", () => {
    const p = music(app).player, source = music(app).sources[0], told = source.report ? vi.spyOn(source, "report") : null;
    expect([bar.shown, saved().length > 0]).toEqual([true, true]);
    (bar.el.querySelector('[data-do="stop"]') as HTMLElement).click();
    expect([p.queue.at, p.track, p.state, bar.shown, saved(), note().classList.contains("on")]).toEqual([-1, null, "idle", false, [], true]);
    if (told) expect(told.mock.calls[0][0]).toBe("stop");
    undo().click();
    expect([p.track!.title, p.queue.entries.length, Math.round(p.positionMs), p.state, bar.shown, saved().length > 0, note().classList.contains("on")]).toEqual(["T1", 3, 42_000, "paused", true, true, false]);
  });
  it("a new song after Stop takes the offer away", () => {
    bar.stop();
    music(app).player.play([song(2)], 0, false);
    expect(note().classList.contains("on")).toBe(false);
    undo().click();
    expect(music(app).player.track!.title).toBe("T2");
  });
  it("the Stop key does the same, and the remote's OK is on Undo; another key goes on with the page", () => {
    window.dispatchEvent(new KeyboardEvent("keydown"));
    expect(musicKey(app, { keyCode: KEY.STOP } as KeyboardEvent)).toBe(true);
    expect([bar.shown, undo().classList.contains("focused")]).toEqual([false, true]);
    expect([app.dockKeys!("down"), note().classList.contains("on"), undo().classList.contains("focused")]).toEqual([false, false, false]);
    music(app).player.play([song(0)], 0, false);
    bar.stop();
    app.dockKeys!("ok");
    expect([music(app).player.track!.title, bar.shown, !!bar.el.querySelector(".mu-btn.main.focused")]).toEqual(["T0", true, true]);
  });
  it("on Now playing it goes back to the page it came from, and the page leaves filled", async () => {
    const np = nowPlayingScreen(app);
    app.push(np);
    expect(np.el.querySelector('[aria-label="Stop"]')).toBe(null); // the bar's alone
    bar.stop();
    expect([app.top, bar.shown, np.el.classList.contains("none"), np.el.isConnected]).toEqual([page, false, false, true]);
    await wait(ARRIVE_MS + 60);
    expect([np.el.isConnected, page.el.isConnected]).toEqual([false, true]);
  });

  describe("Now playing's way in and out", () => {
    const left = (): string[] => [".np", ".np-far", ".np-fly", ".lent"].filter((s) => !!document.querySelector(s));
    it("keeps the page below until it is there, and leaves nothing behind after quick opening and closing", async () => {
      bar.el.querySelector<HTMLElement>(".mu-bar-art")!.getBoundingClientRect = () => ({ left: 10, top: 500, width: 80, height: 80, right: 90, bottom: 580 }) as DOMRect;
      const np = nowPlayingScreen(app);
      app.push(np);
      expect([np.el.classList.contains("np-fly"), bar.el.classList.contains("lent")]).toEqual([true, true]);
      expect([page.el.isConnected, np.el.isConnected, np.el.classList.contains("np-far")]).toEqual([true, true, false]);
      await wait(ARRIVE_MS + 60);
      expect([page.el.isConnected, /np-(fly|rise|set)/.test(np.el.className)]).toEqual([false, false]);
      app.pop();
      expect([page.el.isConnected, np.el.classList.contains("np-gone")]).toEqual([true, true]);
      for (let i = 0; i < 4; i++) { app.push(nowPlayingScreen(app)); await wait(30); app.pop(); await wait(20); }
      expect(document.querySelectorAll(".np").length).toBe(1);
      await wait(ARRIVE_MS + 60);
      expect([left(), app.top === page, page.el.isConnected, bar.shown]).toEqual([[], true, true, true]);
    });
    it("another page on the way in: nothing of it stays", async () => {
      app.push(nowPlayingScreen(app));
      const other: Screen = { el: document.createElement("div"), action: () => false };
      app.push(other);
      await wait(ARRIVE_MS + 60);
      expect([left(), other.el.isConnected, page.el.isConnected]).toEqual([[], true, false]);
    });
  });
});
