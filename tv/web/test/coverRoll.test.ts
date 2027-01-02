/** Another song's cover: slides in once it is there; the same one stays still; quick skips end on the last. */
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { cover, setCover } from "../src/music/parts";
import { disc } from "../src/music/swipes";

let images: FakeImage[] = [];
class FakeImage { constructor() { const el = document.createElement("img"); Object.defineProperty(el, "src", { value: "", writable: true }); images.push(el as never); return el as never; } onload!: () => void; }
const url = (n: string): string => `https://art.test/${n}.jpg`;
const load = (i: number): void => images[i].onload();
const pics = (b: HTMLElement): string[] => Array.from(b.querySelectorAll(".mu-art")).map((e) => `${/art\.test\/(\w)/.exec(e.getAttribute("data-k") || "")![1]}${e.classList.contains("mu-pic-in") ? " in" : e.classList.contains("mu-pic-out") ? " out" : ""}${(e as HTMLElement).style.getPropertyValue("--roll")}`);

beforeEach(() => { vi.useFakeTimers(); images = []; vi.stubGlobal("Image", FakeImage); document.documentElement.className = ""; vi.stubGlobal("requestAnimationFrame", (f: () => void) => { f(); return 0; }); });
afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals(); });
const first = (n: string): HTMLElement => { const b = cover("", url(n), 120); load(0); return b; };

it("waits for the new one, then slides it over; from above when going back", () => {
  const b = first("a");
  expect(pics(b)).toEqual(["a"]);
  setCover(b, url("b"), 120, false, false, 1);
  expect([pics(b), b.classList.contains("pc-loading")]).toEqual([["a", "b"], false]);
  load(1);
  expect([pics(b), b.classList.contains("mu-swap")]).toEqual([["a out1", "b in1"], true]); // the cover steps back meanwhile
  vi.advanceTimersByTime(760);
  expect([pics(b), b.classList.contains("mu-swap")]).toEqual([["b in1"], false]);
  setCover(b, url("c"), 120, false, false, -1);
  load(2);
  expect(pics(b)).toEqual(["b out-1", "c in-1"]);
});
it("the same cover stays still, also when another one was asked for in between", () => {
  const b = first("d");
  setCover(b, url("d"), 120, false, false, 1);
  expect([pics(b), images.length]).toEqual([["d"], 1]);
  setCover(b, url("e"), 120, false, false, 1);
  setCover(b, url("d"), 120, false, false, -1);
  load(1);
  vi.advanceTimersByTime(760);
  expect(pics(b)).toEqual(["d"]);
});
it("quick skips end on the last one; late ones in between never show", () => {
  const b = first("f");
  for (const n of ["g", "h", "i"]) setCover(b, url(n), 120, false, false, 1);
  load(3); load(1); load(2);
  setCover(b, url("j"), 120, false, false, 1);
  load(4);
  vi.advanceTimersByTime(760);
  expect(pics(b)).toEqual(["j in1"]);
});
it("lightweight: a fade only", () => {
  document.documentElement.className = "lite";
  const b = first("k");
  setCover(b, url("l"), 120, false, false, 1);
  load(1);
  expect(pics(b)).toEqual(["k", "l"]);
});
it("a phone's swipe turns the cover away, small and gone at its neighbour's place", () => {
  const r = (at: number): number[] => { const d = disc(at); return [d.x, d.y, d.turn, d.scale, d.alpha].map((n) => Math.round(n * 100) / 100 + 0); };
  expect([r(0), r(1), r(-1), r(-3)]).toEqual([[0, 0, 0, 1, 1], [1, 0.38, 42, 0.6, 0], [-1, 0.38, -42, 0.6, 0], [-1, 0.38, -42, 0.6, 0]]);
  expect(disc(0.5).alpha).toBeCloseTo(0.5, 2);
});
