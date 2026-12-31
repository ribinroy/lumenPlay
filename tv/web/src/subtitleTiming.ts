/**
 * Subtitle timing (player → Subtitles → Timing) — a port of :core SubtitleTiming.kt, bound to it by
 * spec/cases/subtitle-timing.json. A subtitle that doesn't line up is shifted by an offset in media
 * time (right at any playback speed); positive = it appears later. Pure.
 */
import { normalizeLang } from "./prefs";

/** One press of − / +. */
export const STEP_MS = 100;
/** The furthest a subtitle can be shifted, either way. */
export const MAX_OFFSET_MS = 30_000;
/** A held − / + steps at most this often … */
export const HOLD_EVERY_MS = 100;
/** … and a touch / mouse hold starts repeating after this long (a remote repeats by itself). */
export const HOLD_DELAY_MS = 400;

export const TIMING_TEXT = {
  row: "Timing", title: "SUBTITLE TIMING", reset: "Reset", inSync: "In sync",
  /** Why a subtitle can't be shifted (the row is shown disabled with it). */
  burned: "Part of the picture", captions: "Not for TV captions", unsupported: "Not on this TV",
};

export function clampOffset(ms: number): number { return Math.max(-MAX_OFFSET_MS, Math.min(MAX_OFFSET_MS, ms)); }

/** The [nth] step of a hold (0 = the press itself): 0.1 s, then 0.2 s, then 0.5 s at a time. */
export function holdStepMs(nth: number): number { return nth <= 15 ? STEP_MS : nth <= 35 ? 2 * STEP_MS : 5 * STEP_MS; }

/** "+0.5 s", "−1.2 s", "In sync". */
export function offsetLabel(ms: number): string {
  if (ms === 0) return TIMING_TEXT.inSync;
  const tenths = Math.floor((Math.abs(ms) + STEP_MS / 2) / STEP_MS);
  return `${ms > 0 ? "+" : "−"}${Math.floor(tenths / 10)}.${tenths % 10} s`;
}

/** What the offset does to the subtitle (null: in sync). */
export function offsetDirection(ms: number): "later" | "earlier" | null { return ms > 0 ? "later" : ms < 0 ? "earlier" : null; }

/** Why the subtitle shown can't be shifted, or null when it can (SubtitleTiming.blocked). */
export function timingBlocked(burned: boolean, codec: string | null | undefined, supported = true): string | null {
  if (burned) return TIMING_TEXT.burned;
  if (["eia_608", "eia_708", "cc_dec"].indexOf((codec ?? "").trim().toLowerCase()) >= 0) return TIMING_TEXT.captions;
  return supported ? null : TIMING_TEXT.unsupported;
}

/** A held − / + (key repeats, or a touch / mouse hold's ticks): how far each step moves (core TimingHold). */
export class TimingHold {
  private nth = 0;
  private lastAt = 0;

  /** A key-down at [now] ([repeat] = an auto-repeat): ms to move, 0 = too soon after the last. */
  step(repeat: boolean, now: number): number {
    if (!repeat) this.nth = 0;
    else {
      const d = now - this.lastAt;
      if (d >= 0 && d < HOLD_EVERY_MS) return 0;
      this.nth++;
    }
    this.lastAt = now;
    return holdStepMs(this.nth);
  }
}

// ── each track's offset, kept with the title's SubtitleChoice (core SubtitleOffset) ──────────

export interface SubtitleOffset {
  id?: string | null; language?: string | null; codec?: string | null; title?: string | null;
  forced?: boolean; hearingImpaired?: boolean; ms: number;
}
export interface OffsetTrack { id: string; language?: string | null; codec?: string | null; title?: string | null; isForced?: boolean; isHearingImpaired?: boolean }

const norm = (l: string | null | undefined) => normalizeLang(l) ?? (l || null);
const soft = (a: string | null | undefined, b: string | null | undefined) => !a || !b || a.toLowerCase() === b.toLowerCase();
const same = (o: SubtitleOffset, t: OffsetTrack) => norm(t.language) === norm(o.language) && soft(t.codec, o.codec) && soft(t.title, o.title);

/** Stored offsets, whatever is in storage (anything else: none). */
function valid(all: SubtitleOffset[] | null | undefined): SubtitleOffset[] {
  return Array.isArray(all) ? all.filter((o) => !!o && typeof o.ms === "number" && isFinite(o.ms)) : [];
}

/** [t]'s own entry: the same stream, else one that looks the same and whose stream is gone from [tracks]. */
function entry(all: SubtitleOffset[], t: OffsetTrack, tracks: OffsetTrack[]): SubtitleOffset | undefined {
  return all.filter((o) => o.id === t.id && same(o, t))[0]
    ?? all.filter((o) => same(o, t) && !!o.forced === !!t.isForced && !!o.hearingImpaired === !!t.isHearingImpaired &&
      !tracks.some((x) => x.id === o.id && same(o, x)))[0];
}

/** [t]'s offset in ms (0 = none saved); [tracks] = the title's subtitles. */
export function findOffset(all: SubtitleOffset[] | null | undefined, t: OffsetTrack | null | undefined, tracks: OffsetTrack[]): number {
  const e = t ? entry(valid(all), t, tracks) : undefined;
  return e ? clampOffset(e.ms) : 0;
}

/** [all] with [t] at [ms] (0 = forgotten); the other tracks keep theirs. */
export function withOffset(all: SubtitleOffset[] | null | undefined, t: OffsetTrack, ms: number, tracks: OffsetTrack[]): SubtitleOffset[] {
  const list = valid(all);
  const old = entry(list, t, tracks);
  const rest = list.filter((o) => o !== old);
  if (ms === 0) return rest;
  return rest.concat({ id: t.id, language: norm(t.language), codec: t.codec, title: t.title, forced: !!t.isForced, hearingImpaired: !!t.isHearingImpaired, ms: clampOffset(ms) });
}
