/**
 * The texts of a title's meta line (Home hero, Details) both apps write the same way: a port of
 * core/library/TitleMeta.kt (spec/cases/title-meta.json).
 */

/**
 * The community / audience rating as "★ 7.4": one decimal, always ("★ 8.0"), rounded half up
 * on the tenths. Null when absent, not a number, or 0 and below (servers send 0 for "none").
 */
export function scoreText(rating: number | null | undefined): string | null {
  if (rating == null || !isFinite(rating) || rating <= 0) return null;
  const tenths = Math.round(rating * 10);
  if (tenths <= 0) return null;
  return `★ ${Math.floor(tenths / 10)}.${tenths % 10}`;
}

/**
 * "1h 06m left" / "34m left": whole minutes left after [positionMs] (the last minute still reads
 * "1m left"). Null when nothing was watched or nothing is left — the Home hero draws its progress
 * bar exactly when this is non-null, so the bar never stands alone.
 */
export function timeLeftText(durationMs: number | null | undefined, positionMs: number | null | undefined): string | null {
  if (!durationMs || !positionMs || durationMs <= 0 || positionMs <= 0 || positionMs >= durationMs) return null;
  const left = Math.max(1, Math.floor((durationMs - positionMs) / 60_000));
  return left >= 60 ? `${Math.floor(left / 60)}h ${String(left % 60).padStart(2, "0")}m left` : `${left}m left`;
}
