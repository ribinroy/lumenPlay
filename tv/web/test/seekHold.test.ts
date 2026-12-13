import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { demoPlayable } from "../src/demo";
import { HOLD_STEP_MS, RAMP_AFTER_MS, SeekHold } from "../src/policies";
import { playerScreen } from "../src/screens/player";
import { KeyRepeat, holdable } from "../src/ui/keyRepeat";

// core SeekHold / SeekRamp (SeekRampTest.kt SeekHoldTest): one step per press, a hold ramps after 3 s
const film = 2 * 3_600_000;
const base = 10_000;

/** A held key from [from] for [forMs]: the fresh keydown, then auto-repeats (500 ms delay, every 50 ms). */
function hold(h: SeekHold, dir: number, from: number, forMs: number, steps: number[] = []): number {
  let moved = h.press(dir, false, from, base, film);
  steps.push(moved);
  for (let t = from + 500; t <= from + forMs; t += 50) {
    const s = h.press(dir, true, t, base, film);
    if (s > 0) steps.push(s);
    moved += s;
  }
  h.keyUp();
  return moved;
}

describe("SeekHold (core port)", () => {
  it("waits 3 s of holding before speeding up", () => expect(RAMP_AFTER_MS).toBe(3000));

  it("single press = one step", () => {
    const h = new SeekHold();
    expect(h.press(1, false, 1000, base, film)).toBe(base);
    h.keyUp();
    expect(h.heldMs(1100)).toBe(0);
  });

  it("double press = two steps, however quick", () => {
    const h = new SeekHold();
    let moved = h.press(1, false, 0, base, film); h.keyUp();
    moved += h.press(1, false, 120, base, film); h.keyUp();
    expect(moved).toBe(2 * base);
  });

  it("triple press = three steps", () => {
    const h = new SeekHold();
    let moved = 0;
    for (const t of [0, 90, 180]) { moved += h.press(1, false, t, base, film); h.keyUp(); }
    expect(moved).toBe(3 * base);
    expect(h.keyDown(1, false, 270)).toBe(false);
  });

  it("many quick presses add up linearly (never ramp)", () => {
    const h = new SeekHold();
    let moved = 0;
    for (let t = 0; t < 10_000; t += 300) { moved += h.press(1, false, t, base, film); h.keyUp(); }
    expect(moved).toBe(34 * base);
  });

  it("hold < 3 s: steady normal steps, no acceleration", () => {
    const steps: number[] = [];
    const moved = hold(new SeekHold(), 1, 0, 2950, steps);
    expect(steps.every((s) => s === base)).toBe(true);
    expect(steps).toHaveLength(11); // the press + one per 250 ms of repeats (500 … 2750 ms)
    expect(moved).toBe(11 * base);
  });

  it("hold > 3 s: accelerates", () => {
    const steps: number[] = [];
    hold(new SeekHold(), 1, 0, 6000, steps);
    expect(steps[0]).toBe(base);
    expect(steps.some((s) => s > base)).toBe(true);
    const h = new SeekHold();
    h.keyDown(1, false, 0);
    expect(h.keyDown(1, true, 4000)).toBe(true);
    expect(h.heldMs(4000)).toBe(4000);
  });

  it("release resets the acceleration", () => {
    const h = new SeekHold();
    hold(h, 1, 0, 6000);
    expect(h.heldMs(6010)).toBe(0);
    expect(h.press(1, false, 6050, base, film)).toBe(base);
    expect(h.press(1, true, 6550, base, film)).toBe(base);
    expect(h.heldMs(6550)).toBe(500);
  });

  it("direction change resets the acceleration", () => {
    const h = new SeekHold();
    h.press(1, false, 0, base, film);
    for (let t = 500; t <= 5000; t += 50) h.press(1, true, t, base, film);
    expect(h.heldMs(5000)).toBeGreaterThanOrEqual(RAMP_AFTER_MS);
    expect(h.press(-1, false, 5020, base, film)).toBe(base);
    expect(h.heldMs(5020)).toBe(0);
    expect(h.keyDown(1, true, 5100)).toBe(false); // a stray repeat of the other direction starts over
    expect(h.heldMs(5100)).toBe(0);
  });

  it("a fast keyboard auto-repeat is throttled to the hold cadence", () => {
    const h = new SeekHold();
    h.press(1, false, 0, base, film);
    let moved = 0;
    for (let t = 300; t <= 1300; t += 33) moved += h.press(1, true, t, base, film);
    expect(moved).toBeGreaterThanOrEqual(3 * base);
    expect(moved).toBeLessThanOrEqual(Math.ceil(1000 / HOLD_STEP_MS) * base);
  });
});

describe("KeyRepeat (raw keys → repeat flag)", () => {
  it("quick separate presses are never repeats; keydowns with no key-up are", () => {
    let now = 0;
    const k = new KeyRepeat(() => now);
    expect(k.keyDown(39, false)).toBe(false);
    now = 60; k.keyUp(39);
    now = 100; expect(k.keyDown(39, false)).toBe(false); // a double press 100 ms apart: fresh
    now = 150; k.keyUp(39);
    now = 200; expect(k.keyDown(39, false)).toBe(false); // triple: fresh
    // webOS: a held key repeats keydown without e.repeat and without key-ups
    now = 700; expect(k.keyDown(39, false)).toBe(true);
    now = 800; expect(k.keyDown(39, false)).toBe(true);
    // e.repeat is trusted when set
    expect(k.keyDown(37, true)).toBe(true);
  });

  it("a lost key-up doesn't make the next press a repeat for ever", () => {
    let now = 0;
    const k = new KeyRepeat(() => now);
    k.keyDown(39, false);
    now = 5000; expect(k.keyDown(39, false)).toBe(false);
    k.clear();
    now = 5100; expect(k.keyDown(39, false)).toBe(false);
  });
});

describe("Player seek keys (demo)", () => {
  afterEach(() => vi.useRealTimers());

  const clock = (s: string): number => s.split(":").map(Number).reduce((a, n) => a * 60 + n, 0) * 1000;

  it("ten presses 400 ms apart: the rapid-tap streak speeds up (4 × 10 s, 4 × 20 s, then 40 s)", () => {
    vi.useFakeTimers();
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset({ el: document.createElement("div"), action: () => false });
    const item = demoPlayable("paper-lanterns")!;
    app.push(playerScreen(app, item, item.positionMs ?? 0));
    vi.advanceTimersByTime(10);
    app.dispatch("up", false); // the scrubber
    const time = () => clock(root.querySelector(".sp-preview .sp-time")!.textContent!);
    app.dispatch("right", false);
    const first = time();
    for (let i = 0; i < 9; i++) { vi.advanceTimersByTime(400); app.dispatch("right", false); }
    // Settings → Playback default forward step 10 s; presses 2–10 of the streak (core TapSeek)
    expect(time() - first).toBe(3 * 10_000 + 4 * 20_000 + 2 * 40_000);
    app.pop();
  });

  it("presses more than 600 ms apart stay at the user's step", () => {
    vi.useFakeTimers();
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset({ el: document.createElement("div"), action: () => false });
    const item = demoPlayable("paper-lanterns")!;
    app.push(playerScreen(app, item, item.positionMs ?? 0));
    vi.advanceTimersByTime(10);
    app.dispatch("up", false); // the scrubber
    const time = () => clock(root.querySelector(".sp-preview .sp-time")!.textContent!);
    app.dispatch("right", false);
    const first = time();
    for (let i = 0; i < 6; i++) { vi.advanceTimersByTime(650); app.dispatch("right", false); }
    expect(time() - first).toBe(6 * 10_000);
    app.pop();
  });
});

describe("which keys may be inferred as held (webOS sends no key-up for Back)", () => {
  it("arrows, OK, ⏪ / ⏩ hold; Back and the others never do without the TV's own repeat flag", () => {
    for (const a of ["left", "right", "up", "down", "ok", "ff", "rw"]) expect(holdable(a)).toBe(true);
    for (const a of ["back", "playpause", "play", "pause", "stop", "next"]) expect(holdable(a)).toBe(false);
  });

  it("two quick Backs with no key-up between: the raw guess says held, Back ignores it", () => {
    let t = 0;
    const r = new KeyRepeat(() => t);
    expect(r.keyDown(461, false)).toBe(false); // Back #1: hides the OSD
    t = 400;
    const guessed = r.keyDown(461, false); // Back #2, no key-up from webOS in between
    expect(guessed).toBe(true); // the raw guess…
    expect(holdable("back") ? guessed : false).toBe(false); // …which main.ts drops for Back: it leaves
  });
});
