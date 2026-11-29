/**
 * Downloaded subtitles kept on this TV (Android: OnlineSubtitles keeps a folder per title), so a
 * subtitle found once is offered again the next time the title plays. Web storage is small:
 * the most recent [MAX] files, each up to [MAX_CHARS]. Never throws.
 */
import type { KV } from "./store";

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
