/**
 * Does the device's sound output run at the right speed? On some TVs it is at times far too slow (an LG: 0.62
 * seconds of sound a second), so a short sound comes out long and deep. A page can't mend that, only notice:
 * the audio context's clock falls behind the page's own. Pure; navSound.ts feeds it.
 */
export interface Reading {
  /** performance.now(). */
  wallMs: number;
  /** AudioContext.currentTime: goes up in steps of some 40 ms on TVs, so only long windows tell anything. */
  audioS: number;
  /** The context is not suspended. */
  running: boolean;
  /** The page is on the screen. */
  shown: boolean;
}
export interface SoundClock {
  /** unknown = not measured yet, or not since the page came back. */
  speed: "unknown" | "right" | "wrong";
  /** Good windows in a row since it was wrong. */
  good: number;
  /** Where the window began; null = waiting for a clock that moves. */
  from: Reading | null;
  last: Reading | null;
}

export const UNMEASURED: SoundClock = { speed: "unknown", good: 0, from: null, last: null };
const WINDOW_MS = 1000;
/** Readings further apart than this: the page stood still, and the window says nothing. */
const STALL_MS = 600;
const SLOW = 0.93, FAST = 1.07;

export function measure(c: SoundClock, r: Reading): SoundClock {
  if (!r.shown) return UNMEASURED;
  if (!r.running) return { ...c, from: null, last: null };
  const { from, last } = c;
  if (!last || r.wallMs - last.wallMs > STALL_MS) return { ...c, from: null, last: r };
  // (a context that was just started counts as running before its clock does)
  if (!from) return { ...c, from: r.audioS > last.audioS ? r : null, last: r };
  const ms = r.wallMs - from.wallMs;
  if (ms < WINDOW_MS) return { ...c, last: r };
  const rate = ((r.audioS - from.audioS) * 1000) / ms;
  if (rate < SLOW || rate > FAST) return { speed: "wrong", good: 0, from: r, last: r };
  const good = c.good + 1;
  return { speed: c.speed === "wrong" && good < 2 ? "wrong" : "right", good, from: r, last: r };
}
