/**
 * Playback policies ported from :core (PlaybackPolicies.kt ResumePolicy / SeekRamp,
 * ResumeBook.record, VersionRanking.kt, ProgressReports.kt ProgressSync). Pure;
 * spec/cases/resume.json, seek-ramp.json, version-ranking.json and progress-sync.json bind them
 * to Android.
 */
import { wallMs } from "./playbackSpeed";
import type { MediaInfo, MediaItem, ServerSubtitle } from "./model";
import { isImageCodec } from "./trackPicker";
import type { ResumeMode } from "./prefs";
import type { ReportEvent } from "./api/server";

// ── resume ──────────────────────────────────────────────────────────────────────────────

/** Positions closer than this to the start are not worth resuming. */
export const MIN_RESUME_MS = 10_000;
/** ResumeBook: stopping at ≥ 90 % of the runtime counts as finished. */
export const FINISHED_FRACTION = 0.9;
/** ResumeBook: a stop under 15 s counts as "not started". */
export const MIN_POSITION_MS = 15_000;

/** Where playback starts: a position, or ask "Resume from X / Start from the beginning" first. */
export type StartDecision = { at: number } | { ask: number };

/** The saved position if it is worth resuming (not ~0, not in the last 5 % / 30 s); else null. */
export function resumable(savedMs: number, durationMs: number | null | undefined): number | null {
  if (savedMs < MIN_RESUME_MS) return null;
  if (durationMs == null || durationMs <= 0) return savedMs;
  if (savedMs >= durationMs - 30_000 || savedMs >= Math.floor(durationMs * 95 / 100)) return null;
  return savedMs;
}

/**
 * ResumePolicy.start: [requestedMs] ≥ 0 is an explicit position (the caller chose Resume or
 * Play from start; at the very end it starts over); -1 applies Settings → Resume to [savedMs].
 */
export function startDecision(requestedMs: number, savedMs: number, durationMs: number | null | undefined, mode: ResumeMode): StartDecision {
  if (requestedMs >= 0) {
    if (durationMs != null && durationMs > 0 && requestedMs >= durationMs - 5_000) return { at: 0 };
    return { at: Math.max(0, requestedMs) };
  }
  const r = resumable(savedMs, durationMs);
  if (r === null) return { at: 0 };
  return mode === "resume" ? { at: r } : mode === "start" ? { at: 0 } : { ask: r };
}

/** ResumeBook.record: what a stop at [positionMs] leaves behind (finished → position 0). */
export function stopState(positionMs: number, durationMs: number | null | undefined, ended: boolean): { finished: boolean; positionMs: number } {
  const done = ended || finished(positionMs, durationMs);
  return { finished: done, positionMs: done || positionMs < MIN_POSITION_MS ? 0 : positionMs };
}

// ── progress sync (ProgressSync in ProgressReports.kt; spec/cases/progress-sync.json) ───────

/** Plex `/:/timeline` `state` values. */
export type PlexTimelineState = "playing" | "paused" | "buffering" | "stopped";

/**
 * ProgressSync.plexState: a stop is "stopped"; else "buffering" (waiting for data while meant to
 * play), "paused" or "playing".
 */
export function plexState(event: ReportEvent, paused: boolean, buffering = false): PlexTimelineState {
  if (event === "stop") return "stopped";
  if (buffering) return "buffering";
  return paused ? "paused" : "playing";
}

/** ProgressSync.finished: a stop at ≥ 90 % of a known runtime finishes the title (Plex: scrobble). */
export function finished(positionMs: number, durationMs: number | null | undefined): boolean {
  return durationMs != null && durationMs > 0 && positionMs >= durationMs * FINISHED_FRACTION;
}

/**
 * HomeRowsBuilder.isInProgress: started (a resume position) and not finished — Continue Watching,
 * Up Next's leads and the Resume buttons. A title watched before (`played`) with a position again
 * is being rewatched: in progress while below the [finished] threshold of a known runtime (servers
 * clear the position when a title is marked watched, so without a runtime it stays "watched").
 */
export function isInProgress(i: { positionMs?: number; played?: boolean; durationMs?: number }): boolean {
  const pos = i.positionMs ?? 0;
  if (pos <= 0) return false;
  if (!i.played) return true;
  return i.durationMs != null && i.durationMs > 0 && !finished(pos, i.durationMs);
}

// ── held seek ───────────────────────────────────────────────────────────────────────────

/** SeekRamp.RAMP_AFTER_MS: how long a seek key must be held continuously before the seek speeds up. */
export const RAMP_AFTER_MS = 3_000;
/** SeekRamp.HOLD_STEP_MS: before [RAMP_AFTER_MS], a held key repeats the user's step this often. */
export const HOLD_STEP_MS = 250;
/** SeekRamp.STEP_INTERVAL_MS: once ramping, at most one step this often. */
export const STEP_INTERVAL_MS = 150;
const DOUBLING_MS = 1_250;
const RAMP_START_MS = 30_000;
const MIN_CAP_MS = 5 * 60_000;
const NO_DURATION_CAP_MS = 10 * 60_000;

/**
 * SeekRamp.stepMs: held seek keys step by the user's setting for the first [RAMP_AFTER_MS] of a
 * continuous hold, then from 30 s doubling every 1.25 s, capped at a twelfth of the title (≥ 5 min;
 * 10 min without a runtime). Steps of 30 s and more are whole 10 s.
 */
export function seekStepMs(baseMs: number, heldMs: number, durationMs: number): number {
  if (heldMs < RAMP_AFTER_MS) return baseMs;
  const ramp = Math.trunc(RAMP_START_MS * Math.pow(2, (heldMs - RAMP_AFTER_MS) / DOUBLING_MS));
  const cap = Math.max(durationMs > 0 ? Math.max(MIN_CAP_MS, Math.floor(durationMs / 12)) : NO_DURATION_CAP_MS, baseMs);
  const step = Math.min(Math.max(ramp, baseMs), cap);
  return step >= 30_000 ? Math.floor(step / 10_000) * 10_000 : step;
}

/**
 * SeekRamp.speed: a held key's continuous scrub speed, in media ms per real ms — the user's step
 * per [HOLD_STEP_MS] until [RAMP_AFTER_MS], then the [seekStepMs] curve (without its 10 s rounding)
 * spread over [STEP_INTERVAL_MS], capped like it. The player glides the scrub target at this speed.
 */
export function seekSpeed(baseMs: number, heldMs: number, durationMs: number): number {
  if (heldMs < RAMP_AFTER_MS) return baseMs / HOLD_STEP_MS;
  const ramp = RAMP_START_MS * Math.pow(2, (heldMs - RAMP_AFTER_MS) / DOUBLING_MS);
  const cap = Math.max(durationMs > 0 ? Math.max(MIN_CAP_MS, Math.floor(durationMs / 12)) : NO_DURATION_CAP_MS, baseMs);
  return Math.min(Math.max(ramp, baseMs), cap) / STEP_INTERVAL_MS;
}

/**
 * core SeekHold: a held seek key vs separate presses, from key-repeat information only — never the
 * time between presses. A key-down that is not a repeat is a fresh press (exactly one step of the
 * user's setting; the hold clock restarts), so quick double / triple presses add up linearly.
 * Repeats of the same direction continue the hold; a release ([keyUp]) or the other direction
 * starts over. The repeat flag comes from ui/keyRepeat.ts (`e.repeat`, or no key-up since).
 */
export class SeekHold {
  private dir = 0;
  private startAt = 0;
  private lastStepAt = 0;

  /** A seek key-down in direction [dir] (−1 / +1): true when it continues a hold, false for a fresh press. */
  keyDown(dir: number, repeat: boolean, now: number): boolean {
    if (repeat && dir === this.dir) return true;
    // a fresh press, or a repeat of the other direction / with no press seen: start over
    this.dir = dir;
    this.startAt = now;
    this.lastStepAt = now;
    return false;
  }

  /** The key came up: the hold and its acceleration end. */
  keyUp(): void { this.dir = 0; }

  /** How long the current seek key has been held down continuously (0 when released). */
  heldMs(now: number): number { return this.dir !== 0 ? now - this.startAt : 0; }

  /**
   * How far this key-down moves: a fresh press = [baseMs]; a repeat = [baseMs] at most every
   * [HOLD_STEP_MS] until [RAMP_AFTER_MS], then [seekStepMs] at most every [STEP_INTERVAL_MS];
   * 0 = too soon after the last step (key-repeat rates differ between remotes and keyboards).
   */
  press(dir: number, repeat: boolean, now: number, baseMs: number, durationMs: number): number {
    if (!this.keyDown(dir, repeat, now)) return baseMs;
    const held = this.heldMs(now);
    const every = held < RAMP_AFTER_MS ? HOLD_STEP_MS : STEP_INTERVAL_MS;
    if (now - this.lastStepAt < every) return 0;
    this.lastStepAt = now;
    return seekStepMs(baseMs, held, durationMs);
  }
}

// ── rapid-tap seek (core TapSeek / TapStreak; shared cases in spec/cases/tap-seek.json) ──────

/** TapSeek.GAP_MS: the longest gap between two seek key-downs that still continues a streak. */
export const TAP_GAP_MS = 600;
/** TapSeek.CAP_MS: the largest step a streak reaches (5 min). */
export const TAP_CAP_MS = 5 * 60_000;

/**
 * TapSeek.stepMs: the step of the [press]-th (1-based) press of a rapid-tap streak — presses 1–4
 * the user's step, and every 4 further presses it doubles (5–8 twice it, 9–12 four times, …), capped at [TAP_CAP_MS]
 * (never below the user's step).
 */
export function tapStepMs(baseMs: number, press: number): number {
  const doublings = Math.min(20, Math.floor((Math.max(press, 1) - 1) / 4)); // (2^20 × any step is past the cap)
  return Math.min(baseMs * Math.pow(2, doublings), Math.max(TAP_CAP_MS, baseMs));
}

/**
 * core TapStreak: fresh seek presses in the same direction, each within [TAP_GAP_MS] of the
 * previous one; the other direction, a longer pause, a hold or another key ([reset]) start over.
 */
export class TapStreak {
  private dir = 0;
  private count = 0;
  private lastAt = 0;

  /** A fresh seek press in direction [dir] (−1 / +1) at [now]: its 1-based place in the streak. */
  press(dir: number, now: number): number {
    const gap = now - this.lastAt;
    this.count = dir === this.dir && this.count > 0 && gap >= 0 && gap <= TAP_GAP_MS ? this.count + 1 : 1;
    this.dir = dir;
    this.lastAt = now;
    return this.count;
  }

  /** How far the press moves: [tapStepMs] of its place in the streak. */
  step(dir: number, now: number, baseMs: number): number { return tapStepMs(baseMs, this.press(dir, now)); }

  /** A hold or another key: the next press starts a new streak. */
  reset(): void { this.dir = 0; this.count = 0; }
}

// ── quality caps (PlaybackDecider.capProblems) ───────────────────────────────────────────

const mbps = (kbps: number): string => (kbps % 1000 === 0 ? `${kbps / 1000} Mbps` : `${(kbps / 1000).toFixed(1)} Mbps`);

/**
 * Why the quality caps (Settings → Playback: Home network / Remote quality, Max resolution)
 * rule out direct play of [media]: its bitrate over the cap, its height over the cap (+8 px of
 * slack for 1088-line files). Android then converts on the server instead (PlaybackDecider).
 */
export function capProblems(media: MediaInfo | undefined, caps: { maxKbps: number | null; maxHeight: number | null }): string[] {
  const out: string[] = [];
  const br = media?.bitrateKbps, h = media?.height;
  if (caps.maxKbps != null && br != null && br > caps.maxKbps) out.push(`Over ${mbps(caps.maxKbps)} limit`);
  if (caps.maxHeight != null && h != null && h > caps.maxHeight + 8) out.push(`Over ${caps.maxHeight}p limit`);
  return out;
}

// ── subtitles drawn by the server (PlaybackDecider.needsBurn) ───────────────────────────

export type BurnInPolicy = "auto" | "image" | "complex" | "always";

/**
 * Whether the server must burn [s] into the picture: by Settings → Burn in subtitles (always /
 * image formats + styled ASS / SSA / image formats only), else when this TV can't draw it
 * (PlaybackDecider.canRenderLocally) — the web app draws only text it can fetch from the server
 * ([drawable]: serverSubtitles.textUrl), so picture formats (PGS, VobSub, DVB) and Plex's text
 * streams inside the file are burned (Android's ExoPlayer reads those from the file itself;
 * a TV browser's <video> exposes none of them).
 */
export function needsBurn(s: ServerSubtitle | null | undefined, policy: BurnInPolicy, drawable: boolean = !!s && !isImageCodec(s.codec)): boolean {
  if (!s) return false;
  const image = isImageCodec(s.codec);
  const styled = /^(ass|ssa)$/i.test(s.codec);
  if (policy === "always") return true;
  if (policy === "complex" && (image || styled)) return true;
  return image || !drawable;
}

// ── versions ────────────────────────────────────────────────────────────────────────────

/** VersionRanking.score: resolution, then HDR, then audio, then file size in 0.1 GB steps. */
export function versionScore(v: MediaInfo | null | undefined): number {
  if (!v) return 0;
  const r = v.resolution == null ? null : v.resolution.toLowerCase();
  const res = r === "4k" || r === "2160p" ? 4 : r === "1080p" || r === "1080" ? 3 : r === "720p" || r === "720" ? 2 : r === null ? 0 : 1;
  const hdr = v.hdr == null ? 0 : v.hdr === "DV" || v.hdr === "Dolby Vision" ? 3 : v.hdr === "HDR10+" || v.hdr === "HDR10" ? 2 : 1;
  const audio = v.audio === "Atmos" ? 4 : v.audio === "7.1" ? 3 : v.audio === "5.1" ? 2 : v.audio == null ? 0 : 1;
  const gb = Math.min(Math.floor((v.sizeBytes ?? 0) / 100_000_000), 9_999);
  return ((res * 10 + hdr) * 10 + audio) * 10_000 + gb;
}

/** The remembered-server value for a copy, as Android stores it ("PLEX:<machineId>"). */
export const serverChoiceKey = (i: MediaItem): string => `${i.kind.toUpperCase()}:${i.serverId}`;

/** VersionRanking.pick: the remembered server's copy, else the best one (ties → the first). */
export function pickVersion(versions: MediaItem[], rememberedServer: string | null | undefined): number {
  if (!versions.length) return 0;
  if (rememberedServer) {
    for (let i = 0; i < versions.length; i++) if (serverChoiceKey(versions[i]) === rememberedServer) return i;
  }
  let best = 0;
  let bestScore = versionScore(versions[0].media);
  for (let i = 1; i < versions.length; i++) {
    const sc = versionScore(versions[i].media);
    if (sc > bestScore) { best = i; bestScore = sc; }
  }
  return best;
}

/** VersionRanking.titleKey: a title's identity across servers, for remembering the choice. */
export function versionTitleKey(versions: MediaItem[]): string | null {
  const withIds = versions.filter((v) => !!(v.providerIds && (v.providerIds.imdb || v.providerIds.tmdb || v.providerIds.tvdb)))[0];
  if (!withIds) return versions.length ? versions[0].key : null;
  const p = withIds.providerIds;
  return p.imdb ? `imdb:${p.imdb}` : p.tmdb ? `tmdb:${p.tmdb}` : `tvdb:${p.tvdb}`;
}

// ── sleep timer (SleepTimer.kt) ─────────────────────────────────────────────────────────

/** SleepTimer.FADE_MS: the volume fades out over the timer's last 10 s. */
export const SLEEP_FADE_MS = 10_000;

/** SleepTimer.volume: 1 until the last [SLEEP_FADE_MS], then an eased fade to 0 (null = no deadline). */
export function sleepVolume(remainingMs: number | null): number {
  if (remainingMs === null || remainingMs >= SLEEP_FADE_MS) return 1;
  const t = Math.max(0, Math.min(1, remainingMs / SLEEP_FADE_MS));
  return t * t;
}

/** SleepTimer.remainingMs until the item ends: on the clock, at the playback [speed] (null: length unknown). */
export function sleepEndLeft(posMs: number, durationMs: number, speed = 1): number | null {
  return durationMs > 0 ? wallMs(Math.max(0, durationMs - posMs), speed) : null;
}

/** SleepTimer.expired: run out; "end of the item" counts within its last 300 ms. */
export function sleepExpired(atEnd: boolean, remainingMs: number | null): boolean {
  if (remainingMs === null) return false;
  return atEnd ? remainingMs <= 300 : remainingMs <= 0;
}
