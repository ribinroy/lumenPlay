/**
 * Jellyfin + Emby (same REST API): Quick Connect (Jellyfin) / user + password (Emby), Home rows,
 * playback URLs and progress reports. Mirrors the Android :core JellyfinClient / EmbyAuth.
 */
import { jellyfinAudioStreams } from "../audioTracks";
import { languageName } from "../engine";
import { isImageCodec } from "../trackPicker";
import { jellyfinChapters, type Chapter } from "../chapters";
import { embyTrickplay, jellyfinTrickplay, type ThumbSource, type TrickplayInfo } from "../trickplay";
import { allPages, cappedText, CHILDREN_PAGE, HttpError, json, jsonAt, jsonStatus, MAX_CHILDREN, qs, request } from "../http";
import { classifyApprove, normalizeApproveCode, type ApproveResult } from "../quickConnectApproval";
import { SHELF_MAX_CARDS, SHELF_SEASON_PAGE, shelfNextSeasonNeed, shelfSeasonStart } from "../episodeShelf";
import { sameCut, nextFiles } from "../playableFiles";
import { embyMarkers, jellyfinSegments, type Marker } from "../skip";
import { asExtra, jellyfinExtraKind, type Extra, type ExtraKind } from "../extras";
import type { MediaInfo, MediaItem, MediaType, Person, ServerKind, ServerSubtitle } from "../model";
import type { KnownSeason, MissingEpisode } from "../missingEpisodes";
import { idRecord, jellyfinProviderIds } from "../providerIds";
import { jellyfinLogo, LOGO_MAX_H, LOGO_MAX_W } from "../titleLogo";
import type { ReportStreams, StreamOptions, PlayMethod } from "./server";
import type { BrowseSort, Library, Page } from "../browse";
import { allRows, FilteredPages, filtersKey, isWatchedTitle, jellyfinFilterParams, matchesFilters, pictureUnknown, ratingsFor, type BrowseMore } from "../libraryFilters";
import type { PersonRef, SearchHits } from "../search";
import type { PersonDetails } from "../person";
import type { JellyfinLikeConfig } from "../store";
import type { MediaServerApi } from "./server";
import { BROWSER_OR_TEST } from "../buildTarget";
import { jellyfinRemoteTrailers, rankYouTubeTrailers } from "../youtubeTrailer";
import { distinctResults, nothingFoundError, parseRemoteSubtitles, rankRemoteSubtitles, remoteSearchLanguages, serverSubtitlesError, ServerSubtitlesError, type OnlineSubtitle } from "../serverSubtitles";

export const TICKS_PER_MS = 10_000;

export interface Identity { product: string; version: string; deviceName: string; deviceId: string }

/** `MediaBrowser Client="…", Device="…", DeviceId="…", Version="…"[, Token="…"]` (see [authHeaders]). */
export function authorization(id: Identity, token?: string): string {
  const clean = (v: string) => v.replace(/"/g, "").replace(/,/g, " ").replace(/\n/g, " ").trim();
  const parts = [`Client="${clean(id.product)}"`, `Device="${clean(id.deviceName)}"`, `DeviceId="${clean(id.deviceId)}"`, `Version="${clean(id.version)}"`];
  if (token) parts.push(`Token="${clean(token)}"`);
  return "MediaBrowser " + parts.join(", ");
}

/**
 * The auth headers for a [kind] server (Android core jellyfinAuthHeaders). Jellyfin with "Enable
 * legacy authorization" OFF (the default since 10.9) reads the token ONLY from the standard
 * `Authorization: MediaBrowser …, Token="…"` header (or the `ApiKey` query parameter); without it
 * every request is anonymous (401). `X-Emby-Authorization` + `X-Emby-Token` still ride along for
 * servers with legacy authorization on. Emby keeps its own headers (no `Authorization`). Pure.
 */
export function authHeaders(kind: "jellyfin" | "emby", id: Identity, token?: string): Record<string, string> {
  const auth = authorization(id, token);
  const h: Record<string, string> = {};
  if (kind === "jellyfin") h.Authorization = auth;
  h["X-Emby-Authorization"] = auth;
  if (token) h["X-Emby-Token"] = token;
  return h;
}

/**
 * The query parameter a token rides in where no header can be sent (video / audio / image URLs):
 * Jellyfin `ApiKey` (`api_key` is legacy-only there), Emby `api_key`. Pure.
 */
export function tokenParam(kind: "jellyfin" | "emby"): "ApiKey" | "api_key" {
  return kind === "jellyfin" ? "ApiKey" : "api_key";
}

/** [url] + `?`/`&` + the [kind] server's token parameter. Pure. */
export function withToken(url: string, kind: "jellyfin" | "emby", token: string): string {
  return `${url}${url.indexOf("?") >= 0 ? "&" : "?"}${tokenParam(kind)}=${encodeURIComponent(token)}`;
}

export interface PublicInfo {
  id: string; name: string; product: string; version: string;
  /** The server's address: the one asked, or where it redirected to (sign in and save that one). */
  url: string;
}

const PUBLIC_INFO = "/System/Info/Public";

/**
 * The base address [answered] (the response's final URL) stands for, when the request for
 * [asked]'s public info was redirected (e.g. http → https by a reverse proxy); else [asked].
 * Only an http(s) URL that still ends in the same path counts. Pure.
 */
export function answeredBase(asked: string, answered: string): string {
  if (!answered || answered === asked + PUBLIC_INFO) return asked;
  try {
    const u = new URL(answered);
    if ((u.protocol !== "http:" && u.protocol !== "https:") || u.username || u.password || u.search) return asked;
    const path = u.pathname.replace(/\/+$/, "");
    if (path.slice(-PUBLIC_INFO.length).toLowerCase() !== PUBLIC_INFO.toLowerCase()) return asked;
    return (u.origin + path.slice(0, -PUBLIC_INFO.length)).replace(/\/+$/, "");
  } catch { return asked; }
}

/**
 * GET /System/Info/Public (no auth) → which server answered, and at which address. This is the
 * one sign-in request that follows a redirect: it carries no token, and the address it ends at
 * is the one signed in to and saved — token requests never follow one (http.redirectMode).
 */
export async function publicInfo(baseUrl: string, id: Identity): Promise<PublicInfo> {
  const { data: o, url } = await jsonAt<Record<string, unknown>>(`${baseUrl}${PUBLIC_INFO}`, { headers: { "X-Emby-Authorization": authorization(id) }, timeoutMs: 6000 });
  return {
    id: String(o.Id ?? ""),
    name: String(o.ServerName ?? "Server"),
    product: String(o.ProductName ?? ""),
    version: String(o.Version ?? ""),
    url: answeredBase(baseUrl, url),
  };
}

/** Emby says "Emby Server"; Jellyfin says "Jellyfin Server" (older ones: no ProductName, version 10.x). */
export function isEmby(info: Omit<PublicInfo, "url">): boolean {
  if (/jellyfin/i.test(info.product)) return false;
  if (/emby/i.test(info.product)) return true;
  return !/^10\./.test(info.version);
}

export interface QuickConnect { secret: string; code: string }

/** Sign-in calls: answer and body within this (a slow NAS waking up still fits). */
const SIGN_IN_TIMEOUT_MS = 15_000;

export async function quickConnectInitiate(baseUrl: string, id: Identity): Promise<QuickConnect> {
  const headers = authHeaders("jellyfin", id);
  let res = await jsonStatus<Record<string, unknown>>(`${baseUrl}/QuickConnect/Initiate`, { method: "POST", headers, timeoutMs: SIGN_IN_TIMEOUT_MS });
  if (res.status === 404 || res.status === 405) res = await jsonStatus<Record<string, unknown>>(`${baseUrl}/QuickConnect/Initiate`, { headers, timeoutMs: SIGN_IN_TIMEOUT_MS }); // older servers: GET
  if (res.status === 401) throw new Error("Quick Connect is turned off on this server (Dashboard → Quick Connect).");
  if (!res.ok || !res.data) throw new Error(`Quick Connect failed (HTTP ${res.status}).`);
  const o = res.data;
  if (!o.Secret || !o.Code) throw new Error("Quick Connect: unexpected answer.");
  return { secret: String(o.Secret), code: String(o.Code) };
}

/** true once the user approved the code on another device. */
export async function quickConnectApproved(baseUrl: string, id: Identity, secret: string): Promise<boolean> {
  const o = await json<Record<string, unknown>>(`${baseUrl}/QuickConnect/Connect${qs({ secret })}`, {
    headers: authHeaders("jellyfin", id),
    secret: true, // the secret (query string) buys a token: https or the home network only, no redirect
  });
  return o.Authenticated === true;
}

/** GET /QuickConnect/Enabled → true / false; null when the server didn't answer it. */
async function quickConnectEnabled(baseUrl: string, id: Identity): Promise<boolean | null> {
  try {
    const res = await request(`${baseUrl}/QuickConnect/Enabled`, { headers: authHeaders("jellyfin", id), timeoutMs: SIGN_IN_TIMEOUT_MS });
    if (!res.ok) { try { void res.body?.cancel(); } catch { /* */ } return null; }
    return (await cappedText(res)).trim().toLowerCase() === "true";
  } catch { return null; }
}

/**
 * Approve ANOTHER device's Quick Connect [code] as the signed-in user ([token]):
 * `POST /QuickConnect/Authorize?code=…` (the token's own user: no userId). Rules + messages:
 * quickConnectApproval.ts (Android core JellyfinAuth.approveQuickConnect). Never throws.
 */
export async function approveQuickConnect(baseUrl: string, id: Identity, token: string, code: string): Promise<ApproveResult> {
  const clean = normalizeApproveCode(code);
  if (!clean) return { outcome: "empty" };
  let status: number;
  let body = "";
  try {
    const res = await request(`${baseUrl}/QuickConnect/Authorize${qs({ code: clean })}`, {
      method: "POST", headers: authHeaders("jellyfin", id, token), timeoutMs: SIGN_IN_TIMEOUT_MS,
    });
    status = res.status;
    if (res.ok) body = await cappedText(res);
    else { try { void res.body?.cancel(); } catch { /* */ } }
  } catch {
    return { outcome: "network" };
  }
  const enabled = status === 401 ? await quickConnectEnabled(baseUrl, id) : null;
  return { outcome: classifyApprove(status, body, enabled), status };
}

export interface SignIn { token: string; userId: string; userName: string; serverId: string }

function signInFrom(o: Record<string, unknown>): SignIn {
  const user = (o.User ?? {}) as Record<string, unknown>;
  const token = String(o.AccessToken ?? "");
  if (!token) throw new Error("Sign-in: no token in the answer.");
  return { token, userId: String(user.Id ?? ""), userName: String(user.Name ?? "User"), serverId: String(o.ServerId ?? user.ServerId ?? "") };
}

export async function authenticateWithQuickConnect(baseUrl: string, id: Identity, secret: string): Promise<SignIn> {
  const o = await json<Record<string, unknown>>(`${baseUrl}/Users/AuthenticateWithQuickConnect`, {
    method: "POST",
    headers: { ...authHeaders("jellyfin", id), "Content-Type": "application/json" },
    body: JSON.stringify({ Secret: secret }),
    secret: true, // the secret buys a token: never re-posted to where a redirect points
  });
  return signInFrom(o);
}

/** User name + password ([kind]'s server: Emby, or Jellyfin's password sign-in), used once and never stored. */
export async function authenticateByName(kind: "jellyfin" | "emby", baseUrl: string, id: Identity, user: string, password: string): Promise<SignIn> {
  const res = await jsonStatus<Record<string, unknown>>(`${baseUrl}/Users/AuthenticateByName`, {
    method: "POST",
    headers: { ...authHeaders(kind, id), "Content-Type": "application/json", Accept: "application/json" },
    body: JSON.stringify({ Username: user, Pw: password }),
    secret: true, // a 307 / 308 would re-post the password to the redirect's host
    timeoutMs: SIGN_IN_TIMEOUT_MS,
  });
  if (res.status === 401) throw new Error("Wrong user name or password.");
  if (!res.ok || !res.data) throw new Error(`Sign-in failed (HTTP ${res.status}).`);
  return signInFrom(res.data);
}

const MISSING_FIELDS = "Overview,PremiereDate,ParentBackdropItemId,ParentBackdropImageTags";
const FIELDS = "Overview,Genres,ProviderIds,MediaSources,OfficialRating,DateCreated,UserData,PrimaryImageAspectRatio";

/** A signed-in Jellyfin / Emby server. */
export class JellyfinApi implements MediaServerApi {
  readonly kind: ServerKind;
  constructor(readonly cfg: JellyfinLikeConfig, readonly id: Identity) { this.kind = cfg.kind; }

  private headers(extra: Record<string, string> = {}): Record<string, string> {
    return { ...authHeaders(this.cfg.kind, this.id, this.cfg.token), ...extra };
  }

  private get<T>(path: string, params: Record<string, string | number | boolean | undefined> = {}, timeoutMs?: number): Promise<T> {
    return json<T>(`${this.cfg.baseUrl}/${path}${qs(params)}`, { headers: this.headers(), timeoutMs });
  }

  private items(o: unknown): MediaItem[] {
    const arr = Array.isArray(o) ? o : ((o as Record<string, unknown>)?.Items as unknown[]) ?? [];
    // episodes without a file never pass: servers mix them into ordinary listings when the user
    // displays missing episodes, and nothing that plays, counts or marks episodes may see one
    return arr.filter((x) => !isMissingEpisode(x as Record<string, unknown>)).map((x) => parseItem(x as Record<string, unknown>, this.cfg)).filter((x): x is MediaItem => x !== null);
  }

  async resume(limit = 24): Promise<MediaItem[]> {
    return this.items(await this.get(`Users/${encodeURIComponent(this.cfg.userId)}/Items/Resume`, { Limit: limit, Fields: FIELDS, MediaTypes: "Video", EnableImageTypes: "Primary,Backdrop,Thumb,Logo" }));
  }

  /**
   * Shows/NextUp with Settings → Home's Up Next options (JellyfinClient.nextUp): [maxDays] = the
   * look-back ("NextUpDateCutoff", 0 = unlimited), [rewatching] = "Include rewatches".
   */
  async nextUp(limit = 24, opts: NextUpOptions = {}): Promise<MediaItem[]> {
    return this.items(await this.get("Shows/NextUp", nextUpParams(this.cfg.userId, limit, FIELDS, opts)));
  }

  async latest(limit = 30): Promise<MediaItem[]> {
    return this.items(await this.get(`Users/${encodeURIComponent(this.cfg.userId)}/Items/Latest`, { Limit: limit, Fields: FIELDS, IncludeItemTypes: "Movie,Series" }));
  }

  async movies(limit = 60): Promise<MediaItem[]> {
    return this.items(await this.get(`Users/${encodeURIComponent(this.cfg.userId)}/Items`, { Recursive: true, IncludeItemTypes: "Movie", SortBy: "DateCreated", SortOrder: "Descending", Limit: limit, Fields: FIELDS }));
  }

  async item(itemId: string): Promise<MediaItem | null> {
    return parseItem(await this.get<Record<string, unknown>>(`Users/${encodeURIComponent(this.cfg.userId)}/Items/${encodeURIComponent(itemId)}`, { Fields: FIELDS + ",People,MediaStreams" + (BROWSER_OR_TEST ? ",RemoteTrailers" : "") }), this.cfg);
  }

  /**
   * GET /Items/{id}/Similar → the server's "more like this" (Jellyfin and Emby share the path and
   * take the user as `UserId`, so played state comes back); movies / shows only.
   */
  async similar(item: MediaItem, limit = 24): Promise<MediaItem[]> {
    const list = this.items(await this.get(`Items/${encodeURIComponent(item.id)}/Similar`, { UserId: this.cfg.userId, Limit: Math.max(1, Math.min(100, limit)), Fields: FIELDS }));
    return list.filter((i) => i.type === "movie" || i.type === "show");
  }

  /**
   * The title's first local trailer (GET /Users/{uid}/Items/{id}/LocalTrailers, as Android
   * JellyfinClient.localTrailers), playable like a movie (type "other"); null = none.
   */
  async trailer(item: MediaItem): Promise<MediaItem | null> {
    const o = await this.get<unknown>(`Users/${encodeURIComponent(this.cfg.userId)}/Items/${encodeURIComponent(item.id)}/LocalTrailers`, { Fields: FIELDS });
    const list = (Array.isArray(o) ? o : ((o as Record<string, unknown>).Items ?? [])) as Record<string, unknown>[];
    const it = list[0] ? parseItem({ ...list[0], Type: "Movie" }, this.cfg) : null;
    return it ? { ...it, type: "other" } : null;
  }

  /**
   * GET /Users/{uid}/Items/{id}/SpecialFeatures (Jellyfin and Emby; without samples and themes) and
   * the local trailers; one list failing still leaves the other.
   */
  async extras(item: MediaItem): Promise<Extra[]> {
    const ask = async (path: string): Promise<Record<string, unknown>[]> => {
      const o = await this.get<unknown>(`Users/${encodeURIComponent(this.cfg.userId)}/Items/${encodeURIComponent(item.id)}/${path}`, { Fields: FIELDS });
      return (Array.isArray(o) ? o : ((o as Record<string, unknown>).Items ?? [])) as Record<string, unknown>[];
    };
    const [own, trailers] = await Promise.all(["SpecialFeatures", "LocalTrailers"].map((p) => ask(p).catch(() => null)));
    const out: Extra[] = [];
    const add = (o: Record<string, unknown>, kind: ExtraKind | null): void => {
      const it = kind ? parseItem({ ...o, Type: "Movie" }, this.cfg) : null;
      if (it && kind) out.push(asExtra(it, kind, item));
    };
    (own ?? []).forEach((o) => add(o, jellyfinExtraKind(o.ExtraType)));
    (trailers ?? []).forEach((o) => add(o, "trailer"));
    return out;
  }

  /** A show: its first unwatched episode (else the first one). */
  async firstEpisode(show: MediaItem): Promise<MediaItem | null> {
    const eps = await this.episodes(show);
    return eps.find((e) => !e.played) ?? eps[0] ?? null;
  }

  /** Every episode of a show (Details' episodes row), read in pages (a long show at once is over the body cap). */
  async episodes(show: MediaItem): Promise<MediaItem[]> {
    return allPages(CHILDREN_PAGE, MAX_CHILDREN, async (start, size) => {
      const o = await this.get<Record<string, unknown>>(`Shows/${encodeURIComponent(show.id)}/Episodes`, {
        UserId: this.cfg.userId, Fields: FIELDS, IsMissing: false, StartIndex: start, Limit: size,
      });
      const items = this.items(o);
      const scanned = ((o.Items as unknown[]) ?? []).length;
      return { items, total: Number(o.TotalRecordCount ?? start + scanned), scanned };
    });
  }

  /** The show's seasons as the server lists them (missing ones only while the user displays missing episodes). */
  async knownSeasons(showId: string): Promise<KnownSeason[]> {
    const o = await this.get<Record<string, unknown>>(`Shows/${encodeURIComponent(showId)}/Seasons`, { UserId: this.cfg.userId });
    return ((o.Items as Record<string, unknown>[] | undefined) ?? []).filter((s) => !!s.Id && s.Type === "Season")
      .map((s) => ({ id: String(s.Id), number: s.IndexNumber == null ? null : Number(s.IndexNumber), virtual: isVirtual(s) }));
  }

  /**
   * The episodes of a season the server has no file for (Details only). `/Items` under a season
   * answers them whatever the user's "Display missing episodes" says; `/Shows/{id}/Episodes`
   * would hide them when it is off. Only `LocationType: Virtual` rows are kept, so a server that
   * ignores the filters adds nothing wrong (core JellyfinClient.missingEpisodes).
   */
  async missingEpisodes(seasonId: string): Promise<MissingEpisode[]> {
    return allPages(CHILDREN_PAGE, MAX_CHILDREN, async (start, size) => {
      const o = await this.get<Record<string, unknown>>(`Users/${encodeURIComponent(this.cfg.userId)}/Items`, {
        ParentId: seasonId, LocationTypes: "Virtual", IsMissing: true, Fields: MISSING_FIELDS, SortBy: "SortName", StartIndex: start, Limit: size,
      });
      const rows = (o.Items as Record<string, unknown>[] | undefined) ?? [];
      return { items: parseMissing(rows, this.cfg), total: Number(o.TotalRecordCount ?? start + rows.length), scanned: rows.length };
    });
  }

  /**
   * The episodes around [ep] for the player's episode shelf (JellyfinPlaybackApi.episodes): a page
   * of its season from shelfSeasonStart, plus — when the season ends before the row is full — the
   * show's episodes from [ep] on (StartItemId: across the season boundary). Never the whole show.
   */
  async shelfEpisodes(ep: MediaItem): Promise<MediaItem[]> {
    if (!ep.seriesId) return [];
    const path = `Shows/${encodeURIComponent(ep.seriesId)}/Episodes`;
    const fromHere = () => this.get(path, { UserId: this.cfg.userId, Fields: FIELDS, IsMissing: false, StartItemId: ep.id, Limit: SHELF_MAX_CARDS }).then((o) => this.items(o));
    if (!ep.seasonId) return fromHere();
    const season = this.items(await this.get(path, { UserId: this.cfg.userId, Fields: FIELDS, IsMissing: false, SeasonId: ep.seasonId, StartIndex: shelfSeasonStart(ep), Limit: SHELF_SEASON_PAGE }));
    if (!shelfNextSeasonNeed(season, ep)) return season;
    return season.concat(await fromHere().catch(() => [] as MediaItem[])); // a failure keeps the season
  }

  // ── Movies / Shows grids, Search ──

  /** GET /Users/{uid}/Views → libraries (movies / tvshows views; [timeoutMs]: Home's, serverOffline HOME_CALL_TIMEOUT_MS). */
  async libraries(timeoutMs?: number): Promise<Library[]> {
    return parseViews(await this.get(`Users/${encodeURIComponent(this.cfg.userId)}/Views`, {}, timeoutMs), this.cfg);
  }

  /** One grid page of a library, server-side sorted (BrowseSort → SortBy), optional genre. */
  async browse(lib: Library, sort: BrowseSort, genre: string | null, start: number, size: number, more?: BrowseMore): Promise<Page> {
    const f = more ? more.filters : {};
    const shows = lib.type === "shows", emby = this.kind === "emby";
    if (shows && pictureUnknown(f, this.kind)) return { items: [], total: 0 };
    const uhd = shows && f.uhd ? this.uhdShows[lib.id] ?? (this.uhdShows[lib.id] = await this.findUhdShows(lib)) : null;
    // the ratings can't be listed: the answer is checked anyway, it only takes more pages
    let labels: string[] | null = null;
    if (f.maxAge != null) {
      const all = this.ratingLabels[lib.id] ?? (await this.officialRatings(lib).catch(() => null));
      if (all) { this.ratingLabels[lib.id] = all; labels = ratingsFor(f, all); }
      if (labels && !labels.length) return { items: [], total: 0 };
    }
    const extra: Record<string, string> = jellyfinFilterParams(f, shows, emby);
    if (labels) extra.OfficialRatings = labels.join("|");
    // what is in no filter of the server's is read from each title's files
    const byFile = !shows && (!!f.hdr || (!!f.uhd && emby));
    const picky = byFile || !!uhd || (shows && !!f.watch) || (f.maxAge != null && !labels);
    const letter = more && sort === "title" ? more.letter : null;
    return this.pages.page([lib.id, genre, filtersKey(f), letter].join("|"), letter, start, picky ? Math.max(size, 120) : size,
      (i) => (!uhd || uhd[i.id] === true) && matchesFilters(f, i, byFile),
      (s, n) => this.browsePage(lib, sort, genre, s, n, extra, shows && f.watch === "in_progress" ? ",RecursiveItemCount" : ""));
  }
  private pages = new FilteredPages();
  private ratingLabels: Record<string, string[]> = {};
  private uhdShows: Record<string, Record<string, true>> = {};

  /** GET /Items/Filters → the age ratings used in a library. */
  private async officialRatings(lib: Library): Promise<string[]> {
    const o = await this.get<Record<string, unknown>>("Items/Filters", { UserId: this.cfg.userId, ParentId: lib.id, IncludeItemTypes: lib.type === "shows" ? "Series" : "Movie" });
    return ((o.OfficialRatings ?? []) as unknown[]).map(String).filter(Boolean);
  }

  /** The shows with a 4K episode (Jellyfin only: Emby has no such filter). */
  private async findUhdShows(lib: Library): Promise<Record<string, true>> {
    const out: Record<string, true> = {};
    await allRows(async (start, size) => {
      const o = await this.get<Record<string, unknown>>(`Users/${encodeURIComponent(this.cfg.userId)}/Items`, {
        ParentId: lib.id, Recursive: true, IncludeItemTypes: "Episode", Is4K: true, EnableImages: false, EnableUserData: false, SortBy: "SortName", StartIndex: start, Limit: size,
      });
      const rows = (o.Items ?? []) as Record<string, unknown>[];
      for (const r of rows) if (r.SeriesId) out[String(r.SeriesId)] = true;
      return { items: [], total: Number(o.TotalRecordCount ?? rows.length), scanned: rows.length };
    });
    return out;
  }

  /** Every title of a library that is watched here (LibraryPager's `watched`): ids, name, year. */
  async watchedTitles(lib: Library): Promise<MediaItem[]> {
    return (await allRows(async (start, size) => {
      const o = await this.get<Record<string, unknown>>(`Users/${encodeURIComponent(this.cfg.userId)}/Items`, {
        ParentId: lib.id, Recursive: true, CollapseBoxSetItems: false, IncludeItemTypes: lib.type === "shows" ? "Series" : "Movie", IsPlayed: true,
        Fields: "ProviderIds,ProductionYear,OfficialRating", EnableImages: false, SortBy: "SortName", StartIndex: start, Limit: size,
      });
      const scanned = ((o.Items as unknown[]) ?? []).length;
      return { items: this.items(o), total: Number(o.TotalRecordCount ?? scanned), scanned };
    })).filter(isWatchedTitle);
  }

  private async browsePage(lib: Library, sort: BrowseSort, genre: string | null, start: number, size: number, filters: Record<string, string>, fields: string): Promise<Page> {
    const [sortBy, desc] = JF_SORT[sort];
    const o = await this.get<Record<string, unknown>>(`Users/${encodeURIComponent(this.cfg.userId)}/Items`, {
      // CollapseBoxSetItems=false: a user's "group movies into collections" never folds the grid
      ParentId: lib.id, Genres: genre ?? undefined, Recursive: true, CollapseBoxSetItems: false,
      IncludeItemTypes: lib.type === "movies" ? "Movie" : lib.type === "shows" ? "Series" : "Movie,Series",
      Fields: FIELDS + ",SortName" + fields, ...filters, SortBy: sortBy, SortOrder: desc ? "Descending" : "Ascending",
      StartIndex: Math.max(0, start), Limit: Math.max(1, Math.min(500, size)),
    });
    const items = this.items(o);
    // scanned = rows the server sent, even ones the parser dropped: the pager advances by it
    const scanned = ((o.Items as unknown[]) ?? []).length;
    return { items, total: Number(o.TotalRecordCount ?? start + scanned), scanned };
  }

  // ── Home rows: library / genre rows, box sets, favourites, Watchlist matching (GETs) ──

  /** A library's newest titles (Home's per-library and genre rows): [sortBy] descending. */
  async libraryRow(lib: Library, sortBy: string, limit = 30, genre?: string): Promise<MediaItem[]> {
    return this.items(await this.get(`Users/${encodeURIComponent(this.cfg.userId)}/Items`, {
      ParentId: lib.id, Recursive: true, CollapseBoxSetItems: false, Genres: genre, IncludeItemTypes: lib.type === "movies" ? "Movie" : lib.type === "shows" ? "Series" : "Movie,Series",
      Fields: FIELDS + ",SortName", SortBy: sortBy, SortOrder: "Descending", Limit: Math.max(1, Math.min(500, limit)),
    }));
  }

  /**
   * [limit] movies / series of a library that have a backdrop, in random order (`SortBy=Random`:
   * shuffled anew by the server on every call), with only what a backdrop slide needs.
   */
  async randomItems(lib: Library, limit: number): Promise<Page> {
    const o = await this.get<Record<string, unknown>>(`Users/${encodeURIComponent(this.cfg.userId)}/Items`, {
      ParentId: lib.id, Recursive: true, CollapseBoxSetItems: false, IncludeItemTypes: lib.type === "movies" ? "Movie" : lib.type === "shows" ? "Series" : "Movie,Series",
      ImageTypes: "Backdrop", SortBy: "Random", Fields: "ProviderIds,OfficialRating,ProductionYear", EnableImageTypes: "Backdrop,Logo", ImageTypeLimit: 1,
      EnableUserData: false, Limit: Math.max(1, Math.min(500, limit)),
    });
    const scanned = ((o.Items as unknown[]) ?? []).length;
    return { items: this.items(o), total: Number(o.TotalRecordCount ?? scanned), scanned };
  }

  /** Box sets (the user's root, or under [parentId]), A–Z. */
  async boxSets(parentId?: string, limit = 60): Promise<MediaItem[]> {
    return this.items(await this.get(`Users/${encodeURIComponent(this.cfg.userId)}/Items`, {
      ParentId: parentId, Recursive: true, IncludeItemTypes: "BoxSet", Fields: FIELDS + ",ChildCount,SortName",
      SortBy: "SortName", SortOrder: "Ascending", Limit: Math.max(1, Math.min(200, limit)),
    }));
  }

  /** A box set's movies + shows, oldest release first (its direct children, or a recursive look). */
  async boxSetItems(id: string, recursive = false, limit = 200): Promise<MediaItem[]> {
    return this.items(await this.get(`Users/${encodeURIComponent(this.cfg.userId)}/Items`, {
      ParentId: id, Recursive: recursive ? true : undefined, Fields: FIELDS + ",SortName",
      SortBy: "PremiereDate,ProductionYear,SortName", SortOrder: "Ascending", Limit: Math.max(1, Math.min(500, limit)),
    })).filter((i) => i.type === "movie" || i.type === "show");
  }

  /** Favorite movies + shows (`IsFavorite` = `UserData.IsFavorite`), newest added first. */
  async favourites(limit = 60): Promise<MediaItem[]> {
    return this.items(await this.get(`Users/${encodeURIComponent(this.cfg.userId)}/Items`, {
      Recursive: true, IsFavorite: true, IncludeItemTypes: "Movie,Series", Fields: FIELDS,
      SortBy: "DateCreated,SortName", SortOrder: "Descending", Limit: Math.max(1, Math.min(200, limit)),
    }));
  }

  /** Movies / series carrying any of the provider ids (one request for a whole Watchlist chunk). */
  async byAnyProviderIds(ids: Array<Record<string, string>>, limit = 200): Promise<MediaItem[]> {
    const any = anyProviderIds(ids);
    if (!any) return [];
    return this.items(await this.get(`Users/${encodeURIComponent(this.cfg.userId)}/Items`, {
      Recursive: true, IncludeItemTypes: "Movie,Series", AnyProviderIdEquals: any, Fields: FIELDS, Limit: Math.max(1, Math.min(500, limit)),
    }));
  }

  /** Movies / shows named like [title] (confirmed by the caller): the title's other copies here. */
  async byTitle(title: string, type: "movie" | "show"): Promise<MediaItem[]> {
    return this.items(await this.get(`Users/${encodeURIComponent(this.cfg.userId)}/Items`, { searchTerm: title, Recursive: true, IncludeItemTypes: type === "movie" ? "Movie" : "Series", Fields: FIELDS, Limit: 50 }));
  }

  /** GET /Genres → genre names used in a library. */
  async genres(parentId: string): Promise<string[]> {
    const o = await this.get<Record<string, unknown>>("Genres", { UserId: this.cfg.userId, ParentId: parentId, IncludeItemTypes: "Movie,Series", SortBy: "SortName" });
    return ((o.Items ?? []) as Record<string, unknown>[]).map((g) => String(g.Name ?? "").trim()).filter(Boolean);
  }

  /** Titles + episodes + people, concurrently; only the title search failing fails the call. */
  async search(term: string, limit = 20): Promise<SearchHits> {
    const find = (types: string) => this.get(`Users/${encodeURIComponent(this.cfg.userId)}/Items`, { searchTerm: term, Recursive: true, IncludeItemTypes: types, Fields: FIELDS, Limit: Math.max(1, Math.min(100, limit)) });
    const [titles, episodes, persons] = await Promise.all([
      find("Movie,Series"),
      find("Episode").catch(() => ({})),
      this.get("Persons", { searchTerm: term, userId: this.cfg.userId, limit: Math.max(1, Math.min(100, limit)) }).catch(() => ({})),
    ]);
    return { items: this.items(titles).concat(this.items(episodes)), people: parsePersons(persons, this.cfg) };
  }

  /** People named like [name] (GET /Persons; the person page's cross-server match). */
  async findPeople(name: string): Promise<PersonRef[]> {
    return parsePersons(await this.get("Persons", { searchTerm: name, userId: this.cfg.userId, limit: 10 }), this.cfg);
  }

  /** GET /Users/{uid}/Items/{personId} → the person page header (bio, born, died, birthplace, photo, IMDb / TMDb). */
  async personDetails(ref: PersonRef): Promise<PersonDetails | null> {
    return parsePersonDetails(await this.get(`Users/${encodeURIComponent(this.cfg.userId)}/Items/${encodeURIComponent(ref.id)}`, {
      Fields: "Overview,ProductionLocations,ProviderIds,PremiereDate,EndDate",
    }), this.cfg);
  }

  /** Movies + series featuring a person, newest first. */
  async personTitles(ref: PersonRef): Promise<MediaItem[]> {
    return this.items(await this.get(`Users/${encodeURIComponent(this.cfg.userId)}/Items`, {
      PersonIds: ref.id, Recursive: true, IncludeItemTypes: "Movie,Series", Fields: FIELDS,
      SortBy: "PremiereDate,SortName", SortOrder: "Descending", Limit: 100,
    }));
  }

  /** The player's extras: chapters (scrubber marks + names) and the trick-play source. */
  async playbackExtras(item: MediaItem): Promise<{ chapters: Chapter[]; trickplay: TrickplayInfo | null; markers: Marker[] }> {
    const own = await this.extrasOf(item);
    const first = own.first;
    if (!first || first.Id === own.sourceId) return own;
    // a file other than the item's own (the source with its id, not always the first listed): its chapters and markers are on its own entry (Jellyfin:
    // the source's id; Emby: the number in "mediasource_123"); none there: the title's, when it is the same cut
    const id = own.sourceId.replace(/^mediasource_/, "");
    const file = await this.extrasOf({ ...item, id, mediaSourceId: own.sourceId }).catch(() => null);
    if (file && (file.chapters.length || file.markers.length)) return { ...file, trickplay: own.trickplay ?? file.trickplay };
    const same = sameCut(typeof first.RunTimeTicks === "number" ? first.RunTimeTicks / TICKS_PER_MS : undefined, item.durationMs);
    return { chapters: same ? own.chapters : [], markers: same ? own.markers : [], trickplay: own.trickplay };
  }

  private async extrasOf(item: MediaItem): Promise<{ chapters: Chapter[]; trickplay: TrickplayInfo | null; markers: Marker[]; first?: Record<string, unknown>; sourceId: string }> {
    const o = await this.get<Record<string, unknown>>(`Users/${encodeURIComponent(this.cfg.userId)}/Items/${encodeURIComponent(item.id)}`, { Fields: "Chapters,Trickplay,MediaSources" });
    const sources = (o.MediaSources ?? []) as Record<string, unknown>[];
    const src = sources.filter((s) => s.Id === item.mediaSourceId)[0] ?? sources[0];
    const sourceId = (src?.Id as string | undefined) ?? item.mediaSourceId ?? item.id;
    const streams = src && Array.isArray(src.MediaStreams) ? (src.MediaStreams as Record<string, unknown>[]) : null;
    const hasVideo = !streams || streams.some((m) => m.Type === "Video");
    const dur = item.durationMs ?? (typeof o.RunTimeTicks === "number" ? Math.round(o.RunTimeTicks / TICKS_PER_MS) : undefined);
    // skip markers: Emby's ride in the chapter list; Jellyfin 10.10+ has /MediaSegments (older: none)
    const markers = this.kind === "emby" ? embyMarkers(o, dur)
      : await this.get(`MediaSegments/${encodeURIComponent(item.id)}`).then(jellyfinSegments, () => [] as Marker[]);
    return {
      chapters: jellyfinChapters(o, dur),
      trickplay: this.kind === "emby" ? (hasVideo ? embyTrickplay(item.id, sourceId) : null) : jellyfinTrickplay(o, item.id, sourceId),
      markers, sourceId, first: sources.length > 1 ? sources.filter((s) => String(s.Id).replace(/^mediasource_/, "") === item.id)[0] ?? sources[0] : undefined,
    };
  }

  async nextEpisode(ep: MediaItem): Promise<MediaItem | null> {
    return nextFiles(ep, await this.following(ep), [])[0] ?? null;
  }

  /** What is listed after [ep] in its show (GET Shows/{seriesId}/Episodes from [ep]; enough to step over a few files of [ep]). */
  async following(ep: MediaItem): Promise<MediaItem[]> {
    if (ep.type !== "episode" || !ep.seriesId) return [];
    const items = this.items(await this.get(`Shows/${encodeURIComponent(ep.seriesId)}/Episodes`, { UserId: this.cfg.userId, StartItemId: ep.id, IsMissing: false, Limit: 6, Fields: FIELDS }));
    return items.filter((i) => i.id !== ep.id);
  }

  /** Where previews come from (token in the query: tile sheets are plain images). */
  thumbSource(): ThumbSource { return { baseUrl: this.cfg.baseUrl, tokenParam: tokenParam(this.cfg.kind), token: this.cfg.token }; }

  /** Direct play: the original file (the TV decodes HEVC / HDR / E-AC3 natively). */
  directUrl(item: MediaItem): string {
    return `${this.cfg.baseUrl}/Videos/${encodeURIComponent(item.id)}/stream${qs({ static: true, MediaSourceId: item.mediaSourceId ?? item.id, [tokenParam(this.cfg.kind)]: this.cfg.token })}`;
  }

  /**
   * A text subtitle (inside the file or next to it) converted by the server to WebVTT
   * (Android JellyfinStreams.subtitle; the same route on Emby). Picture formats: null (burned in).
   * No token in the URL: it's fetched by the app with [subtitleHeaders] (never logged in a URL).
   */
  subtitleUrl(item: MediaItem, sub: ServerSubtitle): string | null {
    if (isImageCodec(sub.codec) || !/^\d+$/.test(sub.id)) return null;
    const source = encodeURIComponent(item.mediaSourceId ?? item.id);
    return `${this.cfg.baseUrl}/Videos/${encodeURIComponent(item.id)}/${source}/Subtitles/${sub.id}/0/Stream.vtt`;
  }

  /** The headers [subtitleUrl]'s fetch sends: the token in headers ([authHeaders]). */
  subtitleHeaders(): Record<string, string> { return authHeaders(this.cfg.kind, this.id, this.cfg.token); }

  /** Fallback when the TV can't open the file (container / codec): the server's HLS transcode. */
  hlsUrl(item: MediaItem, playSessionId: string, opts: StreamOptions = {}): string {
    return `${this.cfg.baseUrl}/Videos/${encodeURIComponent(item.id)}/master.m3u8${qs({
      MediaSourceId: item.mediaSourceId ?? item.id,
      PlaySessionId: playSessionId,
      DeviceId: this.id.deviceId,
      // Settings → Prefer HEVC when converting; Direct stream (copy the video / audio when they fit)
      VideoCodec: opts.preferHevc ? "hevc,h264" : "h264,hevc",
      AllowVideoStreamCopy: opts.directStream !== false,
      AllowAudioStreamCopy: opts.directStream !== false,
      // Subtitles → Burn in: the server draws this stream into the picture
      SubtitleStreamIndex: opts.burnSubtitle,
      SubtitleMethod: opts.burnSubtitle !== undefined ? "Encode" : undefined,
      AudioStreamIndex: opts.audioStream,
      AudioCodec: "aac,ac3,eac3",
      TranscodingMaxAudioChannels: 6,
      SegmentContainer: "ts",
      MinSegments: 1,
      BreakOnNonKeyFrames: true,
      [tokenParam(this.cfg.kind)]: this.cfg.token,
    })}`;
  }

  /**
   * End the server's encode for [playSessionId] (the player closed). Always sent after an HLS
   * fallback, whatever Sync progress says — the Stopped report would end it, but isn't sent then.
   */
  async stopTranscode(playSessionId: string): Promise<void> {
    await request(`${this.cfg.baseUrl}/Videos/ActiveEncodings${qs({ DeviceId: this.id.deviceId, PlaySessionId: playSessionId })}`,
      { method: "DELETE", headers: this.headers(), keepalive: true }).catch(() => undefined);
  }

  /** Progress reports (only when Settings → Sync progress is on). */
  async report(event: "start" | "progress" | "stop", item: MediaItem, positionMs: number, paused: boolean, playSessionId: string, method: PlayMethod, keepalive = false, streams: ReportStreams = {}): Promise<void> {
    const path = event === "start" ? "Sessions/Playing" : event === "progress" ? "Sessions/Playing/Progress" : "Sessions/Playing/Stopped";
    await request(`${this.cfg.baseUrl}/${path}`, {
      method: "POST",
      headers: this.headers({ "Content-Type": "application/json" }),
      keepalive, // sent while the app goes to the background / closes
      body: JSON.stringify({
        ItemId: item.id,
        MediaSourceId: item.mediaSourceId ?? item.id,
        PlaySessionId: playSessionId,
        PositionTicks: Math.round(positionMs * TICKS_PER_MS),
        IsPaused: paused,
        PlayMethod: method,
        CanSeek: true,
        // the subtitle shown (-1 = none), as the official clients send it
        ...(streams.subtitleIndex !== undefined ? { SubtitleStreamIndex: streams.subtitleIndex } : {}),
      }),
    }).catch(() => undefined);
  }

  // ── subtitles through the server (serverSubtitles.ts; Android core ServerSubtitles) ────────

  /** The server's subtitle search in [languages] (RemoteSearch, best first). Throws [ServerSubtitlesError]. */
  async remoteSubtitles(item: MediaItem, languages: string[]): Promise<OnlineSubtitle[]> {
    const name = this.cfg.serverName || "The server";
    let found: OnlineSubtitle[] = [];
    let failure: ServerSubtitlesError | undefined;
    for (const lang of remoteSearchLanguages(languages)) {
      try {
        const o = await this.get<unknown>(`Items/${encodeURIComponent(fileEntry(item, this.kind))}/RemoteSearch/Subtitles/${encodeURIComponent(lang)}`, { IsPerfectMatch: false, MediaSourceId: item.mediaSourceId });
        found = found.concat(parseRemoteSubtitles(o));
      } catch (e) {
        const err = serverSubtitlesError(e instanceof HttpError ? e.status : 0, name, this.kind);
        if (err.reason === "NO_PERMISSION") throw err; // the other languages would be refused too
        failure = failure ?? err;
      }
    }
    if (!found.length) throw failure ?? nothingFoundError(this.kind, name, languages);
    return rankRemoteSubtitles(distinctResults(found), languages);
  }

  /** Have the server download [subtitleId] for [item]: it becomes an external stream of the item. */
  async downloadRemoteSubtitle(item: MediaItem, subtitleId: string): Promise<void> {
    const res = await request(`${this.cfg.baseUrl}/Items/${encodeURIComponent(fileEntry(item, this.kind))}/RemoteSearch/Subtitles/${encodeURIComponent(subtitleId)}${qs({ MediaSourceId: item.mediaSourceId })}`,
      { method: "POST", headers: this.headers(), timeoutMs: 60_000 }).catch(() => null);
    if (!res || !res.ok) throw serverSubtitlesError(res ? res.status : 0, this.cfg.serverName || "The server", this.kind);
  }

  /** [item]'s subtitle streams as the server lists them now (fresh: after a download, on open). */
  async subtitleStreams(item: MediaItem): Promise<ServerSubtitle[]> {
    const o = await this.get<Record<string, unknown>>(`Users/${encodeURIComponent(this.cfg.userId)}/Items/${encodeURIComponent(item.id)}`, { Fields: "MediaSources" });
    const sources = (o.MediaSources ?? []) as Record<string, unknown>[];
    const src = sources.filter((s) => s.Id === item.mediaSourceId)[0] ?? sources[0];
    return src && Array.isArray(src.MediaStreams) ? subtitleStreams(src.MediaStreams as Record<string, unknown>[]) ?? [] : [];
  }

  /** Mark watched / unwatched (card menu): POST / DELETE /Users/{uid}/PlayedItems/{id}. */
  async setPlayed(itemId: string, played: boolean): Promise<void> {
    const res = await request(`${this.cfg.baseUrl}/Users/${encodeURIComponent(this.cfg.userId)}/PlayedItems/${encodeURIComponent(itemId)}`, { method: played ? "POST" : "DELETE", headers: this.headers() });
    if (!res.ok) throw new HttpError(res.status, `HTTP ${res.status}`);
  }

  /**
   * The ♡ toggle: POST (add) / DELETE (remove) /Users/{uid}/FavoriteItems/{id} — only while the
   * server's Settings → Servers "Use favorites" is on (favoritesStore.ts decides). Emby shares it.
   */
  async setFavorite(itemId: string, favorite: boolean): Promise<void> {
    const res = await request(`${this.cfg.baseUrl}/Users/${encodeURIComponent(this.cfg.userId)}/FavoriteItems/${encodeURIComponent(itemId)}`, { method: favorite ? "POST" : "DELETE", headers: this.headers() });
    if (!res.ok) throw new HttpError(res.status, `HTTP ${res.status}`);
  }

  image(itemId: string, type: "Primary" | "Backdrop" | "Thumb", tag: string | undefined, maxHeight: number): string | undefined {
    if (!tag) return undefined;
    return `${this.cfg.baseUrl}/Items/${encodeURIComponent(itemId)}/Images/${type}${qs({ maxHeight, tag, quality: 90 })}`;
  }
}

/** Settings → Home → Up Next options, as the Jellyfin / Emby Next Up query takes them. */
export interface NextUpOptions { maxDays?: number; rewatching?: boolean; now?: number }

/** Shows/NextUp query (JellyfinClient.nextUp). Pure: unit-tested. */
export function nextUpParams(userId: string, limit: number, fields: string, o: NextUpOptions): Record<string, string | number | boolean | undefined> {
  const days = o.maxDays ?? 0;
  return {
    UserId: userId, Limit: limit, Fields: fields,
    NextUpDateCutoff: days > 0 ? new Date((o.now ?? Date.now()) - days * 86_400_000).toISOString() : undefined,
    // in-progress episodes already live in Continue Watching
    EnableResumable: false,
    EnableRewatching: !!o.rewatching,
    DisableFirstEpisode: false,
  };
}

/** "Imdb.tt1,Tmdb.2,…" for AnyProviderIdEquals (distinct; "" when there are none). Pure: unit-tested. */
export function anyProviderIds(ids: Array<Record<string, string>>): string {
  const out: string[] = [];
  for (const p of ids) {
    for (const [k, label] of [["imdb", "Imdb"], ["tmdb", "Tmdb"], ["tvdb", "Tvdb"]]) {
      const v = p[k];
      if (v && out.indexOf(`${label}.${v}`) < 0) out.push(`${label}.${v}`);
    }
  }
  return out.join(",");
}

const JF_SORT: Record<BrowseSort, [string, boolean]> = {
  added: ["DateCreated,SortName", true], title: ["SortName", false], year: ["PremiereDate,ProductionYear,SortName", true],
  rating: ["CommunityRating,SortName", true], lastPlayed: ["DatePlayed,SortName", true],
};

/** /Users/{uid}/Views → libraries. Pure: unit-tested. */
export function parseViews(o: unknown, cfg: Pick<JellyfinLikeConfig, "kind" | "serverId" | "serverName">): Library[] {
  return (((o as Record<string, unknown>)?.Items ?? []) as Record<string, unknown>[]).filter((v) => v.Id).map((v) => {
    const t = String(v.CollectionType ?? "").toLowerCase();
    return {
      kind: cfg.kind, serverId: cfg.serverId, serverName: cfg.serverName, id: String(v.Id), title: String(v.Name ?? v.Id),
      type: t === "movies" ? "movies" as const : t === "tvshows" ? "shows" as const : "other" as const,
    };
  });
}

/**
 * A `Person` BaseItemDto → details: `PremiereDate` = born, `EndDate` = died,
 * `ProductionLocations[0]` = birthplace, `Overview` = biography. Pure: unit-tested.
 */
export function parsePersonDetails(o: unknown, cfg: Pick<JellyfinLikeConfig, "kind" | "baseUrl" | "serverId">): PersonDetails | null {
  const p = (o ?? {}) as Record<string, unknown>;
  if (!p.Id || !p.Name) return null;
  const date = (v: unknown) => (typeof v === "string" && /^\d{4}-\d{2}-\d{2}/.test(v) && v.indexOf("0001-") !== 0 ? v.slice(0, 10) : undefined);
  const tag = ((p.ImageTags ?? {}) as Record<string, string>).Primary;
  const ids = (p.ProviderIds ?? {}) as Record<string, unknown>;
  const id = (name: string) => { for (const k in ids) if (k.toLowerCase() === name) return String(ids[k] ?? "").trim() || undefined; return undefined; };
  const places = Array.isArray(p.ProductionLocations) ? (p.ProductionLocations as unknown[]).filter((x) => typeof x === "string" && x.trim()) as string[] : [];
  const imdb = (id("imdb") || "").toLowerCase();
  const tmdb = id("tmdb") || "";
  return {
    kind: cfg.kind, serverId: cfg.serverId, id: String(p.Id), name: String(p.Name),
    overview: typeof p.Overview === "string" && p.Overview.trim() ? p.Overview.trim() : undefined,
    birthDate: date(p.PremiereDate), deathDate: date(p.EndDate), birthPlace: places[0],
    photo: tag ? `${cfg.baseUrl}/Items/${encodeURIComponent(String(p.Id))}/Images/Primary${qs({ maxHeight: 480, tag, quality: 90 })}` : undefined,
    imdb: /^nm\d{5,}$/.test(imdb) ? imdb : undefined, tmdb: /^\d+$/.test(tmdb) ? tmdb : undefined,
  };
}

/** /Persons → people. Pure: unit-tested. */
export function parsePersons(o: unknown, cfg: Pick<JellyfinLikeConfig, "kind" | "baseUrl" | "serverId">): PersonRef[] {
  return (((o as Record<string, unknown>)?.Items ?? []) as Record<string, unknown>[]).filter((p) => p.Id && p.Name).map((p) => {
    const tag = ((p.ImageTags ?? {}) as Record<string, string>).Primary ?? (p.PrimaryImageTag as string | undefined);
    return {
      kind: cfg.kind, serverId: cfg.serverId, id: String(p.Id), name: String(p.Name),
      photo: tag ? `${cfg.baseUrl}/Items/${encodeURIComponent(String(p.Id))}/Images/Primary${qs({ maxHeight: 240, tag, quality: 90 })}` : undefined,
    };
  });
}

const isVirtual = (o: Record<string, unknown>): boolean => String(o.LocationType ?? "").toLowerCase() === "virtual";
const isMissingEpisode = (o: Record<string, unknown>): boolean => o.Type === "Episode" && isVirtual(o);

/** A listing's episodes without a file (numbered ones: others can't be told from the real ones). */
export function parseMissing(rows: Record<string, unknown>[], cfg: Pick<JellyfinLikeConfig, "kind" | "baseUrl" | "serverId" | "serverName">): MissingEpisode[] {
  const out: MissingEpisode[] = [];
  for (const o of rows) {
    const e = isMissingEpisode(o) ? parseItem(o, cfg) : null;
    if (!e || e.season == null || e.episode == null) continue;
    out.push({
      key: `missing:${e.key}`, kind: e.kind, serverId: e.serverId, id: e.id, title: e.title, seriesTitle: e.seriesTitle,
      season: e.season, episode: e.episode, episodeEnd: e.episodeEnd, overview: e.overview,
      premiere: typeof o.PremiereDate === "string" ? o.PremiereDate : undefined, art: e.thumb ?? e.backdrop,
    });
  }
  return out;
}

/** BaseItemDto → MediaItem (null for types the TV app doesn't show). Pure: unit-tested. */
export function parseItem(o: Record<string, unknown>, cfg: Pick<JellyfinLikeConfig, "kind" | "baseUrl" | "serverId" | "serverName">): MediaItem | null {
  const id = o.Id as string | undefined;
  if (!id) return null;
  const t = String(o.Type ?? "");
  const type: MediaType = t === "Movie" ? "movie" : t === "Episode" ? "episode" : t === "Series" ? "show" : t === "Season" ? "season" : t === "BoxSet" ? "collection" : t === "TvChannel" || t === "LiveTvChannel" || t === "Program" || t === "LiveTvProgram" ? "channel" : "other";
  if (type === "other" || type === "season") return null;
  const tags = (o.ImageTags ?? {}) as Record<string, string>;
  const backdrops = (o.BackdropImageTags ?? []) as string[];
  const parentBackdrops = (o.ParentBackdropImageTags ?? []) as string[];
  const user = (o.UserData ?? {}) as Record<string, unknown>;
  const providers = idRecord(jellyfinProviderIds(o.ProviderIds as Record<string, unknown> | undefined));
  const img = (itemId: string | undefined, kind: string, tag: string | undefined, h: number) =>
    itemId && tag ? `${cfg.baseUrl}/Items/${encodeURIComponent(itemId)}/Images/${kind}${qs({ maxHeight: h, tag, quality: 90 })}` : undefined;
  const seriesId = o.SeriesId as string | undefined;
  const logoRef = jellyfinLogo(o);
  // the poster's BlurHash (keyed by image tag), for the ambient colour when pixels can't be read
  const hashes = ((o.ImageBlurHashes ?? {}) as Record<string, Record<string, string>>).Primary ?? {};
  const posterTag = type === "episode" ? (o.SeriesPrimaryImageTag as string | undefined) ?? tags.Primary : tags.Primary;
  const blurHash = (posterTag && hashes[posterTag]) || Object.keys(hashes).map((k) => hashes[k])[0] || undefined;
  const ticks = (o.RunTimeTicks as number | undefined) ?? undefined;
  const pos = (user.PlaybackPositionTicks as number | undefined) ?? undefined;
  const sources = (o.MediaSources ?? []) as Record<string, unknown>[];
  const last = user.LastPlayedDate ? Date.parse(String(user.LastPlayedDate)) : undefined;
  const added = o.DateCreated ? Date.parse(String(o.DateCreated)) : undefined;
  const item: MediaItem = {
    key: `${cfg.kind}:${cfg.serverId}:${id}`,
    kind: cfg.kind,
    serverId: cfg.serverId,
    serverName: cfg.serverName,
    id,
    type,
    title: String(o.Name ?? ""),
    seriesTitle: (o.SeriesName as string | undefined) ?? undefined,
    seriesId,
    seasonId: type === "episode" ? (o.SeasonId as string | undefined) ?? undefined : undefined,
    season: (o.ParentIndexNumber as number | undefined) ?? undefined,
    episode: (o.IndexNumber as number | undefined) ?? undefined,
    episodeEnd: type === "episode" ? (o.IndexNumberEnd as number | undefined) ?? undefined : undefined,
    year: (o.ProductionYear as number | undefined) ?? undefined,
    overview: (o.Overview as string | undefined) ?? undefined,
    rating: (o.OfficialRating as string | undefined) ?? undefined,
    genres: (o.Genres as string[] | undefined) ?? undefined,
    durationMs: ticks ? Math.round(ticks / TICKS_PER_MS) : undefined,
    positionMs: pos ? Math.round(pos / TICKS_PER_MS) : undefined,
    lastPlayedAt: last && !isNaN(last) ? last : undefined,
    addedAt: added && !isNaN(added) ? added : undefined,
    played: user.Played === true,
    poster: type === "episode"
      ? img(seriesId, "Primary", o.SeriesPrimaryImageTag as string | undefined, 420) ?? img(id, "Primary", tags.Primary, 420)
      : img(id, "Primary", tags.Primary, 420),
    thumb: img(id, "Primary", tags.Primary, 360) ?? img(id, "Thumb", tags.Thumb, 360),
    backdrop: img(id, "Backdrop", backdrops[0], 1080) ?? img(o.ParentBackdropItemId as string | undefined ?? seriesId, "Backdrop", parentBackdrops[0], 1080),
    logo: logoRef ? `${cfg.baseUrl}${logoRef.path}${qs({ maxWidth: LOGO_MAX_W, maxHeight: LOGO_MAX_H, tag: logoRef.tag, quality: 90 })}` : undefined,
    providerIds: providers,
    blurHash,
    releaseDate: typeof o.PremiereDate === "string" && o.PremiereDate.length >= 10 ? o.PremiereDate.slice(0, 10) : undefined,
    unwatched: type === "show" && user.UnplayedItemCount != null ? Number(user.UnplayedItemCount) : undefined,
    started: type === "show" && user.UnplayedItemCount != null && Number(o.RecursiveItemCount ?? 0) > Number(user.UnplayedItemCount) ? true : undefined,
    childCount: type === "collection" && o.ChildCount != null ? Number(o.ChildCount) : undefined,
    score: Number(o.CommunityRating ?? 0) > 0 ? Number(o.CommunityRating) : undefined,
    sortTitle: (o.SortName as string | undefined) || undefined,
    favorite: user.IsFavorite === true ? true : undefined,
    mediaSourceId: (sources[0]?.Id as string | undefined) ?? undefined,
    media: sources[0] ? jfMedia(sources[0]) : undefined,
    files: sources.length > 1 ? sources.map((s) => ({ mediaSourceId: (s.Id as string | undefined) ?? undefined, media: jfMedia(s) })) : undefined,
    people: Array.isArray(o.People) ? (o.People as Record<string, unknown>[]).slice(0, 16).map((pp): Person => ({
      name: String(pp.Name ?? ""),
      role: (pp.Type === "Director" ? "Director" : (pp.Role as string | undefined)) || undefined,
      photo: img(pp.Id as string | undefined, "Primary", pp.PrimaryImageTag as string | undefined, 240),
      id: pp.Id != null && pp.Id !== "" ? String(pp.Id) : undefined, kind: cfg.kind, serverId: cfg.serverId,
      job: pp.Type === "Director" ? "director" : pp.Type === "Writer" ? "writer" : "actor",
    })).filter((pp) => pp.name) : undefined,
  };
  // browser build: YouTube trailers (Details' fallback when the server has no local one)
  if (BROWSER_OR_TEST && Array.isArray(o.RemoteTrailers)) { const yt = youTubeList(o.RemoteTrailers); if (yt) item.youtubeTrailers = yt; }
  return item;
}

function youTubeList(o: unknown): MediaItem["youtubeTrailers"] {
  const r = rankYouTubeTrailers(jellyfinRemoteTrailers(o));
  return r.length ? r : undefined;
}

/** A MediaSource's subtitle streams (undefined: none listed). */
/** The library entry of the file that plays: a further Jellyfin file is one of its own (the server keeps a subtitle beside that one's file). */
const fileEntry = (item: MediaItem, kind: string): string => (kind === "jellyfin" && item.fileId !== undefined && item.mediaSourceId ? item.mediaSourceId : item.id);

export function subtitleStreams(streams: Record<string, unknown>[]): ServerSubtitle[] | undefined {
  const out = streams.filter((x) => x.Type === "Subtitle" && x.Index != null).map((x) => ({
    id: String(x.Index), codec: String(x.Codec ?? "").toLowerCase(), language: (x.Language as string | undefined) || undefined,
    title: (x.Title as string | undefined) || undefined,
    isForced: !!x.IsForced, isDefault: !!x.IsDefault, isHearingImpaired: !!x.IsHearingImpaired || /SDH/.test(String(x.Title ?? "")), external: !!x.IsExternal,
  }));
  return out.length ? out : undefined;
}

/** MediaSource → resolution / HDR / audio / container / size. Pure: unit-tested. */
export function jfMedia(src: Record<string, unknown>): MediaInfo {
  const streams = (src.MediaStreams ?? []) as Record<string, unknown>[];
  const v = streams.filter((x) => x.Type === "Video")[0];
  const a = streams.filter((x) => x.Type === "Audio" && x.IsDefault)[0] ?? streams.filter((x) => x.Type === "Audio")[0];
  const w = Number(v?.Width ?? 0);
  const resolution = w >= 3200 ? "4K" : w >= 1800 ? "1080p" : w >= 1200 ? "720p" : w > 0 ? "SD" : undefined;
  const range = String(v?.VideoRangeType ?? v?.VideoRange ?? "");
  const hdr = /DOVI/i.test(range) ? "Dolby Vision" : /HDR10\+/i.test(range) ? "HDR10+" : /HDR10|HDR/i.test(range) ? "HDR10" : /HLG/i.test(range) ? "HLG" : undefined;
  const ch = Number(a?.Channels ?? 0);
  const atmos = /atmos/i.test(String(a?.Profile ?? "") + String(a?.DisplayTitle ?? ""));
  const audio = atmos ? "Atmos" : ch >= 8 ? "7.1" : ch >= 6 ? "5.1" : ch === 2 ? "Stereo" : undefined;
  const layout = ch >= 8 ? "7.1" : ch >= 6 ? "5.1" : ch === 2 ? "Stereo" : ch === 1 ? "Mono" : "";
  const vc = String(v?.Codec ?? "").toLowerCase();
  return {
    id: (src.Id as string | undefined) || undefined, name: (src.Name as string | undefined) || undefined,
    durationMs: src.RunTimeTicks ? Math.round(Number(src.RunTimeTicks) / TICKS_PER_MS) : undefined, linked: src.Type === "Grouping" ? true : undefined,
    resolution, hdr, audio, container: (src.Container as string | undefined) || undefined, sizeBytes: Number(src.Size ?? 0) || undefined,
    bitrateKbps: Math.round(Number(src.Bitrate ?? 0) / 1000) || undefined, height: Number(v?.Height ?? 0) || undefined,
    audioLanguage: a && a.Language ? String(a.Language) : undefined,
    subtitles: subtitleStreams(streams),
    audioStreams: src.MediaStreams ? jellyfinAudioStreams(streams) : undefined,
    audioLabel: a ? [languageName(a.Language as string | undefined), layout].filter(Boolean).join(" ") : undefined,
    audioCodec: a && a.Codec ? String(a.Codec).toUpperCase() : undefined,
    videoCodec: vc === "h264" ? "H.264" : vc === "hevc" || vc === "h265" ? "HEVC" : vc ? vc.toUpperCase() : undefined,
  };
}
