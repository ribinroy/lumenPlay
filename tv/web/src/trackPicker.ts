/**
 * Initial audio / subtitle choice from the language preferences — a port of :core TrackPicker
 * (spec/cases/tracks.json binds it to Android). Pure: the tracks carry whatever the server / the
 * TV's pipeline knows; unknown flags are simply false.
 *  - Audio: "Play default track" → the server's pick (selected, else default). Otherwise the
 *    first preferred language with tracks — the server's pick among them, else the most channels.
 *  - Subtitles per mode (Settings → Subtitles → "Show subtitles automatically"): preferred (a
 *    track in a preferred language whenever there is one, full before forced) / always (that,
 *    else the file's default track, else the first) / smart / default ("As the file says") /
 *    forced / off.
 *  - What the user picked while watching goes before Settings: a title's own saved subtitle
 *    ([initialSubtitleTrack]), then the language picked for its show (showLanguage.ts).
 */
import { effectiveLangs, normalizeLang } from "./prefs";
import { audioByPick, subtitleByPick, type LanguagePick } from "./showLanguage";
import type { SubtitleOffset } from "./subtitleTiming";

export interface AudioCandidate {
  language?: string | null;
  title?: string | null;
  /** The server's own name for it, when [title] is a label of ours (showLanguage.ts reads it first). */
  name?: string | null;
  channels?: number | null;
  isDefault?: boolean;
  isSelected?: boolean;
}

export interface SubtitleCandidate {
  language?: string | null;
  title?: string | null;
  /** The server's own name for it, when [title] is a label of ours (showLanguage.ts reads it first). */
  name?: string | null;
  isDefault?: boolean;
  isForced?: boolean;
  isHearingImpaired?: boolean;
  isSelected?: boolean;
  /** A picture-based format (PGS, VobSub, DVB): the server must burn it in. */
  isImage?: boolean;
}

export type SubtitleMode = "preferred" | "always" | "smart" | "default" | "forced" | "off";

/** SubtitleFormat.of(codec).isImage. */
export function isImageCodec(codec: string | null | undefined): boolean {
  const c = (codec ?? "").trim().toLowerCase();
  return ["pgs", "pgssub", "hdmv_pgs_subtitle", "sup", "vobsub", "dvd_subtitle", "dvdsub", "idx", "dvb_subtitle", "dvbsub", "dvb_teletext"].indexOf(c) >= 0;
}

const matches = (lang: string | null | undefined, l: string): boolean => {
  const n = normalizeLang(lang);
  return n !== null && n === normalizeLang(l);
};

/** [picked] = the language picked for this show or movie: before Settings, when a track has it. */
export function pickAudioTrack<T extends AudioCandidate>(tracks: T[], playDefaultTrack: boolean, languages: string[], deviceLanguage: string | null | undefined, picked?: LanguagePick | null): T | null {
  if (!tracks.length) return null;
  const byPick = audioByPick(picked, tracks);
  if (byPick) return byPick;
  const serverPick = tracks.filter((t) => t.isSelected)[0] ?? tracks.filter((t) => t.isDefault)[0] ?? null;
  if (playDefaultTrack && serverPick) return serverPick;
  for (const lang of effectiveLangs(languages, deviceLanguage)) {
    const m = tracks.filter((t) => matches(t.language, lang));
    if (!m.length) continue;
    const flagged = m.filter((t) => t.isSelected || t.isDefault)[0];
    if (flagged) return flagged;
    let best = m[0];
    for (const t of m) if ((t.channels ?? 0) > (best.channels ?? 0)) best = t;
    return best;
  }
  return serverPick ?? tracks[0];
}

// ── the subtitle saved for a title (core SubtitleChoices.kt + TrackPicker.restore) ─────────────

/**
 * The subtitle the user picked for one title: [off] = turned off on purpose. A track is kept by
 * its [id] (server stream index / the TV pipeline's id / "os:<file>") plus language, codec and
 * title, so it is found again when indexes shift.
 */
export interface SubtitleChoice {
  off?: boolean; id?: string | null; language?: string | null; codec?: string | null; title?: string | null;
  forced?: boolean; hearingImpaired?: boolean; at?: number;
  /** The title's tracks shifted by the user (Subtitles → Timing), each with its own offset. */
  offsets?: SubtitleOffset[];
}
/** A saved choice found for a title: [sameSource] = made on this very version (its ids are valid). */
export interface SavedChoice { choice: SubtitleChoice; sameSource: boolean }
/** A track as [restoreSubtitle] compares it. */
export interface RestoreCandidate extends SubtitleCandidate { id?: string; codec?: string | null }

/**
 * [saved] on this version's [tracks]: `{ off }`, `{ track }`, or null (nothing saved / the track
 * is gone). Tiers: the same stream (id, only on the version it was made on) with the same
 * language / codec / title → same language, codec, title and forced / SDH flags (indexes shifted)
 * → same language and forced flag. Codec and title only count when both sides know them.
 */
export function restoreSubtitle<T extends RestoreCandidate>(saved: SavedChoice | null | undefined, tracks: T[]): { off: true } | { track: T } | null {
  const c = saved ? saved.choice : null;
  if (!c) return null;
  if (c.off) return { off: true };
  const norm = (l: string | null | undefined) => normalizeLang(l) ?? (l || null);
  const lang = norm(c.language);
  const langEq = (t: T) => norm(t.language) === lang;
  const soft = (a: string | null | undefined, b: string | null | undefined) => !a || !b || a.toLowerCase() === b.toLowerCase();
  const attrs = (t: T) => langEq(t) && soft(t.codec, c.codec) && soft(t.title, c.title);
  const hit = (saved!.sameSource && c.id ? tracks.filter((t) => t.id === c.id && attrs(t))[0] : undefined)
    ?? tracks.filter((t) => attrs(t) && !!t.isForced === !!c.forced && !!t.isHearingImpaired === !!c.hearingImpaired)[0]
    ?? tracks.filter((t) => langEq(t) && !!t.isForced === !!c.forced)[0];
  return hit ? { track: hit } : null;
}

/** The subtitle a title opens with: the saved choice > the language picked for its show (each: off included) > Settings' mode > none. */
export function initialSubtitleTrack<T extends RestoreCandidate>(
  tracks: T[], audioLanguage: string | null | undefined, mode: SubtitleMode, languages: string[], deviceLanguage: string | null | undefined,
  saved: SavedChoice | null | undefined, picked?: LanguagePick | null,
): T | null {
  const r = restoreSubtitle(saved, tracks) ?? subtitleByPick(picked, tracks);
  if (r) return "off" in r ? null : r.track;
  return pickSubtitleTrack(tracks, audioLanguage, mode, languages, deviceLanguage);
}

export function pickSubtitleTrack<T extends SubtitleCandidate>(
  tracks: T[], audioLanguage: string | null | undefined, mode: SubtitleMode, languages: string[], deviceLanguage: string | null | undefined,
): T | null {
  if (!tracks.length) return null;
  const langs = effectiveLangs(languages, deviceLanguage);
  const audioLang = normalizeLang(audioLanguage);
  const forcedIn = (l: string | null): T | null => (l ? tracks.filter((t) => !!t.isForced && normalizeLang(t.language) === l)[0] ?? null : null);
  const fullIn = (ls: string[]): T | null => {
    for (const l of ls) {
      const m = tracks.map((t, i) => ({ t, i })).filter((x) => !x.t.isForced && matches(x.t.language, l));
      if (!m.length) continue;
      // regular before SDH, text before image, default first, then the file's order
      const rank = (t: T) => (t.isHearingImpaired ? 4 : 0) + (t.isImage ? 2 : 0) + (t.isDefault ? 0 : 1);
      m.sort((a, b) => rank(a.t) - rank(b.t) || a.i - b.i);
      return m[0].t;
    }
    return null;
  };
  const forcedInAny = (ls: string[]): T | null => {
    for (const l of ls) { const f = tracks.filter((t) => !!t.isForced && matches(t.language, l))[0]; if (f) return f; }
    return null;
  };
  const preferred = () => fullIn(langs) ?? forcedInAny(langs);
  switch (mode) {
    case "off": return null;
    case "forced": return forcedIn(audioLang) ?? tracks.filter((t) => !!t.isForced && t.language == null)[0] ?? null;
    case "preferred": return preferred();
    case "always": return preferred() ?? tracks.filter((t) => !!t.isDefault)[0] ?? tracks[0];
    case "default": return tracks.filter((t) => t.isSelected)[0] ?? tracks.filter((t) => t.isDefault)[0] ?? forcedIn(audioLang);
    default: {
      const understood = audioLang !== null && langs.some((l) => normalizeLang(l) === audioLang);
      // unknown audio language: assume it's understood (untagged files are usually native)
      if (audioLang === null || understood) return forcedIn(audioLang);
      return fullIn(langs) ?? forcedIn(audioLang);
    }
  }
}
