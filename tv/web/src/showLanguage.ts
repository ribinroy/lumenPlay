/**
 * The language (and kind) of the track the user picked while watching a show, so its other
 * episodes use it too; a movie keeps its own. A port of :core ShowLanguage
 * (spec/cases/show-language.json binds it to Android). trackPicker.ts puts it between a title's
 * own saved subtitle and Settings. The rules are pure; the picks are kept in this browser / TV
 * (localStorage), Kids apart from everyone else. Never throws.
 */
import { kidsActive } from "./kidsState";
import type { MediaItem } from "./model";
import { seriesChoiceKey } from "./playableFiles";
import { versionTitleKey } from "./policies";
import { normalizeLang } from "./prefs";
import { profileKey } from "./profileScope";
import type { KV } from "./store";
import type { AudioCandidate, SubtitleCandidate } from "./trackPicker";

export interface LanguagePick {
  /** Subtitles turned off on purpose. */
  off?: boolean;
  /** Normalised where we know it; missing = the track had none (then only untagged tracks match). */
  language?: string;
  forced?: boolean; hearingImpaired?: boolean; commentary?: boolean;
  /** The track's own name ("Signs & Songs"): tells two tracks of one language apart. */
  title?: string;
}
/** What was picked for one show or movie: each part missing until the user picks one. */
export interface TitleLanguages { audio?: LanguagePick; subtitle?: LanguagePick; at?: number }

const langOf = (l: string | null | undefined): string | undefined => normalizeLang(l) ?? ((l ?? "").trim().toLowerCase() || undefined);
const nameOf = (t: { name?: string | null; title?: string | null }): string => t.name || t.title || "";
const isCommentary = (t: { name?: string | null; title?: string | null }): boolean => /comment|kommentar|comentari/i.test(nameOf(t));

export function audioPick(t: AudioCandidate): LanguagePick {
  return { language: langOf(t.language), commentary: isCommentary(t) || undefined, title: nameOf(t) || undefined };
}
/** null = subtitles off. */
export function subtitlePick(t: SubtitleCandidate | null): LanguagePick {
  if (!t) return { off: true };
  return { ...audioPick(t), forced: t.isForced || undefined, hearingImpaired: t.isHearingImpaired || undefined };
}

/** What a pick is remembered under: an episode's show by name, a movie by its provider ids — the same on every server. */
export function languageKey(item: MediaItem): string | null {
  return item.type === "episode" ? seriesChoiceKey(item) : versionTitleKey([item]);
}

const sameName = (a: string, b: string | undefined): boolean => !!a.trim() && !!b && a.toLowerCase() === b.toLowerCase();

/** The first of [tracks] by [rank]: false before true, smaller before larger, then the file's order. */
function firstBy<T>(tracks: T[], rank: (t: T) => Array<boolean | number>): T | null {
  const all = tracks.map((t, i) => ({ t, k: rank(t).map(Number).concat(i) }));
  all.sort((a, b) => { for (let i = 0; i < a.k.length; i++) if (a.k[i] !== b.k[i]) return a.k[i] - b.k[i]; return 0; });
  return all.length ? all[0].t : null;
}

/**
 * The track of [tracks] in [pick]'s language, or null (the normal rule decides). A commentary is
 * only chosen when one was picked; without one here, the language's regular track is. Then the
 * track of the same name, the server's pick, the most channels.
 */
export function audioByPick<T extends AudioCandidate>(pick: LanguagePick | null | undefined, tracks: T[]): T | null {
  if (!pick || pick.off) return null;
  return firstBy(tracks.filter((t) => langOf(t.language) === pick.language && (!!pick.commentary || !isCommentary(t))),
    (t) => [isCommentary(t) !== !!pick.commentary, !sameName(nameOf(t), pick.title), !t.isSelected && !t.isDefault, -(t.channels ?? 0)]);
}

/**
 * What [pick] gives on [tracks], or null (the normal rule decides). Forced stays forced: an
 * episode with that language but no forced track shows none. A full subtitle never becomes a
 * forced one; SDH and regular stand in for each other; commentary as for [audioByPick].
 */
export function subtitleByPick<T extends SubtitleCandidate>(pick: LanguagePick | null | undefined, tracks: T[]): { off: true } | { track: T } | null {
  if (!pick) return null;
  if (pick.off) return { off: true };
  const inLanguage = tracks.filter((t) => langOf(t.language) === pick.language);
  const hit = firstBy(inLanguage.filter((t) => !!t.isForced === !!pick.forced && (!!pick.commentary || !isCommentary(t))),
    (t) => [isCommentary(t) !== !!pick.commentary, !!t.isHearingImpaired !== !!pick.hearingImpaired, !sameName(nameOf(t), pick.title), !!t.isImage, !t.isDefault]);
  if (hit) return { track: hit };
  return pick.forced && inLanguage.length ? { off: true } : null;
}

// ── kept on this TV / browser (Android: ShowLanguageStore) ─────────────────────────────────────

const KEY = "lumenplay.showLanguages.v1";
/** The most recent ones kept (Android keeps 500; web storage is smaller). */
const MAX = 300;

function kv(): KV | null { try { return window.localStorage; } catch { return null; } }
/** Each person their own; Kids too, whoever it was set up from. */
const storeKey = (): string => (kidsActive() ? `${KEY}.kids` : profileKey(KEY));

function load(store: KV | null): Record<string, TitleLanguages> {
  try {
    const v = JSON.parse((store && store.getItem(storeKey())) || "{}");
    return v && typeof v === "object" && !Array.isArray(v) ? v : {};
  } catch { return {}; }
}

export function pickedLanguages(item: MediaItem, store: KV | null = kv()): TitleLanguages {
  const k = languageKey(item);
  const all = load(store);
  return (k && Object.prototype.hasOwnProperty.call(all, k) && all[k]) || {};
}

/** The user picked a track while watching [item]: its show's (or this movie's) language from now on. */
export function rememberLanguage(item: MediaItem, picked: { audio: LanguagePick } | { subtitle: LanguagePick }, store: KV | null = kv(), at: number = Date.now()): void {
  const k = languageKey(item);
  if (!k || !store) return;
  const all = load(store);
  all[k] = { ...pickedLanguages(item, store), ...picked, at };
  for (const old of Object.keys(all).sort((a, b) => (all[b].at ?? 0) - (all[a].at ?? 0)).slice(MAX)) delete all[old];
  try { store.setItem(storeKey(), JSON.stringify(all)); } catch { /* full / blocked: not remembered */ }
}
