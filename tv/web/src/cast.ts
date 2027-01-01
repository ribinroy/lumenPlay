/**
 * Google Cast in the browser build (Android: cast/CastHub). Chrome's Cast Web Sender is loaded
 * only in the browser build (every call is behind BROWSER_BUILD, so the TV packages contain none
 * of this — test/builds.test.ts), only in a browser that has it (Chrome on a desktop / Android,
 * a secure page: [castSenderSupported]) and never on a TV's own browser. The Cast button shows
 * only while Chrome sees a Cast device; the device is picked in Chrome's own dialog; the title
 * plays on Google's Default Media Receiver (castPlan.ts: what it gets, the URLs, the reports).
 *
 * Tokens: the receiver can't send headers, so its URLs carry the server token in the query — to
 * the Cast device on the network, and from it only to the title's own server (castPlan.ownServer).
 */
import { DEMO_BUILD } from "./buildTarget";
import { KIDS_COPY } from "./kids";
import { kidsGate } from "./kidsState";
import type { MediaServerApi } from "./api/server";
import { castDecision, castInputOf, castMedia, castPlayMethod, CastReporter, type CastMedia, type RemoteIdle, type RemoteState } from "./castPlan";
import { isPrivateHost } from "./http";
import type { MediaItem, ServerSubtitle } from "./model";

/** Google's Cast sender loader (it loads the Cast framework from www.gstatic.com too: BROWSER_CSP). */
export const CAST_SENDER_URL = "https://www.gstatic.com/cv/js/sender/v1/cast_sender.js?loadCastFramework=1";

export interface CastEnv { browserBuild: boolean; userAgent: string; secure: boolean }

/**
 * Whether to offer Cast at all: the browser build, a secure page (the sender needs one), Chrome
 * (desktop or Android: the browsers with a Cast sender) — not Edge / Opera / iOS (CriOS), and
 * never a TV's own browser (LG webOS, Samsung Tizen, a Chromecast): a TV is the screen. Pure.
 */
export function castSenderSupported(e: CastEnv): boolean {
  if (!e.browserBuild || !e.secure) return false;
  const ua = e.userAgent;
  if (/Web0S|webOS|Tizen|SMART-TV|SmartTV|CrKey|AFT|BRAVIA|Android TV|GoogleTV/i.test(ua)) return false;
  return /Chrome\/\d/.test(ua) && !/Edg\/|OPR\/|CriOS|SamsungBrowser/.test(ua);
}

export interface CastNow { title: string; sub?: string; positionMs: number; durationMs: number; playing: boolean; buffering: boolean }
export interface CastState {
  /** Chrome sees a Cast device (or a session runs): the Cast button shows. */
  visible: boolean;
  connecting: boolean;
  /** The connected device's name (null: not connected). */
  connectedTo: string | null;
  now: CastNow | null;
  error: string | null;
}

const NONE: CastState = { visible: false, connecting: false, connectedTo: null, now: null, error: null };
let state: CastState = NONE;
const listeners: Array<(s: CastState, prev: CastState) => void> = [];

export function castState(): CastState { return state; }

/** [fn] on every change (returns the unsubscribe). */
export function onCastChange(fn: (s: CastState, prev: CastState) => void): () => void {
  listeners.push(fn);
  return () => { const i = listeners.indexOf(fn); if (i >= 0) listeners.splice(i, 1); };
}

function set(patch: Partial<CastState>): void {
  const prev = state;
  state = { ...state, ...patch };
  for (const l of listeners.slice()) l(state, prev);
}

/** Tests / the demo: a state by hand. */
export function setCastStateForDemo(s: Partial<CastState>): void { demo = true; set(s); }
let demo = false;

// ── the Cast framework (loosely typed: only what is used) ───────────────────────────────

/* eslint-disable @typescript-eslint/no-explicit-any */
type Any = any;
interface CastWindow { cast?: Any; chrome?: Any; __onGCastApiAvailable?: (ok: boolean) => void }

let loading: Promise<boolean> | null = null;

/** Load Google's sender script once; resolves true when the Cast API is there. */
export function loadCastSender(doc: Document = document, win: CastWindow = window as unknown as CastWindow): Promise<boolean> {
  if (loading) return loading;
  loading = new Promise<boolean>((resolve) => {
    win.__onGCastApiAvailable = (ok: boolean) => resolve(!!ok);
    const s = doc.createElement("script");
    s.src = CAST_SENDER_URL;
    s.async = true;
    s.onerror = () => resolve(false);
    doc.head.appendChild(s);
  });
  return loading;
}

let fw: Any = null;
let player: Any = null;
let controller: Any = null;
let reporter: CastReporter | null = null;
let current: { media: CastMedia; item: MediaItem } | null = null;

/** Browser build, a Cast-capable Chrome: load the sender and follow Chrome's Cast state. */
export async function installCast(): Promise<void> {
  const env: CastEnv = { browserBuild: true, userAgent: navigator.userAgent, secure: !!window.isSecureContext };
  if (!castSenderSupported(env)) return;
  if (!(await loadCastSender())) return;
  const w = window as unknown as CastWindow;
  fw = w.cast && w.cast.framework;
  const chrome = w.chrome;
  if (!fw || !chrome || !chrome.cast) return;
  const ctx = fw.CastContext.getInstance();
  ctx.setOptions({ receiverApplicationId: chrome.cast.media.DEFAULT_MEDIA_RECEIVER_APP_ID, autoJoinPolicy: chrome.cast.AutoJoinPolicy.ORIGIN_SCOPED });
  const castStateNow = (cs: string) => {
    const session = ctx.getCurrentSession();
    set({
      visible: cs !== fw.CastState.NO_DEVICES_AVAILABLE,
      connecting: cs === fw.CastState.CONNECTING,
      connectedTo: cs === fw.CastState.CONNECTED && session ? session.getCastDevice().friendlyName || "Cast device" : null,
    });
    if (cs !== fw.CastState.CONNECTED) endReports();
  };
  ctx.addEventListener(fw.CastContextEventType.CAST_STATE_CHANGED, (e: Any) => castStateNow(e.castState));
  castStateNow(ctx.getCastState());
  player = new fw.RemotePlayer();
  controller = new fw.RemotePlayerController(player);
  controller.addEventListener(fw.RemotePlayerEventType.ANY_CHANGE, () => statusChanged());
}

/** Ask Chrome for a device (its own dialog); true once connected. */
export async function castConnect(): Promise<boolean> {
  if (DEMO_BUILD && demo) { set({ connectedTo: "Living Room TV" }); return true; }
  if (!fw) return false;
  try {
    await fw.CastContext.getInstance().requestSession();
    return !!fw.CastContext.getInstance().getCurrentSession();
  } catch {
    return false; // the user closed the dialog
  }
}

/** Stop casting (the receiver app closes; a stop report goes where it was). */
export function castDisconnect(): void {
  if (DEMO_BUILD && demo) { set({ connectedTo: null, now: null }); return; }
  endReports();
  if (fw) fw.CastContext.getInstance().endCurrentSession(true);
}

/**
 * Play [item] on the connected receiver from [startMs] (its version's tracks: [sub] = the subtitle
 * to show). Progress goes to [api]'s server while [sync] is on, as from the player.
 */
export async function castTitle(item: MediaItem, startMs: number, api: MediaServerApi | undefined, sync: boolean, sub?: ServerSubtitle | null): Promise<void> {
  const g = kidsGate();
  if (g && !g.allows(item)) { set({ error: KIDS_COPY.BLOCKED }); return; }
  if (DEMO_BUILD && demo) { set({ now: { title: item.type === "episode" ? item.seriesTitle ?? item.title : item.title, sub: item.type === "episode" ? item.title : undefined, positionMs: startMs, durationMs: item.durationMs ?? 0, playing: true, buffering: false } }); return; }
  const session = fw && fw.CastContext.getInstance().getCurrentSession();
  const chrome = (window as unknown as CastWindow).chrome;
  if (!session || !api || !chrome) { set({ error: "Couldn't cast this title." }); return; }
  let media: CastMedia;
  try {
    const d = castDecision(castInputOf(item, sub));
    const lan = isPrivateHost(new URL(api.cfg.baseUrl).hostname);
    media = castMedia(api, item, d, Math.random().toString(36).slice(2), sub, lan);
  } catch {
    set({ error: "Couldn't cast this title." });
    return;
  }
  endReports();
  current = { media, item };
  reporter = new CastReporter(api, item, media.session, castPlayMethod(media.decision.method), sync);
  const m = chrome.cast.media;
  const info = new m.MediaInfo(media.url, media.contentType);
  info.streamType = m.StreamType.BUFFERED;
  const md = new m.GenericMediaMetadata();
  md.title = item.type === "episode" ? item.seriesTitle ?? item.title : item.title;
  if (item.type === "episode") md.subtitle = item.title;
  info.metadata = md;
  if (item.durationMs) info.duration = item.durationMs / 1000;
  info.customData = { lumenplay: { server: `${item.kind}:${item.serverId}`, item: item.id, session: media.session, method: castPlayMethod(media.decision.method) } };
  if (media.hls) { info.hlsSegmentFormat = m.HlsSegmentFormat.TS; info.hlsVideoSegmentFormat = m.HlsVideoSegmentFormat.MPEG2_TS; }
  const req = new m.LoadRequest(info);
  if (media.vtt) {
    const t = new m.Track(1, m.TrackType.TEXT);
    t.trackContentId = media.vtt.url;
    t.trackContentType = "text/vtt";
    t.subtype = m.TextTrackType.SUBTITLES;
    if (media.vtt.name) t.name = media.vtt.name;
    if (media.vtt.language) t.language = media.vtt.language;
    info.tracks = [t];
    req.activeTrackIds = [1];
  }
  req.currentTime = Math.max(0, startMs) / 1000;
  req.autoplay = true;
  set({ now: { title: md.title, sub: md.subtitle, positionMs: startMs, durationMs: item.durationMs ?? 0, playing: false, buffering: true }, error: null });
  try { await session.loadMedia(req); } catch { set({ error: "The Cast device couldn't play this title.", now: null }); }
}

export function castTogglePlay(): void {
  if (DEMO_BUILD && demo) { if (state.now) set({ now: { ...state.now, playing: !state.now.playing } }); return; }
  if (controller) controller.playOrPause();
}

export function castSeekBy(deltaMs: number): void {
  if (DEMO_BUILD && demo) { if (state.now) set({ now: { ...state.now, positionMs: Math.max(0, state.now.positionMs + deltaMs) } }); return; }
  if (!player || !controller) return;
  player.currentTime = Math.max(0, player.currentTime + deltaMs / 1000);
  controller.seek();
}

/** Kids starts: a title it doesn't show leaves the "Casting to …" bar (the TV it plays on goes on). */
export function castKidsStarted(): void {
  const g = kidsGate();
  if (g && state.now && !(current && g.allows(current.item))) set({ now: null });
}

export function clearCastError(): void { set({ error: null }); }

function endReports(): void {
  if (reporter) reporter.end();
  reporter = null;
  current = null;
}

function statusChanged(): void {
  if (!player || !current) return;
  const ps = String(player.playerState || "IDLE");
  const st: RemoteState = ps === "PLAYING" ? "playing" : ps === "PAUSED" ? "paused" : ps === "BUFFERING" ? "buffering" : ps === "LOADING" ? "loading" : "idle";
  const session = fw && fw.CastContext.getInstance().getCurrentSession();
  const ms = session && session.getMediaSession && session.getMediaSession();
  const reason = String((ms && ms.idleReason) || "");
  const idle: RemoteIdle = reason === "FINISHED" ? "finished" : reason === "CANCELLED" ? "cancelled" : reason === "INTERRUPTED" ? "interrupted" : reason === "ERROR" ? "error" : "none";
  // another title / app took the receiver: not ours to report
  const cd = player.mediaInfo && player.mediaInfo.customData;
  const ours = !!cd && !!cd.lumenplay && cd.lumenplay.session === current.media.session;
  const pos = Math.round((player.currentTime || 0) * 1000), dur = Math.round((player.duration || 0) * 1000);
  if (ours && reporter) reporter.onStatus({ state: st, positionMs: pos, durationMs: dur || undefined, idle });
  if (st === "idle" && idle !== "none") { endReports(); set({ now: null }); return; }
  if (ours && state.now) set({ now: { ...state.now, positionMs: pos, durationMs: dur || state.now.durationMs, playing: st === "playing", buffering: st === "buffering" || st === "loading" } });
}
