/**
 * Initial audio / subtitle choice from the language preferences — a port of :core TrackPicker
 * (spec/cases/tracks.json binds it to Android). Pure: the tracks carry whatever the server / the
 * TV's pipeline knows; unknown flags are simply false.
 *  - Audio: "Play default track" → the server's pick (selected, else default). Otherwise the
 *    first preferred language with tracks — the server's pick among them, else the most channels.
 *  - Subtitles per mode: smart / default ("As the file says") / forced / always / off.
 */
import { effectiveLangs, normalizeLang } from "./prefs";

export interface AudioCandidate {
  language?: string | null;
  channels?: number | null;
  isDefault?: boolean;
  isSelected?: boolean;
}

export interface SubtitleCandidate {
  language?: string | null;
  isDefault?: boolean;
  isForced?: boolean;
  isHearingImpaired?: boolean;
  isSelected?: boolean;
  /** A picture-based format (PGS, VobSub, DVB): the server must burn it in. */
  isImage?: boolean;
}

export type SubtitleMode = "smart" | "default" | "forced" | "always" | "off";

/** SubtitleFormat.of(codec).isImage. */
export function isImageCodec(codec: string | null | undefined): boolean {
  const c = (codec ?? "").trim().toLowerCase();
  return ["pgs", "pgssub", "hdmv_pgs_subtitle", "sup", "vobsub", "dvd_subtitle", "dvdsub", "idx", "dvb_subtitle", "dvbsub", "dvb_teletext"].indexOf(c) >= 0;
}

const matches = (lang: string | null | undefined, l: string): boolean => {
  const n = normalizeLang(lang);
  return n !== null && n === normalizeLang(l);
};

export function pickAudioTrack<T extends AudioCandidate>(tracks: T[], playDefaultTrack: boolean, languages: string[], deviceLanguage: string | null | undefined): T | null {
  if (!tracks.length) return null;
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
  switch (mode) {
    case "off": return null;
    case "forced": return forcedIn(audioLang) ?? tracks.filter((t) => !!t.isForced && t.language == null)[0] ?? null;
    case "always": return fullIn(langs) ?? forcedIn(audioLang);
    case "default": return tracks.filter((t) => t.isSelected)[0] ?? tracks.filter((t) => t.isDefault)[0] ?? forcedIn(audioLang);
    default: {
      const understood = audioLang !== null && langs.some((l) => normalizeLang(l) === audioLang);
      // unknown audio language: assume it's understood (untagged files are usually native)
      if (audioLang === null || understood) return forcedIn(audioLang);
      return fullIn(langs) ?? forcedIn(audioLang);
    }
  }
}
