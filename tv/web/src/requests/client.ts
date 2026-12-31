/**
 * Calls to a Seerr / Jellyseerr / Overseerr server (Android core RequestClient.kt). Redirects are
 * refused and plain http stays on the home network for anything that carries a sign-in (http.ts
 * `secret`). A web page can't set or read the server's session cookie itself and the server sends
 * no CORS headers, so a user sign-in only works where the browser keeps the cookie: the server on
 * the page's own origin (a reverse proxy, tv/docker's SEERR_URL). The TV apps use an API key + user.
 */
import { BROWSER_BUILD } from "../buildTarget";
import { CleartextBlocked, normalizeUrl, textStatus, type TextStatus } from "../http";
import { isKidsBlocked } from "../kidsGate";
import type { MediaItem } from "../model";
import { initialized, parseDetails, parseInfo, parseMessage, parseQuotas, parseRequests, parseTitles, parseUser, parseUsers } from "./parser";
import {
  cancellable, errorText, refId, requestState, SIGNED_OUT, UNREACHABLE, type MyRequest, type RequestConnection, type RequestQuotas,
  type RequestAuth, type RequestRef, type RequestServerInfo, type RequestTitle, type RequestUser,
} from "./rules";

/** A refusal or failure; [message] is already in plain words. [blocked]: no answer at all (the browser may be why). */
export class RequestError extends Error {
  constructor(public code: number, message: string, public blocked = false) {
    super(message);
    Object.setPrototypeOf(this, RequestError.prototype);
  }
  get signedOut(): boolean { return this.message === SIGNED_OUT; }
}
export const errorOf = (e: unknown): string => (e instanceof RequestError || isKidsBlocked(e) ? (e as Error).message : UNREACHABLE);

export const NOT_ONE = "There is no Seerr, Jellyseerr or Overseerr at this address.";
export const WRONG_KEY = "The request server doesn't accept this API key.";
export const NO_QUICK_CONNECT = "This request server can't sign you in without a password. Use your username and password.";
const ODD_ANSWER = "The request server sent an answer LumenPlay doesn't understand.";
const DEFAULT_PORT = 5055;
const MINE_LIMIT = 40;
const LOOKUPS_AT_ONCE = 4;

/** The page's own origin serves this address: the browser keeps the server's session cookie. */
export function sameOrigin(url: string, page: { origin: string } | null = BROWSER_BUILD && typeof location !== "undefined" ? location : null): boolean {
  try { return !!page && page.origin !== "null" && new URL(url).origin === page.origin; } catch { return false; }
}

async function send(base: string, path: string, auth: RequestAuth | null, user: RequestUser | null, method = "GET", body?: unknown, secret = true): Promise<TextStatus> {
  const headers: Record<string, string> = {};
  if (auth && auth.type === "key") { headers["X-API-Key"] = auth.key; if (user) headers["X-API-User"] = String(user.id); }
  if (method === "POST") headers["Content-Type"] = "application/json";
  try {
    return await textStatus(`${base}/api/v1/${path}`, { method, headers, secret, timeoutMs: 20_000, body: method === "POST" ? JSON.stringify(body ?? {}) : undefined });
  } catch (e) {
    if (e instanceof CleartextBlocked) throw new RequestError(0, "This address isn't on your home network, so it needs https://.");
    throw new RequestError(0, UNREACHABLE, true);
  }
}

const isOk = (r: TextStatus): boolean => r.status >= 200 && r.status < 300;

function read<T>(text: string, parse: (x: unknown) => T): T {
  try { return parse(text ? JSON.parse(text) : {}); } catch { throw new RequestError(0, ODD_ANSWER); }
}

/** [send] that must succeed (202 = the server took the call but created nothing). */
async function ok(base: string, path: string, auth: RequestAuth | null, user: RequestUser | null, method = "GET", body?: unknown): Promise<string> {
  const r = await send(base, path, auth, user, method, body);
  if (!isOk(r) || r.status === 202) throw new RequestError(r.status, errorText(r.status, parseMessage(r.text)));
  return r.text;
}

// ── finding a server, signing in (Android RequestSignIn) ─────────────────────────────────────

/** What was typed → addresses to try, best first ("nas" → http://nas:5055, http://nas). */
export function candidates(typed: string): string[] {
  const trim = (s: string) => s.replace(/\/+$/, "");
  const t = trim(trim(typed.trim()).replace(/\/api\/v1$/, ""));
  if (!t) return [];
  const out: string[] = [];
  const add = (u: string | null) => { if (u && out.indexOf(u) < 0) out.push(u); };
  for (const s of t.indexOf("://") >= 0 ? [t] : [`http://${t}`, `https://${t}`]) {
    let u: URL;
    try { u = new URL(s); } catch { continue; }
    if (!/^https?:$/.test(u.protocol) || u.username || u.password || u.search) continue;
    const explicit = /^(?:https?:\/\/)?(?:\[[^\]]+\]|[^/:]+):\d+/.test(t);
    if (!explicit && u.protocol === "http:" && u.pathname === "/") add(normalizeUrl(`http://${u.hostname}:${DEFAULT_PORT}`));
    add(normalizeUrl(s));
  }
  return out;
}

async function probe(url: string): Promise<RequestServerInfo> {
  const status = await send(url, "status", null, null, "GET", undefined, false);
  let moved = false;
  try { moved = !!status.url && new URL(status.url).origin !== new URL(url).origin; } catch { /* the browser doesn't say */ }
  if (moved) throw new RequestError(302, "This address sends LumenPlay on to another one. Enter the final address (often https://…).");
  if (!isOk(status)) throw new RequestError(status.status, NOT_ONE);
  const pub = await send(url, "settings/public", null, null, "GET", undefined, false);
  let info: RequestServerInfo, ready: boolean;
  try {
    if (!isOk(pub)) throw new Error("no answer");
    const p = JSON.parse(pub.text);
    info = parseInfo(url, JSON.parse(status.text), p);
    ready = initialized(p);
  } catch { throw new RequestError(pub.status, NOT_ONE); }
  if (!ready) throw new RequestError(pub.status, "This request server isn't set up yet. Finish its setup in a browser first.");
  return info;
}

/** The request server at the typed address. */
export async function findServer(typed: string): Promise<RequestServerInfo> {
  const urls = candidates(typed);
  if (!urls.length) throw new RequestError(0, "Enter the address of your request server.");
  let last: RequestError | null = null;
  for (const u of urls) {
    try { return await probe(u); } catch (e) {
      const err = e instanceof RequestError ? e : new RequestError(0, UNREACHABLE, true);
      // an answer (wrong server, redirect, setup) says more than "unreachable"
      if (!last || (last.code === 0 && err.code !== 0)) last = err;
    }
  }
  throw last as RequestError;
}

/** A refused sign-in in plain words. */
export function signInError(code: number, message?: string | null, local = false): string {
  const m = message ?? "";
  if (m.toLowerCase().indexOf("csrf") >= 0) return errorText(code, m);
  if (m === "INVALID_CREDENTIALS" || code === 401) return "Wrong username or password.";
  if (m === "CONNECTION_ERROR" || m === "INVALID_URL") return "The request server can't reach its media server right now.";
  if (code === 403 && local) return "Wrong email or password."; // (the server says no more than "Access denied.")
  if (code === 403) return "The request server doesn't let this account in. Its admin has to add you first.";
  if (/disabled/i.test(m)) return "The request server has this way of signing in turned off.";
  if (m.indexOf(" ") >= 0) return `The request server says: ${m.slice(0, 160)}`;
  return `The request server answered with an error (HTTP ${code}).`;
}

async function session(info: RequestServerInfo, path: string, body: unknown): Promise<RequestConnection> {
  const r = await send(info.url, path, null, null, "POST", body);
  if (!isOk(r)) throw new RequestError(r.status, signInError(r.status, parseMessage(r.text), path === "auth/local"));
  const auth: RequestAuth = { type: "session" };
  const user = read(await ok(info.url, "auth/me", auth, null), parseUser);
  if (!user) throw new RequestError(0, "The request server didn't start a session.");
  return { info, user, auth };
}

/** POST /auth/plex: the server checks the plex.tv account itself. */
export const signInPlex = (i: RequestServerInfo, authToken: string) => session(i, "auth/plex", { authToken });
/** POST /auth/jellyfin (Jellyfin and Emby). */
export const signInMedia = (i: RequestServerInfo, username: string, password: string) => session(i, "auth/jellyfin", { username: username.trim(), password });
/** POST /auth/local. */
export const signInLocal = (i: RequestServerInfo, email: string, password: string) => session(i, "auth/local", { email: email.trim(), password });

/** Jellyfin Quick Connect through the request server; [approve] lets the code in with LumenPlay's own sign-in. */
export async function signInQuickConnect(info: RequestServerInfo, approve: (code: string) => Promise<string | null>): Promise<RequestConnection> {
  const qc = "auth/jellyfin/quickconnect/";
  const start = await send(info.url, qc + "initiate", null, null, "POST");
  let o: { code?: unknown; secret?: unknown } = {};
  try { if (isOk(start)) o = JSON.parse(start.text) || {}; } catch { /* not JSON: an older server's page */ }
  if (typeof o.code !== "string" || typeof o.secret !== "string") throw new RequestError(start.status, NO_QUICK_CONNECT);
  const refused = await approve(o.code);
  if (refused) throw new RequestError(0, refused);
  const check = read(await ok(info.url, `${qc}check?secret=${encodeURIComponent(o.secret)}`, null, null), (x) => (x as { authenticated?: unknown }).authenticated === true);
  if (!check) throw new RequestError(0, "Jellyfin didn't confirm the sign-in. Try again.");
  return session(info, qc + "authenticate", { secret: o.secret });
}

/** Who [key] can make requests as (GET /user); the server's own admin first. */
export async function usersFor(info: RequestServerInfo, key: string): Promise<RequestUser[]> {
  const k = key.trim();
  if (!/^[!-~]+$/.test(k)) throw new RequestError(0, WRONG_KEY);
  const r = await send(info.url, "user?take=100", { type: "key", key: k }, null);
  if (r.status === 401 || r.status === 403) throw new RequestError(r.status, WRONG_KEY);
  if (!isOk(r)) throw new RequestError(r.status, errorText(r.status, parseMessage(r.text)));
  const users = read(r.text, parseUsers).sort((a, b) => a.id - b.id);
  if (!users.length) throw new RequestError(r.status, "The request server has no users yet.");
  return users;
}

// ── a connected server ───────────────────────────────────────────────────────────────────

/** RFC 3986 unreserved characters stay (the server refuses reserved ones, "Mission: Impossible"). */
export const encodeQuery = (q: string): string => encodeURIComponent(q).replace(/[!'()*]/g, (c) => "%" + c.charCodeAt(0).toString(16).toUpperCase());

/** What LumenPlay asks a connected request server: [RequestClient], or the demo's made-up one. */
export interface RequestBackend {
  readonly connection: RequestConnection;
  search(query: string): Promise<MediaItem[]>;
  trending(): Promise<MediaItem[]>;
  details(ref: RequestRef): Promise<RequestTitle>;
  mine(): Promise<MyRequest[]>;
  quotas(): Promise<RequestQuotas>;
  request(t: RequestTitle, seasons: number[], is4k: boolean): Promise<void>;
  cancel(id: number): Promise<void>;
  refreshed(): Promise<RequestConnection>;
  signOut(): Promise<void>;
}

export class RequestClient implements RequestBackend {
  /** Titles of "My requests" already looked up (its list only has ids). */
  private known: Record<string, MediaItem> = {};
  constructor(readonly connection: RequestConnection) {}

  private get(path: string): Promise<string> { return ok(this.connection.info.url, path, this.connection.auth, this.connection.user); }

  async search(query: string): Promise<MediaItem[]> {
    return read(await this.get(`search?query=${encodeQuery(query.trim())}&page=1`), (x) => parseTitles(x, this.connection.info.seerr));
  }

  async trending(): Promise<MediaItem[]> { return read(await this.get("discover/trending?page=1"), (x) => parseTitles(x, this.connection.info.seerr)); }

  async details(ref: RequestRef): Promise<RequestTitle> {
    const t = read(await this.get(`${ref.tv ? "tv" : "movie"}/${ref.tmdbId}`), (x) => parseDetails(x, ref, this.connection.info));
    this.known[refId(ref)] = t.item;
    return t;
  }

  /** The user's own requests, newest first, each with its title (looked up once per session). */
  async mine(): Promise<MyRequest[]> {
    const user = this.connection.user;
    const list = read(await this.get(`request?take=${MINE_LIMIT}&skip=0&filter=all&sort=added&requestedBy=${user.id}`), parseRequests);
    const ids = list.map((l) => refId(l.ref)).filter((id, i, a) => a.indexOf(id) === i && !this.known[id]);
    const worker = async () => {
      for (let id = ids.shift(); id !== undefined; id = ids.shift()) {
        const l = list.filter((x) => refId(x.ref) === id)[0];
        try { await this.details(l.ref); } catch { /* left out of the list */ }
      }
    };
    await Promise.all(Array.from({ length: LOOKUPS_AT_ONCE }, worker));
    const out: MyRequest[] = [];
    for (const l of list) {
      const item = this.known[refId(l.ref)];
      if (!item) continue;
      const state = requestState(l.entry.status, l.mediaStatus);
      out.push({ id: l.entry.id, item: { ...item, request: state }, state, is4k: l.entry.is4k, seasons: l.entry.seasons, cancellable: cancellable(l.entry, user) });
    }
    return out;
  }

  async quotas(): Promise<RequestQuotas> { return read(await this.get(`user/${this.connection.user.id}/quota`), parseQuotas); }

  /** POST /request — a real action: the server may start a download. Sent once, never retried. */
  async request(t: RequestTitle, seasons: number[], is4k: boolean): Promise<void> {
    const body: Record<string, unknown> = { mediaType: t.ref.tv ? "tv" : "movie", mediaId: t.ref.tmdbId, is4k };
    if (t.ref.tv) {
      const tvdb = Number(t.item.providerIds.tvdb);
      if (tvdb > 0) body.tvdbId = tvdb;
      body.seasons = seasons.slice().sort((a, b) => a - b);
    }
    await ok(this.connection.info.url, "request", this.connection.auth, this.connection.user, "POST", body);
  }

  async cancel(id: number): Promise<void> {
    const r = await send(this.connection.info.url, `request/${id}`, this.connection.auth, this.connection.user, "DELETE");
    // already gone = what the user wanted
    if (!isOk(r) && r.status !== 404) throw new RequestError(r.status, errorText(r.status, parseMessage(r.text)));
  }

  /** The account as it is now (permissions may have changed) and the server's switches. */
  async refreshed(): Promise<RequestConnection> {
    const { info, auth } = this.connection;
    const now = await probe(info.url);
    const user = read(await this.get("auth/me"), parseUser);
    if (!user) throw new RequestError(0, ODD_ANSWER);
    return { info: now, user, auth };
  }

  /** Ends the session on the server too (an API key has none). */
  async signOut(): Promise<void> {
    if (this.connection.auth.type !== "session") return;
    try { await send(this.connection.info.url, "auth/logout", this.connection.auth, null, "POST"); } catch { /* it expires by itself */ }
  }
}
