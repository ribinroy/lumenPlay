/**
 * On-demand subtitles via the OpenSubtitles.com REST API (Android: core/subtitles/OpenSubtitles.kt
 * + data/OnlineSubtitles.kt). Talks to OpenSubtitles only, never to Plex / Jellyfin. api.opensubtitles.com and its file host answer cross-origin requests (also from
 * the packaged app's file:// origin, checked on webOS 6).
 *
 * The key: a key entered in Settings → Subtitles wins, else the one built into this package
 * (`OPENSUBTITLES_API_KEY` at build time, see vite.config.ts). A build without one (the browser
 * release) needs the user's key: [openSubtitlesKey] is the one place that decides.
 */
import { LANGUAGES, normalizeLang } from "./prefs";
import type { Settings } from "./store";
import type { MediaItem } from "./model";

declare const __OPENSUBTITLES_KEY__: string;

/** The key baked in at build time ("" when the build has none). */
export function builtInKey(): string {
  try { return typeof __OPENSUBTITLES_KEY__ === "string" ? __OPENSUBTITLES_KEY__.trim() : ""; } catch { return ""; }
}

/**
 * The user's OpenSubtitles.com account (Settings → Subtitles → Online subtitles). Stored: the
 * key, the username and the sign-in's session [token] (+ the [apiBase] it was issued for) —
 * never the password, which is only passed in while signing in.
 */
export interface OsAccount { apiKey?: string; username?: string; password?: string; token?: string; apiBase?: string }

/** An API base the login may hand out (its VIP host): anything else is ignored. */
const API_BASE = /^https:\/\/[a-z0-9.-]+\.opensubtitles\.(com|org)\/api\/v1$/;

/** The key in effect: the user's own, else the built-in one; "" = none (search needs a key). */
export function openSubtitlesKey(s: Pick<Settings, "osAccount">, builtIn: string = builtInKey()): string {
  const own = (s.osAccount?.apiKey ?? "").trim();
  return own || builtIn;
}

export interface SubtitleQuery {
  imdbId?: number; tmdbId?: number; title?: string; year?: number; season?: number; episode?: number; isEpisode: boolean;
}

/** What to search for, from the title being played (SubtitleQuery.of). */
export function queryOf(item: MediaItem): SubtitleQuery {
  const ep = item.type === "episode";
  const num = (v: string | undefined) => { const n = v ? parseInt(v.replace(/^tt/i, ""), 10) : NaN; return isFinite(n) && n > 0 ? n : undefined; };
  const title = (ep ? item.seriesTitle : item.title) || undefined;
  return {
    imdbId: num(item.providerIds.imdb),
    tmdbId: num(item.providerIds.tmdb),
    title: title && title.trim() ? title : undefined,
    year: ep ? undefined : item.year,
    season: ep ? item.season : undefined,
    episode: ep ? item.episode : undefined,
    isEpisode: ep,
  };
}

export interface OnlineSubtitle {
  fileId: number;
  /** OpenSubtitles' code ("en", "pt-BR"). */
  languageCode: string;
  /** ISO 639-2/B ("eng") when known. */
  language: string | null;
  release: string;
  fileName?: string;
  downloads: number;
  hearingImpaired: boolean;
  machineTranslated: boolean;
  trusted: boolean;
  foreignPartsOnly: boolean;
  fps?: number;
  /** A result of the title's server's own search (serverSubtitles.ts): its RemoteSubtitleInfo id. Absent = OpenSubtitles. */
  serverId?: string;
  /** The server's subtitle provider ("Open Subtitles"), for server results. */
  provider?: string;
  /** The server says it matches this exact file. */
  hashMatch?: boolean;
}

/** Stable per result list (OpenSubtitles file id, or the server's id) — OnlineSubtitle.key. */
export function resultKey(r: OnlineSubtitle): string { return r.serverId !== undefined ? `srv:${r.serverId}` : `os:${r.fileId}`; }

export type OsErrorKind = "NO_KEY" | "BAD_KEY" | "BAD_LOGIN" | "QUOTA" | "NETWORK" | "OTHER";
export class OpenSubtitlesError extends Error {
  constructor(message: string, readonly kind: OsErrorKind) { super(message); }
}

export const NO_KEY_MESSAGE = "Add your OpenSubtitles API key in Settings → Subtitles → Online subtitles to search from here.";
export const DEFAULT_BASE = "https://api.opensubtitles.com/api/v1";
const MAX_FILE_CHARS = 4 * 1024 * 1024;

/** ISO 639-1 codes OpenSubtitles wants, from 639-2 prefs; Portuguese = both variants. Pure. */
export function languageCodes(languages: string[]): string[] {
  const out: string[] = [];
  for (const l of languages) {
    const n = normalizeLang(l);
    const row = LANGUAGES.filter((x) => x[0] === n)[0];
    if (!row) continue;
    for (const c of row[2] === "pt" ? ["pt-pt", "pt-br"] : [row[2]]) if (out.indexOf(c) < 0) out.push(c);
  }
  return out;
}

/** Search URLs to try in order: IMDb id, TMDb id (movies), then the title. Params sorted + lower-case, as the API asks. Pure. */
export function searchUrls(base: string, q: SubtitleQuery, codes: string[]): string[] {
  const sets: Array<Record<string, string>> = [];
  const type = q.isEpisode ? "episode" : "movie";
  if (q.imdbId) sets.push({ imdb_id: String(q.imdbId), type });
  if (!q.isEpisode && q.tmdbId) sets.push({ tmdb_id: String(q.tmdbId), type });
  if (q.title) {
    const p: Record<string, string> = { query: q.title.toLowerCase(), type };
    if (q.isEpisode) {
      if (q.season != null) p.season_number = String(q.season);
      if (q.episode != null) p.episode_number = String(q.episode);
    } else if (q.year) p.year = String(q.year);
    sets.push(p);
  }
  return sets.map((p) => {
    if (codes.length) p.languages = codes.slice().sort().join(",");
    const qs = Object.keys(p).sort().map((k) => `${k}=${encodeURIComponent(p[k]).replace(/%2C/g, ",")}`).join("&");
    return `${base.replace(/\/+$/, "")}/subtitles?${qs}`;
  });
}

/** `/subtitles` JSON → results (one per file, de-duplicated). Pure. */
export function searchResults(body: unknown): OnlineSubtitle[] {
  const data = (body as { data?: unknown[] } | null)?.data;
  if (!Array.isArray(data)) return [];
  const seen: Record<number, boolean> = {};
  const out: OnlineSubtitle[] = [];
  for (const d of data) {
    const a = (d as { attributes?: Record<string, unknown> }).attributes;
    if (!a) continue;
    const file = Array.isArray(a.files) ? (a.files[0] as Record<string, unknown> | undefined) : undefined;
    const fileId = file ? Number(file.file_id) : NaN;
    const code = typeof a.language === "string" ? a.language : null;
    if (!file || !isFinite(fileId) || !code || seen[fileId]) continue;
    seen[fileId] = true;
    const fd = a.feature_details as Record<string, unknown> | undefined;
    const fps = Number(a.fps);
    out.push({
      fileId,
      languageCode: code,
      language: normalizeLang(code),
      release: String(a.release || file.file_name || (fd && fd.title) || "Subtitles"),
      fileName: typeof file.file_name === "string" ? file.file_name : undefined,
      downloads: Number(a.download_count) || 0,
      hearingImpaired: a.hearing_impaired === true,
      machineTranslated: a.ai_translated === true || a.machine_translated === true,
      trusted: a.from_trusted === true,
      foreignPartsOnly: a.foreign_parts_only === true,
      fps: fps > 0 ? fps : undefined,
    });
  }
  return out;
}

/** Preferred language first, then human-made, full before foreign-parts, regular before SDH, trusted, most downloaded. Pure. */
export function rank(results: OnlineSubtitle[], languages: string[]): OnlineSubtitle[] {
  const order = languages.map((l) => normalizeLang(l)).filter((x): x is string => !!x);
  const li = (s: OnlineSubtitle) => { const i = s.language ? order.indexOf(s.language) : -1; return i < 0 ? 1e9 : i; };
  const b = (x: boolean) => (x ? 1 : 0);
  return results.map((s, i) => ({ s, i })).sort((x, y) =>
    li(x.s) - li(y.s) || b(x.s.machineTranslated) - b(y.s.machineTranslated) || b(x.s.foreignPartsOnly) - b(y.s.foreignPartsOnly) ||
    b(x.s.hearingImpaired) - b(y.s.hearingImpaired) || b(!x.s.trusted) - b(!y.s.trusted) || y.s.downloads - x.s.downloads || x.i - y.i,
  ).map((x) => x.s);
}

/** 1234 → "1.2k" (compactCount). Pure. */
export function compactCount(n: number): string {
  if (n >= 1e6) return (n / 1e6).toFixed(1).replace(/\.0$/, "") + "M";
  if (n >= 1e3) return (n / 1e3).toFixed(1).replace(/\.0$/, "") + "k";
  return String(n);
}

/** A result's tag line: "SDH · Trusted · 24 fps · 6.1k downloads" (ResultRow). Pure. */
export function resultTags(r: OnlineSubtitle): string {
  return [
    r.provider ?? null,
    r.hashMatch ? "Matches this file" : null,
    r.hearingImpaired ? "SDH" : null,
    r.foreignPartsOnly ? "Foreign parts" : null,
    r.machineTranslated ? "AI translated" : null,
    r.trusted ? "Trusted" : null,
    r.fps ? `${r.fps.toFixed(3).replace(/\.?0+$/, "")} fps` : null,
    r.serverId === undefined || r.downloads > 0 ? `${compactCount(r.downloads)} downloads` : null,
  ].filter(Boolean).join(" · ");
}

/** Subtitle bytes → text: BOM / valid UTF-8 as is, else Windows-1252 (toUtf8). */
export function decodeText(bytes: Uint8Array): string {
  if (bytes.length >= 2 && bytes[0] === 0xff && bytes[1] === 0xfe) return new TextDecoder("utf-16le").decode(bytes.subarray(2));
  if (bytes.length >= 2 && bytes[0] === 0xfe && bytes[1] === 0xff) return new TextDecoder("utf-16be").decode(bytes.subarray(2));
  const start = bytes.length >= 3 && bytes[0] === 0xef && bytes[1] === 0xbb && bytes[2] === 0xbf ? 3 : 0;
  try { return new TextDecoder("utf-8", { fatal: true }).decode(bytes.subarray(start)); }
  catch { return new TextDecoder("windows-1252").decode(bytes.subarray(start)); }
}

export interface Fetcher { (url: string, init?: { method?: string; headers?: Record<string, string>; body?: string }): Promise<Response> }

/**
 * The client. Browsers can't set User-Agent, so the app name goes in `X-User-Agent` (which the
 * API accepts). Signing in is optional (more downloads per day than the per-IP quota).
 */
export class OpenSubtitlesClient {
  private token: string | null = null;
  private apiBase: string;
  /** The stored session [OsAccount.token] was refused (expired): the caller forgets it. */
  onExpired?: () => void;
  constructor(private account: OsAccount & { apiKey: string }, private appAgent: string, private fetchFn: Fetcher = (u, i) => fetch(u, i), private base = DEFAULT_BASE) {
    this.apiBase = base;
    if (account.token) {
      this.token = account.token;
      if (base === DEFAULT_BASE && account.apiBase && API_BASE.test(account.apiBase)) this.apiBase = account.apiBase;
    }
  }

  get signsIn(): boolean { return !!(this.account.username && (this.account.password || this.account.token)); }

  /** After a sign-in: what to store instead of the password. */
  session(): { token: string; apiBase?: string } | null {
    return this.token ? { token: this.token, apiBase: this.apiBase !== this.base ? this.apiBase : undefined } : null;
  }

  async search(q: SubtitleQuery, languages: string[]): Promise<OnlineSubtitle[]> {
    this.requireKey();
    const codes = languageCodes(languages);
    for (const url of searchUrls(this.apiBase, q, codes)) {
      const found = searchResults(await this.call(url));
      if (found.length) return rank(found, languages);
    }
    return [];
  }

  /** Ask for the file's link (counts against the quota), then fetch it as text. */
  async download(fileId: number): Promise<{ text: string; fileName?: string; remaining?: number }> {
    this.requireKey();
    if (this.account.username && this.account.password && !this.token) await this.login();
    const body = JSON.stringify({ file_id: fileId, sub_format: "srt" });
    let o: Record<string, unknown>;
    try { o = await this.call(`${this.apiBase}/download`, "POST", body, true) as Record<string, unknown>; }
    catch (e) {
      if (!(e instanceof OpenSubtitlesError) || e.kind !== "BAD_KEY" || !this.token) throw e;
      // an expired sign-in: once more with a fresh token — or, with no password kept, without one
      // (the per-IP quota) while Settings asks for the password again
      this.token = null;
      if (this.account.password) await this.login();
      else { this.apiBase = this.base; this.onExpired?.(); }
      o = await this.call(`${this.apiBase}/download`, "POST", body, true) as Record<string, unknown>;
    }
    const link = typeof o.link === "string" && /^https:\/\//.test(o.link) ? o.link : null;
    if (!link) throw new OpenSubtitlesError(typeof o.message === "string" ? o.message : "OpenSubtitles didn't return a download link.", "OTHER");
    let res: Response;
    try { res = await this.fetchFn(link); } catch { throw new OpenSubtitlesError("Couldn't reach OpenSubtitles.", "NETWORK"); }
    if (!res.ok) throw new OpenSubtitlesError(`The subtitle file couldn't be fetched (HTTP ${res.status}).`, "OTHER");
    const bytes = new Uint8Array(await res.arrayBuffer());
    if (bytes.length > MAX_FILE_CHARS) throw new OpenSubtitlesError("The subtitle file is too large.", "OTHER");
    return { text: decodeText(bytes), fileName: typeof o.file_name === "string" ? o.file_name : undefined, remaining: typeof o.remaining === "number" ? o.remaining : undefined };
  }

  /** Check the key (and the sign-in, if any): Settings' save. */
  async verify(): Promise<void> {
    this.requireKey();
    if (this.account.username && this.account.password) await this.login();
    else await this.call(`${this.apiBase}/infos/formats`);
  }

  private async login(): Promise<void> {
    let o: Record<string, unknown>;
    try { o = await this.call(`${this.base}/login`, "POST", JSON.stringify({ username: this.account.username, password: this.account.password })) as Record<string, unknown>; }
    catch (e) {
      if (e instanceof OpenSubtitlesError && e.kind === "BAD_KEY") throw new OpenSubtitlesError("OpenSubtitles didn't accept the username or password.", "BAD_LOGIN");
      throw e;
    }
    if (typeof o.token !== "string") throw new OpenSubtitlesError("OpenSubtitles sign-in failed.", "BAD_LOGIN");
    this.token = o.token;
    const host = typeof o.base_url === "string" ? o.base_url : "";
    if (this.base === DEFAULT_BASE && API_BASE.test(`https://${host}/api/v1`)) this.apiBase = `https://${host}/api/v1`;
  }

  private requireKey(): void {
    if (!this.account.apiKey.trim()) throw new OpenSubtitlesError(NO_KEY_MESSAGE, "NO_KEY");
  }

  private async call(url: string, method = "GET", body?: string, auth = false): Promise<unknown> {
    const headers: Record<string, string> = { "Api-Key": this.account.apiKey.trim(), "X-User-Agent": this.appAgent, Accept: "application/json" };
    if (body) headers["Content-Type"] = "application/json";
    if (auth && this.token) headers.Authorization = `Bearer ${this.token}`;
    let res: Response;
    try { res = await this.fetchFn(url, { method, headers, body }); } catch { throw new OpenSubtitlesError("Couldn't reach OpenSubtitles.", "NETWORK"); }
    let text = "";
    try { text = await res.text(); } catch { /* empty */ }
    let o: Record<string, unknown> | null = null;
    try { o = text ? JSON.parse(text) : {}; } catch { o = null; }
    if (res.ok) return o ?? {};
    const msg = o && (typeof o.message === "string" ? o.message : Array.isArray(o.errors) && typeof o.errors[0] === "string" ? o.errors[0] : null);
    if (res.status === 401 || res.status === 403) throw new OpenSubtitlesError("OpenSubtitles didn't accept the API key.", "BAD_KEY");
    if (res.status === 406 || res.status === 429) throw new OpenSubtitlesError(msg || "OpenSubtitles download limit reached — try again later.", "QUOTA");
    throw new OpenSubtitlesError(msg || `OpenSubtitles returned an error (HTTP ${res.status}).`, "OTHER");
  }
}
