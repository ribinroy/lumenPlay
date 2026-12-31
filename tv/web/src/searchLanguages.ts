/**
 * The languages of one "Search online…" — a port of :core SearchLanguages.kt (bound by
 * spec/cases/subtitle-search.json `searchLanguages`): the preferred subtitle languages from
 * Settings, or the one language chosen on the search sheet for this title. Choosing never changes
 * Settings. Pure.
 */
import { effectiveLangs, LANGUAGES, langName, normalizeLang } from "./prefs";
import { subtitleSearchText } from "./serverSubtitles";

type Codes = Array<string | null | undefined>;

export interface SearchLanguages {
  /** What Settings ask for (the device's language when nothing is set there). */
  preferred: string[];
  /** The language list, likely ones first ([orderLanguages]). */
  choices: string[];
  /** The language picked for this title; null = [preferred]. */
  chosen: string | null;
  /** The languages to ask the server for, in order. */
  searched: string[];
  /** The language list's rows (label, tag): back to Settings' languages first, then [choices]. */
  rows: Array<[string, string | null]>;
  /** The row in effect. */
  selectedRow: number;
}

/** The list's first row. */
export const PREFERRED_LANGUAGES = "Preferred languages";

/**
 * Every language the app knows, each once: the preferred ones, then those of the file's audio and
 * subtitle tracks, then the device's, then the rest by name.
 */
export function orderLanguages(preferred: string[], audio: Codes, subtitles: Codes, device: string | null | undefined): string[] {
  const likely = (preferred as Codes).concat(audio, subtitles, [device]).map((c) => normalizeLang(c));
  const rest = LANGUAGES.slice().sort((a, b) => (a[1] < b[1] ? -1 : a[1] > b[1] ? 1 : 0)).map((l) => l[0]);
  const out: string[] = [];
  for (const c of (likely as Array<string | null>).concat(rest)) if (c && out.indexOf(c) < 0) out.push(c);
  return out;
}

/** [preferred] = Settings' list (may be empty); [audio] / [subtitles] = the languages of the file's tracks. */
export function searchLanguages(
  preferred: string[], audio: Codes, subtitles: Codes, device: string | null | undefined, chosen: string | null = null,
): SearchLanguages {
  const eff = effectiveLangs(preferred, device);
  const pref = eff.length ? eff : ["eng"];
  const choices = orderLanguages(preferred, audio, subtitles, device);
  const pick = normalizeLang(chosen);
  return {
    preferred: pref, choices, chosen: pick,
    searched: pick ? [pick] : pref,
    rows: [[PREFERRED_LANGUAGES, subtitleSearchText.languages(pref)] as [string, string | null]].concat(choices.map((c) => [langName(c), null] as [string, string | null])),
    selectedRow: pick ? choices.indexOf(pick) + 1 : 0,
  };
}
