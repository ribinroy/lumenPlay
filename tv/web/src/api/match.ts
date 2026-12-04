/**
 * Identify / Fix Match (TODO item 8): the server-side metadata match of a movie or a whole show.
 * One [MatchService] per signed-in server (Plex: api/plexMatch.ts; Jellyfin / Emby:
 * api/jellyfinMatch.ts) — search candidates (title + year, or an IMDb / TMDb / TVDb id), apply
 * one, refresh the metadata, unmatch — and the pure bits they share: the search field's query
 * parser, the candidate model, the user-facing error texts. matchPlan.ts runs an action on every
 * server that has the title. Mirrors the Android :core identify package (MatchModels,
 * MatchQueryParser, MatchService, MatchErrors); spec/cases/identify.json binds both.
 */
import { HttpError } from "../http";
import { KIND_LABEL, type ServerKind } from "../model";
import type { MediaItem } from "../model";
import { externalIds, type ProviderIds } from "../providerIds";

/** What the user asked for on a title (movies and whole shows; seasons / episodes follow). */
export type MatchAction = "identify" | "refresh" | "unmatch";

/**
 * A search for candidates: free text (+ optional year), or provider ids (a pasted IMDb / TMDb /
 * TVDb id or link). With [ids] set the servers look the title up by id and [title] is unused.
 */
export interface MatchQuery { title: string | null; year: number | null; ids: ProviderIds }

/** One match a server proposes for a title. */
export interface MatchCandidate {
  /** The server whose search found it ("<kind>:<serverId>"). */
  server: string;
  name: string;
  year?: number;
  overview?: string;
  /** Absolute http(s) URL on the metadata provider (no server token needed). */
  poster?: string;
  /** imdb / tmdb / tvdb (lower-case keys); empty for Plex's own agent (`plex://` guids). */
  ids: Record<string, string>;
  /** Who found it: "Plex", "TheMovieDb", "TheTVDB"… */
  source: string;
  /** What that server needs back to apply it: the Plex guid, or Jellyfin's whole RemoteSearchResult. */
  ref: unknown;
}

/** Why a server was left out of an action (no request was sent to it). */
export type SkipReason = "not-allowed" | "no-shared-id";

/** Identify / Fix Match on ONE server ("<kind>:<serverId>" = [server]). */
export interface MatchService {
  readonly kind: ServerKind;
  readonly server: string;
  readonly serverName: string;
  /** May the signed-in user change this server's matches (Jellyfin / Emby: an administrator; Plex: the owner / admin)? Never throws. */
  canEdit(): Promise<boolean>;
  /** Candidates for [target] (a movie or show of this server) by title + year, or by provider ids. */
  search(target: MediaItem, q: MatchQuery): Promise<MatchCandidate[]>;
  /** Re-match [target] to [c] (one of this server's own [search] results). */
  apply(target: MediaItem, c: MatchCandidate): Promise<void>;
  /** Re-download [target]'s metadata and art, keeping its match. */
  refresh(target: MediaItem): Promise<void>;
  /** Clear [target]'s match. */
  unmatch(target: MediaItem): Promise<void>;
}

/** An id lookup on a server found nothing that is the chosen title. */
export class MatchNotFound extends Error {
  constructor(readonly kind: ServerKind) { super(`${KIND_LABEL[kind]} couldn't find this title by its id.`); }
}

const IMDB = /\btt\d{5,}\b/i;
const TMDB_LINK = /themoviedb\.org\/(?:movie|tv)\/(\d+)/i;
const TMDB = /^tmdb[\s:-]*(\d+)$/i;
const TVDB = /^tvdb[\s:-]*(\d+)$/i;
const YEAR = /^(.*?)\s*\((\d{4})\)$/;

/**
 * What the user typed into the Identify search field (MatchQueryParser.parse):
 * - an IMDb id or link ("tt0111161", "https://www.imdb.com/title/tt0111161/") → by id;
 * - a TMDb link ("themoviedb.org/movie/603-the-matrix") or "tmdb:603" / "tmdb-603" → by id;
 * - "tvdb:81189" / "tvdb 81189" → by id;
 * - anything else is a title; a trailing "(2012)" is its year. Only a year in brackets counts,
 *   so "Blade Runner 2049" stays a title.
 */
export function parseMatchQuery(text: string): MatchQuery {
  const t = (text || "").trim();
  const imdb = IMDB.exec(t);
  if (imdb) return { title: null, year: null, ids: externalIds(imdb[0], null, null) };
  const tmdb = TMDB_LINK.exec(t) || TMDB.exec(t);
  if (tmdb) return { title: null, year: null, ids: externalIds(null, tmdb[1], null) };
  const tvdb = TVDB.exec(t);
  if (tvdb) return { title: null, year: null, ids: externalIds(null, null, tvdb[1]) };
  const y = YEAR.exec(t);
  const n = y ? Number(y[2]) : NaN;
  const year = n >= 1870 && n <= 2200 ? n : null;
  const title = (year !== null && y ? y[1] : t).trim();
  return { title: title || null, year, ids: {} };
}

/** The field's starting text for a title: "Thuppakki (2012)", or just the title (MatchQueryParser.prefill). */
export function prefillQuery(title: string, year?: number | null): string { return year != null ? `${title} (${year})` : title; }

/** By id (a pasted IMDb / TMDb / TVDb id)? */
export function byId(q: MatchQuery): boolean { return !!(q.ids.imdb || q.ids.tmdb || q.ids.tvdb); }

/** Nothing to search for. */
export function isBlankQuery(q: MatchQuery): boolean { return !byId(q) && !(q.title && q.title.trim()); }

/** Do two id sets name the same title (a shared IMDb / TMDb / TVDb id)? */
export function sameIds(a: Record<string, string>, b: Record<string, string>): boolean {
  return (["imdb", "tmdb", "tvdb"] as const).some((k) => !!a[k] && a[k] === b[k]);
}

/** "plex:abc" → "plex". */
export function kindOf(server: string): ServerKind { return server.slice(0, server.indexOf(":")) as ServerKind; }

/** The user-facing reason for a skipped server (MatchPlanner.message). */
export function skipMessage(reason: SkipReason, kind: ServerKind): string {
  if (reason === "not-allowed") return kind === "plex" ? "Only the Plex server's owner can change matches." : `Your ${KIND_LABEL[kind]} user isn't an administrator.`;
  return `No IMDb or TMDb id to find it on ${KIND_LABEL[kind]}.`;
}

/** User-facing text for a failed server call (MatchErrors.message). */
export function errorMessage(e: unknown, kind: ServerKind): string {
  const label = KIND_LABEL[kind];
  if (e instanceof MatchNotFound) return e.message;
  if (e instanceof HttpError) {
    if (e.status === 401 || e.status === 403) return skipMessage("not-allowed", kind);
    if (e.status === 404) return `${label} doesn't have this title any more.`;
    if (e.status === 0) return `Couldn't reach ${label}.`;
    return `${label} answered with an error (HTTP ${e.status}).`;
  }
  if (e instanceof TypeError) return `Couldn't reach ${label}.`; // fetch: network / CORS
  return `${label}: something went wrong.`;
}

/** Only absolute http(s) URLs: a relative one would need the server's token to load. */
export function absoluteUrl(u: unknown): string | undefined {
  return typeof u === "string" && /^https?:\/\//i.test(u) ? u : undefined;
}
