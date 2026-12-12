/**
 * Downloaded subtitles kept on this TV (Android: OnlineSubtitles keeps a folder per title), so a
 * subtitle found once is offered again the next time the title plays. Web storage is small:
 * the most recent [MAX] files, each up to [MAX_CHARS]. Also the subtitle picked for each title
 * (off included), restored when it opens again. Never throws.
 */
import type { KV } from "./store";
import type { SavedChoice, SubtitleChoice } from "./trackPicker";

export interface SavedSubtitle { id: string; itemKey: string; lang: string; release: string; hi: boolean; text: string; at: number }

const KEY = "lumenplay.subtitles.v1";
const MAX = 8;
const MAX_CHARS = 400_000;

function kv(): KV | null { try { return window.localStorage; } catch { return null; } }

function all(store: KV | null): SavedSubtitle[] {
  try { const v = JSON.parse((store && store.getItem(KEY)) || "[]"); return Array.isArray(v) ? v : []; } catch { return []; }
}

/** Subtitles saved for [itemKey], newest first. */
export function savedFor(itemKey: string, store: KV | null = kv()): SavedSubtitle[] {
  return all(store).filter((s) => s.itemKey === itemKey).sort((a, b) => b.at - a.at);
}

export function saveSubtitle(s: SavedSubtitle, store: KV | null = kv()): void {
  if (!store || s.text.length > MAX_CHARS) return;
  const list = [s].concat(all(store).filter((x) => x.id !== s.id || x.itemKey !== s.itemKey)).slice(0, MAX);
  for (let n = list.length; n > 0; n--) {
    try { store.setItem(KEY, JSON.stringify(list.slice(0, n))); return; } catch { /* quota: keep fewer */ }
  }
}

// ── the subtitle picked for each title (core SubtitleChoiceBook; Android: SubtitleChoiceStore) ──

const CHOICES_KEY = "lumenplay.subtitleChoices.v1";
/** The most recent choices kept (Android keeps 500; web storage is smaller). */
const MAX_CHOICES = 300;

function choices(store: KV | null): Record<string, SubtitleChoice> {
  try {
    const v = JSON.parse((store && store.getItem(CHOICES_KEY)) || "{}");
    return v && typeof v === "object" && !Array.isArray(v) ? v : {};
  } catch { return {}; }
}

/** One title's version: the item key + its media source (Jellyfin / Emby) or part (Plex). */
export function choiceKey(itemKey: string, sourceId: string | null | undefined): string { return `${itemKey}|${sourceId ?? ""}`; }

/** The choice saved for [itemKey]'s [sourceId]; else the newest for another version of the title. */
export function savedChoice(itemKey: string, sourceId: string | null | undefined, store: KV | null = kv()): SavedChoice | null {
  const all = choices(store);
  const exact = all[choiceKey(itemKey, sourceId)];
  if (exact) return { choice: exact, sameSource: true };
  const prefix = `${itemKey}|`;
  let best: SubtitleChoice | null = null;
  for (const k of Object.keys(all)) if (k.indexOf(prefix) === 0 && (!best || (all[k].at ?? 0) > (best.at ?? 0))) best = all[k];
  return best ? { choice: best, sameSource: false } : null;
}

/** Remember [choice] (subtitles off included) for [itemKey]'s [sourceId]; past [MAX_CHOICES] the oldest go. */
export function rememberChoice(itemKey: string, sourceId: string | null | undefined, choice: SubtitleChoice, store: KV | null = kv()): void {
  if (!store) return;
  let all = choices(store);
  all[choiceKey(itemKey, sourceId)] = choice;
  const keys = Object.keys(all);
  if (keys.length > MAX_CHOICES) {
    const kept: Record<string, SubtitleChoice> = {};
    for (const k of keys.sort((a, b) => (all[b].at ?? 0) - (all[a].at ?? 0)).slice(0, MAX_CHOICES)) kept[k] = all[k];
    all = kept;
  }
  try { store.setItem(CHOICES_KEY, JSON.stringify(all)); } catch { /* quota */ }
}
