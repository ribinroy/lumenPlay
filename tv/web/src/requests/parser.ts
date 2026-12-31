/**
 * The request server's JSON (seerr-api.yml, `/api/v1`) → models (Android core RequestParser.kt).
 * Pictures are TMDb paths; they become image.tmdb.org URLs, and only a plain file name is accepted.
 */
import { REQUEST_SERVER, type MediaItem, type RequestState } from "../model";
import {
  refId, seasonState, titleState, type RequestEntry, type RequestQuota, type RequestQuotas, type RequestRef, type RequestServerInfo,
  type RequestTitle, type RequestUser,
} from "./rules";

type O = Record<string, unknown>;
const obj = (x: unknown): O => (x && typeof x === "object" && !Array.isArray(x) ? (x as O) : {});
const objs = (x: unknown): O[] => (Array.isArray(x) ? x.filter((v) => !!v && typeof v === "object") as O[] : []);
const str = (x: unknown): string | undefined => (typeof x === "string" ? x || undefined : typeof x === "number" ? String(x) : undefined);
const num = (x: unknown): number | undefined => (typeof x === "number" && isFinite(x) ? x : typeof x === "string" && /^-?\d+(\.\d+)?$/.test(x) ? Number(x) : undefined);
const int = (x: unknown): number | undefined => { const n = num(x); return n !== undefined && Math.floor(n) === n ? n : undefined; };
const bool = (x: unknown): boolean | undefined => (typeof x === "boolean" ? x : undefined);
const positive = (x: unknown): number | undefined => { const n = int(x); return n !== undefined && n > 0 ? n : undefined; };

const IMAGES = "https://image.tmdb.org/t/p/";
const MAX_CAST = 20;

export function tmdbImage(path: unknown, size: string): string | undefined {
  return typeof path === "string" && /^\/[A-Za-z0-9._-]+$/.test(path) ? IMAGES + size + path : undefined;
}

function yearOf(date: string | undefined): number | undefined {
  const y = date && /^\d{4}/.test(date) ? Number(date.slice(0, 4)) : 0;
  return y > 1800 ? y : undefined;
}

/** GET /status + GET /settings/public. Throws for anything that isn't a request server. */
export function parseInfo(url: string, status: unknown, pub: unknown): RequestServerInfo {
  const s = obj(pub);
  const version = str(obj(status).version);
  if (!version) throw new Error("not a request server");
  const type = int(s.mediaServerType);
  return {
    url, version,
    name: (str(s.applicationTitle) ?? "Requests").slice(0, 60),
    // Overseerr sends no type: it only knows Plex
    mediaServer: type === undefined || type === 1 ? "PLEX" : type === 2 ? "JELLYFIN" : type === 3 ? "EMBY" : "NONE",
    mediaServerName: str(s.jellyfinServerName)?.slice(0, 60) ?? null,
    mediaLogin: bool(s.mediaServerLogin) ?? true,
    localLogin: bool(s.localLogin) ?? true,
    movies4k: bool(s.movie4kEnabled) ?? false,
    series4k: bool(s.series4kEnabled) ?? false,
    partialRequests: bool(s.partialRequestsEnabled) ?? true,
    specials: bool(s.enableSpecialEpisodes) ?? false,
    seerr: type !== undefined,
  };
}

/** False while the server still waits for its first-run setup. */
export const initialized = (pub: unknown): boolean => bool(obj(pub).initialized) ?? true;

export function parseUser(x: unknown): RequestUser | null {
  const o = obj(x);
  const id = positive(o.id);
  if (!id) return null;
  const name = str(o.displayName) ?? str(o.username) ?? str(o.jellyfinUsername) ?? str(o.plexUsername) ?? str(o.email) ?? `User ${id}`;
  return { id, name: name.slice(0, 80), permissions: int(o.permissions) ?? 0 };
}

/** GET /user (API key only): who a request can be made as. */
export const parseUsers = (x: unknown): RequestUser[] => objs(obj(x).results).map(parseUser).filter((u): u is RequestUser => !!u);

function parseEntry(o: O): RequestEntry | null {
  const id = int(o.id), status = int(o.status);
  if (id === undefined || status === undefined) return null;
  return {
    id, status, is4k: bool(o.is4k) ?? false, userId: int(obj(o.requestedBy).id),
    seasons: objs(o.seasons).map((s) => int(s.seasonNumber)).filter((n): n is number => n !== undefined),
  };
}
const entries = (o: O): RequestEntry[] => objs(obj(o.mediaInfo).requests).map(parseEntry).filter((e): e is RequestEntry => !!e);

function itemOf(o: O, tv: boolean, state: RequestState): MediaItem | null {
  const id = positive(o.id);
  const title = str(o.title) ?? str(o.name);
  if (!id || !title) return null;
  const date = str(o.releaseDate) ?? str(o.firstAirDate);
  const media = obj(o.mediaInfo), ext = obj(o.externalIds);
  const providerIds: Record<string, string> = { tmdb: String(id) };
  const imdb = str(o.imdbId) ?? str(ext.imdbId) ?? str(media.imdbId);
  const tvdb = str(ext.tvdbId) ?? str(media.tvdbId);
  if (imdb) providerIds.imdb = imdb;
  if (tvdb) providerIds.tvdb = tvdb;
  const rid = refId({ tv, tmdbId: id });
  const score = num(o.voteAverage);
  const poster = tmdbImage(o.posterPath, "w500");
  return {
    key: `jellyfin:${REQUEST_SERVER}:${rid}`, kind: "jellyfin", serverId: REQUEST_SERVER, serverName: "Requests",
    id: rid, type: tv ? "show" : "movie", title, year: yearOf(date), overview: str(o.overview), providerIds,
    poster, thumb: poster, backdrop: tmdbImage(o.backdropPath, "w1280"),
    releaseDate: date?.slice(0, 10), score: score && score > 0 ? score : undefined, request: state,
  };
}

/** GET /search, /discover/trending: movies and shows; people and collections are left out. */
export function parseTitles(x: unknown, seerr: boolean): MediaItem[] {
  const out: MediaItem[] = [];
  for (const o of objs(obj(x).results)) {
    if (o.mediaType !== "movie" && o.mediaType !== "tv") continue;
    const it = itemOf(o, o.mediaType === "tv", titleState(int(obj(o.mediaInfo).status), entries(o), false, seerr));
    if (it && !out.some((p) => p.id === it.id)) out.push(it);
  }
  return out;
}

/** The age rating: the US one ("PG-13", "TV-MA") as the media servers show it, else any. */
function ratingOf(o: O): string | undefined {
  const pick = (rows: O[], of: (r: O) => string | undefined): string | undefined => {
    const us = rows.filter((r) => r.iso_3166_1 === "US").concat(rows.filter((r) => r.iso_3166_1 !== "US"));
    for (const r of us) { const v = of(r); if (v) return v; }
    return undefined;
  };
  const tv = obj(o.contentRatings).results;
  if (Array.isArray(tv)) return pick(objs(tv), (r) => str(r.rating));
  return pick(objs(obj(o.releases).results), (r) => objs(r.release_dates).map((d) => str(d.certification)).filter(Boolean)[0]);
}

/** GET /movie/{id} or /tv/{id}. */
export function parseDetails(x: unknown, ref: RequestRef, info: Pick<RequestServerInfo, "seerr" | "specials">): RequestTitle {
  const o = obj(x);
  const media = obj(o.mediaInfo);
  const requests = entries(o);
  const state = titleState(int(media.status), requests, false, info.seerr);
  const base = itemOf(o, ref.tv, state);
  if (!base) throw new Error("no title");
  const minutes = positive(o.runtime) ?? positive(Array.isArray(o.episodeRunTime) ? o.episodeRunTime[0] : undefined);
  const item: MediaItem = {
    ...base,
    durationMs: minutes ? minutes * 60_000 : undefined,
    genres: objs(o.genres).map((g) => str(g.name)).filter((g): g is string => !!g),
    rating: ratingOf(o),
    people: objs(obj(o.credits).cast).slice(0, MAX_CAST).filter((p) => !!str(p.name))
      .map((p) => ({ name: str(p.name) as string, role: str(p.character), photo: tmdbImage(p.profilePath, "w185") })),
  };
  const known: Record<number, O> = {};
  for (const s of objs(media.seasons)) { const n = int(s.seasonNumber); if (n !== undefined) known[n] = s; }
  const seasons = [];
  for (const s of objs(o.seasons)) {
    const n = int(s.seasonNumber), episodes = int(s.episodeCount) ?? 0;
    if (n === undefined || n < 0 || (n === 0 && !info.specials) || episodes === 0) continue;
    seasons.push({
      number: n, name: str(s.name) ?? (n === 0 ? "Specials" : `Season ${n}`), episodes, year: yearOf(str(s.airDate)),
      state: seasonState(n, int(obj(known[n]).status), requests, false),
      state4k: seasonState(n, int(obj(known[n]).status4k), requests, true),
    });
  }
  const order = (n: number) => (n === 0 ? 1e9 : n);
  seasons.sort((a, b) => order(a.number) - order(b.number));
  return { item, ref, state, state4k: titleState(int(media.status4k), requests, true, info.seerr), seasons, requests };
}

/** One of GET /request's entries before its title is looked up. */
export interface Listed { entry: RequestEntry; ref: RequestRef; mediaStatus: number | null }

/** GET /request: newest first; entries of titles without a TMDb id are left out. */
export function parseRequests(x: unknown): Listed[] {
  const out: Listed[] = [];
  for (const o of objs(obj(x).results)) {
    const media = obj(o.media);
    const entry = parseEntry(o);
    const tmdbId = positive(media.tmdbId);
    if (!entry || !tmdbId) continue;
    out.push({ entry, ref: { tv: (str(o.type) ?? str(media.mediaType)) === "tv", tmdbId }, mediaStatus: int(entry.is4k ? media.status4k : media.status) ?? null });
  }
  return out;
}

/** GET /user/{id}/quota. */
export function parseQuotas(x: unknown): RequestQuotas {
  const q = (v: unknown): RequestQuota => { const o = obj(v); return { limit: int(o.limit), days: int(o.days), remaining: int(o.remaining), restricted: bool(o.restricted) ?? false }; };
  return { movies: q(obj(x).movie), series: q(obj(x).tv) };
}

/** An error answer's own text: `message`, else `error`. */
export function parseMessage(text: string): string | null {
  try { const o = obj(JSON.parse(text)); return str(o.message) ?? str(o.error) ?? null; } catch { return null; }
}
