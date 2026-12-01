/**
 * The merged library: one Home across Plex, Jellyfin and Emby, the same title shown once
 * (de-duplicated by IMDb / TMDb / TVDb ids, as on Android). Pure row builders mirror the
 * Android :core HomeRowsBuilder + CollectionRows (unit-tested); homeLoad.ts fetches the rows
 * from the signed-in servers.
 */
import { JellyfinApi, type Identity } from "./api/jellyfin";
import { PlexApi } from "./api/plex";
import type { MediaItem, MediaType } from "./model";
import type { ServerConfig } from "./store";

export interface Row { id: string; title: string; subtitle?: string; items: MediaItem[]; style?: "landscape" | "portrait" }

/** HomeRowsBuilder.ROW_LIMIT: the most cards a Home row shows. */
export const ROW_LIMIT = 30;

/** The pseudo server of Watchlist titles none of the user's servers has (Android's Watchlist.SERVER). */
export const WATCHLIST_SERVER = "plex-watchlist";
/** Format.NOT_IN_LIBRARY. */
export const NOT_IN_LIBRARY = "Not in your libraries";

/** False for a Watchlist title that none of the user's servers has (nothing to play). */
export function inLibrary(item: MediaItem): boolean { return item.serverId !== WATCHLIST_SERVER; }

/** A real title on a server: not a collection, not a Watchlist entry missing from the library. */
export function onAServer(item: MediaItem): boolean { return item.type !== "collection" && inLibrary(item); }

/** Identity of a title across servers: movies by provider id, episodes by show + S/E. */
export function dedupeKey(item: MediaItem): string | null {
  const p = item.providerIds;
  const ext = p.imdb ? `imdb:${p.imdb}` : p.tmdb ? `tmdb:${p.tmdb}` : p.tvdb ? `tvdb:${p.tvdb}` : null;
  if (item.type === "episode") {
    if (item.season == null || item.episode == null || !item.seriesTitle) return ext ? `ep:${ext}` : null;
    return `ep:${item.seriesTitle.toLowerCase()}:${item.season}:${item.episode}`;
  }
  if (item.type === "collection") return null; // collections carry no ids: merged by name (mergeCollections)
  return ext ? `${item.type}:${ext}` : null;
}

/** Keep the first occurrence of each title (callers order by preference first). */
export function dedupe(items: MediaItem[]): MediaItem[] {
  const seen = new Map<string, MediaItem>();
  const out: MediaItem[] = [];
  for (const it of items) {
    const k = dedupeKey(it) ?? it.key;
    const first = seen.get(k);
    if (first) {
      // the card remembers the other servers that have it (stacked source marks, version picker)
      if (it.kind !== first.kind && (first.alsoOn ?? []).indexOf(it.kind) < 0) first.alsoOn = (first.alsoOn ?? []).concat(it.kind);
      if (it.key !== first.key) first.versions = (first.versions ?? [first]).concat(it);
      continue;
    }
    const copy = { ...it, alsoOn: undefined, versions: undefined };
    seen.set(k, copy);
    out.push(copy);
  }
  return out;
}

/** [group] as one card: the first copy, remembering the others (source marks, version picker). */
function asTitle(group: MediaItem[]): MediaItem {
  const first: MediaItem = { ...group[0], alsoOn: undefined, versions: undefined };
  if (group.length < 2) return first;
  first.versions = [first].concat(group.slice(1));
  const kinds = group.slice(1).map((g) => g.kind).filter((k, i, a) => k !== first.kind && a.indexOf(k) === i);
  if (kinds.length) first.alsoOn = kinds;
  return first;
}

/** Round-robin across servers so neither server's list buries the other's (HomeRowsBuilder.interleave). */
export function interleave<T>(lists: T[][]): T[] {
  const out: T[] = [];
  const max = lists.reduce((m, l) => Math.max(m, l.length), 0);
  for (let i = 0; i < max; i++) for (const l of lists) if (i < l.length) out.push(l[i]);
  return out;
}

const family = (t: MediaType): number => (t === "movie" ? 0 : t === "show" ? 1 : t === "season" ? 2 : t === "episode" ? 3 : t === "collection" ? 5 : 4);
const hasIds = (i: MediaItem): boolean => !!(i.providerIds.imdb || i.providerIds.tmdb || i.providerIds.tvdb);
const sameServer = (a: MediaItem, b: MediaItem): boolean => a.kind === b.kind && a.serverId === b.serverId;

/** MediaItem.titleYearKey: normalised title + year of a movie / show ("0:t:theodyssey:2026"). */
export function titleYearKey(i: MediaItem): string | null {
  const fam = i.type === "movie" ? 0 : i.type === "show" ? 1 : -1;
  if (fam < 0 || i.year == null) return null;
  const n = i.title.toLowerCase().replace(/[^a-z0-9]/g, "");
  return n.length >= 2 ? `${fam}:t:${n}:${i.year}` : null;
}

/**
 * HomeRowsBuilder.sameTitle: compatible type + a shared provider id; or, when one side has no
 * ids, the same normalised title + year on different servers.
 */
export function sameTitle(a: MediaItem, b: MediaItem): boolean {
  if (family(a.type) !== family(b.type)) return false;
  if (hasIds(a) && hasIds(b)) {
    const p = a.providerIds, q = b.providerIds;
    return (!!p.imdb && p.imdb === q.imdb) || (!!p.tmdb && p.tmdb === q.tmdb) || (!!p.tvdb && p.tvdb === q.tvdb);
  }
  if (sameServer(a, b)) return false;
  const k = titleYearKey(a);
  return !!k && k === titleYearKey(b);
}

/** Continue Watching: every server's in-progress titles, most recently played first, one per title. */
export function mergeContinue(lists: MediaItem[][], limit = ROW_LIMIT): MediaItem[] {
  const all = ([] as MediaItem[]).concat(...lists).filter((i) => (i.positionMs ?? 0) > 0 && !i.played);
  all.sort((a, b) => (b.lastPlayedAt ?? 0) - (a.lastPlayedAt ?? 0));
  return dedupe(all).slice(0, limit);
}

/** Recently added: newest first, one per title. */
export function mergeRecent(lists: MediaItem[][], limit = ROW_LIMIT): MediaItem[] {
  const all = ([] as MediaItem[]).concat(...lists);
  all.sort((a, b) => (b.addedAt ?? 0) - (a.addedAt ?? 0));
  return dedupe(all).slice(0, limit);
}

/** Movies / Shows rows: newest releases first (then newest added), one per title. */
export function mergeByRelease(lists: MediaItem[][], limit = ROW_LIMIT): MediaItem[] {
  const rel = (i: MediaItem) => i.releaseDate ?? (i.year != null ? ("000" + i.year).slice(-4) : "");
  const all = ([] as MediaItem[]).concat(...lists).map((v, i) => ({ v, i }));
  all.sort((a, b) => (rel(a.v) < rel(b.v) ? 1 : rel(a.v) > rel(b.v) ? -1 : 0) || (b.v.addedAt ?? 0) - (a.v.addedAt ?? 0) || a.i - b.i);
  return dedupe(all.map((x) => x.v)).slice(0, limit);
}

/** One library's row (or favourites): the server's own order, one per title. */
export function mergeInOrder(items: MediaItem[], limit = ROW_LIMIT): MediaItem[] {
  return dedupe(items).slice(0, limit);
}

/** Up Next's show identity across servers (normalised series title, else the item key). */
const showKey = (i: MediaItem): string => (i.seriesTitle ?? "").toLowerCase().replace(/[^a-z0-9]/g, "") || i.key;

/**
 * HomeRowsBuilder.upNext: the next unwatched episode per show. Per-server lists keep their own
 * order and are interleaved; anything already in Continue Watching is dropped, watched episodes
 * too, and a show appears once even if several servers propose an episode for it.
 */
export function mergeUpNext(perServer: MediaItem[][], continueWatching: MediaItem[], limit = ROW_LIMIT): MediaItem[] {
  const inCw: MediaItem[] = [];
  for (const t of continueWatching) for (const v of t.versions ?? [t]) inCw.push(v);
  const cwKeys = new Set<string>();
  for (const v of inCw) { cwKeys.add(v.key); const k = dedupeKey(v); if (k) cwKeys.add(k); }
  const candidates = interleave(perServer).filter((ep) => {
    if (ep.played || cwKeys.has(ep.key)) return false;
    const k = dedupeKey(ep);
    if (k && cwKeys.has(k)) return false;
    return !inCw.some((c) => sameTitle(c, ep));
  });
  const seen = new Set<string>();
  return dedupe(candidates).filter((t) => { const k = showKey(t); if (seen.has(k)) return false; seen.add(k); return true; }).slice(0, limit);
}

const collectionName = (s: string): string => s.toLowerCase().replace(/collection/g, "").replace(/[^a-z0-9]/g, "");
const sortOf = (i: MediaItem): string => (i.sortTitle ?? i.title).toLowerCase();

/**
 * CollectionRows.collections: every server's collections, A–Z by sort title. A Plex collection
 * and a Jellyfin box set with the same (normalised) name are one card — collections carry no
 * provider ids, so the name is all there is; two collections of one server never merge.
 */
export function mergeCollections(perServer: MediaItem[][], limit = ROW_LIMIT): MediaItem[] {
  const seen = new Set<string>();
  const all = ([] as MediaItem[]).concat(...perServer).filter((c) => (seen.has(c.key) ? false : (seen.add(c.key), true)));
  const sorted = all.map((v, i) => ({ v, i })).sort((a, b) => (sortOf(a.v) < sortOf(b.v) ? -1 : sortOf(a.v) > sortOf(b.v) ? 1 : a.i - b.i)).map((x) => x.v);
  const groups: MediaItem[][] = [];
  for (const c of sorted) {
    const n = collectionName(c.title);
    const g = n ? groups.filter((gr) => collectionName(gr[0].title) === n && !gr.some((x) => sameServer(x, c)))[0] : undefined;
    if (g) g.push(c); else groups.push([c]);
  }
  return groups.map(asTitle).slice(0, limit);
}

/** One plex.tv Watchlist title: [item] (on the Watchlist pseudo server) + its `plex://…` guid. */
export interface WatchlistEntry { item: MediaItem; guid?: string }

/**
 * CollectionRows.watchlist: plex.tv's order. Each entry becomes the titles that match it on the
 * user's servers ([matched]: per server, any order) — one card with every version, the first
 * server's as primary — or, when no server has it, the bare entry ("Not in your libraries").
 */
export function mergeWatchlist(entries: WatchlistEntry[], matched: MediaItem[][], limit = ROW_LIMIT): MediaItem[] {
  const used = new Set<string>();
  const out: MediaItem[] = [];
  for (const e of entries) {
    const versions: MediaItem[] = [];
    for (const list of matched) {
      const hit = list.filter((m) => sameTitle(e.item, m))[0];
      if (hit && !used.has(hit.key)) { used.add(hit.key); versions.push(hit); }
    }
    const t = versions.length ? asTitle(versions) : { ...e.item };
    if (!out.some((o) => o.key === t.key)) out.push(t);
  }
  return out.slice(0, limit);
}

/** CollectionRows.collectionTitles: a collection's titles merged across servers, in release order (undated last). */
export function collectionTitles(perServer: MediaItem[][]): MediaItem[] {
  const rel = (i: MediaItem) => i.releaseDate ?? (i.year != null ? String(i.year) : "￿");
  return dedupe(([] as MediaItem[]).concat(...perServer)).map((v, i) => ({ v, i }))
    .sort((a, b) => (rel(a.v) < rel(b.v) ? -1 : rel(a.v) > rel(b.v) ? 1 : 0) || (sortOf(a.v) < sortOf(b.v) ? -1 : sortOf(a.v) > sortOf(b.v) ? 1 : 0) || a.i - b.i)
    .map((x) => x.v);
}

/**
 * Settings → Home → "Watched on any server counts as watched" (WatchedAnywhere.overlay): a title
 * watched on any copy Home knows of — the card's own versions or the same title in another
 * row — is watched everywhere: it leaves Continue Watching and Up Next and shows as watched.
 * Nothing is written to a server. The same array when nothing changes.
 */
export function watchedAnywhere(rows: Row[]): Row[] {
  const watched = new Set<string>();
  for (const r of rows) for (const t of r.items) for (const v of t.versions ?? [t]) {
    if (!v.played) continue;
    watched.add(v.key);
    const k = dedupeKey(v);
    if (k) watched.add(k);
  }
  if (!watched.size) return rows;
  const isWatched = (t: MediaItem) => (t.versions ?? [t]).some((v) => { const k = dedupeKey(v); return v.played || watched.has(v.key) || (!!k && watched.has(k)); });
  let changed = false;
  const out = rows.map((r) => {
    const tracking = r.id === "continue_watching" || r.id === "up_next";
    let rowChanged = false;
    const items: MediaItem[] = [];
    for (const t of r.items) {
      if (!isWatched(t)) { items.push(t); continue; }
      if (tracking) { rowChanged = true; continue; }
      if (t.played && !(t.positionMs ?? 0)) { items.push(t); continue; }
      rowChanged = true;
      items.push({ ...t, played: true, positionMs: 0 });
    }
    if (!rowChanged) return r;
    changed = true;
    return { ...r, items };
  });
  return changed ? out.filter((r) => r.items.length > 0) : rows;
}

export type Api = PlexApi | JellyfinApi;

export function apiFor(cfg: ServerConfig, id: Identity): Api {
  return cfg.kind === "plex" ? new PlexApi(cfg, id) : new JellyfinApi(cfg, id);
}
