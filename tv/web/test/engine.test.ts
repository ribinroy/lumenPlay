import { describe, expect, it } from "vitest";
import { avplayApi, avplayEngine, html5Engine, type AvPlay, type EngineEvents } from "../src/engine";

function fakeAvPlay() {
  const calls: string[] = [];
  let listener: Record<string, (...a: unknown[]) => void> = {};
  let time = 0;
  const av: AvPlay = {
    open: (u) => calls.push(`open ${u}`),
    close: () => calls.push("close"),
    prepareAsync: (ok) => { calls.push("prepare"); ok(); },
    play: () => calls.push("play"),
    pause: () => calls.push("pause"),
    stop: () => calls.push("stop"),
    seekTo: (ms, ok) => { calls.push(`seek ${ms}`); time = ms; ok?.(); },
    getCurrentTime: () => time,
    getDuration: () => 3_600_000,
    getState: () => "PLAYING",
    setDisplayRect: (x, y, w, h) => calls.push(`rect ${x},${y},${w},${h}`),
    setListener: (l) => { listener = l; },
  };
  return { av, calls, fire: (name: string, ...a: unknown[]) => listener[name]?.(...a) };
}

function events() {
  const log: string[] = [];
  const ev: EngineEvents = {
    onPlaying: () => log.push("playing"),
    onPause: () => log.push("pause"),
    onTime: () => undefined,
    onEnded: () => log.push("ended"),
    onError: (before) => log.push(`error ${before}`),
  };
  return { ev, log };
}

describe("AVPlay engine (Samsung)", () => {
  it("opens, sizes the video plane, resumes at the start position, then plays", () => {
    const { av, calls } = fakeAvPlay();
    const { ev, log } = events();
    const e = avplayEngine(av, ev, () => [0, 0, 1920, 1080]);
    e.load("http://jf/Videos/1/stream?static=true", 90_000);
    expect(calls).toEqual(["stop", "close", "open http://jf/Videos/1/stream?static=true", "prepare", "rect 0,0,1920,1080", "seek 90000", "play"]);
    expect(log).toEqual(["playing"]);
    expect(e.positionMs()).toBe(90_000);
    expect(e.durationMs()).toBe(3_600_000);
    e.destroy();
  });

  it("reports pause, end and errors (before start = try the fallback)", () => {
    const { av, fire } = fakeAvPlay();
    const { ev, log } = events();
    const e = avplayEngine(av, ev, () => [0, 0, 1920, 1080]);
    e.load("u", 0);
    e.pause();
    expect(e.paused()).toBe(true);
    fire("onerror", "PLAYER_ERROR_CONNECTION_FAILED");
    fire("onstreamcompleted");
    expect(log).toEqual(["playing", "pause", "error false", "ended"]);
    e.destroy();
  });

  it("subtitle timing: AVPlay's own subtitle delay, told again to every new stream", () => {
    const { av, calls } = fakeAvPlay();
    expect(avplayEngine(av, events().ev, () => [0, 0, 1920, 1080]).shiftsSubtitles).toBe(false);
    av.setSubtitlePosition = (ms) => calls.push(`sub ${ms}`);
    const e = avplayEngine(av, events().ev, () => [0, 0, 1920, 1080]);
    expect(e.shiftsSubtitles).toBe(true);
    const subs = () => calls.filter((c) => c.indexOf("sub ") === 0);
    e.setSubtitleOffset(500); // not playing yet: AVPlay would refuse
    expect(subs()).toEqual([]);
    e.load("u", 0);
    e.setSubtitleOffset(-300);
    e.setSubtitleOffset(-300);
    e.load("v", 0);
    e.setSubtitleOffset(0);
    expect(subs()).toEqual(["sub 500", "sub -300", "sub -300", "sub 0"]);
    av.setSubtitlePosition = () => { throw new Error("NotSupportedError"); };
    expect(() => e.setSubtitleOffset(100)).not.toThrow();
    e.destroy();
  });

  it("is only used where webapis.avplay exists", () => {
    expect(avplayApi({})).toBeNull();
    const { av } = fakeAvPlay();
    expect(avplayApi({ webapis: { avplay: av } })).toBe(av);
  });

  it("after destroy: no events reach the player, and a late prepare doesn't start playback", () => {
    const { av, calls, fire } = fakeAvPlay();
    let prepared: (() => void) | null = null;
    av.prepareAsync = (ok) => { calls.push("prepare"); prepared = ok; };
    const { ev, log } = events();
    const e = avplayEngine(av, ev, () => [0, 0, 1920, 1080]);
    e.load("u", 0);
    e.destroy();
    prepared!();
    fire("onstreamcompleted");
    fire("onerror", "x");
    expect(log).toEqual([]);
    expect(calls).not.toContain("play");
  });

  it("a reload ignores the earlier load's late prepare success / failure and seek callbacks", () => {
    const { av, calls } = fakeAvPlay();
    const prepares: Array<{ ok: () => void; fail: (e: unknown) => void }> = [];
    av.prepareAsync = (ok, fail) => { calls.push("prepare"); prepares.push({ ok, fail }); };
    const seeks: Array<() => void> = [];
    av.seekTo = (ms, ok) => { calls.push(`seek ${ms}`); if (ok) seeks.push(ok); };
    const { ev, log } = events();
    const e = avplayEngine(av, ev, () => [0, 0, 1920, 1080]);

    // First load prepares and starts seeking; a reload (burn-in subtitles) happens before the seek lands.
    e.load("direct", 60_000);
    prepares[0].ok();
    e.load("burn-in", 60_000);
    calls.length = 0;
    seeks[0](); // old seek completes: must not play the new stream
    prepares[0].fail("late"); // old prepare also fails late: no error / HLS fallback
    expect(calls).toEqual([]);
    expect(log).toEqual([]);

    // A stale prepare success after the reload must not seek/play either.
    e.load("third", 30_000);
    prepares[1].ok();
    expect(calls).not.toContain("seek 60000");
    expect(log).toEqual([]);

    // The current load still works.
    prepares[2].ok();
    seeks[seeks.length - 1]();
    expect(calls).toContain("seek 30000");
    expect(log).toEqual(["playing"]);
    e.destroy();
  });
});

describe("HTML5 engine", () => {
  it("after destroy: the pause its own release queues never reaches the player", () => {
    const { ev, log } = events();
    const e = html5Engine(ev);
    const v = e.el as HTMLVideoElement;
    v.dispatchEvent(new Event("pause"));
    e.destroy();
    v.dispatchEvent(new Event("pause"));
    v.dispatchEvent(new Event("ended"));
    expect(log).toEqual(["pause"]);
  });
});

describe("AVPlay in the background (Samsung multitasking)", () => {
  it("suspends at the current position and restores there, sized to the stage again", () => {
    const { av, calls } = fakeAvPlay();
    av.suspend = () => calls.push("suspend");
    av.restore = (u, t, p) => calls.push(`restore ${u} ${t} ${p}`);
    const { ev } = events();
    const e = avplayEngine(av, ev, () => [0, 0, 1920, 1080]);
    e.load("u", 42_000);
    calls.length = 0;
    e.suspend!();
    e.suspend!(); // twice (visibilitychange + pagehide): once
    e.restore!();
    e.restore!();
    expect(calls).toEqual(["suspend", "restore u 42000 true", "rect 0,0,1920,1080"]);
    e.destroy();
  });
});

