/**
 * Trick-play previews for the scrubber (Android: ui/player/Thumbnails.kt, core Bif + TrickplayInfo).
 *
 *  - BIF (Plex `/library/parts/{id}/indexes/sd`, Emby `/Videos/{id}/index.bif`): header + index
 *    (a few KB), then one ranged GET per window of neighbouring frames (tiny JPEGs) turned into
 *    blob URLs. A server that ignores Range (200) — or a Range request the browser can't send —
 *    gets the whole file fetched once, up to 8 MB, as on Android.
 *  - Jellyfin tile sheets (`/Videos/{id}/Trickplay/{width}/{n}.jpg`): the sheet is an ordinary
 *    image; a tile is shown as a CSS background crop (no decoding in JS).
 *  - otherwise chapter images; the demo draws its frames.
 * The newest wanted position wins; loads run one at a time; nothing here touches the DOM tree.
 */
import type { Chapter } from "./chapters";
import { cappedBytes, request } from "./http";

// ── BIF (Roku index), pure ──────────────────────────────────────────────────────────────────
export const BIF_HEADER = 64;
const MAGIC = [0x89, 0x42, 0x49, 0x46, 0x0d, 0x0a, 0x1a, 0x0a];

export interface BifHeader { count: number; intervalMs: number }
export interface BifIndex { intervalMs: number; timestamps: number[]; offsets: number[] }

const u32 = (b: Uint8Array, p: number) => (b[p] | (b[p + 1] << 8) | (b[p + 2] << 16)) + b[p + 3] * 0x1000000;

export function bifHeader(b: Uint8Array): BifHeader | null {
  if (b.length < BIF_HEADER) return null;
  for (let i = 0; i < MAGIC.length; i++) if (b[i] !== MAGIC[i]) return null;
  const count = u32(b, 12);
  const interval = u32(b, 16) || 1000;
  if (count <= 0 || count > 200_000) return null;
  return { count, intervalMs: interval };
}

/** Bytes needed for the header + the index table (count + 1 entries of 8 bytes). */
export const bifIndexBytes = (h: BifHeader) => BIF_HEADER + (h.count + 1) * 8;

/** [b] = at least the file's first [bifIndexBytes] bytes. */
export function bifIndex(b: Uint8Array, h: BifHeader): BifIndex | null {
  if (b.length < bifIndexBytes(h)) return null;
  const timestamps: number[] = [];
  const offsets: number[] = [];
  for (let i = 0; i <= h.count; i++) {
    const p = BIF_HEADER + i * 8;
    const t = u32(b, p);
    offsets.push(u32(b, p + 4));
    if (i < h.count) timestamps.push(t === 0xffffffff ? Number.MAX_SAFE_INTEGER : t * h.intervalMs);
  }
  return { intervalMs: h.intervalMs, timestamps, offsets };
}

/** The frame shown at [posMs]: the last one whose time ≤ position (-1 when empty). */
export function bifFrameAt(idx: BifIndex, posMs: number): number {
  const n = idx.timestamps.length;
  if (!n) return -1;
  let lo = 0, hi = n - 1;
  while (lo < hi) { const mid = (lo + hi + 1) >> 1; if (idx.timestamps[mid] <= posMs) lo = mid; else hi = mid - 1; }
  return lo;
}

/** Byte range [start, end] (inclusive) of [frame], or null. */
export function bifRange(idx: BifIndex, frame: number): [number, number] | null {
  if (frame < 0 || frame >= idx.timestamps.length) return null;
  const s = idx.offsets[frame], e = idx.offsets[frame + 1] - 1;
  return e >= s ? [s, e] : null;
}

/** Frames [a, b] around [frame] whose bytes fit in [maxBytes] (BIF_BEHIND 10 / BIF_AHEAD 30 on Android). */
export function bifWindow(idx: BifIndex, frame: number, behind = 10, ahead = 30, maxBytes = 160 * 1024): [number, number] | null {
  let a = Math.max(0, frame - behind);
  let b = Math.min(idx.timestamps.length - 1, frame + ahead);
  const span = (x: number, y: number) => { const r1 = bifRange(idx, x), r2 = bifRange(idx, y); return r1 && r2 ? r2[1] - r1[0] + 1 : Infinity; };
  while ((a < frame || b > frame) && span(a, b) > maxBytes) { if (b > frame && b - frame >= frame - a) b--; else a++; }
  return span(a, b) > maxBytes ? null : [a, b];
}

// ── sources ─────────────────────────────────────────────────────────────────────────────────
export type TrickplayInfo =
  | { type: "bif"; path: string }
  | { type: "tiles"; itemId: string; mediaSourceId?: string; width: number; height: number; tileWidth: number; tileHeight: number; count: number; intervalMs: number };

/** Jellyfin `Trickplay: { "<mediaSourceId>": { "<width>": {…} } }` → the smallest resolution ≥ 240 px. Pure. */
export function jellyfinTrickplay(item: Record<string, unknown>, itemId: string, mediaSourceId?: string): TrickplayInfo | null {
  const tp = item.Trickplay as Record<string, Record<string, Record<string, unknown>>> | undefined;
  if (!tp || typeof tp !== "object") return null;
  // (another file's sheets would show another cut's pictures: only a lone file may be keyed differently)
  const lone = !Array.isArray(item.MediaSources) || item.MediaSources.length < 2;
  const forSource = (mediaSourceId && tp[mediaSourceId]) || (lone ? tp[Object.keys(tp)[0]] : undefined);
  if (!forSource || typeof forSource !== "object") return null;
  const opts: Array<Extract<TrickplayInfo, { type: "tiles" }>> = [];
  for (const k of Object.keys(forSource)) {
    const r = forSource[k];
    const w = Number(r && r.Width), h = Number(r && r.Height), count = Number(r && r.ThumbnailCount);
    if (!(w > 0 && h > 0 && count > 0)) continue;
    opts.push({ type: "tiles", itemId, mediaSourceId, width: w, height: h, tileWidth: Number(r.TileWidth) || 10, tileHeight: Number(r.TileHeight) || 10, count, intervalMs: Number(r.Interval) || 10_000 });
  }
  const big = opts.filter((o) => o.width >= 240).sort((a, b) => a.width - b.width);
  return big[0] ?? opts.sort((a, b) => b.width - a.width)[0] ?? null;
}

/** Plex Part with `indexes="sd"` → its BIF. Pure. */
export function plexTrickplay(part: Record<string, unknown> | undefined): TrickplayInfo | null {
  const id = part && part.id;
  return id != null && typeof part!.indexes === "string" && part!.indexes.indexOf("sd") >= 0 ? { type: "bif", path: `/library/parts/${encodeURIComponent(String(id))}/indexes/sd` } : null;
}

/** Emby: the server's BIF (exists when thumbnail extraction is on). Pure. */
export function embyTrickplay(itemId: string, mediaSourceId: string): TrickplayInfo {
  return { type: "bif", path: `/Videos/${encodeURIComponent(itemId)}/index.bif?width=320&MediaSourceId=${encodeURIComponent(mediaSourceId)}` };
}

// ── the loader ──────────────────────────────────────────────────────────────────────────────

/** A picture to show: an image URL, or a tile of a sprite sheet. */
export interface Frame { url: string; tile?: { col: number; row: number; cols: number; w: number; h: number } }

export interface ThumbSource {
  /** The media server's base URL, and how its token rides in a query ("X-Plex-Token" / Jellyfin "ApiKey" / Emby "api_key"). */
  baseUrl: string; tokenParam: string; token: string;
}

const BIF_WHOLE_MAX = 8 * 1024 * 1024;
const BIF_CHUNK_MAX = 4 * 1024 * 1024;
const URL_CACHE = 160;

export class Thumbnails {
  private bif: BifIndex | null = null;
  private bifWhole: Uint8Array<ArrayBuffer> | null = null;
  private bifFailures = 0;
  private bifRetryAt = 0;
  private noRange = false;
  /** Decoded / loadable frames by key, insertion-ordered (LRU). */
  private frames = new Map<number, Frame>();
  private wanted: number | null = null;
  private busy = false;
  private closed = false;
  /** Called whenever a new frame becomes available. */
  onLoad: () => void = () => undefined;

  private constructor(private kind: { t: "bif"; path: string } | { t: "tiles"; info: Extract<TrickplayInfo, { type: "tiles" }> } | { t: "chapters"; chapters: Chapter[] } | { t: "demo"; frame: (key: number) => string; intervalMs: number },
    private src: ThumbSource | null, private fetchFn: (url: string, init?: { headers?: Record<string, string> }) => Promise<Response>, private makeUrl: (b: Blob) => string, private freeUrl: (u: string) => void) {}

  static create(src: ThumbSource, info: TrickplayInfo | null, chapters: Chapter[],
    // http.request: the cleartext guard (the URL carries the token), no redirects for it, a deadline
    fetchFn = (u: string, i?: { headers?: Record<string, string> }) => request(u, { headers: i?.headers, timeoutMs: 15_000 }),
    makeUrl = (b: Blob) => URL.createObjectURL(b), freeUrl = (u: string) => URL.revokeObjectURL(u)): Thumbnails | null {
    if (info && info.type === "bif") return new Thumbnails({ t: "bif", path: info.path }, src, fetchFn, makeUrl, freeUrl);
    if (info && info.type === "tiles") return new Thumbnails({ t: "tiles", info }, src, fetchFn, makeUrl, freeUrl);
    if (chapters.some((c) => !!c.thumb)) return new Thumbnails({ t: "chapters", chapters }, src, fetchFn, makeUrl, freeUrl);
    return null;
  }

  /** `?demo`: frames drawn on demand ([frame] gets the frame number of [intervalMs] steps). */
  static demo(frame: (key: number) => string, intervalMs: number): Thumbnails {
    return new Thumbnails({ t: "demo", frame, intervalMs }, null, () => Promise.reject(new Error("demo")), () => "", () => undefined);
  }

  /** Tile pixel size (for the CSS crop), when the source is a sprite sheet. */
  get tileSize(): [number, number] | null { return this.kind.t === "tiles" ? [this.kind.info.width, this.kind.info.height] : null; }

  /** Cache key for [posMs] (positions showing the same frame share it; -1 = unknown yet). */
  keyFor(posMs: number): number {
    const k = this.kind;
    if (k.t === "bif") return this.bif ? bifFrameAt(this.bif, posMs) : -1;
    if (k.t === "tiles") return Math.max(0, Math.min(k.info.count - 1, Math.floor(posMs / k.info.intervalMs)));
    if (k.t === "demo") return Math.floor(posMs / k.intervalMs);
    let i = -1;
    k.chapters.forEach((c, n) => { if (c.startMs <= posMs) i = n; });
    return i;
  }

  /** The exact frame for [posMs], if loaded. */
  cached(posMs: number): Frame | null { const k = this.keyFor(posMs); return k >= 0 ? this.frames.get(k) ?? null : null; }

  /** The loaded frame closest in time (shown while the exact one loads). */
  nearest(posMs: number): Frame | null {
    const k = this.keyFor(posMs);
    if (k < 0) return null;
    const hit = this.frames.get(k);
    if (hit) return hit;
    let best: Frame | null = null, dist = Infinity;
    this.frames.forEach((f, key) => { const d = Math.abs(key - k); if (d < dist) { dist = d; best = f; } });
    return best;
  }

  /** Ask for the frame at [posMs] (non-blocking; the newest request wins, older ones are dropped). */
  request(posMs: number): void {
    if (this.closed) return;
    this.wanted = Math.max(0, posMs);
    if (!this.busy) void this.pump();
  }

  close(): void {
    this.closed = true;
    this.frames.forEach((f) => { if (f.url.indexOf("blob:") === 0) this.freeUrl(f.url); });
    this.frames.clear();
    this.bifWhole = null;
  }

  private async pump(): Promise<void> {
    this.busy = true;
    try {
      while (!this.closed && this.wanted !== null) {
        const p = this.wanted;
        this.wanted = null;
        if (this.cached(p)) continue;
        try { if (await this.load(p)) this.onLoad(); } catch { /* one failed frame never stops previews */ }
      }
    } finally { this.busy = false; }
  }

  private put(key: number, f: Frame): void {
    // a load that finishes after close(): nothing will free it later
    if (this.closed) { if (f.url.indexOf("blob:") === 0) this.freeUrl(f.url); return; }
    this.frames.delete(key);
    this.frames.set(key, f);
    while (this.frames.size > URL_CACHE) {
      const oldest = this.frames.keys().next().value as number;
      const o = this.frames.get(oldest);
      if (o && o.url.indexOf("blob:") === 0) this.freeUrl(o.url);
      this.frames.delete(oldest);
    }
  }

  private url(path: string, extra: Record<string, string> = {}): string | null {
    if (!this.src) return null;
    const base = this.src.baseUrl.replace(/\/+$/, "");
    if (/^[a-z]+:/i.test(path) && path.indexOf(base + "/") !== 0) return null; // the media server only
    let u = /^[a-z]+:/i.test(path) ? path : base + (path.charAt(0) === "/" ? "" : "/") + path;
    const q = Object.keys(extra).map((k) => `${encodeURIComponent(k)}=${encodeURIComponent(extra[k])}`);
    q.push(`${this.src.tokenParam}=${encodeURIComponent(this.src.token)}`);
    u += (u.indexOf("?") >= 0 ? "&" : "?") + q.join("&");
    return u;
  }

  private async load(posMs: number): Promise<boolean> {
    const k = this.kind;
    if (k.t === "demo") { const key = this.keyFor(posMs); this.put(key, { url: k.frame(key) }); return true; }
    if (k.t === "tiles") return this.loadTile(k.info, posMs);
    if (k.t === "chapters") {
      const key = this.keyFor(posMs);
      const c = key >= 0 ? k.chapters[key] : undefined;
      const u = c && c.thumb ? this.url(c.thumb, { maxWidth: "320" }) : null;
      if (!u) return false;
      await preload(u);
      this.put(key, { url: u });
      return true;
    }
    return this.loadBif(k.path, posMs);
  }

  private async loadTile(t: Extract<TrickplayInfo, { type: "tiles" }>, posMs: number): Promise<boolean> {
    const n = this.keyFor(posMs);
    const per = Math.max(1, t.tileWidth * t.tileHeight);
    const sheet = Math.floor(n / per);
    const u = this.url(`/Videos/${encodeURIComponent(t.itemId)}/Trickplay/${t.width}/${sheet}.jpg`, t.mediaSourceId ? { MediaSourceId: t.mediaSourceId } : {});
    if (!u) return false;
    await preload(u);
    // every tile of a loaded sheet is available at once
    for (let i = 0; i < per; i++) {
      const key = sheet * per + i;
      if (key >= t.count) break;
      this.put(key, { url: u, tile: { col: i % t.tileWidth, row: Math.floor(i / t.tileWidth), cols: t.tileWidth, w: t.width, h: t.height } });
    }
    return true;
  }

  // BIF: header + index, retried with back-off (one hiccup must not disable previews)
  private async bifIdx(path: string): Promise<BifIndex | null> {
    if (this.bif) return this.bif;
    const now = Date.now();
    if (this.bifFailures >= 4 || now < this.bifRetryAt) return null;
    let idx: BifIndex | null = null;
    try {
      const head = await this.bytes(path, [0, BIF_HEADER - 1], true);
      const h = head ? bifHeader(head) : null;
      if (h) {
        const all = this.bifWhole ?? await this.bytes(path, [0, bifIndexBytes(h) - 1]);
        idx = all ? bifIndex(all, h) : null;
      }
    } catch { idx = null; }
    if (!idx) { this.bifFailures++; this.bifRetryAt = now + 3000 * this.bifFailures; return null; }
    this.bif = idx;
    return idx;
  }

  private async loadBif(path: string, posMs: number): Promise<boolean> {
    const idx = await this.bifIdx(path);
    if (!idx) return false;
    const frame = bifFrameAt(idx, posMs);
    if (frame < 0) return false;
    const win = this.bifWhole ? [frame, frame] as [number, number] : bifWindow(idx, frame);
    if (!win) return false;
    const first = bifRange(idx, win[0]), last = bifRange(idx, win[1]);
    if (!first || !last) return false;
    let data: Uint8Array<ArrayBuffer> | null;
    let base = first[0];
    if (this.bifWhole) { data = this.bifWhole; base = 0; }
    else {
      data = await this.bytes(path, [first[0], last[1]]);
      if (!data || data.length !== last[1] - first[0] + 1) return false;
    }
    if (this.closed) return false;
    for (let i = win[0]; i <= win[1]; i++) {
      const r = bifRange(idx, i);
      if (!r || this.frames.has(i)) continue;
      const s = r[0] - base, e = r[1] - base + 1;
      if (s >= 0 && e <= data.length && e > s) this.put(i, { url: this.makeUrl(new Blob([data.subarray(s, e)], { type: "image/jpeg" })) });
    }
    return this.frames.has(frame);
  }

  /**
   * GET (ranged unless the server / browser can't) from the media server. A ranged request
   * answered with the whole file (200) is kept as the whole BIF only when [wholeOk] and it is
   * ≤ 8 MB; if the browser can't send the Range request at all (CORS), the whole file is fetched once.
   */
  private async bytes(path: string, range: [number, number], wholeOk = false): Promise<Uint8Array<ArrayBuffer> | null> {
    const u = this.url(path);
    if (!u) return null;
    let res: Response | null = null;
    if (!this.noRange) {
      try { res = await this.fetchFn(u, { headers: { Range: `bytes=${range[0]}-${range[1]}` } }); }
      catch { this.noRange = true; res = null; }
    }
    if (!res) {
      if (!wholeOk) return null;
      res = await this.fetchFn(u);
    }
    if (!res.ok) return null;
    const whole = res.status !== 206;
    const len = Number(res.headers.get("content-length") || 0);
    if (whole && (!wholeOk || len > BIF_WHOLE_MAX)) return null;
    if (!whole && len > BIF_CHUNK_MAX) return null;
    let b: Uint8Array<ArrayBuffer>;
    try { b = await cappedBytes(res, whole ? BIF_WHOLE_MAX : BIF_CHUNK_MAX); } catch { return null; }
    if (whole) {
      if (b.length > BIF_WHOLE_MAX) return null;
      this.bifWhole = b;
    }
    return b;
  }
}

/** Resolve once the image is decoded (so the preview never shows a half-loaded picture). */
function preload(url: string): Promise<void> {
  return new Promise((resolve, reject) => {
    if (typeof Image === "undefined") { resolve(); return; }
    const img = new Image();
    img.onload = () => resolve();
    img.onerror = () => reject(new Error("image"));
    img.src = url;
  });
}
