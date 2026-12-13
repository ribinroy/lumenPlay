/**
 * Browser build only (screens/youtubeTrailer.ts, behind BROWSER_BUILD): YouTube's official IFrame
 * Player API (https://developers.google.com/youtube/iframe_api_reference), loaded lazily — the
 * first time a trailer view opens — and once per page. Only the documented player calls are used;
 * nothing is scraped. Tests put a fake `window.YT` in place (no network).
 */

/** The slice of the API the trailer view uses. */
export interface YTPlayer {
  playVideo(): void;
  pauseVideo(): void;
  seekTo(seconds: number, allowSeekAhead: boolean): void;
  loadVideoById(id: string): void;
  getCurrentTime(): number;
  getDuration(): number;
  getVideoLoadedFraction(): number;
  getPlayerState(): number;
  mute(): void;
  unMute(): void;
  isMuted(): boolean;
  getIframe(): HTMLIFrameElement;
  destroy(): void;
}

export interface YTPlayerOptions {
  host?: string;
  videoId: string;
  width?: string | number;
  height?: string | number;
  playerVars?: Record<string, string | number>;
  events?: {
    onReady?: (e: { target: YTPlayer }) => void;
    onStateChange?: (e: { data: number; target: YTPlayer }) => void;
    onError?: (e: { data: number; target: YTPlayer }) => void;
  };
}

export interface YTNamespace {
  Player: new (el: HTMLElement | string, opts: YTPlayerOptions) => YTPlayer;
}

/** YT.PlayerState. */
export const YT_STATE = { UNSTARTED: -1, ENDED: 0, PLAYING: 1, PAUSED: 2, BUFFERING: 3, CUED: 5 } as const;

export const IFRAME_API_URL = "https://www.youtube.com/iframe_api";

type W = Window & { YT?: Partial<YTNamespace> & { loaded?: number }; onYouTubeIframeAPIReady?: () => void };

let loading: Promise<YTNamespace> | null = null;

/** The API, loading its script the first time (later calls share the same promise). */
export function loadYouTubeApi(win: Window = window): Promise<YTNamespace> {
  const w = win as W;
  if (w.YT && typeof w.YT.Player === "function") return Promise.resolve(w.YT as YTNamespace);
  if (loading) return loading;
  loading = new Promise<YTNamespace>((resolve, reject) => {
    const before = w.onYouTubeIframeAPIReady;
    w.onYouTubeIframeAPIReady = () => {
      if (typeof before === "function") before();
      if (w.YT && typeof w.YT.Player === "function") resolve(w.YT as YTNamespace);
      else { loading = null; reject(new Error("YouTube player API unavailable")); }
    };
    const s = w.document.createElement("script");
    s.src = IFRAME_API_URL;
    s.async = true;
    s.onerror = () => { loading = null; if (s.parentNode) s.parentNode.removeChild(s); reject(new Error("YouTube player API unavailable")); };
    w.document.head.appendChild(s);
  });
  return loading;
}

/** Tests: forget the loaded / loading API. */
export function resetYouTubeApi(): void { loading = null; }
