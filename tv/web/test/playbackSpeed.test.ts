/** Playback speed, the web-only parts: where it is offered, the pipeline check, the <video>'s rate. */
import { describe, expect, it, vi } from "vitest";
import { html5Engine } from "../src/engine";
import { RateCheck, speedOffered, SpeedStall } from "../src/playbackSpeed";

describe("speedOffered", () => {
  const web = { engine: "html5" as const, platform: "browser" as const, browserBuild: true, hasRate: true, trailer: false };
  it("a browser, a TV's own browser too", () => {
    expect(speedOffered(web)).toBe(true);
    expect(speedOffered({ ...web, platform: "webos" })).toBe(true);
  });
  it("the LG package: up to 1080p, not 4K (it freezes) or an unknown picture", () => {
    const lg = (media?: { resolution?: string; height?: number }) => speedOffered({ ...web, platform: "webos", browserBuild: false, media });
    expect([lg({ resolution: "1080p" }), lg({ height: 800 }), lg({ resolution: "720p" })]).toEqual([true, true, true]);
    expect([lg({ resolution: "4K" }), lg({ resolution: "4K", height: 1040 }), lg({ height: 2160 }), lg({}), lg()]).toEqual([false, false, false, false, false]);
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
  const run = (speed: number, real: number, ms = 7000) => {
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
    expect(run(1.5, 1, 4000)).toBeNull(); // one slow window: the TV loading again after the change
    const c = new RateCheck();
    c.tick(0, 0, 1.5, true);
    c.tick(1000, 2500, 1.5, false);
    expect(c.tick(1500, 3500, 1.5, true)).toBeNull();
  });
});

describe("SpeedStall", () => {
  it("gives up after 6 s of waiting at another speed; not at 1x, nor when it plays again in time", () => {
    vi.useFakeTimers();
    const s = new SpeedStall(), up = vi.fn();
    s.waiting(true, 1, up); vi.advanceTimersByTime(20_000);
    s.waiting(true, 1.5, up); vi.advanceTimersByTime(5900); s.waiting(false, 1.5, up); vi.advanceTimersByTime(20_000);
    expect(up).not.toHaveBeenCalled();
    s.waiting(true, 1.5, up); vi.advanceTimersByTime(6000);
    expect(up).toHaveBeenCalledTimes(1);
    vi.useRealTimers();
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
