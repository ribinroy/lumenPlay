/**
 * Plex: PIN sign-in at plex.tv/link, server discovery, Home rows and direct-play URLs, and the
 * writes: progress reports (/:/timeline) and watched / unwatched (/:/scrobble, /:/unscrobble) —
 * Android's PlexWrites / PlexReporter — plus Identify / Refresh metadata / Unmatch (api/plexMatch.ts).
 */
import { plexAudioStreams } from "../audioTracks";
import { ultraBlurList } from "../ambientHints";
import { allPages, CHILDREN_PAGE, cleartextAllowed, HttpError, json, MAX_CHILDREN, qs, request } from "../http";
import { SHELF_SEASON_PAGE, shelfNextSeasonNeed, shelfSeasonStart } from "../episodeShelf";
import type { MediaInfo, MediaItem, MediaType, Person, ServerAudio, ServerSubtitle } from "../model";
import { asExtra, plexExtraKind, type Extra } from "../extras";
import type { PlexConfig } from "../store";
import type { PlayMethod, ReportEvent, StreamOptions } from "./server";
import { finished, plexState } from "../policies";
import type { BrowseSort, Library, Page } from "../browse";
import { allRows, FilteredPages, filtersKey, isWatchedTitle, matchesFilters, plexFilterParams, ratingsFor, type BrowseMore } from "../libraryFilters";
import type { PersonRef, SearchHits } from "../search";
import type { PersonDetails } from "../person";
import type { Identity } from "./jellyfin";
import type { MediaServerApi } from "./server";
import { idRecord, plexGuidIds } from "../providerIds";
import {
  distinctResults, nothingFoundError, parsePlexSubtitleSearch, plexSearchLanguages, rankRemoteSubtitles, serverSubtitlesError,
  ServerSubtitlesError, type OnlineSubtitle,
} from "../serverSubtitles";
import { LOGO_MAX_H, LOGO_MAX_W, plexLogo } from "../titleLogo";
import { WATCHLIST_SERVER, type WatchlistEntry } from "../library";
import { plexChapters, type Chapter } from "../chapters";
import { plexTrickplay, type ThumbSource, type TrickplayInfo } from "../trickplay";
import { sameCut } from "../playableFiles";
import { firstEpisode, nextInSeason, plexMarkers, plexNextSeasonKey, type Marker } from "../skip";

const PLEX_TV = "https://plex.tv";
const DISCOVER = "https://discover.provider.plex.tv";
export const LINK_URL = "plex.tv/link";

export function plexHeaders(id: Identity, token?: string): Record<string, string> {
  const h: Record<string, string> = {
    Accept: "application/json",
    "X-Plex-Product": id.product,
    "X-Plex-Version": id.version,
    "X-Plex-Client-Identifier": id.deviceId,
    "X-Plex-Platform": "Web",
    "X-Plex-Device": id.deviceName,
    "X-Plex-Device-Name": id.deviceName,
  };
  if (token) h["X-Plex-Token"] = token;
  return h;
}

export interface Pin { id: number; code: string; expiresAt: number }

/** POST /api/v2/pins → a short 4-character code the user enters at plex.tv/link. */
export async function createPin(id: Identity): Promise<Pin> {
  const o = await json<Record<string, unknown>>(`${PLEX_TV}/api/v2/pins`, { method: "POST", headers: plexHeaders(id) });
  const expires = o.expiresAt ? Date.parse(String(o.expiresAt)) : Date.now() + 15 * 60_000;
  return { id: Number(o.id), code: String(o.code), expiresAt: isNaN(expires) ? Date.now() + 15 * 60_000 : expires };
}

/** GET /api/v2/pins/{id} → the account token once the user linked the code, else null. */
export async function pinToken(id: Identity, pinId: number): Promise<string | null> {
  const o = await json<Record<string, unknown>>(`${PLEX_TV}/api/v2/pins/${encodeURIComponent(pinId)}`, { headers: plexHeaders(id) });
  return o.authToken ? String(o.authToken) : null;
}

export interface PlexServerChoice { name: string; machineId: string; token: string; uris: string[] }

/** plex.tv resources → owned servers with their connection URIs (LAN first, relay last). Pure parse is tested. */
export function parseResources(list: unknown): PlexServerChoice[] {
  if (!Array.isArray(list)) return [];
  const out: PlexServerChoice[] = [];
  for (const r of list as Record<string, unknown>[]) {
    const provides = String(r.provides ?? "");
    if (!provides.split(",").includes("server")) continue;
    const conns = ((r.connections ?? []) as Record<string, unknown>[]).slice().sort((a, b) => rank(a) - rank(b));
    const uris = conns.map((c) => String(c.uri ?? "")).filter(Boolean);
    if (!uris.length) continue;
    out.push({ name: String(r.name ?? "Plex"), machineId: String(r.clientIdentifier ?? ""), token: String(r.accessToken ?? ""), uris });
  }
  return out;
}

function rank(c: Record<string, unknown>): number {
  if (c.relay) return 3;
  if (c.local) return 0;
  return 1;
}

export async function servers(id: Identity, accountToken: string): Promise<PlexServerChoice[]> {
  const list = await json(`${PLEX_TV}/api/v2/resources${qs({ includeHttps: 1, includeRelay: 1 })}`, { headers: plexHeaders(id, accountToken) });
  return parseResources(list);
}

/**
 * The first URI that answers GET /identity with the server token. Plain http ones only on the
 * home network (http.ts cleartextAllowed, Android CleartextGuard): plex.tv also lists a server's
 * public http address, and the token would cross the internet readable.
 */
export async function reachableUri(id: Identity, choice: PlexServerChoice): Promise<string | null> {
  for (const uri of choice.uris) {
    if (!cleartextAllowed(uri)) continue;
    try {
      const res = await request(`${uri}/identity`, { headers: plexHeaders(id, choice.token || undefined), timeoutMs: 4000 });
      if (res.ok) return uri.replace(/\/+$/, "");
    } catch { /* next */ }
  }
  return null;
}

export async function accountName(id: Identity, accountToken: string): Promise<string> {
  try {
    const o = await json<Record<string, unknown>>(`${PLEX_TV}/api/v2/user`, { headers: plexHeaders(id, accountToken) });
    return String(o.friendlyName || o.username || o.title || "Plex user");
  } catch { return "Plex user"; }
}

/** A signed-in Plex server (browsing and playback: GETs). */
/** The `type` filter for a section's /all (1 = movie, 2 = show): with it, PMS lists titles, not collections. */
export function plexTypeFilter(libType?: Library["type"]): Record<string, string> {
  return libType === "movies" ? { type: "1" } : libType === "shows" ? { type: "2" } : {};
}

/**
 * The last [PlexApi.item]'s `primaryExtraKey` (same GET as [PlexApi.trailer]'s first one): Details
 * reads the title, then its trailer, so the second read of the same metadata is skipped. Taken
 * once, and only within [EXTRA_TTL_MS]; otherwise trailer() asks the server as before.
 */
let lastExtra: { base: string; id: string; key: string; at: number } | null = null;
const EXTRA_TTL_MS = 30_000;

export class PlexApi implements MediaServerApi {
  readonly kind = "plex" as const;
  constructor(readonly cfg: PlexConfig, private id: Identity) {}

  private get<T>(path: string, params: Record<string, string | number | boolean | undefined> = {}, timeoutMs?: number): Promise<T> {
    return json<T>(`${this.cfg.baseUrl}${path}${qs(params)}`, { headers: plexHeaders(this.id, this.cfg.token), timeoutMs });
  }

  private items(o: unknown): MediaItem[] {
    const mc = ((o as Record<string, unknown>)?.MediaContainer ?? {}) as Record<string, unknown>;
    const md = (mc.Metadata ?? []) as Record<string, unknown>[];
    return md.map((m) => parseMetadata(m, this.cfg)).filter((x): x is MediaItem => x !== null);
  }

  /** Plex's UltraBlur colours of a library image ("rrggbb" ×4; a GET, nothing written). */
  async ultraBlur(path: string): Promise<string[] | undefined> {
    const o = await this.get<Record<string, unknown>>("/services/ultrablur/colors", { url: path });
    return ultraBlurList(((o?.MediaContainer ?? {}) as Record<string, unknown>).UltraBlurColors);
  }

  async onDeck(size = 24): Promise<MediaItem[]> {
    return this.items(await this.get("/library/onDeck", { includeGuids: 1, "X-Plex-Container-Start": 0, "X-Plex-Container-Size": size }));
  }

  async recentlyAdded(size = 30): Promise<MediaItem[]> {
    return this.items(await this.get("/library/recentlyAdded", { includeGuids: 1, "X-Plex-Container-Start": 0, "X-Plex-Container-Size": size }));
  }

  async item(ratingKey: string): Promise<MediaItem | null> {
    const o = await this.get(`/library/metadata/${encodeURIComponent(ratingKey)}`, { includeGuids: 1 });
    const it = this.items(o)[0] ?? null;
    lastExtra = it ? { base: this.cfg.baseUrl, id: it.id, key: primaryExtraKey(o), at: Date.now() } : null;
    return it;
  }

  /** GET /library/metadata/{id,id,…} → the titles with every file's streams (HDR, audio), which listings leave out. */
  async files(ids: string[]): Promise<MediaItem[]> {
    const parts: string[][] = [];
    for (let i = 0; i < ids.length; i += 20) parts.push(ids.slice(i, i + 20));
    const got = await Promise.all(parts.map((p) => this.get(`/library/metadata/${p.map(encodeURIComponent).join(",")}`, { includeGuids: 1 }).then((o) => this.items(o))));
    return ([] as MediaItem[]).concat(...got);
  }

  /**
   * GET /library/metadata/{id}/similar → PMS's "more like this" (titles of the user's own
   * libraries, with Guids for cross-server merging); movies / shows only. Some PMS versions
   * answer 404 or nothing: the caller treats a failure as "none" (similar.ts).
   */
  async similar(item: MediaItem, limit = 24): Promise<MediaItem[]> {
    const n = Math.max(1, Math.min(100, limit));
    const list = this.items(await this.get(`/library/metadata/${encodeURIComponent(item.id)}/similar`, { includeGuids: 1, count: n, "X-Plex-Container-Start": 0, "X-Plex-Container-Size": n }));
    return list.filter((i) => i.type === "movie" || i.type === "show");
  }

  /**
   * The title's trailer (its `primaryExtraKey` extra, as Android PlexParser.trailerId; else its
   * first trailer extra — extraType 1, e.g. a local `-trailer` file — as PlexLibrarySource.trailer),
   * playable like a movie (type "other"); null = none.
   */
  async trailer(item: MediaItem): Promise<MediaItem | null> {
    const memo = lastExtra;
    lastExtra = null;
    const key = memo && memo.base === this.cfg.baseUrl && memo.id === item.id && Date.now() - memo.at < EXTRA_TTL_MS ? memo.key
      : primaryExtraKey(await this.get<Record<string, unknown>>(`/library/metadata/${encodeURIComponent(item.id)}`));
    let id = key.slice(key.lastIndexOf("/") + 1);
    if (!id) {
      const e = await this.get<Record<string, unknown>>(`/library/metadata/${encodeURIComponent(item.id)}/extras`);
      const extras = (((e.MediaContainer ?? {}) as Record<string, unknown>).Metadata ?? []) as Record<string, unknown>[];
      const t = extras.find((x) => Number(x.extraType) === 1 || x.subtype === "trailer");
      id = t && t.ratingKey != null ? String(t.ratingKey) : "";
    }
    if (!id) return null;
    const x = await this.get<Record<string, unknown>>(`/library/metadata/${encodeURIComponent(id)}`);
    const t = (((x.MediaContainer ?? {}) as Record<string, unknown>).Metadata ?? []) as Record<string, unknown>[];
    const it = t[0] ? parseMetadata({ ...t[0], type: "movie" }, this.cfg) : null;
    return it ? { ...it, type: "other" } : null;
  }

  /** GET /library/metadata/{id}/extras → everything PMS keeps with the title, in its order; entries without a file are dropped. */
  async extras(item: MediaItem): Promise<Extra[]> {
    const o = await this.get<Record<string, unknown>>(`/library/metadata/${encodeURIComponent(item.id)}/extras`);
    const list = (((o.MediaContainer ?? {}) as Record<string, unknown>).Metadata ?? []) as Record<string, unknown>[];
    const out: Extra[] = [];
    for (const x of list) {
      const it = parseMetadata({ ...x, type: "movie" }, this.cfg);
      if (it && it.partKey) out.push(asExtra(it, plexExtraKind(x.subtype, x.extraType), item));
    }
    return out;
  }

  /** A show (or season): its first unwatched episode (else the first one). */
  async firstEpisode(show: MediaItem): Promise<MediaItem | null> {
    const eps = await this.episodes(show);
    return eps.find((e) => !e.played) ?? eps[0] ?? null;
  }

  /** Every episode of a show (Details' episodes row), read in pages (a long show at once is over the body cap). */
  async episodes(show: MediaItem): Promise<MediaItem[]> {
    const path = `/library/metadata/${encodeURIComponent(show.id)}/allLeaves`;
    return allPages(CHILDREN_PAGE, MAX_CHILDREN, (start, size) => this.listPage(path, start, size));
  }

  /** One page of a metadata listing (X-Plex-Container-Start / Size) and where the listing ends. */
  private async listPage(path: string, start: number, size: number): Promise<{ items: MediaItem[]; start: number; total: number; scanned: number }> {
    const o = await this.get<Record<string, unknown>>(path, {
      includeGuids: 1, "X-Plex-Container-Start": Math.max(0, start), "X-Plex-Container-Size": Math.max(1, Math.min(CHILDREN_PAGE, size)),
    });
    const mc = (o.MediaContainer ?? {}) as Record<string, unknown>;
    const items = this.items(o);
    const scanned = ((mc.Metadata ?? []) as unknown[]).length;
    const at = typeof mc.offset === "number" ? mc.offset : start;
    return { items, start: at, total: Number(mc.totalSize ?? at + scanned), scanned };
  }

  /**
   * The episodes around [ep] for the player's episode shelf (PlexPlaybackApi.episodes): a page of
   * its season from shelfSeasonStart, plus the next season's first ones when the season ends before
   * the row is full. Never the whole show — a 700-episode one at once is over the body cap.
   */
  async shelfEpisodes(ep: MediaItem): Promise<MediaItem[]> {
    const show = ep.seriesId;
    if (!ep.seasonId) return show ? (await this.listPage(`/library/metadata/${encodeURIComponent(show)}/allLeaves`, 0, SHELF_SEASON_PAGE)).items : [];
    const path = `/library/metadata/${encodeURIComponent(ep.seasonId)}/children`;
    let page = await this.listPage(path, shelfSeasonStart(ep), SHELF_SEASON_PAGE);
    // the guess went past the season's end (numbering that doesn't start at 1): its last page
    if (!page.items.length && page.start > 0 && page.total > 0) page = await this.listPage(path, Math.max(0, page.total - SHELF_SEASON_PAGE), SHELF_SEASON_PAGE);
    const season = page.items.filter((e) => e.type === "episode");
    const need = shelfNextSeasonNeed(season, ep);
    if (!need || !show || ep.season == null || page.start + page.scanned < page.total) return season;
    try {
      const next = (await this.seasons(show)).filter((x) => x.index > (ep.season as number)).sort((a, b) => a.index - b.index)[0];
      if (!next) return season;
      const more = await this.listPage(`/library/metadata/${encodeURIComponent(next.id)}/children`, 0, need);
      return season.concat(more.items.filter((e) => e.type === "episode"));
    } catch { return season; } // the next season failing keeps the season
  }

  // ── Movies / Shows grids, Search (GETs) ──

  /** GET /library/sections → movie / show libraries ([timeoutMs]: Home's, serverOffline HOME_CALL_TIMEOUT_MS). */
  async libraries(timeoutMs?: number): Promise<Library[]> {
    return parseSections(await this.get("/library/sections", {}, timeoutMs), this.cfg);
  }

  /** GET /library/sections/{id}/all, paged, server-side sorted, optional filters. */
  async libraryItems(sectionId: string, start: number, size: number, sort: string | undefined, filters: Record<string, string> = {}): Promise<Page> {
    const o = await this.get<Record<string, unknown>>(`/library/sections/${encodeURIComponent(sectionId)}/all`, {
      // includeCollections=0 (+ the caller's `type`): a section set to "hide items in collections"
      // still lists each film, not one collection card that can't be played
      includeGuids: 1, includeCollections: 0, sort, ...filters,
      "X-Plex-Container-Start": Math.max(0, start), "X-Plex-Container-Size": Math.max(1, Math.min(500, size)),
    });
    const mc = (o.MediaContainer ?? {}) as Record<string, unknown>;
    // a section may list its collections among the titles: grids and rows show titles only
    const items = this.items(o).filter((i) => i.type !== "collection");
    // scanned = rows the server sent, even ones dropped here: the pager advances by it
    const scanned = ((mc.Metadata ?? []) as unknown[]).length;
    return { items, total: Number(mc.totalSize ?? mc.size ?? start + scanned), scanned };
  }

  /**
   * [size] titles of a section in random order: `sort=random` (what Plex's own random lists and
   * smart filters use; not in its API docs), from a random [start] — should a server not know the
   * sort, the batches still come from all over the library.
   */
  randomItems(lib: Library, size: number, start: number): Promise<Page> {
    return this.libraryItems(lib.id, start, size, "random", plexTypeFilter(lib.type));
  }

  private genreKeys: Record<string, Record<string, string>> = {};

  /** GET /library/sections/{id}/genre → genre title → filter key (PMS filters by key, not name). */
  async genreMap(sectionId: string): Promise<Record<string, string>> {
    if (!this.genreKeys[sectionId]) this.genreKeys[sectionId] = parsePlexGenres(await this.get(`/library/sections/${encodeURIComponent(sectionId)}/genre`));
    return this.genreKeys[sectionId];
  }

  async genres(sectionId: string): Promise<string[]> { return Object.keys(await this.genreMap(sectionId)); }

  /** One grid page: a genre the section doesn't have → nothing (not "everything"). */
  async browse(sectionId: string, sort: BrowseSort, genre: string | null, start: number, size: number, libType?: Library["type"], more?: BrowseMore): Promise<Page> {
    const f = more ? more.filters : {};
    let filters: Record<string, string> = { ...plexTypeFilter(libType), ...plexFilterParams(f, libType === "shows") };
    if (f.maxAge != null) {
      const labels = ratingsFor(f, this.ratingLabels[sectionId] ?? (this.ratingLabels[sectionId] = parsePlexFilterTitles(await this.get(`/library/sections/${encodeURIComponent(sectionId)}/contentRating`))));
      if (!labels.length) return { items: [], total: 0 };
      filters.contentRating = labels.join(",");
    }
    if (genre) {
      const keys = await this.genreMap(sectionId);
      const k = Object.keys(keys).filter((t) => t.toLowerCase() === genre.toLowerCase())[0];
      if (!k) return { items: [], total: 0 };
      filters = { ...filters, genre: keys[k] };
    }
    const letter = more && sort === "title" ? more.letter : null;
    // (4K / HDR are the server's word: its listing doesn't say them)
    return this.pages.page([sectionId, genre, filtersKey(f), letter].join("|"), letter, start, size, (i) => matchesFilters(f, i, false),
      (s, n) => this.libraryItems(sectionId, s, n, PLEX_SORT[sort], filters));
  }
  /** Section → the age ratings its titles carry. */
  private ratingLabels: Record<string, string[]> = {};
  private pages = new FilteredPages();

  /** Every title of a section that is watched here (LibraryPager's `watched`). Shows have no such filter: all are read, the watched ones kept. */
  async watchedTitles(lib: Library): Promise<MediaItem[]> {
    const filters: Record<string, string> = { ...plexTypeFilter(lib.type) };
    if (lib.type !== "shows") filters.unwatched = "0";
    return (await allRows((s, n) => this.libraryItems(lib.id, s, n, "titleSort", filters))).filter(isWatchedTitle);
  }

  /** GET /hubs/search → movies, shows, episodes and people (actor / director hubs). */
  async search(query: string, limit = 20): Promise<SearchHits> {
    return parseSearchHubs(await this.get("/hubs/search", {
      query, limit: Math.max(1, Math.min(100, limit)), includeGuids: 1, includeCollections: 0, includeExternalMedia: 0,
    }), this.cfg);
  }

  /**
   * A person's titles, newest first: `actor=` / `director=` / `writer=` <tag id> on their
   * section, or (none: a Details cast entry / the person page) on every movie + show section —
   * tag ids are library-wide. One section failing doesn't hide the others; all failing throws.
   */
  async personTitles(ref: PersonRef): Promise<MediaItem[]> {
    const role = ref.role === "director" || ref.role === "writer" ? ref.role : "actor";
    const sections = ref.sectionId ? [ref.sectionId]
      : (await this.libraries()).filter((l) => l.type === "movies" || l.type === "shows").map((l) => l.id);
    const got = await Promise.all(sections.map((s) =>
      this.libraryItems(s, 0, 100, "originallyAvailableAt:desc", { [role]: ref.id }).then((p) => p.items, () => null)));
    if (got.length && got.every((g) => g === null)) throw new Error("personTitles: every section failed");
    return ([] as MediaItem[]).concat(...got.map((g) => g ?? []));
  }

  /** People named like [name] (the person page's cross-server match): /hubs/search's people. */
  async findPeople(name: string): Promise<PersonRef[]> {
    return (await this.search(name, 10)).people;
  }

  /** Plex servers have no person endpoint (bio, dates): the other servers fill the page. */
  personDetails(): Promise<PersonDetails | null> { return Promise.resolve(null); }

  // ── Home rows: collections, Watchlist matching, Up Next follow-ups (GETs) ──

  /** GET /library/metadata/{id}/children → a show's seasons, a season's episodes (in pages: a long season at once is over the body cap). */
  async children(id: string): Promise<MediaItem[]> {
    const path = `/library/metadata/${encodeURIComponent(id)}/children`;
    return allPages(CHILDREN_PAGE, MAX_CHILDREN, (start, size) => this.listPage(path, start, size));
  }

  /** A show's seasons (id + number), from GET /library/metadata/{id}/children. */
  async seasons(showId: string): Promise<Array<{ id: string; index: number }>> {
    return parsePlexSeasons(await this.get(`/library/metadata/${encodeURIComponent(showId)}/children`));
  }

  /** GET /library/sections/{id}/collections → the section's collections. */
  async collections(sectionId: string, size = 60): Promise<MediaItem[]> {
    return this.items(await this.get(`/library/sections/${encodeURIComponent(sectionId)}/collections`, { "X-Plex-Container-Start": 0, "X-Plex-Container-Size": Math.max(1, Math.min(200, size)) }))
      .filter((i) => i.type === "collection");
  }

  /** GET /library/collections/{id}/children → a collection's movies + shows. */
  async collectionItems(id: string, size = 200): Promise<MediaItem[]> {
    return this.items(await this.get(`/library/collections/${encodeURIComponent(id)}/children`, { includeGuids: 1, "X-Plex-Container-Start": 0, "X-Plex-Container-Size": Math.max(1, Math.min(500, size)) }))
      .filter((i) => i.type === "movie" || i.type === "show");
  }

  /** GET /library/all?guid=a,b,… → this server's titles carrying any of the Plex GUIDs (Watchlist → playable). */
  async byGuids(guids: string[]): Promise<MediaItem[]> {
    if (!guids.length) return [];
    return this.items(await this.get("/library/all", { guid: guids.join(","), includeGuids: 1 }));
  }

  /** The plex.tv account token (Watchlist): the sign-in's account token, else the server token. */
  get accountToken(): string { return this.cfg.accountToken || this.cfg.token; }

  /**
   * The signed-in account's Plex Watchlist (discover.provider.plex.tv, one GET). Written only by
   * the ♡ toggle ([setWatchlisted]): Plex has no server-side favorite, the Watchlist stands in.
   */
  async watchlist(size = 60): Promise<WatchlistEntry[]> {
    const url = `${DISCOVER}/library/sections/watchlist/all${qs({ includeGuids: 1, "X-Plex-Container-Start": 0, "X-Plex-Container-Size": Math.max(1, Math.min(200, size)) })}`;
    return parseWatchlist(await json(url, { headers: plexHeaders(this.id, this.accountToken) }));
  }

  /**
   * The player's extras (GET): chapters (scrubber marks + names), the Part's BIF previews, the
   * intro / credits markers and (episodes) the season's ratingKey for the next-episode lookup.
   */
  async playbackExtras(item: MediaItem): Promise<{ chapters: Chapter[]; trickplay: TrickplayInfo | null; markers: Marker[]; seasonId?: string }> {
    const o = await this.get<Record<string, unknown>>(`/library/metadata/${encodeURIComponent(item.id)}`, { includeChapters: 1, includeMarkers: 1 });
    const mc = ((o as Record<string, unknown>)?.MediaContainer ?? {}) as Record<string, unknown>;
    const m = ((mc.Metadata ?? []) as Record<string, unknown>[])[0];
    if (!m) return { chapters: [], trickplay: null, markers: [] };
    const all = (m.Media ?? []) as Record<string, unknown>[];
    const media = all[item.mediaIndex ?? 0] ?? all[0];
    const part = media ? ((media.Part ?? []) as Record<string, unknown>[])[0] : undefined;
    const same = !media || media === all[0] || sameCut(Number(all[0].duration) || undefined, Number(media.duration) || undefined); // chapters and markers are the title's first file's
    const dur = item.durationMs ?? (typeof m.duration === "number" ? m.duration : undefined);
    const seasonId = m.parentRatingKey != null ? String(m.parentRatingKey) : undefined;
    return { chapters: same ? plexChapters(m, dur) : [], trickplay: plexTrickplay(part), markers: same ? plexMarkers(m) : [], seasonId };
  }

  async following(ep: MediaItem, seasonId?: string): Promise<MediaItem[]> {
    const n = await this.nextEpisode(ep, seasonId);
    return n ? [n] : [];
  }

  /** The episode after [ep] in its season, else the first of the next season (GETs only). */
  async nextEpisode(ep: MediaItem, seasonId?: string): Promise<MediaItem | null> {
    if (ep.type !== "episode" || ep.episode == null) return null;
    let season = seasonId;
    if (!season) {
      const o = await this.get<Record<string, unknown>>(`/library/metadata/${encodeURIComponent(ep.id)}`);
      const mc = (o.MediaContainer ?? {}) as Record<string, unknown>;
      const m = ((mc.Metadata ?? []) as Record<string, unknown>[])[0];
      season = m && m.parentRatingKey != null ? String(m.parentRatingKey) : undefined;
    }
    if (!season) return null;
    const same = nextInSeason(await this.children(season), ep.episode);
    if (same || !ep.seriesId || ep.season == null) return same;
    const nextSeason = plexNextSeasonKey(await this.get(`/library/metadata/${encodeURIComponent(ep.seriesId)}/children`), ep.season);
    return nextSeason ? firstEpisode(this.items(await this.get(`/library/metadata/${nextSeason}/children`))) : null;
  }

  /** Direct play: the part file itself (token in the query: <video> can't send headers). */

  /** Where previews come from (token in the query). */
  thumbSource(): ThumbSource { return { baseUrl: this.cfg.baseUrl, tokenParam: "X-Plex-Token", token: this.cfg.token }; }

  directUrl(item: MediaItem): string | null {
    if (!item.partKey) return null;
    return `${this.cfg.baseUrl}${item.partKey}${qs({ "X-Plex-Token": this.cfg.token })}`;
  }

  /**
   * An external text subtitle file (`/library/streams/{id}`, as Android PlexStreams.externalSubtitle).
   * Subtitles inside the file have no such route Plex reliably serves: null, so they are burned in
   * (Android does the same for Plex conversions).
   */
  subtitleUrl(_item: MediaItem, sub: ServerSubtitle): string | null {
    if (!sub.external || !sub.path || !isPlexTextSubtitle(sub.codec)) return null;
    return `${this.cfg.baseUrl}${sub.path}${qs({ "X-Plex-Token": this.cfg.token })}`;
  }

  /** Fallback: Plex's HLS transcode (a GET; nothing is written to the library). */
  hlsUrl(item: MediaItem, session: string, opts: StreamOptions = {}): string {
    return `${this.cfg.baseUrl}/video/:/transcode/universal/start.m3u8${qs({
      path: `/library/metadata/${item.id}`,
      protocol: "hls",
      directPlay: 0,
      directStream: opts.directStream === false ? 0 : 1, // Settings → Direct stream
      audioStreamID: opts.audioStream,
      subtitleStreamID: opts.burnSubtitle,
      subtitles: opts.burnSubtitle !== undefined ? "burn" : undefined, // Subtitles → Burn in
      fastSeek: 1,
      mediaIndex: item.mediaIndex ?? 0, // the chosen version
      partIndex: 0,
      session,
      "X-Plex-Client-Identifier": this.id.deviceId,
      "X-Plex-Product": this.id.product,
      "X-Plex-Platform": "Web",
      "X-Plex-Token": this.cfg.token,
    })}`;
  }

  /**
   * End the HLS transcode [hlsUrl] started for [session] (the player closed): session cleanup
   * on the server, sent whatever Sync progress says.
   */
  async stopTranscode(session: string): Promise<void> {
    await request(`${this.cfg.baseUrl}/video/:/transcode/universal/stop${qs({ session, "X-Plex-Token": this.cfg.token })}`,
      { headers: plexHeaders(this.id, this.cfg.token), keepalive: true }).catch(() => undefined);
  }

  /** Titles this instance scrobbled at a finished stop (once per title, as PlexReporter). */
  private scrobbled: Record<string, true> = {};

  /**
   * Progress reports (only when Settings → Sync progress is on) — PlexReporter: GET /:/timeline
   * with ratingKey, key, state (plexState), time and duration; a stop past the finished
   * threshold (90 %) also scrobbles the title, once. Never throws: a failure (a server or a
   * browser that refuses the call) is logged and playback goes on.
   */
  async report(event: ReportEvent, item: MediaItem, positionMs: number, paused: boolean, _session: string, _method: PlayMethod, keepalive = false): Promise<void> {
    const params: Record<string, string | number> = {
      ratingKey: item.id, key: `/library/metadata/${item.id}`, state: plexState(event, paused), time: Math.max(0, Math.round(positionMs)),
    };
    if (item.durationMs && item.durationMs > 0) params.duration = Math.round(item.durationMs);
    await request(`${this.cfg.baseUrl}/:/timeline${qs(params)}`, { headers: plexHeaders(this.id, this.cfg.token), keepalive })
      .then((r) => { if (!r.ok) warn(`timeline ${event}: HTTP ${r.status}`); }, (e) => warn(`timeline ${event}`, e));
    if (event === "stop" && finished(positionMs, item.durationMs) && !this.scrobbled[item.id]) {
      this.scrobbled[item.id] = true;
      await this.setPlayed(item.id, true, keepalive).catch((e) => { delete this.scrobbled[item.id]; warn("scrobble", e); });
    }
  }

  /**
   * The ♡ toggle on Plex: PUT {discover}/actions/addToWatchlist (removeFromWatchlist)?ratingKey=…
   * with the plex.tv account token in the header; [ratingKey] = the last segment of the title's
   * `plex://` GUID (favorites.ts plexRatingKey). Only while "Use favorites" is on.
   */
  async setWatchlisted(ratingKey: string, on: boolean): Promise<void> {
    const res = await request(`${DISCOVER}/actions/${on ? "addToWatchlist" : "removeFromWatchlist"}${qs({ ratingKey })}`,
      { method: "PUT", headers: plexHeaders(this.id, this.accountToken) });
    if (!res.ok) throw new HttpError(res.status, `HTTP ${res.status}`);
  }

  /** The Watchlist titles this server has (by `plex://` GUID), Watchlist order: Plex's favorites. */
  async favorites(size = 200): Promise<MediaItem[]> {
    const entries = await this.watchlist(size);
    const guids = entries.map((e) => e.guid).filter((g, i, a): g is string => !!g && a.indexOf(g) === i);
    const local: MediaItem[] = [];
    for (let i = 0; i < guids.length; i += 20) local.push(...await this.byGuids(guids.slice(i, i + 20)));
    const out: MediaItem[] = [];
    for (const g of guids) {
      const hit = local.filter((m) => m.plexGuid === g && (m.type === "movie" || m.type === "show"))[0];
      if (hit && !out.some((o) => o.key === hit.key)) out.push(hit);
    }
    return out;
  }

  // ── subtitles through the server (serverSubtitles.ts; Android core ServerSubtitles) ─────────

  /**
   * Plex's on-demand subtitle search in [languages] (GET /library/metadata/{id}/subtitles, as Plex
   * Web / python-plexapi searchSubtitles; ISO 639-1 codes), best first. Throws [ServerSubtitlesError].
   */
  async remoteSubtitles(item: MediaItem, languages: string[]): Promise<OnlineSubtitle[]> {
    const name = this.cfg.serverName || "The server";
    let found: OnlineSubtitle[] = [];
    let failure: ServerSubtitlesError | undefined;
    for (const lang of plexSearchLanguages(languages)) {
      try {
        const o = await this.get<unknown>(`/library/metadata/${encodeURIComponent(item.id)}/subtitles`, { language: lang, hearingImpaired: 0, forced: 0 }, 30_000);
        found = found.concat(parsePlexSubtitleSearch(o));
      } catch (e) {
        const err = serverSubtitlesError(e instanceof HttpError ? e.status : 0, name, "plex");
        if (err.reason === "NO_PERMISSION") throw err; // the other languages would be refused too
        failure = failure ?? err;
      }
    }
    if (!found.length) throw failure ?? nothingFoundError("plex", name, languages);
    return rankRemoteSubtitles(distinctResults(found), languages);
  }

  /** Plex downloads result [key] for [item] (PUT …/subtitles?key=, asynchronous): an external stream of the item from then on. */
  async downloadRemoteSubtitle(item: MediaItem, key: string): Promise<void> {
    const res = await request(`${this.cfg.baseUrl}/library/metadata/${encodeURIComponent(item.id)}/subtitles${qs({ key })}`,
      { method: "PUT", headers: plexHeaders(this.id, this.cfg.token), timeoutMs: 60_000 }).catch(() => null);
    if (!res || !res.ok) throw serverSubtitlesError(res ? res.status : 0, this.cfg.serverName || "The server", "plex");
  }

  /** [item]'s subtitle streams as Plex lists them now (its part: after a download, on open). */
  async subtitleStreams(item: MediaItem): Promise<ServerSubtitle[]> {
    return plexPartSubtitles(await this.get<unknown>(`/library/metadata/${encodeURIComponent(item.id)}`), item.partKey);
  }

  /** Mark watched / unwatched (card menu, a finished stop): GET /:/scrobble or /:/unscrobble (a show covers its episodes). */
  async setPlayed(ratingKey: string, played: boolean, keepalive = false): Promise<void> {
    const res = await request(`${this.cfg.baseUrl}/:/${played ? "scrobble" : "unscrobble"}${qs({ key: ratingKey, identifier: LIBRARY_IDENTIFIER })}`,
      { headers: plexHeaders(this.id, this.cfg.token), keepalive });
    if (!res.ok) throw new HttpError(res.status, `HTTP ${res.status}`);
  }
}

/** The library's identifier for /:/scrobble and /:/unscrobble. */
export const LIBRARY_IDENTIFIER = "com.plexapp.plugins.library";

/** A failed progress / watched write: logged, never shown (playback doesn't depend on it). */
function warn(what: string, e?: unknown): void {
  if (typeof console !== "undefined") console.warn(`[LumenPlay] Plex ${what} failed`, e ?? "");
}

const PLEX_SORT: Record<BrowseSort, string> = {
  added: "addedAt:desc", title: "titleSort", year: "originallyAvailableAt:desc", rating: "audienceRating:desc", lastPlayed: "lastViewedAt:desc",
};

/** /library/sections → libraries. Pure: unit-tested. */
export function parseSections(o: unknown, cfg: Pick<PlexConfig, "machineId" | "serverName">): Library[] {
  const mc = ((o as Record<string, unknown>)?.MediaContainer ?? {}) as Record<string, unknown>;
  return ((mc.Directory ?? []) as Record<string, unknown>[]).filter((d) => d.key != null).map((d) => ({
    kind: "plex" as const, serverId: cfg.machineId, serverName: cfg.serverName, id: String(d.key), title: String(d.title ?? d.key),
    type: d.type === "movie" ? "movies" as const : d.type === "show" ? "shows" as const : "other" as const,
  }));
}

/** A section's filter values by name ("PG-13", "gb/12A"). */
export function parsePlexFilterTitles(body: unknown): string[] {
  const mc = ((body as Record<string, unknown>).MediaContainer ?? {}) as Record<string, unknown>;
  return ((mc.Directory ?? []) as Record<string, unknown>[]).map((d) => String(d.title ?? "").trim()).filter(Boolean);
}

/** /library/sections/{id}/genre → genre title → filter key (a bare tag id). Pure: unit-tested. */
export function parsePlexGenres(o: unknown): Record<string, string> {
  const mc = ((o as Record<string, unknown>)?.MediaContainer ?? {}) as Record<string, unknown>;
  const out: Record<string, string> = {};
  for (const d of (mc.Directory ?? []) as Record<string, unknown>[]) {
    const title = String(d.title ?? "").trim();
    if (!title) continue;
    const key = /^\d+$/.test(String(d.key ?? "")) ? String(d.key) : (/genre=(\d+)/.exec(String(d.fastKey ?? "")) ?? [])[1];
    if (key && !(title in out)) out[title] = key;
  }
  return out;
}

/** /hubs/search → items (movie / show / episode hubs) + people (actor / director hubs). Pure: unit-tested. */
export function parseSearchHubs(o: unknown, cfg: Pick<PlexConfig, "baseUrl" | "token" | "machineId" | "serverName">): SearchHits {
  const mc = ((o as Record<string, unknown>)?.MediaContainer ?? {}) as Record<string, unknown>;
  const items: MediaItem[] = [];
  const people: PersonRef[] = [];
  for (const hub of (mc.Hub ?? []) as Record<string, unknown>[]) {
    const type = String(hub.type ?? "");
    if (type === "movie" || type === "show" || type === "episode") {
      for (const m of (hub.Metadata ?? []) as Record<string, unknown>[]) { const it = parseMetadata(m, cfg); if (it) items.push(it); }
    } else if (type === "actor" || type === "director") {
      for (const d of (hub.Directory ?? []) as Record<string, unknown>[]) {
        const id = String(d.id ?? "");
        const name = d.tag as string | undefined;
        if (!/^\d+$/.test(id) || !name) continue;
        const thumb = typeof d.thumb === "string" && d.thumb.indexOf("https://") === 0 ? d.thumb : undefined;
        const section = /^\d+$/.test(String(d.librarySectionID ?? "")) ? String(d.librarySectionID) : undefined;
        people.push({ kind: "plex", serverId: cfg.machineId, id, name, photo: thumb, sectionId: section, role: type });
      }
    }
  }
  return { items, people };
}

/** Plex Metadata → MediaItem. Pure: unit-tested. */
export function parseMetadata(m: Record<string, unknown>, cfg: Pick<PlexConfig, "baseUrl" | "token" | "machineId" | "serverName">): MediaItem | null {
  const id = m.ratingKey as string | undefined;
  if (!id) return null;
  const t = String(m.type ?? "");
  const type: MediaType = t === "movie" ? "movie" : t === "episode" ? "episode" : t === "show" ? "show" : t === "season" ? "season" : t === "collection" ? "collection" : "other";
  if (type === "other") return null;
  const photo = (path: unknown, w: number, h: number) =>
    typeof path === "string" && path
      ? `${cfg.baseUrl}/photo/:/transcode${qs({ width: w, height: h, minSize: 1, upscale: 1, url: path, "X-Plex-Token": cfg.token })}`
      : undefined;
  // PlexParser.externalIds: every Guid id + the item's own guid, normalised (providerIds.ts)
  const guids = ((m.Guid ?? []) as Record<string, unknown>[]).map((g) => String(g.id ?? ""));
  if (typeof m.guid === "string") guids.push(m.guid);
  const providers = idRecord(plexGuidIds(guids));
  const medias = (m.Media ?? []) as Record<string, unknown>[];
  const files = medias.map((x, i) => ({ mediaIndex: i, partKey: (((x.Part ?? []) as Record<string, unknown>[])[0]?.key as string | undefined) ?? undefined, media: plexMedia(x) }));
  const genres = ((m.Genre ?? []) as Record<string, unknown>[]).map((g) => String(g.tag ?? "")).filter(Boolean);
  const isEp = type === "episode";
  const isSeason = type === "season";
  const posterPath = (isEp ? m.grandparentThumb ?? m.thumb : m.thumb) as string | undefined;
  const logoRef = plexLogo(m);
  return {
    key: `plex:${cfg.machineId}:${id}`,
    kind: "plex",
    serverId: cfg.machineId,
    serverName: cfg.serverName,
    id,
    type: isSeason ? "show" : type,
    title: String((isSeason ? m.parentTitle : m.title) ?? ""),
    seriesTitle: isEp ? (m.grandparentTitle as string | undefined) : undefined,
    seriesId: isEp ? (m.grandparentRatingKey as string | undefined) : undefined,
    seasonId: isEp && m.parentRatingKey != null ? String(m.parentRatingKey) : undefined,
    season: isEp ? (m.parentIndex as number | undefined) : undefined,
    episode: isEp ? (m.index as number | undefined) : undefined,
    year: (m.year as number | undefined) ?? undefined,
    overview: (m.summary as string | undefined) || undefined,
    rating: (m.contentRating as string | undefined) ?? undefined,
    genres: genres.length ? genres : undefined,
    durationMs: (m.duration as number | undefined) ?? undefined,
    positionMs: (m.viewOffset as number | undefined) ?? undefined,
    lastPlayedAt: m.lastViewedAt ? Number(m.lastViewedAt) * 1000 : undefined,
    addedAt: m.addedAt ? Number(m.addedAt) * 1000 : undefined,
    played: Number(m.viewCount ?? 0) > 0 && !m.viewOffset,
    poster: photo(isEp ? m.grandparentThumb ?? m.thumb : m.thumb, 280, 420),
    artPath: typeof posterPath === "string" && posterPath ? posterPath : undefined,
    ultraBlur: ultraBlurList(m.UltraBlurColors),
    thumb: photo(m.thumb, 480, 270),
    backdrop: photo(m.art ?? (isEp ? m.grandparentArt : undefined), 1920, 1080),
    // PNG: the transcoder's default JPEG would flatten the logo's transparency onto black
    logo: logoRef ? `${cfg.baseUrl}/photo/:/transcode${qs({ width: LOGO_MAX_W, height: LOGO_MAX_H, upscale: 1, format: "png", url: logoRef.path, "X-Plex-Token": cfg.token })}` : undefined,
    providerIds: providers,
    releaseDate: typeof m.originallyAvailableAt === "string" ? m.originallyAvailableAt.slice(0, 10) : undefined,
    unwatched: (type === "show" || isSeason) && m.leafCount != null ? Math.max(0, Number(m.leafCount) - Number(m.viewedLeafCount ?? 0)) : undefined,
    started: type === "show" && Number(m.viewedLeafCount ?? 0) > 0 ? true : undefined,
    childCount: type === "collection" && m.childCount != null ? Number(m.childCount) : undefined,
    score: Number(m.audienceRating ?? m.rating ?? 0) > 0 ? Number(m.audienceRating ?? m.rating) : undefined,
    sortTitle: (m.titleSort as string | undefined) || undefined,
    plexGuid: !isSeason && typeof m.guid === "string" && m.guid.indexOf("plex://") === 0 ? m.guid : undefined,
    partKey: files[0]?.partKey,
    media: files[0]?.media,
    files: files.length > 1 ? files : undefined,
    people: plexPeople(m, cfg),
  };
}

/** A Plex `Media` → its file info. Several `Part`s of one Media are one file cut in pieces: one version, all its bytes. */
function plexMedia(media: Record<string, unknown>): MediaInfo {
  const parts = (media.Part ?? []) as Record<string, unknown>[];
  const streams = (parts[0]?.Stream ?? []) as Record<string, unknown>[];
  const video = streams.filter((s) => s.streamType === 1)[0];
  const sound = streams.filter((s) => s.streamType === 2 && s.selected)[0] ?? streams.filter((s) => s.streamType === 2 && s.default)[0] ?? streams.filter((s) => s.streamType === 2)[0];
  const trc = String(video?.colorTrc ?? "").toLowerCase();
  const atmos = !!sound && /atmos/i.test([sound.displayTitle, sound.extendedDisplayTitle, sound.title].join(" "));
  const res = String(media.videoResolution ?? "");
  const channels = Number(media.audioChannels);
  return {
    id: media.id != null ? String(media.id) : undefined,
    name: (media.title as string | undefined) || (parts[0]?.file as string | undefined) || undefined,
    durationMs: Number(media.duration ?? 0) || undefined,
    resolution: res ? (/^4k$/i.test(res) ? "4K" : /^\d+$/.test(res) ? `${res}p` : res.toUpperCase()) : undefined,
    hdr: video ? (video.DOVIPresent === true || video.DOVIPresent === 1 || video.DOVIPresent === "1" ? "Dolby Vision" : trc === "smpte2084" ? "HDR10" : trc === "arib-std-b67" ? "HLG" : undefined) : undefined,
    audio: atmos ? "Atmos" : channels >= 8 ? "7.1" : channels >= 6 ? "5.1" : channels === 2 ? "Stereo" : undefined,
    container: (media.container as string | undefined) || undefined,
    sizeBytes: parts.reduce((n, p) => n + (Number(p.size ?? 0) || 0), 0) || undefined,
    bitrateKbps: Number(media.bitrate ?? 0) || undefined,
    ...plexStreams(parts[0]),
    height: Number(media.height ?? 0) || undefined,
  };
}

/** External subtitle formats the app reads as text (subtitleText.ts: SRT, WebVTT, ASS / SSA). */
export function isPlexTextSubtitle(codec: string | null | undefined): boolean {
  return ["srt", "subrip", "vtt", "webvtt", "ass", "ssa"].indexOf((codec ?? "").toLowerCase()) >= 0;
}

/** A Part's subtitle streams + the playing audio's language (detail answers list Stream; listings don't). */
function plexStreams(part: Record<string, unknown> | undefined): { subtitles?: ServerSubtitle[]; audioLanguage?: string; audioStreams?: ServerAudio[] } {
  const streams = ((part?.Stream ?? []) as Record<string, unknown>[]);
  if (!streams.length) return {};
  const audio = streams.filter((s) => s.streamType === 2 && s.selected)[0] ?? streams.filter((s) => s.streamType === 2 && s.default)[0];
  const subs = streams.filter((s) => s.streamType === 3 && s.id != null).map((s) => ({
    id: String(s.id), codec: String(s.codec ?? "").toLowerCase(), language: (s.languageCode as string | undefined) || undefined,
    isForced: !!s.forced || /forced/i.test(String(s.title ?? "")), isDefault: !!s.default, isSelected: !!s.selected, isHearingImpaired: !!s.hearingImpaired || /SDH/.test(String(s.title ?? "")) || /hearing/i.test(String(s.title ?? "")), external: !!s.key,
    title: (s.title as string | undefined) || undefined,
    path: typeof s.key === "string" && s.key.charAt(0) === "/" && s.key.charAt(1) !== "/" ? s.key : undefined,
  }));
  return { subtitles: subs.length ? subs : undefined, audioStreams: plexAudioStreams(streams), audioLanguage: audio && audio.languageCode ? String(audio.languageCode) : undefined };
}

/** A metadata answer's subtitle streams of the part [partKey] (else the first part). */
export function plexPartSubtitles(o: unknown, partKey: string | undefined): ServerSubtitle[] {
  const m = ((((o as Record<string, unknown>)?.MediaContainer ?? {}) as Record<string, unknown>).Metadata ?? []) as Record<string, unknown>[];
  let parts: Record<string, unknown>[] = [];
  for (const x of (m[0]?.Media ?? []) as Record<string, unknown>[]) parts = parts.concat((x.Part ?? []) as Record<string, unknown>[]);
  const part = parts.filter((p) => partKey !== undefined && p.key === partKey)[0] ?? parts[0];
  return plexStreams(part).subtitles ?? [];
}

/** A metadata answer's first entry's `primaryExtraKey` ("" = none). */
function primaryExtraKey(o: unknown): string {
  const m = ((((o as Record<string, unknown>).MediaContainer ?? {}) as Record<string, unknown>).Metadata ?? []) as Record<string, unknown>[];
  return m[0] && typeof m[0].primaryExtraKey === "string" ? m[0].primaryExtraKey : "";
}

/** Role (cast) + Director tags of a metadata detail answer. */
function plexPeople(m: Record<string, unknown>, cfg: Pick<PlexConfig, "baseUrl" | "token" | "machineId">): Person[] | undefined {
  const roles = (m.Role ?? []) as Record<string, unknown>[];
  const dirs = (m.Director ?? []) as Record<string, unknown>[];
  if (!roles.length && !dirs.length) return undefined;
  // a server path ("/library/…") gets the token; anything else relative (e.g. "@host/x", which
  // would turn the base URL's host into userinfo) is dropped rather than sent the token
  const photo = (t: unknown) => (typeof t !== "string" || !t ? undefined : /^https?:/.test(t) ? t
    : t.charAt(0) === "/" ? `${cfg.baseUrl}${t}${t.indexOf("?") >= 0 ? "&" : "?"}X-Plex-Token=${cfg.token}` : undefined);
  // the library tag id (`actor=<id>` filter); some PMS versions send none
  const tagId = (t: Record<string, unknown>) => (t.id != null && /^\d+$/.test(String(t.id)) ? String(t.id) : undefined);
  const who = (t: Record<string, unknown>, job: "actor" | "director"): Person => ({
    name: String(t.tag ?? ""), role: job === "director" ? "Director" : (t.role as string | undefined) || undefined, photo: photo(t.thumb),
    id: tagId(t), kind: "plex", serverId: cfg.machineId, job,
  });
  return roles.slice(0, 15).map((r) => who(r, "actor"))
    .concat(dirs.slice(0, 1).map((d) => who(d, "director")))
    .filter((p) => p.name);
}

/**
 * discover.provider.plex.tv Watchlist → entries (movies + shows only). The titles live on the
 * Watchlist pseudo server until matched to a library; only plex.tv's public https art is kept
 * (it is fetched without any token). Pure: unit-tested (PlexDiscover.parse).
 */
export function parseWatchlist(o: unknown): WatchlistEntry[] {
  const mc = ((o as Record<string, unknown>)?.MediaContainer ?? {}) as Record<string, unknown>;
  const out: WatchlistEntry[] = [];
  for (const m of (mc.Metadata ?? []) as Record<string, unknown>[]) {
    const it = parseMetadata(m, { baseUrl: "", token: "", machineId: WATCHLIST_SERVER, serverName: "Plex Watchlist" });
    if (!it || (it.type !== "movie" && it.type !== "show")) continue;
    const https = (v: unknown) => (typeof v === "string" && v.indexOf("https://") === 0 ? v : undefined);
    const guid = typeof m.guid === "string" && m.guid.indexOf("plex://") === 0 ? m.guid : undefined;
    out.push({ item: { ...it, poster: https(m.thumb), thumb: undefined, backdrop: https(m.art), logo: https((plexLogo(m) || { path: undefined }).path), partKey: undefined, media: undefined, unwatched: undefined, people: undefined }, guid });
  }
  return out;
}

/** A show's children → its seasons (id + season number). Pure: unit-tested. */
export function parsePlexSeasons(o: unknown): Array<{ id: string; index: number }> {
  const mc = ((o as Record<string, unknown>)?.MediaContainer ?? {}) as Record<string, unknown>;
  const out: Array<{ id: string; index: number }> = [];
  for (const m of (mc.Metadata ?? []) as Record<string, unknown>[]) {
    if (m.type !== "season" || m.ratingKey == null || typeof m.index !== "number") continue;
    out.push({ id: String(m.ratingKey), index: m.index });
  }
  return out;
}
