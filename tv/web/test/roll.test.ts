/** A new song's name: on = from below, back = from above; what stays the same stays still; only the last one counts. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { memoryKids, useKids } from "../src/kidsState";
import { installMusicBar } from "../src/music/bar";
import type { Track } from "../src/music/model";
import { installMusic, music } from "../src/music/store";
import { fakeClock, wait } from "./clock";

class FakeAudio {
  src = ""; volume = 1; muted = false; preload = ""; currentTime = 0; duration = 100; ended = false;
  play(): Promise<void> { return Promise.resolve(); }
  pause(): void { /* */ } load(): void { /* */ } removeAttribute(): void { /* */ } addEventListener(): void { /* */ }
}
const song = (i: number, title: string, artist: string): Track => ({ type: "track", refs: [{ kind: "plex", serverId: "demo-plex", id: `harbour-songs/${i}` }], title, artist, album: "B", durationMs: 100_000 });
const LIST = [song(0, "One", "Ann"), song(1, "Two", "Ann"), song(2, "Three", "Bo")];

describe("the bar's names", () => {
  let app: App;
  const line = (c: string): string => {
    const e = document.querySelector(`.mu-bar-text > .mu-clip:not(.mu-ghost) > .${c}`) as HTMLElement;
    return `${e.textContent}${e.classList.contains("mu-rolls") ? (e.style.getPropertyValue("--roll") === "1" ? " ↑" : " ↓") : ""}`;
  };
  const now = (): string[] => [line("mu-bar-title"), line("mu-bar-artist")];
  const leaving = (): string[] => Array.from(document.querySelectorAll(".mu-ghost")).map((g) => g.textContent || "");
  beforeEach(() => {
    fakeClock();
    useKids(memoryKids()); localStorage.clear(); vi.stubGlobal("Audio", FakeAudio); URL.createObjectURL = () => "blob:x";
    document.body.innerHTML = "<div id=r></div>";
    app = new App(document.getElementById("r")!, "?demo");
    app.reset({ el: document.createElement("div"), action: () => false });
    installMusic(app, { stopForPlayback: vi.fn(), unblock: vi.fn() }, () => undefined);
    installMusicBar(app);
  });
  afterEach(() => { vi.useRealTimers(); useKids(null); vi.unstubAllGlobals(); });

  it("come without a move at first, from below on the next, from above on the one before; the same artist stays still", () => {
    const p = music(app).player;
    p.play(LIST, 0, false);
    expect([now(), leaving()]).toEqual([["One", "Ann"], []]);
    p.next();
    expect([now(), leaving()]).toEqual([["Two ↑", "Ann"], ["One"]]);
    p.next();
    expect(now()).toEqual(["Three ↑", "Bo ↑"]);
    p.prev();
    expect(now()).toEqual(["Two ↓", "Ann ↓"]);
  });
  it("the cover goes the same way as the name", async () => {
    vi.stubGlobal("Image", class { constructor() { const el = document.createElement("img"); Object.defineProperty(el, "src", { set() { void Promise.resolve().then(() => (el as unknown as { onload(): void }).onload()); } }); return el; } });
    const p = music(app).player;
    const way = (): string | undefined => (Array.from(document.querySelectorAll(".mu-bar-art .mu-pic-in")).pop() as HTMLElement | undefined)?.style.getPropertyValue("--roll");
    p.play(LIST.map((t, i) => ({ ...t, art: `https://art.test/${i}.jpg` })), 0, false);
    // decoded, and two frames on: however long a busy machine takes for that
    await vi.waitFor(() => expect([document.querySelectorAll(".mu-bar-art .mu-pic, .mu-bar-art img").length > 0, document.querySelector(".mu-bar .pc-loading")]).toEqual([true, null]));
    expect(way()).toBe(undefined);
    await vi.waitFor(() => expect(document.querySelector(".mu-bar-art .mu-art.in")).not.toBe(null));
    vi.stubGlobal("requestAnimationFrame", () => 0); // the two frames after a cover is there never come: what follows is within them
    p.next();
    await vi.waitFor(() => expect(way()).toBe("1"));
    p.prev();
    await vi.waitFor(() => expect(way()).toBe("-1"));
    // back in the very moment the next one came: it isn't left without a cover once the old ones are cleared away
    await wait(700);
    expect(document.querySelectorAll(".mu-bar-art .mu-art").length).toBe(1);
  });
  it("quick skips leave one old name at most and end on the right one", async () => {
    const p = music(app).player;
    p.play(LIST, 0, false);
    p.next(); p.next(); p.prev();
    expect([now()[0], leaving()]).toEqual(["Two ↓", ["Three", "Bo"]]);
    await wait(400);
    expect([now()[0], leaving()]).toEqual(["Two ↓", []]);
  });
  it("starting over from the last one is on, not back; a song picked above is back", () => {
    const p = music(app).player;
    p.play(LIST, 2, false);
    p.cycleRepeat();
    p.next();
    expect([p.track!.title, p.way]).toEqual(["One", 1]);
    p.jump(2); expect(p.way).toBe(1);
    p.jump(1); expect(p.way).toBe(-1);
  });
});
