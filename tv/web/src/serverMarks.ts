import type { ServerKind } from "./model";

/**
 * Per-title server marks / names (card corner marks, the details meta marks, the Home logo badge
 * and source line, the player's tech-line mark, person / collection marks, filter-chip marks)
 * only show with two or more servers connected: with one, every title is evidently from it.
 * Android: core ServerMarks.visible + LocalServerMarks (spec/cases/server-marks.json).
 * Not for pickers, sign-in, settings, delete / identify sheets or the header's account avatars.
 */
export function serverMarksVisible(connected: readonly ServerKind[]): boolean {
  return connected.filter((k, i, a) => a.indexOf(k) === i).length >= 2;
}

let source: (() => ServerKind[]) | null = null;
let cached: boolean | null = null;

/** The app tells where the connected servers come from (App: signed in and shown; demo: its servers). */
export function setServerMarksSource(fn: (() => ServerKind[]) | null): void { source = fn; cached = null; }

/** A server was signed in / out or shown / hidden (Store): the next read recomputes. */
export function invalidateServerMarks(): void { cached = null; }

/** Whether the UI shows per-title server marks now (no source yet, e.g. in unit tests: shown). */
export function serverMarks(): boolean {
  if (cached === null) cached = source ? serverMarksVisible(source()) : true;
  return cached;
}
