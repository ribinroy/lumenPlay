/**
 * Quality in the player (OSD → Quality), pure: the port of :core's PlayerQuality.kt
 * (spec/cases/player-quality.json binds both). A pick is a limit on top of Settings': the server
 * converts the same file down to it; it never raises what Settings allow, and never changes the file.
 */
import type { MediaInfo } from "./model";
import { qualityCap, QUALITY_STEPS } from "./prefs";

/** One row of the sheet; [pick] null = the file itself, as far as Settings allow. */
export interface QualityRow { pick: string | null; label: string; tag: string | null }
export interface Caps { maxKbps: number | null; maxHeight: number | null }

export const QUALITY_TITLE = "Quality";
export const QUALITY_NOTE = "Only for this title and its next episodes";

/** The file's picture as people name it: 2160 / 1080 / 720 / 480 lines. Undefined = not known. */
export function fileLines(m: MediaInfo | undefined): number | undefined {
  const r = m?.resolution;
  const h = (r === "4K" ? 2160 : r === "SD" ? 480 : r ? parseInt(r, 10) : 0) || m?.height || 0;
  return h >= 1600 ? 2160 : h >= 800 ? 1080 : h >= 600 ? 720 : h > 0 ? 480 : undefined;
}

const least = (...v: Array<number | null | undefined>): number | null => {
  const k = v.filter((x): x is number => x != null);
  return k.length ? Math.min(...k) : null;
};

/** Settings' limits and the pick's together: the lower of each. */
export function withPick(caps: Caps, pick: string | null): Caps {
  const p = qualityCap(pick);
  return { maxKbps: least(caps.maxKbps, p.maxKbps), maxHeight: least(caps.maxHeight, p.maxHeight) };
}

/** The sheet's rows: the file first, then the steps of Settings → Quality below it. Empty = nothing lower to offer (no control). */
export function qualityRows(lines: number | undefined, kbps: number | undefined, limit: Caps, maxLines?: number): QualityRow[] {
  const topLines = least(lines, limit.maxHeight), topKbps = least(kbps, limit.maxKbps);
  const steps = QUALITY_STEPS.filter(([id]) => {
    const { maxKbps: k, maxHeight: h } = qualityCap(id);
    if (k === null || h === null) return false;
    const above = (topLines !== null && h > topLines) || (topKbps !== null && k > topKbps) || (maxLines !== undefined && h > maxLines);
    return !above && ((topLines !== null && h < topLines) || (topKbps !== null && k < topKbps));
  });
  if (!steps.length) return [];
  const limited = (limit.maxKbps !== null && kbps !== undefined && kbps > limit.maxKbps) || (limit.maxHeight !== null && lines !== undefined && lines > limit.maxHeight);
  const first: QualityRow = limited
    ? { pick: null, label: "Settings limit", tag: join(limit.maxHeight !== null ? name(Math.min(limit.maxHeight, lines ?? limit.maxHeight)) : null, limit.maxKbps, " · ") }
    : { pick: null, label: "Original", tag: join(lines !== undefined ? name(lines, true) : null, kbps ?? null, " · ") };
  return [first].concat(steps.map(([id, label]) => ({ pick: id, label, tag: null })));
}

/** The chip: "4K", "1080p" ("Quality" when nothing is known). */
export function qualityChip(converted: boolean, lines: number | undefined, limitLines: number | null): string {
  const s = shown(converted, lines, limitLines);
  return s === null ? QUALITY_TITLE : name(s, !converted);
}

/** What plays: "Original · 4K", "Converted · 1080p 8 Mbps" (the limits are the pick's and Settings' together). */
export function qualityState(converted: boolean, lines: number | undefined, kbps: number | undefined, limit: Caps): string {
  const s = shown(converted, lines, limit.maxHeight);
  if (!converted) return ["Original", s !== null ? name(s, true) : null].filter(Boolean).join(" · ");
  // (a limit above the file's own rate changes nothing: not named)
  const k = limit.maxKbps !== null && (kbps === undefined || limit.maxKbps < kbps) ? limit.maxKbps : null;
  return ["Converted", join(s !== null ? name(s) : null, k, " ")].filter(Boolean).join(" · ");
}

/** The server couldn't: what was asked for, and what plays again. */
export function qualityRefused(pick: string | null, back: string): string {
  const label = QUALITY_STEPS.filter(([id]) => id === pick).map(([, l]) => l)[0];
  return label === undefined ? `The original can't play here. Back to: ${back}` : `The server can't convert this to ${label}. Back to: ${back}`;
}

function shown(converted: boolean, lines: number | undefined, limitLines: number | null): number | null {
  return converted ? least(lines, limitLines) : lines ?? null;
}
function name(lines: number, file = false): string { return lines >= 2160 ? "4K" : file && lines <= 480 ? "SD" : `${lines}p`; }
function join(n: string | null, kbps: number | null, sep: string): string | null {
  return [n, kbps !== null ? mbps(kbps) : null].filter(Boolean).join(sep) || null;
}
/** "58 Mbps", "8 Mbps", "1.5 Mbps". */
function mbps(kbps: number): string { return `${kbps >= 10_000 ? Math.round(kbps / 1000) : Math.round(kbps / 100) / 10} Mbps`; }
