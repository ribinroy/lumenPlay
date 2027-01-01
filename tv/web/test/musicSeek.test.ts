/** The seek line glides to a chosen place, stays under a dragging finger, and starts a new song at once. */
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { memoryKids, useKids } from "../src/kidsState";
import { seekLine } from "../src/music/bar";
import type { Track } from "../src/music/model";
import type { MusicPlayer } from "../src/music/player";
import { installMusic, music } from "../src/music/store";

let audio: FakeAudio;
class FakeAudio {
  src = ""; volume = 1; muted = false; preload = ""; currentTime = 0; duration = 100; ended = false;
  onended: (() => void) | null = null; ontimeupdate: (() => void) | null = null;
  constructor() { audio = this; }
  play(): Promise<void> { return Promise.resolve(); }
  pause(): void { /* */ } load(): void { /* */ } removeAttribute(): void { /* */ } addEventListener(): void { /* */ }
}
const song = (i: number): Track => ({ type: "track", refs: [{ kind: "plex", serverId: "demo-plex", id: `harbour-songs/${i}` }], title: `T${i}`, artist: "A", album: "B", durationMs: 100_000 });
let p: MusicPlayer, line: ReturnType<typeof seekLine>;
const at = (): string => [".mu-fill", ".mu-run"].map((s) => parseFloat((line.slide.querySelector(s) as HTMLElement).style.transform.split("(")[1])).join(" ");
const time = (): string => line.el.querySelector(".mu-time")!.textContent!;
const point = (type: string, x: number): void => { const e = new MouseEvent(type, { clientX: x, button: 0 }); line.slide.dispatchEvent(e); };

beforeEach(async () => {
  useKids(memoryKids()); localStorage.clear(); vi.stubGlobal("Audio", FakeAudio); URL.createObjectURL = () => "blob:x";
  document.documentElement.className = "";
  document.body.innerHTML = "<div id=r></div>";
  const app = new App(document.getElementById("r")!, "?demo");
  installMusic(app, { stopForPlayback: vi.fn(), unblock: vi.fn() }, () => undefined);
  p = music(app).player;
  line = seekLine(app, "x");
  line.slide.getBoundingClientRect = () => ({ left: 0, width: 200, top: 0, height: 10, right: 200, bottom: 10 }) as DOMRect;
  p.listen((e) => { if (e !== "volume") line.sync(); });
  p.play([song(0), song(1)], 0, false);
  await new Promise((r) => setTimeout(r, 10));
  vi.useFakeTimers();
});
afterEach(() => { vi.useRealTimers(); useKids(null); vi.unstubAllGlobals(); });

/** Where it is drawn now, and once it has got there. */
const moves = (): [number, number] => { const a = drawn(); vi.advanceTimersByTime(250); return [a, drawn()]; };
const drawn = (): number => parseFloat(at());
const between = (x: number, lo: number, hi: number): void => { expect(x).toBeGreaterThan(lo); expect(x).toBeLessThan(hi); };

it("held keys: one movement to the latest place, the time at once; then playback goes on without one", () => {
  let last = 0;
  for (let i = 1; i <= 5; i++) { line.step(1); expect(time()).toBe(`0:${i * 10}`); vi.advanceTimersByTime(40); between(drawn(), last, i / 10); last = drawn(); }
  vi.advanceTimersByTime(250);
  expect(at()).toBe("0.5 50");
  audio.currentTime = 50.3; audio.ontimeupdate!();
  expect(at()).toBe("0.503 50.3");
});
it("a seek that lands elsewhere glides to where it is", () => {
  p.seek(50_000); vi.advanceTimersByTime(300);
  audio.currentTime = 42; audio.ontimeupdate!();
  vi.advanceTimersByTime(40); between(drawn(), 0.42, 0.5);
  expect(moves()[1]).toBe(0.42);
});
it("a click glides, a drag stays under the pointer", () => {
  point("pointerdown", 100); point("pointermove", 101);
  vi.advanceTimersByTime(40); between(drawn(), 0, 0.5);
  point("pointermove", 140);
  expect([at(), time()]).toEqual(["0.7 70", "1:10"]);
  point("pointermove", 20); expect(at()).toBe("0.1 10");
  point("pointerup", 20);
  expect([at(), Math.round(p.positionMs)]).toEqual(["0.1 10", 10_000]);
  point("pointerdown", 100); point("pointerup", 100);
  expect(Math.round(p.positionMs)).toBe(50_000);
  vi.advanceTimersByTime(40); between(drawn(), 0.1, 0.5);
  expect(moves()[1]).toBe(0.5);
});
it("another song starts at once", () => { p.seek(80_000); p.next(); expect(moves()).toEqual([0, 0]); });
it("repeat and start over don't slide back", () => {
  p.seek(99_000); vi.advanceTimersByTime(250); p.cycleRepeat(); p.cycleRepeat();
  audio.onended!(); line.sync();
  expect([p.track!.title, ...moves()]).toEqual(["T0", 0, 0]);
  p.seek(30_000); vi.advanceTimersByTime(250);
  p.prev();
  expect([p.track!.title, ...moves()]).toEqual(["T0", 0, 0]);
});
it("lightweight: it jumps", () => { document.documentElement.className = "lite"; p.seek(50_000); expect(drawn()).toBe(0.5); });
