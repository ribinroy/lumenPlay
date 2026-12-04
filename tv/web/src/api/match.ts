/**
 * Identify / Fix Match (TODO item 8): the server-side metadata match of a movie or a whole show.
 * One [MatchService] per signed-in server (Plex: api/plexMatch.ts; Jellyfin / Emby:
 * api/jellyfinMatch.ts) — search candidates (title + year, or an IMDb / TMDb / TVDb id), apply
 * one, refresh the metadata, unmatch — and the pure bits both share: the search box's query
 * parser, the candidate model and the error texts. matchPlan.ts runs an action on every server
 * that has the title. Mirrors the Android :core MatchService.
 */
import { HttpError } from "../http";
import type { MediaItem, ServerKind } from "../model";
import { externalIds, idRecord, type ProviderIds } from "../providerIds";

/** What the user asked for in the More / card menu. */
export type MatchAction = "identify" | "refresh" | "unmatch";

/** One search result a server offers for the title. */
export interface MatchCandidate {
  /** Unique within one search (Plex guid; Jellyfin provider + ids). */
  key: string;
  name: string;
  year?: number;
  overview?: string;
  /** Absolute image URL (may be a provider's CDN), when the server sends one. */
  poster?: string;
  /** imdb / tmdb / tvdb (lower-case keys) the candidate carries — what the other servers match on. */
  providerIds: Record<string, string>;
  /** "TheMovieDb", "Plex Movie"… (the row's small source line). */
  source?: string;
  /** The server's own confidence 0–100 (Plex). */
  score?: number;
  /** What the server needs back to apply it (Plex: the guid; Jellyfin / Emby: the RemoteSearchResult). */
  payload: unknown;
}

/** The search box parsed: a title (+ year) or provider ids. */
export interface MatchQuery { title: string; year?: number; ids: ProviderIds }

export type MatchFailure = "forbidden" | "notFound" | "offline" | "noMatch" | "noIds" | "unsupported" | "failed";

/** A server said no ([reason] picks the text the result row shows). */
export class MatchError extends Error {
  constructor(readonly reason: MatchFailure, message?: string) { super(message ?? reason); }
}

/** One server's match operations for the signed-in user. */
export interface MatchService {
  readonly kind: ServerKind;
  readonly serverId: string;
  readonly serverName: string;
  /** May this user change matches here (Jellyfin / Emby: an administrator; Plex: the owner)? Never throws. */
  canMatch(): Promise<boolean>;
  /** Candidates for [item] (a movie or a show) — by [q]'s ids when it has any, else title + year. */
  search(item: MediaItem, q: MatchQuery): Promise<MatchCandidate[]>;
  apply(item: MediaItem, c: MatchCandidate): Promise<void>;
  /** Re-download the metadata and art, keeping the match. */
  refresh(item: MediaItem): Promise<void>;
  /** Clear the match (Plex: unmatch; Jellyfin / Emby: empty ProviderIds). */
  unmatch(item: MediaItem): Promise<void>;
  /** The ids the server has for [item] now (after an apply: what the other servers match on). */
  currentIds(item: MediaItem): Promise<Record<string, string>>;
}

/** Only movies and whole shows are identified (seasons / episodes follow their show). */
export function canIdentify(item: MediaItem): boolean { return item.type === "movie" || item.type === "show"; }

const IMDB_IN = /\btt\d{5,}\b/i;
const TMDB_IN = /(?:\btmdb[\s:=#-]*|themoviedb\.org\/(?:movie|tv)\/)(\d+)/i;
const TVDB_IN = /(?:\btvdb[\s:=#-]*|thetvdb\.com\/[^\s]*?[?&]id=)(\d+)/i;
const TRAILING_YEAR = /^(.*?)[\s,]*\(?((?:18|19|20)\d{2})\)?\s*$/;

/**
 * The search box: an IMDb id ("tt0111161", or an imdb.com link), "tmdb:12345" / "tmdb 12345" /
 * a themoviedb.org link, "tvdb:81189" → ids; anything else is a title with an optional trailing
 * year ("Thuppakki 2012", "Thuppakki (2012)"; a future year is part of the title: "Blade Runner
 * 2049"). Pure, unit-tested.
 */
export function parseMatchQuery(text: string, thisYear: number = new Date().getFullYear()): MatchQuery {
  const s = (text || "").trim();
  const imdb = IMDB_IN.exec(s);
  const tmdb = TMDB_IN.exec(s);
  const tvdb = TVDB_IN.exec(s);
  const ids = externalIds(imdb ? imdb[0] : null, tmdb ? tmdb[1] : null, tvdb ? tvdb[1] : null);
  if (ids.imdb || ids.tmdb || ids.tvdb) return { title: "", ids };
  const m = TRAILING_YEAR.exec(s);
  if (m && m[1].trim() && Number(m[2]) <= thisYear + 2) return { title: m[1].trim(), year: Number(m[2]), ids: {} };
  return { title: s, ids: {} };
}

/** The search box pre-filled for [item]: "Thuppakki 2012". */
export function defaultQueryText(item: MediaItem): string {
  const title = item.type === "episode" || item.type === "season" ? item.seriesTitle ?? item.title : item.title;
  return [title, item.year ? String(item.year) : null].filter(Boolean).join(" ");
}

/** Has [q] anything to search for? */
export function isSearchable(q: MatchQuery): boolean { return !!(q.title || q.ids.imdb || q.ids.tmdb || q.ids.tvdb); }

/** Do two id sets name the same title (a shared IMDb / TMDb / TVDb id)? */
export function sameIds(a: Record<string, string>, b: Record<string, string>): boolean {
  return (["imdb", "tmdb", "tvdb"] as const).some((k) => !!a[k] && a[k] === b[k]);
}

/** HTTP failures → the reason the result row shows. */
export function matchFailure(e: unknown): MatchFailure {
  if (e instanceof MatchError) return e.reason;
  if (e instanceof HttpError) {
    if (e.status === 401 || e.status === 403) return "forbidden";
    if (e.status === 404) return "notFound";
    if (e.status === 0) return "offline";
  }
  if (e instanceof TypeError) return "offline"; // fetch: network / CORS
  return "failed";
}

/** The short reason after "✕" in a result row ("Jellyfin ✕ needs an admin user"). */
export function failureText(kind: ServerKind, reason: MatchFailure): string {
  switch (reason) {
    case "forbidden": return kind === "plex" ? "needs the server owner" : "needs an admin user";
    case "notFound": return "title not found on the server";
    case "offline": return "server didn't answer";
    case "noMatch": return "no matching result";
    case "noIds": return "no IMDb / TMDb id to match on";
    case "unsupported": return "not supported for this title";
    default: return "failed";
  }
}

/** The ids of [q] as a MediaItem-style record. */
export function queryIds(q: MatchQuery): Record<string, string> { return idRecord(q.ids); }
