/**
 * One title's playback session, without any DOM (the player screen draws; this decides): direct
 * play first, the server's HLS transcode if the TV can't open the file; the resume point; progress
 * reports to the title's server — Plex timeline, Jellyfin / Emby sessions — (start → progress every
 * 10 s / on pause and seeks → stop, only when Settings → Sync progress is on); and, when the player
 * goes, the end of any transcode it started (whatever the sync setting says).
 */
import type { MediaServerApi, PlayMethod, ReportEvent, StreamOptions } from "./api/server";
import { KIND_LABEL, serverKey, type MediaItem } from "./model";
import { isServerOffline } from "./serverOffline";
import { isSignedOut, signedOutMessage } from "./serverAuth";

/**
 * Why a title can't open without its server's API: the server no longer accepts our sign-in
 * (serverAuth.ts: sign in again), it was found offline (still signed in: say so; it comes back
 * by itself), else it was signed out / hidden meanwhile.
 */
export function noServerMessage(item: MediaItem): string {
  const key = serverKey(item.kind, item.serverId);
  if (isSignedOut(key)) return signedOutMessage(item.serverName || KIND_LABEL[item.kind]);
  return isServerOffline(key)
    ? `Can't reach ${item.serverName || KIND_LABEL[item.kind]} right now. Try again in a moment.`
    : "This server is no longer signed in.";
}

export const REPORT_EVERY_MS = 10_000;

/** The part of the engine (engine.ts) the session drives. */
export interface SessionEngine {
  load(url: string, startMs: number): void;
  destroy(): void;
}

export interface SessionOptions {
  item: MediaItem;
  /** The title's server; undefined = signed out (or the demo, which has no media). */
  api: MediaServerApi | undefined;
  engine: SessionEngine;
  /** Settings → Sync progress (every server). */
  sync: boolean;
  /** Settings → Playback: try the file itself first. */
  directPlay: boolean;
  /** Settings → Playback: allow the server's conversion. */
  transcode: boolean;
  /** The HLS URL with Settings' quality caps applied. */
  withCaps(url: string, api: MediaServerApi): string;
  /** Settings → Playback: direct stream / prefer HEVC for the server's conversion. */
  stream?: StreamOptions;
  /**
   * Why the quality caps rule out direct play (PlaybackDecider.capProblems): the server
   * converts first; the file itself is only the last resort when conversion fails or is off.
   */
  capReasons?: string[];
  /** A subtitle the server must draw into the picture (burn-in): conversion first, as Android. */
  burnSubtitle?: string;
  /** Where playback is (a scrub target counts) and whether it is paused: what a report says. */
  position(): number;
  paused(): boolean;
  /** The server's index of the subtitle shown (-1 = none; undefined = unknown): Jellyfin / Emby reports. */
  subtitleIndex?(): number | undefined;
  /** Something to tell the user ("" clears it). */
  say(text: string): void;
  /** Play session id (tests pass one). */
  sessionId?: string;
  now?: () => number;
}

export class PlaybackSession {
  /** The play session id (a new one when [reopen] starts another conversion). */
  id: string;
  method: PlayMethod = "DirectPlay";
  /** The first frames were shown (a start report went). */
  started = false;
  private triedHls = false;
  private triedDirect = false;
  /** Why this method (the playback info line): caps, a failed direct play. */
  reasons: string[] = [];
  /** The picture carries the burned-in subtitle (the player selects no subtitle track of its own). */
  burned = false;
  /** A stop went (ended, next episode, closed): nothing after it. */
  private stopped = false;
  private destroyed = false;
  private lastReport = 0;
  private now: () => number;
  /** Where playback starts (the player decided: resume point, the start, or what the user picked). */
  private startMs = 0;
  private reopens = 0;

  constructor(private o: SessionOptions) {
    this.id = o.sessionId ?? Math.random().toString(36).slice(2);
    this.now = o.now ?? (() => Date.now());
  }

  /**
   * Whether a report would reach the server at all. A trailer (Details' Trailer button: type
   * "other") never reports — no progress, no watched mark, the title's resume point untouched.
   */
  get syncs(): boolean { return this.o.sync && this.o.item.type !== "other" && !!this.o.api && !!this.o.api.report; }

  /** Open the title at [startMs]: the file itself if allowed and there is one, else the transcode. */
  open(startMs: number = this.o.item.positionMs ?? 0): void {
    this.startMs = Math.max(0, startMs);
    const api = this.o.api;
    if (!api) { this.o.say(noServerMessage(this.o.item)); return; }
    const direct = api.directUrl(this.o.item);
    const capped = (this.o.capReasons ?? []).length > 0 || this.o.burnSubtitle !== undefined || this.convertForAudio;
    if (direct && this.o.directPlay && (!capped || !this.o.transcode)) {
      // over a cap with conversion off: the original file anyway (Android's best-effort last resort)
      if (capped) this.reasons = (this.o.capReasons ?? []).slice();
      this.burned = false;
      this.triedDirect = true;
      this.start(direct);
    } else {
      if (capped) this.reasons = (this.o.capReasons ?? []).concat(this.o.burnSubtitle !== undefined ? ["Subtitles burned in"] : [], this.convertForAudio ? ["Audio track"] : []);
      this.fallback();
    }
  }

  /**
   * The server's HLS keeps the file's video (Android DIRECT_STREAM: a remux): stream copy allowed in
   * Settings, nothing burned in, no quality cap to meet, and a video codec the conversion accepts
   * as it is (H.264 / HEVC: the codecs the HLS URL lists).
   */
  private copiesVideo(): boolean {
    const st = this.o.stream;
    if (!st || st.directStream === false || this.burned || (this.o.capReasons ?? []).length) return false;
    const vc = ((this.o.item.media && this.o.item.media.videoCodec) || "").toLowerCase().replace(/[^a-z0-9]/g, "");
    return vc === "h264" || vc === "avc" || vc === "hevc" || vc === "h265";
  }

  /** The subtitle stream the picture carries (burned in by the server), if any. */
  get burnedSubtitle(): string | undefined { return this.burned ? this.o.burnSubtitle : undefined; }

  /** The audio stream a conversion carries (undefined: the server's choice). */
  audioStream: string | undefined;
  /** The file itself would play another track and the pipeline can't switch: the server must send it. */
  private convertForAudio = false;

  /** Before [open] / [reopen]: the audio stream wanted, and whether only a conversion can play it. */
  setAudio(id: string | undefined, convert: boolean): void { this.audioStream = id; this.convertForAudio = convert; }

  /** Before [open]: the subtitle the server must burn in (undefined: none). */
  setBurnSubtitle(id: string | undefined): void { this.o.burnSubtitle = id; }

  /**
   * The user picked a subtitle the server must draw into the picture, or left one: open the title
   * again at [atMs] with [burnSubtitle] (undefined = none: the file itself again where allowed).
   * A conversion already running ends; a new one gets its own session id. Playback already
   * started, so no new start report (progress reports carry on).
   */
  reopen(atMs: number, burnSubtitle: string | undefined): void {
    const api = this.o.api;
    if (this.destroyed || !api) return;
    if (this.triedHls) {
      void api.stopTranscode(this.id);
      this.id = `${this.o.sessionId ?? Math.random().toString(36).slice(2)}-${++this.reopens}`;
    }
    this.o.burnSubtitle = burnSubtitle;
    this.held = Math.max(0, atMs);
    this.triedHls = false;
    this.triedDirect = false;
    this.burned = false;
    this.method = "DirectPlay";
    this.reasons = [];
    this.open(atMs);
  }

  /**
   * Another quality (OSD → Quality): the title again at [atMs], [capReasons] = why the file itself is
   * over the limits now (none: it plays). [refused]: the server couldn't convert it (before its first
   * frames) — the caller goes back to what played.
   */
  switchQuality(atMs: number, burnSubtitle: string | undefined, capReasons: string[], refused?: () => void): void {
    this.o.capReasons = capReasons;
    this.trial = refused ?? null;
    this.reopen(atMs, burnSubtitle);
  }
  private trial: (() => void) | null = null;

  /** Another stream of the title is opening: where it will start (the engine reads 0 until then); null otherwise. */
  get reopeningAt(): number | null { return this.held; }
  private held: number | null = null;
  /** The user seeked: a stream still opening starts there. */
  seeked(ms: number): void { if (this.held !== null) this.held = ms; }

  /** The demo: no media, playing from the start. */
  markStarted(): void { this.started = true; }

  /** The TV couldn't open the stream: the server's HLS transcode, once. */
  fallback(): void {
    const api = this.o.api;
    if (this.triedHls && this.trial) { const back = this.trial; this.trial = null; back(); return; }
    if (this.triedHls && !this.triedDirect && api && this.o.directPlay) {
      // the conversion failed (it was tried first because of the quality caps): the file itself
      const direct = api.directUrl(this.o.item);
      if (direct) { this.triedDirect = true; this.burned = false; this.method = "DirectPlay"; this.reasons = ["Fallback"]; this.o.say(""); this.start(direct); return; }
    }
    if (this.triedHls || !api) { this.o.say("This TV can't play this file."); return; }
    if (!this.o.transcode) { this.o.say("This TV can't play this file, and conversion is off in Settings → Playback."); return; }
    this.triedHls = true;
    this.transcodeEnded = false; // a new conversion (a reopen ended the last one)
    this.o.say("");
    this.burned = this.o.burnSubtitle !== undefined;
    this.method = this.copiesVideo() ? "DirectStream" : "Transcode";
    const opts: StreamOptions | undefined = this.burned || this.audioStream !== undefined
      ? { ...(this.o.stream ?? {}), ...(this.burned ? { burnSubtitle: this.o.burnSubtitle } : {}), ...(this.audioStream !== undefined ? { audioStream: this.audioStream } : {}) }
      : this.o.stream;
    this.start(this.o.withCaps(api.hlsUrl(this.o.item, this.id, opts), api));
  }

  /** An engine error: before the first frames, the fallback; later, a message. */
  error(beforeStart: boolean): void {
    if (this.destroyed) return;
    if (beforeStart) this.fallback(); else this.o.say("Playback stopped: the stream failed.");
  }

  /** First frames: true the first time (the start report went; the player applies track prefs). */
  playing(): boolean {
    if (this.destroyed) return false;
    this.o.say("");
    this.trial = null;
    this.held = null;
    if (this.started) return false;
    this.started = true;
    this.report("start");
    return true;
  }

  /** Every position update: a progress report every [REPORT_EVERY_MS]. */
  tick(): void {
    if (this.started && this.now() - this.lastReport > REPORT_EVERY_MS) this.report("progress");
  }

  report(event: ReportEvent, keepalive = event === "stop"): void {
    if (this.stopped || (this.destroyed && event !== "stop")) return; // a released engine reads 0
    if (event === "stop") this.stopped = true; // once per title: ended, next episode or closed
    const api = this.o.api;
    if (!this.syncs || !api || !api.report) return;
    this.lastReport = this.now();
    const subtitleIndex = this.o.subtitleIndex ? this.o.subtitleIndex() : undefined;
    void api.report(event, this.o.item, this.o.position(), this.o.paused(), this.id, this.method, keepalive, subtitleIndex !== undefined ? { subtitleIndex } : {});
  }

  /** The end of the title (ended, Up Next): the stop report, nothing after it. */
  stop(): void { this.report("stop"); }

  /**
   * The page itself is going (pagehide that won't be kept: the TV closed the app, the tab
   * closed): as Android's onStop — a stop report where it is, as a request that outlives the
   * page, and the server's transcode ended. A mere background (visibility) keeps progress
   * reports instead. Nothing is reported after it; [destroy] later adds nothing.
   */
  closing(): void {
    if (this.destroyed || this.closed) return;
    this.closed = true;
    if (this.started) this.report("stop", true);
    this.stopped = true;
    this.endTranscode();
  }

  /**
   * The player goes: a stop where it is (if it ever started), the engine released, and the
   * server's transcode ended whether or not progress is synced.
   */
  destroy(): void {
    if (this.destroyed) return;
    if (this.started) this.report("stop"); // while the engine still has the real position
    this.stopped = true; // never started: no stop, and nothing after it either
    this.destroyed = true;
    this.endTranscode();
    this.o.engine.destroy(); // release the decoder
  }

  private closed = false;
  private transcodeEnded = false;

  /** The server's HLS transcode (if one was started) ends — once (keepalive: outlives the page). */
  private endTranscode(): void {
    if (!this.triedHls || !this.o.api || this.transcodeEnded) return;
    this.transcodeEnded = true;
    void this.o.api.stopTranscode(this.id);
  }

  private start(url: string): void { this.o.engine.load(url, this.startMs); }
}
