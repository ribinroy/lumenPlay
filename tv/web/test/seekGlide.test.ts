import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { demoPlayable } from "../src/demo";
import { installLiveTv, liveTv } from "../src/live/store";
import { livePlayerScreen } from "../src/screens/livePlayer";
import { playerScreen } from "../src/screens/player";
import { SeekLanding } from "../src/screens/barGlide";

// the rule itself: spec/cases/seek-glide.json (sharedSpec.test.ts); here: the bar on the page
const START = 1_800_000;
const DUR = demoPlayable("paper-lanterns")!.durationMs!;
const ms = (pct: number) => pct / 100 * DUR;

function open(startMs = START) {
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?demo");
  app.reset({ el: document.createElement("div"), action: () => false });
  app.push(playerScreen(app, demoPlayable("paper-lanterns")!, startMs));
  const pct = (e: Element, re = /translateX\((-?[\d.]+)%\)/) => Number(re.exec((e as HTMLElement).style.transform)![1]);
  return {
    app, root,
    knob: () => ms(pct(root.querySelector(".scrub-knob-pos")!)),
    time: () => root.querySelector(".osd-times")!.textContent!,
    /** How full each chapter is (0..100), played and buffered. */
    fill: (c: string) => Array.from(root.querySelectorAll(c)).map((e) => 100 + pct(e)),
    previewX: () => Number(/translate3d\((-?[\d.]+)px/.exec((root.querySelector(".sp-preview") as HTMLElement).style.transform)![1]),
  };
}
const key = (app: App, a: "right" | "left", repeat = false) => app.dispatch(a, repeat);
const up = (app: App) => app.top!.keyUp!("right");

beforeEach(() => { vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "setInterval", "clearInterval", "requestAnimationFrame", "cancelAnimationFrame", "Date"] }); });
afterEach(() => { document.documentElement.classList.remove("lite"); document.body.innerHTML = ""; vi.useRealTimers(); vi.unstubAllGlobals(); });

describe("the player's bar glides to a seek", () => {
  it("opens at the resume point at once", () => {
    const p = open();
    expect(Math.abs(p.knob() - START)).toBeLessThan(100);
    p.app.pop();
  });

  it("a press: the time at once, the knob in ~180 ms, the preview with it", () => {
    const p = open();
    p.app.dispatch("up", false); // the scrubber
    vi.advanceTimersByTime(3000);
    const from = p.knob(), t0 = p.time();
    key(p.app, "right"); up(p.app);
    expect(p.time()).not.toBe(t0);
    expect(Math.abs(p.knob() - from)).toBeLessThan(2_000);
    const x0 = p.previewX();
    const seen: number[] = [];
    for (let i = 0; i < 14; i++) { vi.advanceTimersByTime(16); seen.push(p.knob()); }
    for (let i = 1; i < seen.length; i++) expect(seen[i]).toBeGreaterThanOrEqual(seen[i - 1] - 1);
    expect(new Set(seen.map((v) => Math.round(v / 100))).size).toBeGreaterThan(6);
    expect(seen[13] - from).toBeGreaterThan(8_000);
    expect(p.previewX()).toBeGreaterThan(x0);
    p.app.pop();
  });

  it("two quick presses: one movement, no step back", () => {
    const p = open();
    const seen = [p.knob()];
    key(p.app, "right"); up(p.app);
    for (let i = 0; i < 5; i++) { vi.advanceTimersByTime(16); seen.push(p.knob()); }
    key(p.app, "right"); up(p.app);
    seen.push(p.knob());
    for (let i = 0; i < 80; i++) { vi.advanceTimersByTime(16); seen.push(p.knob()); } // past the landing
    for (let i = 1; i < seen.length; i++) expect(seen[i]).toBeGreaterThanOrEqual(seen[i - 1] - 1);
    p.app.pop();
  });

  it("across a chapter: the one before is full before the next one starts, the buffer never below", () => {
    const p = open(0);
    for (let i = 0; i < 24; i++) { key(p.app, "right"); up(p.app); vi.advanceTimersByTime(40); }
    for (let i = 0; i < 20; i++) {
      vi.advanceTimersByTime(16);
      const played = p.fill(".seg-play"), buf = p.fill(".seg-buf");
      played.forEach((v, k) => { if (k > 0 && v > 0.01) expect(played[k - 1]).toBeGreaterThan(99.9); expect(buf[k]).toBeGreaterThanOrEqual(v - 0.01); });
    }
    p.app.pop();
  });

  it("a press that becomes a hold, and its release: never backwards", () => {
    const p = open();
    const seen = [p.knob()];
    key(p.app, "right");
    for (let i = 0; i < 60; i++) { if (i > 3 && i % 2 === 0) key(p.app, "right", true); vi.advanceTimersByTime(16); seen.push(p.knob()); }
    up(p.app);
    for (let i = 0; i < 60; i++) { vi.advanceTimersByTime(16); seen.push(p.knob()); }
    for (let i = 1; i < seen.length; i++) expect(seen[i]).toBeGreaterThanOrEqual(seen[i - 1] - 1);
    p.app.pop();
  });

  it.each(["lite", "reduced motion"])("%s: at once", (how) => {
    if (how === "lite") document.documentElement.classList.add("lite");
    else vi.stubGlobal("matchMedia", (q: string) => ({ matches: q.includes("reduced-motion"), addEventListener: () => undefined, removeEventListener: () => undefined, addListener: () => undefined, removeListener: () => undefined }));
    const p = open();
    const from = p.knob();
    p.app.dispatch("up", false);
    key(p.app, "right");
    expect(p.knob() - from).toBeGreaterThan(8_000);
    p.app.pop();
  });
});

it("live TV: ⏪ glides back", () => {
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?demo");
  app.reset({ el: document.createElement("div"), action: () => false });
  installLiveTv(app, () => undefined);
  liveTv(app).refresh();
  vi.advanceTimersByTime(50);
  app.push(livePlayerScreen(app, liveTv(app).channels![0].key));
  vi.advanceTimersByTime(3000);
  app.dispatch("ok", false); // the controls
  vi.advanceTimersByTime(300);
  const at = () => Number(/translateX\((-?[\d.]+)%/.exec((root.querySelectorAll(".lp-pos")[1] as HTMLElement).style.transform)![1]);
  const seen = [at()];
  for (let i = 0; i < 6; i++) app.dispatch("rw", false);
  for (let i = 0; i < 30; i++) { vi.advanceTimersByTime(16); seen.push(at()); }
  expect(seen[30]).toBeLessThan(seen[0]);
  expect(new Set(seen).size).toBeGreaterThan(4);
  for (let i = 1; i < seen.length; i++) expect(seen[i]).toBeLessThanOrEqual(seen[i - 1] + 0.02);
  app.pop();
});

describe("a seek the engine is still on (SeekLanding)", () => {
  it("the target until it has landed, then where it did", () => {
    const l = new SeekLanding();
    expect(l.position(5, () => false)).toBe(5);
    l.start(60_000);
    expect(l.position(10_000, () => false)).toBe(60_000);
    expect(l.position(56_000, () => true)).toBe(56_000);
    expect(l.position(10_000, () => false)).toBe(10_000);
  });
  it("a group: until its seek arrives; given up after 8 s", () => {
    const l = new SeekLanding();
    l.start(60_000, true);
    expect(l.position(10_000, () => true)).toBe(60_000);
    vi.advanceTimersByTime(8_001);
    expect(l.position(10_000, () => true)).toBe(10_000);
  });
});
