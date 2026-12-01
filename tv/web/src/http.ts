/** fetch with a timeout and JSON helpers (TV browsers: no AbortSignal.timeout). */
export class HttpError extends Error {
  constructor(public status: number, message: string) { super(message); }
}

export interface Req {
  method?: string; headers?: Record<string, string>; body?: string; timeoutMs?: number;
  /** Outlives the page (a report / session stop sent while the app closes; Chrome 66+). */
  keepalive?: boolean;
}

export async function request(url: string, req: Req = {}): Promise<Response> {
  const ctrl = typeof AbortController !== "undefined" ? new AbortController() : null;
  const timeout = req.timeoutMs ?? 12_000;
  let timer: ReturnType<typeof setTimeout> | undefined;
  const timed = new Promise<never>((_, reject) => {
    timer = setTimeout(() => { ctrl?.abort(); reject(new HttpError(0, "timeout")); }, timeout);
  });
  try {
    const res = await Promise.race([
      fetch(url, { method: req.method ?? "GET", headers: req.headers, body: req.body, signal: ctrl?.signal, ...(req.keepalive ? { keepalive: true } : {}) }),
      timed,
    ]);
    return res;
  } finally {
    if (timer) clearTimeout(timer);
  }
}

export async function json<T = unknown>(url: string, req: Req = {}): Promise<T> {
  const res = await request(url, { ...req, headers: { Accept: "application/json", ...(req.headers ?? {}) } });
  if (!res.ok) throw new HttpError(res.status, `HTTP ${res.status}`);
  const text = await res.text();
  return (text ? JSON.parse(text) : {}) as T;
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
