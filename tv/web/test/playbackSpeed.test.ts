/** Playback speed, the web-only parts: where it is offered, the pipeline check, the <video>'s rate. */
import { describe, expect, it } from "vitest";
import { html5Engine } from "../src/engine";
import { RateCheck, speedOffered } from "../src/playbackSpeed";

describe("speedOffered", () => {
  const web = { engine: "html5" as const, platform: "browser" as const, browserBuild: true, hasRate: true, trailer: false };
  it("a browser, a TV's own browser too", () => {
    expect(speedOffered(web)).toBe(true);
    expect(speedOffered({ ...web, platform: "webos" })).toBe(true);
  });
  it("the LG package", () => {
    expect(speedOffered({ ...web, platform: "webos", browserBuild: false })).toBe(true);
  });
  it("not on Samsung AVPlay, for trailers, or without playbackRate", () => {
    expect(speedOffered({ ...web, platform: "tizen", browserBuild: false })).toBe(false);
    expect(speedOffered({ ...web, platform: "tizen", engine: "avplay", browserBuild: false })).toBe(false);
    expect(speedOffered({ ...web, trailer: true })).toBe(false);
    expect(speedOffered({ ...web, hasRate: false })).toBe(false);
  });
});

describe("RateCheck", () => {
  /** Runs [ms] of clock at [real] speed in 250 ms updates; the first answer. */
  const run = (speed: number, real: number, ms = 4000) => {
    const c = new RateCheck();
    for (let t = 0; t <= ms; t += 250) { const r = c.tick(t * real, t, speed, true); if (r !== null) return r; }
    return null;
  };
  it("honoured / ignored", () => {
    expect(run(1.5, 1.5)).toBe(true);
    expect(run(1.25, 1.22)).toBe(true);
    expect(run(0.75, 0.75)).toBe(true);
    expect(run(1.5, 1)).toBe(false);
    expect(run(0.75, 1)).toBe(false);
  });
  it("no verdict at 1x, too early, or across a pause / stall", () => {
    expect(run(1, 1)).toBeNull();
    expect(run(1.5, 1, 2000)).toBeNull();
    const c = new RateCheck();
    c.tick(0, 0, 1.5, true);
    c.tick(1000, 2500, 1.5, false);
    expect(c.tick(1500, 3500, 1.5, true)).toBeNull();
  });
});

describe("html5Engine.setSpeed", () => {
  it("sets the rate for this and every later source, the pitch kept", () => {
    const e = html5Engine({ onPlaying() {}, onPause() {}, onTime() {}, onEnded() {}, onError() {} });
    const v = e.el as HTMLVideoElement & { webkitPreservesPitch?: boolean };
    expect(e.setSpeed!(1.5)).toBe(true);
    expect([v.playbackRate, v.defaultPlaybackRate, v.preservesPitch, v.webkitPreservesPitch]).toEqual([1.5, 1.5, true, true]);
    e.destroy();
  });
});
