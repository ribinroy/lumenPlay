import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { PlayerSeek, type SeekHost } from "../src/screens/playerSeek";

function seeker(pos = 60_000, dur = 3_600_000) {
  const calls: string[] = [];
  let at = pos;
  const host: SeekHost = {
    backMs: () => 10_000, fwdMs: () => 30_000, durationMs: () => dur, realPos: () => at, jumps: () => undefined,
    seekVideo: (ms) => { at = ms; calls.push(`seek ${ms}`); }, afterSeek: (ms) => calls.push(`after ${ms}`),
    report: () => calls.push("report"), focusScrub: () => calls.push("scrub"), showOsd: () => undefined,
    paint: () => undefined, paintBar: () => undefined, paintPreview: () => undefined, gone: () => false,
  };
  return { s: new PlayerSeek(host), calls, pos: () => at };
}

beforeEach(() => { vi.useFakeTimers(); });
afterEach(() => { vi.useRealTimers(); });

describe("PlayerSeek (the seek keys: presses add up, land after the key-up)", () => {
  it("presses move the target by the user's steps and land as one seek 700 ms after the last key-up", () => {
    const { s, calls, pos } = seeker();
    s.seek(1, false); s.keyUp();
    expect(s.pending).toBe(90_000);
    s.seek(-1, false); s.keyUp();
    expect(s.pending).toBe(80_000);
    expect(s.positionMs()).toBe(80_000);
    vi.advanceTimersByTime(699);
    expect(pos()).toBe(60_000);
    vi.advanceTimersByTime(1);
    expect(pos()).toBe(80_000);
    expect(calls).toEqual(["scrub", "scrub", "seek 80000", "after 80000", "report"]);
    expect(s.pending).toBeNull();
    expect(s.committed).toMatchObject({ pos: 80_000 });
  });

  it("⏪ / ⏩ steps; Back drops the target and nothing seeks", () => {
    const { s, pos } = seeker();
    s.stepBy(-10_000);
    expect(s.pending).toBe(50_000);
    s.cancel();
    vi.advanceTimersByTime(2000);
    expect(s.pending).toBeNull();
    expect(pos()).toBe(60_000);
  });

  it("stays inside the title (never its last second)", () => {
    const { s } = seeker(5_000, 100_000);
    s.stepBy(-60_000);
    expect(s.pending).toBe(0);
    s.stepBy(500_000);
    expect(s.pending).toBe(99_000);
  });

  it("a held key glides the target every frame and lands soon after the release", () => {
    const { s, pos } = seeker();
    s.seek(1, false);
    s.seek(1, true); // key repeats: a hold
    vi.advanceTimersByTime(500);
    const mid = s.pending!;
    expect(mid).toBeGreaterThan(90_000);
    s.keyUp();
    vi.advanceTimersByTime(120);
    expect(s.pending).toBeNull();
    expect(pos()).toBeGreaterThanOrEqual(mid);
  });

  it("a finger on the scrubber: the target follows; dropped or landed on release", () => {
    const { s, pos } = seeker();
    s.scrubTo(1_200_000);
    expect(s.repeats).toBe(1);
    s.dropScrub();
    expect(s.pending).toBeNull();
    s.scrubTo(1_500_000);
    s.commit();
    expect(pos()).toBe(1_500_000);
  });
});
