/**
 * HLS in desktop browsers (browser build only). The player falls back to the server's HLS
 * transcode when the file can't be played directly; Safari and the TVs play HLS natively, Chrome /
 * Firefox / Edge don't — there hls.js feeds the stream to the <video> through Media Source
 * Extensions. hls.js is loaded lazily (its own chunk, fetched on the first HLS fallback) and never
 * ends up in the TV packages (engine.ts only calls this behind BROWSER_BUILD).
 */
import type HlsType from "hls.js";

export const HLS_MIME = "application/vnd.apple.mpegurl";

/** A playlist URL (Plex start.m3u8, Jellyfin master.m3u8). Pure. */
export function isHlsUrl(url: string): boolean {
  return /\.m3u8(?:[?#]|$)/i.test(url);
}

/** hls.js is needed: an HLS URL the <video> can't play itself, and MSE is there. Pure. */
export function needsHlsJs(url: string, canPlayNative: string, hasMse: boolean): boolean {
  return isHlsUrl(url) && !canPlayNative && hasMse;
}

/**
 * canPlayType's answer for a live playlist: only Safari's is taken. Newer Chrome says "maybe" too,
 * but can't parse a channel's growing MPEG-TS playlist (DEMUXER_ERROR_COULD_NOT_PARSE). Pure.
 */
export function liveNative(canPlayNative: string, vendor: string): string {
  return /Apple/.test(vendor) ? canPlayNative : "";
}

type TypeSupport = { isTypeSupported(t: string): boolean };

function mse(win: unknown = window): TypeSupport | null {
  const w = win as { MediaSource?: TypeSupport; ManagedMediaSource?: TypeSupport };
  return w.MediaSource ?? w.ManagedMediaSource ?? null;
}

/**
 * Jellyfin / Emby transcode URLs list the codecs the player accepts (VideoCodec=h264,hevc,
 * AudioCodec=aac,ac3,eac3 — what TVs decode). Through MSE a browser may not decode HEVC or Dolby
 * audio, so only the codecs it supports stay (the server then converts). Plex URLs pass through.
 * Pure: [supports] is MediaSource.isTypeSupported.
 */
export function browserCodecs(url: string, supports: (mime: string) => boolean): string {
  const probe: Record<string, string> = {
    hevc: 'video/mp4; codecs="hvc1.1.6.L120.90"',
    ac3: 'audio/mp4; codecs="ac-3"',
    eac3: 'audio/mp4; codecs="ec-3"',
  };
  const keep = (list: string, base: string) => {
    const out = list.split(",").filter((c) => c === base || !probe[c] || supports(probe[c]));
    return out.length ? out.join(",") : base;
  };
  return url
    .replace(/([?&]VideoCodec=)([^&#]*)/, (_m, k: string, v: string) => k + encodeURIComponent(keep(decodeURIComponent(v), "h264")))
    .replace(/([?&]AudioCodec=)([^&#]*)/, (_m, k: string, v: string) => k + encodeURIComponent(keep(decodeURIComponent(v), "aac")));
}

/**
 * Plex's start.m3u8 points at sub-playlists and segments without the token; hls.js requests
 * them with XHR, so the token (and client id) from the start URL is added to every request to
 * the same server that lacks it. Pure.
 */
export function withAuth(reqUrl: string, startUrl: string): string {
  let start: URL, req: URL;
  try { start = new URL(startUrl); req = new URL(reqUrl, startUrl); } catch { return reqUrl; }
  if (req.origin !== start.origin) return reqUrl;
  let changed = false;
  for (const k of ["X-Plex-Token", "X-Plex-Client-Identifier", "api_key", "ApiKey"]) {
    const v = start.searchParams.get(k);
    if (v && !req.searchParams.has(k)) { req.searchParams.set(k, v); changed = true; }
  }
  return changed ? req.toString() : reqUrl;
}

export interface HlsSession { destroy(): void }

/**
 * Plays [url] on [v] through hls.js when the browser needs it; null = play it the normal way
 * (not HLS, native HLS, or no MSE). [onFatal] = the stream can't be played (the player's "can't
 * play" path). A media error gets one recovery attempt first. [live]: a channel, watched for hours —
 * what was played long ago leaves the browser's memory (a rewind loads it again).
 */
export function hlsSession(v: HTMLVideoElement, url: string, onFatal: () => void, live = false): HlsSession | null {
  const ms = mse();
  if (!ms || !needsHlsJs(url, live ? liveNative(v.canPlayType(HLS_MIME), navigator.vendor) : v.canPlayType(HLS_MIME), true)) return null;
  let dead = false;
  let hls: HlsType | null = null;
  const src = browserCodecs(url, (t) => ms.isTypeSupported(t));
  const fail = () => {
    if (dead) return;
    dead = true;
    if (hls) { hls.destroy(); hls = null; }
    onFatal();
  };
  import("hls.js").then(({ default: Hls }) => {
    if (dead) return;
    if (!Hls.isSupported()) { fail(); return; }
    const h = new Hls({
      enableWorker: true,
      ...(live ? { backBufferLength: 90 } : {}),
      // the token rides along to sub-playlists / segments (Plex)
      xhrSetup: (xhr, reqUrl) => { xhr.open("GET", withAuth(reqUrl, src), true); },
    });
    hls = h;
    let recovered = false;
    h.on(Hls.Events.MANIFEST_PARSED, () => { if (!dead) void v.play().catch(() => undefined); });
    h.on(Hls.Events.ERROR, (_e, data) => {
      if (dead || !data.fatal) return;
      if (data.type === Hls.ErrorTypes.MEDIA_ERROR && !recovered) { recovered = true; h.recoverMediaError(); return; }
      fail();
    });
    h.loadSource(src);
    h.attachMedia(v);
  }, fail);
  return {
    destroy() {
      dead = true;
      if (hls) { hls.destroy(); hls = null; }
    },
  };
}
