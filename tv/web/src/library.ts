/**
 * The merged library: one Home across Plex, Jellyfin and Emby, the same title shown once
 * (de-duplicated by IMDb / TMDb / TVDb ids, as on Android). Pure row builders mirror the
 * Android :core HomeRowsBuilder + CollectionRows (unit-tested); homeLoad.ts fetches the rows
 * from the signed-in servers.
 */
import { JellyfinApi, type Identity } from "./api/jellyfin";
import { PlexApi } from "./api/plex";
import { REQUEST_SERVER, type MediaItem } from "./model";
import { isInProgress } from "./policies";
import { asTitle, collectionNameKey, idKeys, mergeTitles, nameKey, normalizeTitle, sameTitle, serverOf, titleYearKey } from "./titleIdentity";
import type { ServerConfig } from "./store";

export interface Row { id: string; title: string; subtitle?: string; items: MediaItem[]; style?: "landscape" | "portrait" }

/** HomeRowsBuilder.ROW_LIMIT: the most cards a Home row shows. */
export const ROW_LIMIT = 30;

/** The pseudo server of Watchlist titles none of the user's servers has (Android's Watchlist.SERVER). */
export const WATCHLIST_SERVER = "plex-watchlist";
/** Format.NOT_IN_LIBRARY. */
export const NOT_IN_LIBRARY = "Not in your libraries";

/** False for a Watchlist / request-server title that none of the user's servers has (nothing to play). */
export function inLibrary(item: MediaItem): boolean { return item.serverId !== WATCHLIST_SERVER && item.serverId !== REQUEST_SERVER; }

/** A real title on a server: not a collection, not a Watchlist entry missing from the library. */
export function onAServer(item: MediaItem): boolean { return item.type !== "collection" && inLibrary(item); }

/**
 * Keep one card per title (TitleIdentity — the one rule Android uses everywhere): callers order
 * by preference first; the card remembers every copy (stacked source marks, version picker).
 */
export function dedupe(items: MediaItem[]): MediaItem[] { return mergeTitles(items); }

/** Round-robin across servers so neither server's list buries the other's (HomeRowsBuilder.interleave). */
export function interleave<T>(lists: T[][]): T[] {
  const out: T[] = [];
  const max = lists.reduce((m, l) => Math.max(m, l.length), 0);
  for (let i = 0; i < max; i++) for (const l of lists) if (i < l.length) out.push(l[i]);
  return out;
}

const sameServer = (a: MediaItem, b: MediaItem): boolean => serverOf(a) === serverOf(b);

/** Newest first; unknown (undefined) last — Kotlin's `compareByDescending { it ?: Long.MIN_VALUE }`. */
const newestFirst = (x: number | undefined, y: number | undefined): number =>
  x === y ? 0 : y === undefined ? -1 : x === undefined ? 1 : y - x;

export { sameTitle, titleYearKey };


/**
 * HomeRowsBuilder.continueWatching: every server's titles in progress except episodes (shows
 * live in Up Next), most recently played first, one per title.
 */
export function mergeContinue(lists: MediaItem[][], limit = ROW_LIMIT): MediaItem[] {
  const inProgress = ([] as MediaItem[]).concat(...lists).filter((i) => i.type !== "episode" && isInProgress(i));
  inProgress.sort((a, b) => newestFirst(a.lastPlayedAt, b.lastPlayedAt));
  return dedupe(inProgress).slice(0, limit);
}

/** Recently added: newest first, one per title. */
export function mergeRecent(lists: MediaItem[][], limit = ROW_LIMIT): MediaItem[] {
  const all = ([] as MediaItem[]).concat(...lists);
  all.sort((a, b) => newestFirst(a.addedAt, b.addedAt));
  return dedupe(all).slice(0, limit);
}

/** Movies / Shows rows: newest releases first (then newest added), one per title. */
export function mergeByRelease(lists: MediaItem[][], limit = ROW_LIMIT): MediaItem[] {
  const rel = (i: MediaItem) => i.releaseDate ?? (i.year != null ? ("000" + i.year).slice(-4) : "");
  const all = ([] as MediaItem[]).concat(...lists).map((v, i) => ({ v, i }));
  all.sort((a, b) => (rel(a.v) < rel(b.v) ? 1 : rel(a.v) > rel(b.v) ? -1 : 0) || newestFirst(a.v.addedAt, b.v.addedAt) || a.i - b.i);
  return dedupe(all.map((x) => x.v)).slice(0, limit);
}

/** One library's row (or favourites): the server's own order, one per title. */
export function mergeInOrder(items: MediaItem[], limit = ROW_LIMIT): MediaItem[] {
  return dedupe(items).slice(0, limit);
}

/**
 * HomeRowsBuilder.Shows: show identity across servers for Up Next. Episodes carry no show ids, so
 * a show is its server + series id (a title's copies on several servers link those shows), and
 * across servers the normalised series title — unless two shows on one server share that name in
 * [context] ("The Office" 2001 / 2005), then only server + series id tell them apart.
 */
export class Shows {
  private ambiguous: Record<string, true> = {};
  private ids: Record<string, true> = {};
  private names: Record<string, true> = {};

  constructor(context: MediaItem[]) {
    const byName: Record<string, string> = {};
    for (const t of context) for (const v of t.versions ?? [t]) {
      if (v.seriesId == null) continue;
      const n = normalizeTitle(v.seriesTitle);
      const k = `${serverOf(v)}|${n}`;
      if (byName[k] === undefined) byName[k] = v.seriesId;
      else if (byName[k] !== v.seriesId) this.ambiguous[n] = true;
    }
  }

  private showIds(t: MediaItem): string[] {
    return (t.versions ?? [t]).map((v) => (v.seriesId != null ? `${serverOf(v)}:${v.seriesId}` : v.key));
  }

  private name(t: MediaItem): string | null {
    const n = nameKey(t.seriesTitle);
    return n !== null && !this.ambiguous[n] ? n : null;
  }

  has(t: MediaItem): boolean {
    if (this.showIds(t).some((k) => this.ids[k])) return true;
    const n = this.name(t);
    return n !== null && !!this.names[n];
  }

  add(t: MediaItem): void {
    for (const k of this.showIds(t)) this.ids[k] = true;
    const n = this.name(t);
    if (n !== null) this.names[n] = true;
  }
}

/** HomeRowsBuilder.onePerShow: the first of [titles] for each show ([Shows]); order is kept. */
function onePerShow(titles: MediaItem[]): MediaItem[] {
  const shows = new Shows(titles);
  return titles.filter((t) => { if (shows.has(t)) return false; shows.add(t); return true; });
}

/**
 * HomeRowsBuilder.upNext: one card per show. Episodes in progress (from [inProgress], the
 * servers' Continue Watching lists) come first, most recently played first, then the servers'
 * next unwatched episodes ([perServer]: each list keeps its own order, the lists are
 * interleaved). A show's episode in progress wins over its next one; watched episodes are
 * dropped; the same episode on several servers is one card.
 */
export function mergeUpNext(perServer: MediaItem[][], inProgress: MediaItem[][], limit = ROW_LIMIT): MediaItem[] {
  const episodesInProgress = ([] as MediaItem[]).concat(...inProgress).filter((i) => i.type === "episode" && isInProgress(i));
  episodesInProgress.sort((a, b) => newestFirst(a.lastPlayedAt, b.lastPlayedAt));
  const candidates = episodesInProgress.concat(interleave(perServer)).filter((ep) => !ep.played || isInProgress(ep));
  return onePerShow(dedupe(candidates)).slice(0, limit);
}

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
  /** The groups of each name, in order (a name is normalised once per collection). */
  const byName = new Map<string, MediaItem[][]>();
  for (const c of sorted) {
    const n = collectionNameKey(c.title);
    let named = byName.get(n);
    if (!named) byName.set(n, named = []);
    const g = n ? named.filter((gr) => !gr.some((x) => sameServer(x, c)))[0] : undefined;
    if (g) { g.push(c); continue; }
    const fresh = [c];
    groups.push(fresh);
    named.push(fresh);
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
  const watched: MediaItem[] = [];
  for (const r of rows) for (const t of r.items) for (const v of t.versions ?? [t]) if (v.played) watched.push(v);
  if (!watched.length) return rows;
  // sameTitle needs a shared provider id or the same title + year: only those are compared
  const keys = new Set<string>();
  const byMark = new Map<string, MediaItem[]>();
  const marks = (v: MediaItem): string[] => { const ty = titleYearKey(v); return ty === null ? idKeys(v) : idKeys(v).concat(ty); };
  for (const w of watched) {
    keys.add(w.key);
    for (const m of marks(w)) { const l = byMark.get(m); if (l) l.push(w); else byMark.set(m, [w]); }
  }
  const isWatched = (t: MediaItem) => (t.versions ?? [t]).some((v) => v.played || keys.has(v.key) || marks(v).some((m) => (byMark.get(m) ?? []).some((w) => sameTitle(w, v))));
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
