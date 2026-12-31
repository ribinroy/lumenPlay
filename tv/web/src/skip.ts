/**
 * Skip intro / credits / recap and Up Next — the TV port of core/playback (PlaybackModels.kt
 * Marker / MarkerKind, PlaybackPolicies.kt SkipPlanner / UpNextPolicy / ResumePolicy.resumable,
 * PlexPlayback.markers, JellyfinPlayback.segments / embyMarkers, the next-episode lookups) and of
 * PlayerViewModel.tickUpNext's countdown. Pure: unit-tested.
 */
import { mediaMs } from "./playbackSpeed";
import type { MediaItem } from "./model";
import { num } from "./chapters";
import { getBool, getNum, getStr, P } from "./prefs";
import type { Settings } from "./store";

export type MarkerKind = "intro" | "credits" | "recap" | "preview" | "commercial";

/** A skippable segment. [final] = Plex's last credits marker / Emby's CreditsStart (runs to the end). */
export interface Marker { kind: MarkerKind; startMs: number; endMs: number; final?: boolean }

/** The skip button's copy (MarkerKind.skipLabel). */
export const SKIP_LABEL: Record<MarkerKind, string> = {
  intro: "Skip intro", credits: "Skip credits", recap: "Skip recap", preview: "Skip preview", commercial: "Skip ad",
};

/** The auto-skip notice: "Skipped intro" (kind.name.lowercase()). */
export const skippedNotice = (m: Marker) => `Skipped ${m.kind}`;

const TICKS_PER_MS = 10_000;
const byStart = (a: Marker, b: Marker) => a.startMs - b.startMs;

// ── marker parsing per server ───────────────────────────────────────────────────────────────

/** Plex `/library/metadata/{id}?includeMarkers=1` → Metadata[0].Marker[] (type, startTimeOffset, endTimeOffset, final). */
export function plexMarkers(meta: Record<string, unknown>): Marker[] {
  const arr = Array.isArray(meta.Marker) ? (meta.Marker as Record<string, unknown>[]) : [];
  const out: Marker[] = [];
  for (const m of arr) {
    const t = String(m.type ?? "").toLowerCase();
    const kind: MarkerKind | null = t === "intro" ? "intro" : t === "credits" ? "credits" : t === "commercial" ? "commercial" : null;
    const start = num(m.startTimeOffset), end = num(m.endTimeOffset);
    if (!kind || start === undefined || end === undefined || end <= start) continue;
    out.push({ kind, startMs: start, endMs: end, final: m.final === true || m.final === 1 || m.final === "1" });
  }
  return out.sort(byStart);
}

/** Jellyfin 10.10+ `/MediaSegments/{itemId}` → Items[] (Type, StartTicks, EndTicks). */
export function jellyfinSegments(o: unknown): Marker[] {
  const items = o && typeof o === "object" && Array.isArray((o as Record<string, unknown>).Items) ? ((o as Record<string, unknown>).Items as Record<string, unknown>[]) : [];
  const out: Marker[] = [];
  for (const s of items) {
    const t = String(s.Type ?? "").toLowerCase();
    const kind: MarkerKind | null = t === "intro" ? "intro" : t === "outro" ? "credits" : t === "recap" ? "recap" : t === "preview" ? "preview" : t === "commercial" ? "commercial" : null;
    const start = num(s.StartTicks), end = num(s.EndTicks);
    if (!kind || start === undefined || end === undefined) continue;
    const a = Math.floor(start / TICKS_PER_MS), b = Math.floor(end / TICKS_PER_MS);
    if (b > a) out.push({ kind, startMs: a, endMs: b });
  }
  return out.sort(byStart);
}

/**
 * Emby: chapter entries with `MarkerType` IntroStart / IntroEnd / CreditsStart. IntroStart →
 * IntroEnd is the intro; CreditsStart runs to the end (final).
 */
export function embyMarkers(item: Record<string, unknown>, durationMs?: number): Marker[] {
  const arr = Array.isArray(item.Chapters) ? (item.Chapters as Record<string, unknown>[]) : [];
  const at = (type: string): number | undefined => {
    for (const c of arr) {
      if (c.MarkerType !== type) continue;
      const t = num(c.StartPositionTicks);
      if (t !== undefined) return Math.floor(t / TICKS_PER_MS);
    }
    return undefined;
  };
  const out: Marker[] = [];
  const is = at("IntroStart"), ie = at("IntroEnd");
  if (is !== undefined && ie !== undefined && ie > is) out.push({ kind: "intro", startMs: is, endMs: ie });
  const cs = at("CreditsStart");
  if (cs !== undefined && durationMs !== undefined && durationMs > cs) out.push({ kind: "credits", startMs: cs, endMs: durationMs, final: true });
  return out;
}

// ── settings (Settings → Playback → Episodes) ───────────────────────────────────────────────

export type SkipMode = "auto" | "button" | "off";
export interface SkipPrefs { intro: SkipMode; credits: SkipMode; recap: SkipMode; autoPlayNext: boolean; countdownSec: number }

export function skipPrefs(s: Settings): SkipPrefs {
  return {
    intro: getStr(s, P.SKIP_INTRO) as SkipMode,
    credits: getStr(s, P.SKIP_CREDITS) as SkipMode,
    recap: getStr(s, P.SKIP_RECAP) as SkipMode,
    autoPlayNext: getBool(s, P.AUTO_PLAY_NEXT),
    countdownSec: getNum(s, P.AUTO_PLAY_COUNTDOWN),
  };
}

// ── SkipPlanner ─────────────────────────────────────────────────────────────────────────────

/** Show the button for at most this long after the marker starts (the OSD shows it longer). */
export const BUTTON_WINDOW_MS = 15_000;

export function modeFor(kind: MarkerKind, p: SkipPrefs): SkipMode {
  return kind === "intro" ? p.intro : kind === "credits" ? p.credits : p.recap; // recap, preview, ad
}

export interface SkipPrompt { marker: Marker; auto: boolean }

export function runsToEnd(m: Marker, durationMs?: number): boolean {
  return !!m.final || (durationMs !== undefined && durationMs > 0 && durationMs - m.endMs < 15_000);
}

/**
 * The marker covering [posMs] that should prompt / auto-skip, or null. Credits that run to the
 * end are left to the Up Next card when there is a next episode and auto-play is on.
 */
export function activeSkip(markers: Marker[], posMs: number, p: SkipPrefs, hasUpNext: boolean, durationMs?: number): SkipPrompt | null {
  const m = markers.filter((x) => posMs >= x.startMs && posMs < x.endMs - 500)[0];
  if (!m) return null;
  if (m.kind === "credits" && hasUpNext && p.autoPlayNext && runsToEnd(m, durationMs)) return null;
  const mode = modeFor(m.kind, p);
  return mode === "off" ? null : { marker: m, auto: mode === "auto" };
}

/** The button stays up for the first [BUTTON_WINDOW_MS] (on the clock, at [speed]) of the marker on its own. */
export function buttonVisible(prompt: SkipPrompt, posMs: number, speed = 1): boolean {
  return !prompt.auto && posMs - prompt.marker.startMs < mediaMs(BUTTON_WINDOW_MS, speed);
}

/** Where a skip lands: the marker's end (credits past the end → the end). */
export function skipTarget(m: Marker, durationMs?: number): number {
  return durationMs !== undefined && durationMs > 0 && m.endMs > durationMs ? durationMs : m.endMs;
}

// ── Up Next ─────────────────────────────────────────────────────────────────────────────────

/**
 * When the Up Next card appears: at the start of end credits if the server marks them, else
 * [countdownSec] + 20 s before the end (at least 30 s), never in the first half. Those seconds
 * are the clock's: at a playback [speed] other than 1× the card's point moves with it.
 */
export function upNextAt(durationMs: number, markers: Marker[], countdownSec: number, speed = 1): number {
  const credits = markers.filter((m) => m.kind === "credits" && runsToEnd(m, durationMs)).sort(byStart)[0];
  const fallback = durationMs - mediaMs(Math.max(30_000, (countdownSec + 20) * 1000), speed);
  const at = credits ? credits.startMs : fallback;
  return Math.max(durationMs / 2, Math.min(Math.max(0, durationMs - 1000), at));
}

/** The saved position if it is worth resuming (not ~0, not in the last 5 % / 30 s) — ResumePolicy.resumable. */
export function resumable(savedMs: number | undefined, durationMs?: number): number | null {
  if (!savedMs || savedMs < 10_000) return null;
  if (!durationMs || durationMs <= 0) return savedMs;
  if (savedMs >= durationMs - 30_000 || savedMs >= durationMs * 0.95) return null;
  return savedMs;
}

/** The next episode as the player opens it: at its resume point, else from the start. */
export function startOfNext(next: MediaItem): MediaItem {
  return { ...next, positionMs: resumable(next.positionMs, next.durationMs) ?? 0 };
}

export type UpNextEvent = "show" | "hide" | "tick" | "play" | null;

/**
 * The Up Next card + countdown (PlayerViewModel.tickUpNext). Called every ~250 ms with the
 * position; the countdown only runs while playing and while auto-play is on (otherwise the card
 * says "Press OK to play"). Back dismisses it until the user seeks back before [at].
 */
export class UpNextClock {
  shown = false;
  leftMs = 0;
  dismissed = false;
  constructor(readonly totalMs: number, readonly auto: boolean) {}

  /** [blocked] = the sleep timer ends with this item (no Up Next). */
  tick(posMs: number, atMs: number, hasNext: boolean, dtMs: number, playing: boolean, blocked = false): UpNextEvent {
    if (blocked || !hasNext || this.dismissed || posMs < atMs) {
      if (!this.shown) return null;
      this.shown = false;
      return "hide";
    }
    if (!this.shown) { this.shown = true; this.leftMs = this.totalMs; return "show"; }
    if (!this.auto || !playing) return null;
    this.leftMs -= dtMs;
    return this.leftMs <= 0 ? "play" : "tick";
  }

  /** Back / Cancel: hidden until a seek before the trigger point. */
  dismiss(): void { this.dismissed = true; this.shown = false; }

  /** A seek to [targetMs]: before the trigger point the card may come back later. */
  seeked(targetMs: number, atMs: number): boolean {
    if (targetMs >= atMs) return false;
    this.dismissed = false;
    const was = this.shown;
    this.shown = false;
    return was;
  }

  /** "Playing in 8 s" (whole seconds, rounded up). */
  secondsLeft(): number { return Math.max(0, Math.ceil(this.leftMs / 1000)); }
  /** 0 → 1 as the countdown runs. */
  fraction(): number { return this.totalMs > 0 ? Math.max(0, Math.min(1, 1 - this.leftMs / this.totalMs)) : 0; }
}

/** The card's second line: "S1 · E4 · Playing in 8 s" / "S1 · E4 · Press OK to play". */
export function upNextLine(next: MediaItem, counting: boolean, secondsLeft: number): string {
  const code = next.season != null && next.episode != null ? `S${next.season} · E${next.episode}` : next.episode != null ? `E${next.episode}` : null;
  return [code, counting ? `Playing in ${secondsLeft} s` : "Press OK to play"].filter(Boolean).join(" · ");
}

// ── next-episode lookups ────────────────────────────────────────────────────────────────────

/** Plex: the episode after [index] in its season's children (sorted by episode number). */
export function nextInSeason(episodes: MediaItem[], index: number): MediaItem | null {
  const eps = episodes.filter((e) => e.type === "episode").sort((a, b) => (a.episode ?? Infinity) - (b.episode ?? Infinity));
  return eps.filter((e) => (e.episode ?? -1) > index)[0] ?? null;
}

/** Plex: a show's children → the ratingKey of the first season after [season]. */
export function plexNextSeasonKey(children: unknown, season: number): string | null {
  const mc = ((children as Record<string, unknown>)?.MediaContainer ?? {}) as Record<string, unknown>;
  const seasons = ((mc.Metadata ?? []) as Record<string, unknown>[])
    .filter((m) => m.type === "season" && m.ratingKey != null && (num(m.index) ?? -1) > season)
    .sort((a, b) => (num(a.index) ?? Infinity) - (num(b.index) ?? Infinity));
  return seasons.length ? String(seasons[0].ratingKey) : null;
}

/** Plex: the first episode of a season's children. */
export function firstEpisode(episodes: MediaItem[]): MediaItem | null {
  return episodes.filter((e) => e.type === "episode").sort((a, b) => (a.episode ?? Infinity) - (b.episode ?? Infinity))[0] ?? null;
}

/** Jellyfin / Emby `Shows/{seriesId}/Episodes?StartItemId={id}&Limit=2` → the one after [epId]. */
export function jellyfinNextEpisode(items: MediaItem[], epId: string): MediaItem | null {
  if (items.length && items[0].id === epId) return items[1] ?? null;
  return items.filter((i) => i.id !== epId)[0] ?? null;
}
