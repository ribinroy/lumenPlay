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

export interface Req {
  method?: string; headers?: Record<string, string>; body?: string; timeoutMs?: number;
  /** Outlives the page (a report / session stop sent while the app closes; Chrome 66+). */
  keepalive?: boolean;
  /** Cancels the request (where the TV has AbortController): it then fails like a network error. */
  signal?: AbortSignal;
}

/** The most JSON a response may carry (Android core Http.MAX_JSON_BYTES): bigger = an error. */
export const MAX_JSON_BYTES = 2 * 1024 * 1024;

/** A fetch under one deadline: [run] races it until [done] (the body read counts too). */
async function timed<T>(url: string, req: Req, run: (res: Response) => Promise<T>): Promise<T> {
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
      fetch(url, { method: req.method ?? "GET", headers: req.headers, body: req.body, signal: ctrl?.signal, ...(req.keepalive ? { keepalive: true } : {}) }).catch(tag("connect")),
      late,
    ]);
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
 * [res]'s body as text, refusing more than [max] bytes (read as a stream where the TV has one,
 * so a huge reply is never buffered whole). Pure enough to test.
 */
export async function cappedText(res: Response, max: number = MAX_JSON_BYTES): Promise<string> {
  const tooLarge = () => new HttpError(res.status, "Response too large");
  const declared = Number(res.headers.get("Content-Length"));
  if (declared > max) { try { void res.body?.cancel(); } catch { /* */ } throw tooLarge(); }
  const reader = res.body && typeof res.body.getReader === "function" ? res.body.getReader() : null;
  if (!reader || typeof TextDecoder === "undefined") {
    const t = await res.text();
    if (t.length > max) throw tooLarge();
    return t;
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
  return new TextDecoder().decode(all);
}

/** GET / POST → parsed JSON; the timeout covers the body, which is capped at [MAX_JSON_BYTES]. */
export function json<T = unknown>(url: string, req: Req = {}): Promise<T> {
  return timed(url, { ...req, headers: { Accept: "application/json", ...(req.headers ?? {}) } }, async (res) => {
    if (!res.ok) throw new HttpError(res.status, `HTTP ${res.status}`);
    const text = await cappedText(res);
    return (text ? JSON.parse(text) : {}) as T;
  });
}

/** "192.168.0.20:8096" / "https://jf.example.com/" → "http://192.168.0.20:8096" / "https://jf.example.com". */
export function normalizeUrl(raw: string): string | null {
  let s = raw.trim();
  if (!s) return null;
  if (!/^https?:\/\//i.test(s)) s = "http://" + s;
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
