/**
 * A title's texts as Android's components/Format.kt writes them: runtime, time left, the card's
 * title + second line, a collection's size and the hero's meta parts.
 */
import { inLibrary, NOT_IN_LIBRARY } from "../library";
import { episodeCode, type MediaItem } from "../model";
import { fromRequests, NOT_IN_YOUR_LIBRARY, requestCardLine, stateLabel } from "../requests/rules";
import { scoreText, timeLeftText } from "../titleMeta";

/** "2h 46m", "52m", "2h". */
export function runtime(ms?: number): string | null {
  if (!ms) return null;
  const m = Math.floor(ms / 60_000);
  if (m <= 0) return null;
  if (m < 60) return `${m}m`;
  return m % 60 === 0 ? `${Math.floor(m / 60)}h` : `${Math.floor(m / 60)}h ${m % 60}m`;
}

/** "1h 06m left" / "34m left" (titleMeta.ts; null = no progress bar on the hero either). */
export function timeLeft(item: MediaItem): string | null {
  return timeLeftText(item.durationMs, item.positionMs);
}

export function cardTitle(item: MediaItem): string { return item.type === "episode" ? item.seriesTitle ?? item.title : item.title; }

/** Card second line ("Movie · 2h 46m", "S2 · E4 · Woe's Hollow", "13 unwatched"). */
export function sub(item: MediaItem, long: boolean): string | null {
  if (fromRequests(item)) return requestCardLine(item.type === "show", item.year, item.request);
  if (!inLibrary(item)) return NOT_IN_LIBRARY;
  if (item.type === "collection") return collectionSize(item);
  if (item.type === "channel") return item.seriesTitle ?? null;
  if (item.type === "episode") return [episodeCode(item), long && item.title ? item.title : null].filter(Boolean).join(" · ") || null;
  if (item.type === "movie") return ["Movie", long ? runtime(item.durationMs) : null].filter(Boolean).join(" · ");
  if (item.type === "show") return item.unwatched && item.unwatched > 0 ? `${item.unwatched} unwatched` : "Series";
  return null;
}

/** "Collection · 4 titles" (Format.collectionSize). */
export function collectionSize(item: MediaItem): string {
  const n = item.childCount ?? 0;
  return ["Collection", n > 0 ? (n === 1 ? "1 title" : `${n} titles`) : null].filter(Boolean).join(" · ");
}

/** One part of the hero's meta line; a [soft] part (genre, episode name) gives up its room first. */
export interface MetaPart { text: string; soft?: boolean }

/** "2024 · 2h 4m · Drama · PG-13 · ★ 7.4" (episodes lead with S·E · name) — Android DetailsBlock.metaParts. */
export function metaParts(item: MediaItem): MetaPart[] {
  const out: MetaPart[] = [];
  if (item.type === "collection") return [{ text: collectionSize(item) }];
  if (item.type === "channel") return [{ text: item.seriesTitle ?? item.title }];
  if (item.type === "episode") {
    const code = episodeCode(item);
    if (code) out.push({ text: code });
    if (item.title) out.push({ text: item.title, soft: true });
  } else if (item.year) out.push({ text: String(item.year) });
  const rt = runtime(item.durationMs);
  if (rt) out.push({ text: rt });
  if (item.type !== "episode" && item.genres && item.genres[0]) out.push({ text: item.genres[0], soft: true });
  if (item.rating) out.push({ text: item.rating });
  const score = scoreText(item.score);
  if (score) out.push({ text: score });
  if (fromRequests(item)) out.push({ text: (item.request && stateLabel(item.request)) || NOT_IN_YOUR_LIBRARY });
  else if (!inLibrary(item)) out.push({ text: NOT_IN_LIBRARY });
  return out;
}
