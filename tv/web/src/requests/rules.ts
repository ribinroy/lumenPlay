/**
 * The decisions and texts of the Requests feature (Android core RequestRules.kt / RequestModels.kt;
 * spec/cases/requests.json replays on both). Titles the user doesn't own, asked for through a Seerr /
 * Jellyseerr / Overseerr server they run at home. Such a title is a normal MediaItem on the pseudo
 * server [REQUEST_SERVER], so cards and rows draw it like any other. Pure.
 */
import { REQUEST_SERVER, type MediaItem, type RequestState } from "../model";
import { sameTitle } from "../titleIdentity";

export interface RequestRef { tv: boolean; tmdbId: number }

export const refId = (r: RequestRef): string => `${r.tv ? "tv" : "movie"}:${r.tmdbId}`;

export function parseRef(id: string): RequestRef | null {
  const m = /^(movie|tv):([1-9]\d{0,8})$/.exec(id);
  return m ? { tv: m[1] === "tv", tmdbId: Number(m[2]) } : null;
}

/** True for a title that comes from the request server. */
export const fromRequests = (item: MediaItem): boolean => item.serverId === REQUEST_SERVER;

/** The (type, TMDb id) of a request title; null for any other item. */
export const refOf = (item: MediaItem): RequestRef | null => (fromRequests(item) ? parseRef(item.id) : null);

export type RequestMediaServer = "PLEX" | "JELLYFIN" | "EMBY" | "NONE";

/** What a request server says about itself before anyone signs in. */
export interface RequestServerInfo {
  url: string; name: string; version: string; mediaServer: RequestMediaServer; mediaServerName: string | null;
  mediaLogin: boolean; localLogin: boolean; movies4k: boolean; series4k: boolean; partialRequests: boolean; specials: boolean;
  /** Seerr / Jellyseerr; false = Overseerr (its status 6 means "deleted", not "blocked"). */
  seerr: boolean;
}
export interface RequestUser { id: number; name: string; permissions: number }
/** "session": the browser holds the server's httpOnly cookie (same-origin only); "key": the API key, as [RequestUser]. */
export type RequestAuth = { type: "session" } | { type: "key"; key: string };
export interface RequestConnection { info: RequestServerInfo; user: RequestUser; auth: RequestAuth }

export interface RequestSeason { number: number; name: string; episodes: number; year?: number; state: RequestState; state4k: RequestState }
/** One request as the server lists it. [status] = MediaRequestStatus (1 pending … 5 completed). */
export interface RequestEntry { id: number; status: number; is4k: boolean; userId?: number; seasons: number[] }
export interface RequestTitle { item: MediaItem; ref: RequestRef; state: RequestState; state4k: RequestState; seasons: RequestSeason[]; requests: RequestEntry[] }
export interface MyRequest { id: number; item: MediaItem; state: RequestState; is4k: boolean; seasons: number[]; cancellable: boolean }
export interface RequestQuota { limit?: number; days?: number; remaining?: number; restricted?: boolean }
export interface RequestQuotas { movies: RequestQuota; series: RequestQuota }

export const PENDING = 1, APPROVED = 2, DECLINED = 3, FAILED = 4, COMPLETED = 5;

// Permission bits (server/lib/permissions.ts)
const ADMIN = 2, MANAGE_REQUESTS = 16, REQUEST = 32, REQUEST_4K = 1024, REQUEST_4K_MOVIE = 2048, REQUEST_4K_TV = 4096, REQUEST_MOVIE = 262144, REQUEST_TV = 524288;
// (division, not &: the server's number may outgrow 32 bits)
const bit = (p: number, b: number): boolean => Math.floor(p / b) % 2 === 1;
const has = (p: number, ...anyOf: number[]): boolean => bit(p, ADMIN) || anyOf.some((b) => bit(p, b));

/** MediaStatus → state; null = it says nothing (unknown, deleted). [seerr] false: 6 is "deleted". */
export function mediaState(status: number | null | undefined, seerr: boolean): RequestState | null {
  switch (status) {
    case 2: return "REQUESTED";
    case 3: return "PROCESSING";
    case 4: return "PARTIAL";
    case 5: return "AVAILABLE";
    case 6: return seerr ? "BLOCKED" : null;
    default: return null;
  }
}

const newest = (list: RequestEntry[]): RequestEntry | undefined => list.reduce<RequestEntry | undefined>((a, b) => (!a || b.id > a.id ? b : a), undefined);
const entryState = (e: RequestEntry | undefined): RequestState =>
  !e ? "NONE" : e.status === PENDING ? "REQUESTED" : e.status === APPROVED ? "PROCESSING" : e.status === DECLINED ? "DECLINED" : e.status === FAILED ? "FAILED" : "NONE";

/** A title's state: what the server has, else what its newest request of this quality says. */
export function titleState(mediaStatus: number | null | undefined, requests: RequestEntry[], is4k: boolean, seerr: boolean): RequestState {
  return mediaState(mediaStatus, seerr) ?? entryState(newest(requests.filter((r) => r.is4k === is4k)));
}

/** One request's own state ("My requests"); [mediaStatus] = its title's in the request's quality. */
export function requestState(status: number, mediaStatus: number | null | undefined): RequestState {
  switch (status) {
    case PENDING: return "REQUESTED";
    case DECLINED: return "DECLINED";
    case FAILED: return "FAILED";
    // done, but deleted from the library since: nothing to say
    case COMPLETED: return mediaStatus === 7 ? "NONE" : "AVAILABLE";
    default: return mediaStatus === 4 ? "PARTIAL" : mediaStatus === 5 ? "AVAILABLE" : "PROCESSING";
  }
}

/** A season's state: its own status, else an open request that includes it. */
export function seasonState(n: number, status: number | null | undefined, requests: RequestEntry[], is4k: boolean): RequestState {
  return mediaState(status, false) ?? entryState(newest(requests.filter((r) => r.is4k === is4k && r.seasons.indexOf(n) >= 0)));
}

/** Nothing open for it: it may be asked for (again). A failed one is retried by the admin. */
export const open = (s: RequestState): boolean => s === "NONE" || s === "DECLINED";

export const stateOf = (x: { state: RequestState; state4k: RequestState }, is4k: boolean): RequestState => (is4k ? x.state4k : x.state);

/** May this user ask for a movie / show in this quality at all? */
export function allowed(permissions: number, tv: boolean, is4k: boolean, info: Pick<RequestServerInfo, "movies4k" | "series4k">): boolean {
  if (!is4k) return has(permissions, REQUEST, tv ? REQUEST_TV : REQUEST_MOVIE);
  if (!(tv ? info.series4k : info.movies4k)) return false;
  return has(permissions, REQUEST_4K, tv ? REQUEST_4K_TV : REQUEST_4K_MOVIE);
}

/** The seasons of [t] that can still be asked for. */
export const openSeasons = (t: RequestTitle, is4k: boolean): RequestSeason[] => t.seasons.filter((s) => open(stateOf(s, is4k)));

/** Show the Request button (in this quality)? */
export function offers(t: RequestTitle, c: RequestConnection, is4k: boolean): boolean {
  if (!allowed(c.user.permissions, t.ref.tv, is4k, c.info) || t.state === "BLOCKED") return false;
  return t.ref.tv ? openSeasons(t, is4k).length > 0 : open(stateOf(t, is4k));
}

/** The season picker: [season] toggled in [picked] (null = "All seasons": every open one, or none). */
export function pick(picked: number[], openOnes: number[], season: number | null): number[] {
  if (season === null) return openOnes.every((n) => picked.indexOf(n) >= 0) ? [] : openOnes.slice();
  if (openOnes.indexOf(season) < 0) return picked;
  return picked.indexOf(season) >= 0 ? picked.filter((n) => n !== season) : picked.concat(season);
}

/** The picker's button. */
export function pickLabel(picked: number[], openOnes: number[]): string {
  if (!picked.length) return "Pick a season";
  if (picked.length === openOnes.length && openOnes.length > 1) return `Request all ${openOnes.length} seasons`;
  return picked.length === 1 ? "Request 1 season" : `Request ${picked.length} seasons`;
}

/** The user's own request that they may take back. */
export function cancellable(r: RequestEntry, user: RequestUser): boolean {
  return r.userId === user.id && (r.status === PENDING || (r.status !== COMPLETED && has(user.permissions, MANAGE_REQUESTS)));
}

/** Search's "Not in your library": [titles] minus the library results [owned] and what the server itself calls available. */
export function notOwned(titles: MediaItem[], owned: MediaItem[]): MediaItem[] {
  return titles.filter((t) => t.request !== "AVAILABLE" && !owned.some((o) => sameTitle(o, t)));
}

// ── texts ────────────────────────────────────────────────────────────────────────────────

const LABELS: Record<RequestState, string | null> = {
  NONE: null, REQUESTED: "Requested", PROCESSING: "Approved", PARTIAL: "Partly available", AVAILABLE: "Available",
  DECLINED: "Declined", FAILED: "Failed", BLOCKED: "Blocked",
};
export const stateLabel = (s: RequestState): string | null => LABELS[s];

const EXPLAIN: Record<RequestState, string | null> = {
  NONE: null,
  REQUESTED: "Waiting for the server's admin to approve it.",
  PROCESSING: "It shows up in your library once the server has it.",
  PARTIAL: "Some of it is in your library already.",
  AVAILABLE: "It's in your library.",
  DECLINED: "The server's admin turned this request down.",
  FAILED: "The server couldn't process the request. Its admin can try again.",
  BLOCKED: "The server's admin blocked this title.",
};
/** The line under the state on a title's page. */
export const explain = (s: RequestState): string | null => EXPLAIN[s];

/** A card's second line: the state, else "Movie · 2024". */
export function requestCardLine(tv: boolean, year: number | null | undefined, state: RequestState | null | undefined): string {
  return (state && stateLabel(state)) || [tv ? "Show" : "Movie", year ? String(year) : ""].filter(Boolean).join(" · ");
}

/** A row of "My requests": "Seasons 1, 3–5 · 4K". Null = nothing to add. */
export function requestLine(seasons: number[], is4k: boolean): string | null {
  const s = seasons.filter((n, i) => seasons.indexOf(n) === i).sort((a, b) => a - b);
  const runs: Array<[number, number]> = [];
  for (const n of s) { const l = runs[runs.length - 1]; if (l && l[1] === n - 1) l[1] = n; else runs.push([n, n]); }
  const text = s.length ? (s.length === 1 ? "Season " : "Seasons ") + runs.map(([a, b]) => (a === b ? `${a}` : `${a}–${b}`)).join(", ") : "";
  return [text, is4k ? "4K" : ""].filter(Boolean).join(" · ") || null;
}

/** "Movie · 2024 · Seasons 1–2 · 4K" (Android requestSub). */
export const requestSub = (r: MyRequest): string =>
  [requestCardLine(r.item.type === "show", r.item.year, null), requestLine(r.seasons, r.is4k)].filter(Boolean).join(" · ");

/** "2 of 5 movie requests left (every 7 days)"; null = no limit. */
export function quotaLine(q: RequestQuota, tv: boolean): string | null {
  if (!q.limit || q.limit <= 0) return null;
  const per = q.days && q.days > 0 ? ` (every ${q.days === 1 ? "day" : `${q.days} days`})` : "";
  return `${Math.max(0, q.remaining ?? 0)} of ${q.limit} ${tv ? "season" : "movie"} requests left${per}`;
}

export const UNREACHABLE = "Couldn't reach the request server.";
export const SIGNED_OUT = "The request server no longer accepts this sign-in. Connect it again in Settings → Servers.";
export const NOT_IN_YOUR_LIBRARY = "Not in your library";
export const API_KEY_NOTE = "An API key has admin rights on the request server. A user sign-in is safer; use a key only if you have to.";

/** What the server's refusal means, in plain words. [message] = its own text. */
export function errorText(code: number, message?: string | null): string {
  const m = (message ?? "").trim();
  const low = m.toLowerCase();
  const says = (s: string) => low.indexOf(s) >= 0;
  if (code === 202 || says("no seasons available")) return "There are no seasons left to request.";
  if (code === 409) return "This title is already requested.";
  if (says("csrf")) return "The request server has CSRF protection on, which blocks apps. Its admin can turn it off in its network settings.";
  if (says("quota")) return says("series") ? "You've reached the server's limit for show requests." : "You've reached the server's limit for movie requests.";
  if (says("permission to make")) return `Your account may not request ${says("series") ? "shows" : "movies"}${says("4k") ? " in 4K" : ""}.`;
  if (says("permission to delete")) return "The server doesn't let you cancel this request.";
  if (says("blocklisted") || says("blacklisted")) return "The server's admin blocked this title.";
  if (code === 401 || code === 403) return SIGNED_OUT;
  if (m) return `The request server says: ${m.slice(0, 160)}`;
  return `The request server answered with an error (HTTP ${code}).`;
}

/** Whose request it will be, and how many are left (Android RequestTitleUi.hint). */
export function requestHint(t: RequestTitle, c: RequestConnection, q: RequestQuotas | null): string | null {
  const normal = offers(t, c, false);
  if (t.state !== "BLOCKED" && !normal && open(t.state) && !allowed(c.user.permissions, t.ref.tv, false, c.info)) {
    return `Your account on ${c.info.name} may not request ${t.ref.tv ? "shows" : "movies"}.`;
  }
  if (!normal && !offers(t, c, true)) return null;
  return [`Requests go to ${c.info.name} as ${c.user.name}`, q ? quotaLine(t.ref.tv ? q.series : q.movies, t.ref.tv) : null].filter(Boolean).join(" · ");
}

/** "Request", "Request seasons", "Request in 4K". */
export function requestLabel(t: RequestTitle, is4k: boolean, busy: boolean): string {
  if (busy) return "One moment…";
  if (is4k) return "Request in 4K";
  if (t.ref.tv && t.seasons.some((s) => !open(s.state))) return "Request more seasons";
  return t.ref.tv ? "Request seasons" : "Request";
}
