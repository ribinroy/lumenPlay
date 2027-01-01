/** fetch with a timeout and JSON helpers (TV browsers: no AbortSignal.timeout). */
export class HttpError extends Error {
  constructor(public status: number, message: string) { super(message); }
}

/**
 * A request that got no answer at all (Android: an IOException): [stage] "connect" = fetch
 * itself failed (refused, unknown host, no route, TLS, CORS — the browser doesn't say which),
 * "read" = the connection broke while the body came in. A TypeError, as fetch's own errors are,
 * so code that checks `instanceof TypeError` keeps working. serverOffline.ts counts only these
 * (and our timeout, HttpError 0) as "can't reach the server" — never a parser bug's TypeError.
 */
export class NetworkError extends TypeError {
  readonly network = true;
  constructor(public stage: "connect" | "read", message: string) {
    super(message);
    // (ES5-targeted subclasses of built-ins lose their prototype)
    Object.setPrototypeOf(this, NetworkError.prototype);
  }
}

/**
 * A token-carrying request refused because it would go over plain http to a host that isn't on
 * the home network (Android core CleartextGuard: "Blocked cleartext HTTP to public host …").
 * A [NetworkError] ("connect": nothing was sent), so the screens treat it like a server that
 * can't be reached; onboarding names it ([cleartextMessage]).
 */
export class CleartextBlocked extends NetworkError {
  readonly cleartext = true;
  constructor(public host: string) {
    super("connect", `Blocked cleartext HTTP to public host ${host}`);
    Object.setPrototypeOf(this, CleartextBlocked.prototype);
  }
}

/** What onboarding says when a server's address is plain http to a public host. */
export const CLEARTEXT_MESSAGE = "Plain http:// is only used on your home network — use this server's https:// address.";

/**
 * Android core `isPrivateHost` (net/Http.kt), rule for rule: LAN / loopback / link-local
 * addresses and local-only names — the hosts plain http may go to ([cleartextAllowed]).
 * localhost, *.local, *.lan, *.home.arpa; IPv4 10/8, 127/8, 172.16/12, 192.168/16, 169.254/16;
 * IPv6 ::1, fc00::/7, fe80::/10; a bare name with no dot ("nas"). NOT Plex's `*.plex.direct`
 * names (public DNS: only as private as the resolver says — they are https anyway). Pure.
 */
export function isPrivateHost(rawHost: string): boolean {
  const host = rawHost.toLowerCase().trim().replace(/^\[/, "").replace(/\]$/, "");
  if (!host) return false;
  if (host === "localhost" || /\.(local|lan|home\.arpa)$/.test(host)) return true;
  const v4 = host.split(".");
  if (v4.length === 4 && v4.every((p) => /^\d+$/.test(p) && Number(p) <= 255)) {
    const a = Number(v4[0]), b = Number(v4[1]);
    return a === 10 || a === 127 || (a === 172 && b >= 16 && b <= 31) || (a === 192 && b === 168) || (a === 169 && b === 254);
  }
  if (host.indexOf(":") >= 0) { // IPv6 literal
    return host === "::1" || /^(fc|fd|fe8|fe9|fea|feb)/.test(host);
  }
  // a bare hostname with no dots (e.g. "nas") only resolves on the LAN
  return host.indexOf(".") < 0;
}

/** [url] may be fetched with a token: https, or plain http to a [isPrivateHost] host. Pure. */
export function cleartextAllowed(url: string): boolean {
  let u: URL;
  try { u = new URL(url); } catch { return true; } // not a URL: fetch fails on its own
  return u.protocol !== "http:" || isPrivateHost(u.hostname);
}

/** A sign-in token in the query string (`X-Plex-Token`, Jellyfin / Emby `api_key` / `ApiKey`). Pure. */
export function urlCarriesToken(url: string): boolean {
  return /[?&](x-plex-token|api_key|apikey)=[^&#]/i.test(url);
}

export interface Req {
  method?: string; headers?: Record<string, string>; body?: string; timeoutMs?: number;
  /** Outlives the page (a report / session stop sent while the app closes; Chrome 66+). */
  keepalive?: boolean;
  /** Cancels the request (where the TV has AbortController): it then fails like a network error. */
  signal?: AbortSignal;
  /**
   * The body carries a credential (a password, a Quick Connect secret): never follow a redirect,
   * as for a token in the headers ([redirectMode]).
   */
  secret?: boolean;
  /** Its answer says nothing about the signed-in user ([onServerAnswer] isn't told): another person's kept sign-in is tried. */
  quiet?: boolean;
}

/**
 * The headers carry a sign-in token: `X-Plex-Token`, `X-Emby-Token`, any other `Authorization`,
 * or a Jellyfin / Emby `MediaBrowser …` value (`Authorization` / `X-Emby-Authorization`) with
 * `Token="…"` (without one it only names the device). Pure.
 */
export function carriesToken(headers?: Record<string, string>): boolean {
  if (!headers) return false;
  for (const k of Object.keys(headers)) {
    const n = k.toLowerCase();
    const v = headers[k];
    if (!v) continue;
    if (n === "x-plex-token" || n === "x-emby-token") return true;
    if (n === "authorization" && !isMediaBrowserAuth(v)) return true;
    if ((n === "x-emby-authorization" || n === "authorization") && /(^|[\s,])Token=/i.test(v)) return true;
  }
  return false;
}

/** A Jellyfin / Emby `MediaBrowser …` (or `Emby …`) authorization value. Pure. */
function isMediaBrowserAuth(v: string): boolean {
  return /^\s*(MediaBrowser|Emby)\s/i.test(v);
}

/** plex.tv or one of its sub-domains (clients.plex.tv…): Plex's own account API, over https. Pure. */
export function isPlexAccountHost(url: string): boolean {
  try {
    const u = new URL(url);
    return u.protocol === "https:" && /(^|\.)plex\.tv$/i.test(u.hostname);
  } catch { return false; }
}

/**
 * How fetch treats a redirect for this request. A browser follows redirects itself and re-sends
 * the request's own headers to the new host (only `Authorization` is dropped, and only by newer
 * engines); `redirect: "manual"` gives an opaque answer without its Location, so a redirect can't
 * be checked and followed by hand. So a request carrying a token (headers) or a credential (body)
 * doesn't follow one at all: "error" — a sign-in token only ever reaches the configured server's
 * own address, which never redirects its API (Jellyfin sign-in adopts a redirected address up
 * front: api/jellyfin.ts publicInfo). Exception: Plex's account API (plex.tv over https): its
 * redirects are Plex's own, and it issued the token. Everything else (no token) follows. Pure.
 */
export function redirectMode(url: string, req: Req): "follow" | "error" {
  if (!req.secret && !carriesToken(req.headers)) return "follow";
  return isPlexAccountHost(url) ? "follow" : "error";
}

/** The most JSON a response may carry (Android core Http.MAX_JSON_BYTES): bigger = an error. */
export const MAX_JSON_BYTES = 2 * 1024 * 1024;

/**
 * The cleartext guard (Android core CleartextGuard): a request carrying a token or a credential
 * (headers, query string, or a [Req.secret] body) never goes over plain http to a public host —
 * the token would cross the internet readable. Throws [CleartextBlocked]; nothing is sent.
 * Requests without one (a server's public info, a Quick Connect code) may. Redirects of token
 * requests aren't followed at all ([redirectMode]), so an https → http hop can't slip past.
 */
export function guardCleartext(url: string, req: Req): void {
  if (!req.secret && !carriesToken(req.headers) && !urlCarriesToken(url)) return;
  if (cleartextAllowed(url)) return;
  throw new CleartextBlocked(new URL(url).hostname);
}

/** Told about every answer to a token-carrying request (serverAuth.ts: a revoked sign-in answers 401). */
type AnswerObserver = (url: string, method: string, status: number) => void;
let answerObserver: AnswerObserver | null = null;

/** Set the one [AnswerObserver] (serverAuth.ts; kept here so http.ts imports nothing). */
export function onServerAnswer(fn: AnswerObserver | null): void { answerObserver = fn; }

/** A fetch under one deadline: [run] races it until [done] (the body read counts too). */
async function timed<T>(url: string, req: Req, run: (res: Response) => Promise<T>): Promise<T> {
  guardCleartext(url, req);
  const ctrl = typeof AbortController !== "undefined" ? new AbortController() : null;
  const timeout = req.timeoutMs ?? 12_000;
  let timer: ReturnType<typeof setTimeout> | undefined;
  const late = new Promise<never>((_, reject) => {
    timer = setTimeout(() => { ctrl?.abort(); reject(new HttpError(0, "timeout")); }, timeout);
  });
  if (req.signal && ctrl) {
    if (req.signal.aborted) ctrl.abort();
    else req.signal.addEventListener("abort", () => ctrl.abort());
  }
  /** fetch's own rejection → a [NetworkError] (not when the caller cancelled: that's no failure of the server). */
  const tag = (stage: "connect" | "read") => (e: unknown): never => {
    const cancelled = !!req.signal && req.signal.aborted;
    if (!cancelled && e instanceof TypeError && !(e instanceof NetworkError)) throw new NetworkError(stage, e.message || "Failed to fetch");
    throw e;
  };
  try {
    const res = await Promise.race([
      fetch(url, {
        method: req.method ?? "GET", headers: req.headers, body: req.body, signal: ctrl?.signal,
        ...(redirectMode(url, req) === "error" ? { redirect: "error" as const } : {}),
        ...(req.keepalive ? { keepalive: true } : {}),
      }).catch(tag("connect")),
      late,
    ]);
    if (answerObserver && !req.quiet && (carriesToken(req.headers) || urlCarriesToken(url))) {
      try { answerObserver(url, req.method ?? "GET", res.status); } catch { /* never breaks the request */ }
    }
    return await Promise.race([run(res).catch(tag("read")), late]);
  } finally {
    if (timer) clearTimeout(timer);
  }
}

/** fetch with a timeout until the headers arrive (the caller reads the body). */
export function request(url: string, req: Req = {}): Promise<Response> {
  return timed(url, req, (res) => Promise.resolve(res));
}

/**
 * [res]'s body as bytes, refusing more than [max] (read as a stream where the TV has one, so a
 * huge reply is never buffered whole). Pure enough to test.
 */
export async function cappedBytes(res: Response, max: number): Promise<Uint8Array<ArrayBuffer>> {
  const tooLarge = () => new HttpError(res.status, "Response too large");
  const declared = Number(res.headers.get("Content-Length"));
  if (declared > max) { try { void res.body?.cancel(); } catch { /* */ } throw tooLarge(); }
  const reader = res.body && typeof res.body.getReader === "function" ? res.body.getReader() : null;
  if (!reader) {
    const b = new Uint8Array(await res.arrayBuffer());
    if (b.byteLength > max) throw tooLarge();
    return b;
  }
  const parts: Uint8Array[] = [];
  let size = 0;
  for (;;) {
    const r = await reader.read();
    if (r.done) break;
    size += r.value.byteLength;
    if (size > max) { try { void reader.cancel(); } catch { /* */ } throw tooLarge(); }
    parts.push(r.value);
  }
  const all = new Uint8Array(size);
  let at = 0;
  for (const p of parts) { all.set(p, at); at += p.byteLength; }
  return all;
}

/**
 * [res]'s body as text, refusing more than [max] bytes (read as a stream where the TV has one,
 * so a huge reply is never buffered whole). Pure enough to test.
 */
export async function cappedText(res: Response, max: number = MAX_JSON_BYTES): Promise<string> {
  const hasStream = !!res.body && typeof res.body.getReader === "function";
  if (!hasStream || typeof TextDecoder === "undefined") {
    const declared = Number(res.headers.get("Content-Length"));
    if (declared > max) { try { void res.body?.cancel(); } catch { /* */ } throw new HttpError(res.status, "Response too large"); }
    const t = await res.text();
    if (t.length > max) throw new HttpError(res.status, "Response too large");
    return t;
  }
  return new TextDecoder().decode(await cappedBytes(res, max));
}

/** GET / POST → parsed JSON; the timeout covers the body, which is capped at [MAX_JSON_BYTES]. */
export function json<T = unknown>(url: string, req: Req = {}): Promise<T> {
  return jsonAt<T>(url, req).then((r) => r.data);
}

/** [json], plus the URL that answered (after any redirect; "" where the browser doesn't say). */
export function jsonAt<T = unknown>(url: string, req: Req = {}): Promise<{ data: T; url: string }> {
  return timed(url, { ...req, headers: { Accept: "application/json", ...(req.headers ?? {}) } }, async (res) => {
    if (!res.ok) throw new HttpError(res.status, `HTTP ${res.status}`);
    const text = await cappedText(res);
    return { data: (text ? JSON.parse(text) : {}) as T, url: res.url || "" };
  });
}

/**
 * Like [json], for calls whose error statuses mean something (401 = wrong password, 404 = an
 * older server): the status always comes back, the parsed body only for a 2xx. The timeout
 * covers the body too, which is capped at [MAX_JSON_BYTES] — unlike [request] + `res.json()`.
 */
export function jsonStatus<T = unknown>(url: string, req: Req = {}): Promise<{ status: number; ok: boolean; data: T | null }> {
  return timed(url, { ...req, headers: { Accept: "application/json", ...(req.headers ?? {}) } }, async (res) => {
    if (!res.ok) { try { void res.body?.cancel(); } catch { /* */ } return { status: res.status, ok: false, data: null }; }
    const text = await cappedText(res);
    return { status: res.status, ok: true, data: (text ? JSON.parse(text) : {}) as T };
  });
}

export interface TextStatus { status: number; text: string; /** the URL that answered ("" where the browser doesn't say) */ url: string }

/** [jsonStatus] for APIs whose error bodies matter (src/requests/): status + text, whatever the status. */
export function textStatus(url: string, req: Req = {}): Promise<TextStatus> {
  return timed(url, { ...req, headers: { Accept: "application/json", ...(req.headers ?? {}) } }, async (res) => ({ status: res.status, text: await cappedText(res), url: res.url || "" }));
}

/**
 * "192.168.0.20:8096" / "jf.example.com/" → "http://192.168.0.20:8096" / "https://jf.example.com".
 * Without a scheme: http on the home network ([isPrivateHost]), else https — plain http to a
 * public host would be refused anyway ([guardCleartext]).
 */
export function normalizeUrl(raw: string): string | null {
  let s = raw.trim();
  if (!s) return null;
  if (!/^https?:\/\//i.test(s)) {
    let host = "";
    try { host = new URL("http://" + s).hostname; } catch { return null; }
    s = (isPrivateHost(host) ? "http://" : "https://") + s;
  }
  try {
    const u = new URL(s);
    if (!u.hostname) return null;
    return (u.origin + u.pathname).replace(/\/+$/, "");
  } catch { return null; }
}

export function qs(params: Record<string, string | number | boolean | undefined>): string {
  const parts: string[] = [];
  for (const k of Object.keys(params)) {
    const v = params[k];
    if (v === undefined) continue;
    parts.push(encodeURIComponent(k) + "=" + encodeURIComponent(String(v)));
  }
  return parts.length ? "?" + parts.join("&") : "";
}

/**
 * Every item of a paged server listing (core net/Pages.kt allPages): [fetch] (start, size) page
 * after page of [pageSize] until the server's total is reached, a page comes back empty, or [max]
 * items are in — a 700-episode season listed at once is over MAX_JSON_BYTES. A server that ignores
 * the paging parameters answers everything at once and its total ends the loop after one call.
 */
export async function allPages<T>(pageSize: number, max: number, fetch: (start: number, size: number) => Promise<{ items: T[]; total: number; scanned?: number }>): Promise<T[]> {
  let out: T[] = [];
  let start = 0;
  while (out.length < max) {
    const page = await fetch(start, Math.min(pageSize, max - out.length));
    out = out.concat(page.items);
    const covered = page.scanned ?? page.items.length;
    if (covered <= 0 || start + covered >= page.total) break;
    start += covered;
  }
  return out.length > max ? out.slice(0, max) : out;
}

/** Children / episode listings are read this many at a time (core PlexClient / JellyfinClient.CHILDREN_PAGE). */
export const CHILDREN_PAGE = 200;

/** A listing stops here (no real season / show has more). */
export const MAX_CHILDREN = 5000;
