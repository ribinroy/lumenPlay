/**
 * "Still watching?" (core StillWatching, spec/cases/still-watching.json): after so many episodes in
 * a row that started by themselves, with nobody touching anything, the next one doesn't start; the
 * player pauses and asks.
 */
export const STILL_TITLE = "Still watching?";
export const STILL_CONTINUE = "Continue";
export const STILL_STOP = "Stop";

/** Nobody answered for this long: the player closes. */
export const STILL_CLOSE_MS = 5 * 60_000;

export interface StillInput {
  /** Settings (0 = off). */
  limit: number;
  /** How many started by themselves in a row, the one that ran out included. */
  run: number;
  /** A key, touch, click or pointer move during it. */
  touched: boolean;
  /** In a Watch together group: never one member's question. */
  together: boolean;
  /** A sleep timer is set: it stops playback already. */
  timer: boolean;
}

/** An episode ran out and the next one is due by itself: ask first, or start it ([run] goes along). */
export function stillWatchingNext(i: StillInput): { ask: boolean; run: number } {
  if (i.together) return { ask: false, run: 0 };
  const run = i.touched ? 0 : i.run;
  return i.limit > 0 && run >= i.limit && !i.timer ? { ask: true, run: 0 } : { ask: false, run: run + 1 };
}
