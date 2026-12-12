/**
 * Favorites across servers — the pure rules, ported from Android's core `favorites/Favorites.kt`
 * (FavoritesPlan, FavoritesBook) and bound by `spec/cases/favorites.json`.
 *
 * - Jellyfin / Emby: the user's favorites (`UserData.IsFavorite`; written with
 *   `POST` / `DELETE /Users/{uid}/FavoriteItems/{id}`).
 * - Plex has no server-side favorite: the plex.tv **Watchlist** stands in (`PUT
 *   discover.provider.plex.tv/actions/addToWatchlist?ratingKey=…`). A local Plex title maps to it
 *   through its agent GUID `plex://movie/<key>`; a legacy-agent title (no `plex://` GUID) is skipped.
 *
 * Only movies and shows are favorites. A server takes part when its Settings → Servers "Use
 * favorites" switch is on; a toggle writes to every participating server that has the title,
 * and a title is a favorite when ANY participating server says so.
 */
import { comparator, sortKey, stableSort, type BrowseSort } from "./browse";
import { KIND_LABEL, type MediaItem, type MediaType, type ServerKind } from "./model";
import { family, idKeys, idVerdict, mergeTitles, sameTitle, serverOf, titleYearKey } from "./titleIdentity";

/** Movies and shows only (the Plex Watchlist has no seasons / episodes). */
export function favoritable(type: MediaType): boolean { return type === "movie" || type === "show"; }

/** `plex://movie/5d776b59ad5437001f79c6f8` → `5d776b59ad5437001f79c6f8` (the Discover ratingKey). */
export function plexRatingKey(guid: string | null | undefined): string | null {
  const g = (guid || "").trim();
  if (g.indexOf("plex://") !== 0) return null;
  const key = g.slice(g.lastIndexOf("/") + 1);
  return key && /^[A-Za-z0-9]+$/.test(key) ? key : null;
}

/** Why a copy gets no write: "Use favorites" off · not a movie / show · a Plex title without a plex:// GUID. */
export type Skip = "off" | "type" | "no-plex-guid";
export interface Target { item: MediaItem; skip?: Skip }

/**
 * Which copies a toggle writes to: one per server (the first copy of a server wins), in the
 * order given. [participating] = server keys ("<kind>:<serverId>") with "Use favorites" on.
 */
export function targets(copies: MediaItem[], participating: string[]): Target[] {
  const seen: string[] = [];
  const out: Target[] = [];
  for (const c of copies) {
    const s = serverOf(c);
    if (seen.indexOf(s) >= 0) continue;
    seen.push(s);
    const skip: Skip | undefined = participating.indexOf(s) < 0 ? "off"
      : !favoritable(c.type) ? "type"
      : c.kind === "plex" && plexRatingKey(c.plexGuid) === null ? "no-plex-guid"
      : undefined;
    out.push(skip ? { item: c, skip } : { item: c });
  }
  return out;
}

const ORDER: ServerKind[] = ["plex", "jellyfin", "emby"];

/** The notice after writes some servers refused (their state was rolled back); null = none failed. */
export function failureMessage(failed: ServerKind[]): string | null {
  const kinds = failed.filter((k, i, a) => a.indexOf(k) === i).sort((a, b) => ORDER.indexOf(a) - ORDER.indexOf(b));
  if (!kinds.length) return null;
  return `Couldn't update ${kinds.map((k) => (k === "plex" ? "your Plex Watchlist" : KIND_LABEL[k])).join(" and ")}. Try again.`;
}

/** Settings → Servers "Use favorites" sub-text for a server of [kind] (switch [on]). */
export function switchSummary(kind: ServerKind, on: boolean): string {
  if (kind === "plex") return on ? "Uses your Plex Watchlist." : "Off · your Plex Watchlist isn't read or changed.";
  return on ? "♡ titles are saved to this server's favorites." : "Off · this server's favorites aren't read or changed.";
}

export const FAV_EMPTY = "No favorites yet — press ♡ on any title";
export const FAV_ADD = "Add to favorites";
export const FAV_REMOVE = "Remove from favorites";

/** Two entries of ONE server that are the same title (same id, a shared provider id, or title + year without conflict). */
function sameOnServer(a: MediaItem, b: MediaItem): boolean {
  if (a.key === b.key) return true;
  if (family(a.type) !== family(b.type)) return false;
  const v = idVerdict(a, b);
  if (v !== "unknown") return v === "match";
  const k = titleYearKey(a);
  return k !== null && k === titleYearKey(b);
}


/**
 * What is a favorite where: each participating server's favorite movies + shows (Plex: the
 * Watchlist titles that are in its libraries). Immutable; every change returns a new book.
 * [isFavorite] matches across servers by title identity.
 */
export class FavoritesBook {
  static readonly EMPTY = new FavoritesBook({}, []);

  private constructor(private readonly byServer: Record<string, MediaItem[]>, private readonly order: string[]) {}

  /** Server keys ("<kind>:<serverId>") this book has read. */
  get servers(): string[] { return this.order.slice(); }

  get isEmpty(): boolean { return this.order.every((k) => this.byServer[k].length === 0); }

  /** Every favorite copy (server order of the book, then the server's own order). */
  get items(): MediaItem[] { return ([] as MediaItem[]).concat(...this.order.map((k) => this.byServer[k])); }

  private idx: { keys: Record<string, true>; ids: Record<string, true>; ty: Record<string, MediaItem[]> } | null = null;
  private index() {
    if (this.idx) return this.idx;
    const keys: Record<string, true> = {}, ids: Record<string, true> = {}, ty: Record<string, MediaItem[]> = {};
    for (const i of this.items) {
      keys[i.key] = true;
      for (const k of idKeys(i)) ids[k] = true;
      const t = titleYearKey(i);
      if (t) (ty[t] || (ty[t] = [])).push(i);
    }
    return (this.idx = { keys, ids, ty });
  }

  private with(key: string, list: MediaItem[]): FavoritesBook {
    const map: Record<string, MediaItem[]> = {};
    for (const k of this.order) map[k] = this.byServer[k];
    map[key] = list;
    return new FavoritesBook(map, this.order.indexOf(key) >= 0 ? this.order : this.order.concat(key));
  }

  /** [server]'s favorites replaced by [items] (movies + shows only, one per id). */
  withServer(server: string, items: MediaItem[]): FavoritesBook {
    const seen: Record<string, true> = {};
    return this.with(server, items.filter((i) => favoritable(i.type) && !seen[i.key] && (seen[i.key] = true)));
  }

  /** Only the servers in [servers] (a server switched off, signed out or hidden is dropped). */
  only(servers: string[]): FavoritesBook {
    if (this.order.every((k) => servers.indexOf(k) >= 0)) return this;
    const keep = this.order.filter((k) => servers.indexOf(k) >= 0);
    const map: Record<string, MediaItem[]> = {};
    for (const k of keep) map[k] = this.byServer[k];
    return new FavoritesBook(map, keep);
  }

  /** [item] (one server's copy) added to / removed from its server's favorites; removing drops that server's entries of the title. */
  set(item: MediaItem, on: boolean): FavoritesBook {
    if (!favoritable(item.type)) return this;
    const k = serverOf(item);
    const list = this.byServer[k] || [];
    if (on) return list.some((x) => x.key === item.key) ? this : this.with(k, [item].concat(list));
    const kept = list.filter((x) => !sameOnServer(x, item));
    return kept.length === list.length ? this : this.with(k, kept);
  }

  /** Is [item]'s server's own copy in the book (a write's previous state, for rollback). */
  has(item: MediaItem): boolean { return (this.byServer[serverOf(item)] || []).some((x) => sameOnServer(x, item)); }

  /** A favorite on any server of the book (this copy, any of its versions, or the same title elsewhere). */
  isFavorite(item: MediaItem): boolean {
    if (this.isEmpty) return false;
    const versions = item.versions && item.versions.length ? item.versions : [item];
    return versions.some((v) => this.isFavoriteCopy(v));
  }

  private isFavoriteCopy(item: MediaItem): boolean {
    if (!favoritable(item.type)) return false;
    const ix = this.index();
    if (ix.keys[item.key]) return true;
    if (idKeys(item).some((k) => !!ix.ids[k])) return true;
    const t = titleYearKey(item);
    return !!t && (ix.ty[t] || []).some((x) => sameTitle(x, item));
  }

  /** The book's entries that are [item]'s title (on any server) — what a removal must clear. */
  entriesFor(item: MediaItem): MediaItem[] {
    return this.items.filter((x) => x.key === item.key || sameTitle(x, item) || (serverOf(x) === serverOf(item) && sameOnServer(x, item)));
  }

  /**
   * The Favorites screen: every favorite merged across servers (one card per title), A–Z by the
   * browse key (sort title else title, a leading article dropped), then year (no server records when a title became a favorite).
   */
  titles(): MediaItem[] {
    const items = stableSort(this.items, (a, b) => ORDER.indexOf(a.kind) - ORDER.indexOf(b.kind));
    const year = (i: MediaItem) => (i.year == null ? Number.MAX_VALUE : i.year);
    return stableSort(mergeTitles(items), (a, b) => {
      const x = sortKey(a), y = sortKey(b);
      return x < y ? -1 : x > y ? 1 : year(a) - year(b);
    });
  }
}

/** FavoritesPlan.sorted: the Favorites grid in [sort] order (the browse comparator on each card; stable). Default A–Z. */
export function sortFavorites(titles: MediaItem[], sort: BrowseSort = "title"): MediaItem[] {
  return stableSort(titles, comparator(sort));
}
