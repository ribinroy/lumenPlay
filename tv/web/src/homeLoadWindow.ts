/**
 * Home "loads as you go": which row to load next (Android core library/HomeLoadWindow.kt;
 * spec/cases/home-load-window.json binds both). Pure.
 *
 *  1. Continue Watching / Up Next first (their shared call starts with the load anyway);
 *  2. the window: from the focused row down, until [visible] + [AHEAD] rows WITH titles are in.
 *     Rows that turn out empty are hidden, so they don't count — the window keeps going until
 *     enough real rows exist (or the rows run out), and nothing jumps on screen;
 *  3. the rest, top to bottom, only once input has rested ([IDLE_MS]) — so the screensaver and
 *     the Home disk cache still get the whole Home eventually.
 *
 * A row shown from the cache / the last load ("stale") counts as a row with titles, and is
 * refreshed when the window reaches it.
 */
import { K } from "./homeRows";

/** Rows loaded ahead of what the screen shows. */
export const AHEAD = 2;
/** No key press / pointer / touch for this long: the rows outside the window load too. */
export const IDLE_MS = 5_000;
/** TV Home: the focused row, the next one in full, one more peeking under the bottom fade. */
export const TV_VISIBLE = 3;

/**
 * unknown = not loaded in this load, nothing of it on screen (a skeleton row, or nothing);
 * stale = on screen from the cache / last load, not refreshed yet; empty = loaded, no titles
 * (hidden); filled = loaded, with titles.
 */
export type WindowRow = "unknown" | "stale" | "empty" | "filled";

const FIRST = [K.CONTINUE, K.UP_NEXT] as string[];
const due = (state: Record<string, WindowRow>, key: string): boolean => { const s = state[key] ?? "unknown"; return s === "unknown" || s === "stale"; };

/**
 * The next row of [keys] (enabled rows, in order) to load, or null = nothing is due now (wait
 * for focus to move or input to rest). [focus] = the focused row's key (null / not a row = the
 * top), [visible] = rows on screen at once (the focused one included), [idle] = no input for
 * [IDLE_MS].
 */
export function nextRow(keys: string[], state: Record<string, WindowRow>, focus: string | null, visible: number, idle: boolean, ahead = AHEAD): string | null {
  for (const k of keys) if (FIRST.indexOf(k) >= 0 && due(state, k)) return k;
  const need = Math.max(1, visible) + Math.max(0, ahead);
  let filled = 0;
  for (let i = Math.max(0, focus === null ? 0 : keys.indexOf(focus)); i < keys.length; i++) {
    if (filled >= need) break;
    const k = keys[i];
    if (due(state, k)) return k;
    if (state[k] === "filled") filled++;
  }
  if (!idle) return null;
  for (const k of keys) if (due(state, k)) return k;
  return null;
}

/** Every row of [keys] is loaded. */
export function loadDone(keys: string[], state: Record<string, WindowRow>): boolean {
  return keys.every((k) => !due(state, k));
}
