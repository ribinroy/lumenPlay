/**
 * Google Cast, the platform-neutral part (Android: core/cast — CastPlan, CastStreams,
 * CastProgress). What a Default Media Receiver gets (`spec/cases/cast-stream.json`), the URLs it
 * loads (the server token in the query: a receiver can't send headers; only ever to the title's
 * own server), and the progress reports while it plays (the same start → progress every 10 s /
 * on pause → stop as the player's, so the server and Continue Watching follow a cast title).
 * No DOM and no Cast SDK here: src/cast.ts drives the browser's Cast sender.
 */
import type { MediaServerApi, PlayMethod, ReportEvent } from "./api/server";
import type { MediaItem, ServerKind, ServerSubtitle } from "./model";
import { isImageCodec } from "./trackPicker";

export type CastMethod = "direct" | "remux" | "transcode";
export type CastSubtitle = "none" | "sidecar" | "burn";
export type CastSubtitleKind = "none" | "text" | "image";

export interface CastInput {
  server: ServerKind;
  container?: string; video?: string; width?: number; height?: number;
  tenBit?: boolean; hdr?: boolean; audio?: string;
  subtitle: CastSubtitleKind;
}
export interface CastDecision { method: CastMethod; subtitle: CastSubtitle; copyAudio: boolean }

const CONTAINERS = ["mp4", "m4v", "mov", "webm"];
const AUDIO = ["aac", "mp3", "opus", "vorbis", "flac"];
const HLS_AUDIO = ["aac", "mp3"];
export const CAST_MAX_W = 1920;
export const CAST_MAX_H = 1080;

/** Codec ids as Android's Codecs normalises them (from "H.264", "HEVC", "EAC3", "DCA"…). */
export function videoId(raw: string | undefined): string {
  const c = (raw ?? "").toLowerCase().replace(/[^a-z0-9]/g, "");
  if (c === "h264" || c === "avc" || c === "avc1" || c === "x264") return "h264";
  if (c === "hevc" || c === "h265" || c === "x265" || c === "hvc1" || c === "hev1") return "hevc";
  return c;
}
export function audioId(raw: string | undefined): string {
  const c = (raw ?? "").toLowerCase().trim();
  if (c === "dca" || c === "dts") return "dts";
  if (c === "eac3" || c === "e-ac-3" || c === "ec-3") return "eac3";
  if (c === "ac3" || c === "a52" || c === "ac-3") return "ac3";
  if (c === "mp4a") return "aac";
  if (c === "mp3float") return "mp3";
  return c;
}
function containerId(raw: string | undefined): string {
  const c = (raw ?? "").toLowerCase().trim().split(",")[0];
  return c === "matroska" ? "mkv" : c;
}

/** Direct / remux / transcode + the subtitle's fate (Android CastPlan.decide). Pure. */
export function castDecision(i: CastInput): CastDecision {
  const subtitle: CastSubtitle = i.subtitle === "none" ? "none" : i.subtitle === "image" ? "burn" : i.server === "plex" ? "burn" : "sidecar";
  const burn = subtitle === "burn";
  const videoOk = videoId(i.video) === "h264" && !i.tenBit && !i.hdr && (i.height ?? 0) <= CAST_MAX_H && (i.width ?? 0) <= CAST_MAX_W;
  const audio = i.audio ? audioId(i.audio) : null;
  const audioOk = audio === null || AUDIO.indexOf(audio) >= 0;
  const containerOk = CONTAINERS.indexOf(containerId(i.container)) >= 0;
  const copyAudio = audio === null || HLS_AUDIO.indexOf(audio) >= 0;
  const method: CastMethod = burn ? "transcode" : videoOk && audioOk && containerOk ? "direct" : videoOk ? "remux" : "transcode";
  return { method, subtitle, copyAudio };
}

/** The cast input for a web [item] (its listing's file facts) with the subtitle [sub] chosen. */
export function castInputOf(item: MediaItem, sub?: ServerSubtitle | null): CastInput {
  const m = item.media ?? {};
  return {
    server: item.kind, container: m.container, video: m.videoCodec, height: m.height,
    hdr: !!m.hdr, audio: m.audioCodec,
    subtitle: !sub ? "none" : isImageCodec(sub.codec) ? "image" : "text",
  };
}

/** The receiver's play method, as a report names it. */
export function castPlayMethod(m: CastMethod): PlayMethod {
  return m === "direct" ? "DirectPlay" : m === "remux" ? "DirectStream" : "Transcode";
}

export interface CastMedia {
  url: string;
  contentType: string;
  hls: boolean;
  decision: CastDecision;
  /** A WebVTT subtitle next to the stream (Jellyfin / Emby text subtitles). */
  vtt?: { url: string; language?: string; name?: string };
  /** The play session the reports name (and the HLS conversion is keyed by). */
  session: string;
}

/** [url] is on [baseUrl]'s own scheme / host / port — the only place a token may go. */
export function ownServer(url: string, baseUrl: string): boolean {
  try {
    const u = new URL(url), b = new URL(baseUrl);
    return u.protocol === b.protocol && u.host === b.host;
  } catch { return false; }
}

/**
 * The URLs for a receiver: the file itself, or the server's HLS asked for H.264 1080p + stereo
 * AAC (Plex: its Chromecast profile), with the subtitle burned in or as a WebVTT file. The
 * token rides in the query (the web app's URLs carry it already; the WebVTT one gets it here).
 * Throws when a URL would leave the server's own host.
 */
export function castMedia(api: MediaServerApi, item: MediaItem, d: CastDecision, session: string, sub?: ServerSubtitle | null, lan = true): CastMedia {
  const base = api.cfg.baseUrl;
  const t = api.thumbSource(); // { tokenParam, token } of this server
  let url: string;
  if (d.method === "direct") {
    const direct = api.directUrl(item);
    if (!direct) throw new Error("No playable file for this version");
    url = direct;
  } else {
    const burn = d.subtitle === "burn" && sub ? sub.id : undefined;
    const u = new URL(api.hlsUrl(item, session, { directStream: d.method === "remux", burnSubtitle: burn }));
    const q = u.searchParams;
    if (item.kind === "plex") {
      q.set("directStream", d.method === "remux" ? "1" : "0");
      q.set("directStreamAudio", d.copyAudio ? "1" : "0");
      q.set("videoResolution", `${CAST_MAX_W}x${CAST_MAX_H}`);
      q.set("maxVideoBitrate", lan ? "20000" : "8000");
      q.set("offset", "0"); // the receiver starts at the resume point itself
      q.set("X-Plex-Platform", "Chromecast");
      q.set("X-Plex-Device", "Chromecast");
      q.set("X-Plex-Client-Profile-Extra",
        "add-transcode-target(type=videoProfile&context=streaming&protocol=hls&container=mpegts&videoCodec=h264&audioCodec=aac&replace=true)" +
        "+add-limitation(scope=videoAudioCodec&scopeName=*&type=upperBound&name=audio.channels&value=2&replace=true)");
    } else {
      q.set("VideoCodec", "h264");
      q.set("AudioCodec", d.copyAudio && item.media?.audioCodec ? audioId(item.media.audioCodec) : "aac");
      q.set("AllowVideoStreamCopy", String(d.method === "remux"));
      q.set("AllowAudioStreamCopy", String(d.copyAudio));
      q.set("MaxWidth", String(CAST_MAX_W));
      q.set("MaxHeight", String(CAST_MAX_H));
      q.set("TranscodingMaxAudioChannels", "2");
      q.set("MaxStreamingBitrate", lan ? "20000000" : "8000000");
    }
    url = u.toString();
  }
  let vtt: CastMedia["vtt"];
  if (d.subtitle === "sidecar" && sub && api.subtitleUrl && item.kind !== "plex") {
    const s = api.subtitleUrl(item, sub);
    if (s) {
      const u = new URL(s);
      u.pathname = u.pathname.replace(/\.[a-z]+$/i, ".vtt");
      u.searchParams.set(t.tokenParam, t.token);
      vtt = { url: u.toString(), language: sub.language, name: sub.title };
    }
  }
  for (const x of [url, vtt ? vtt.url : null]) if (x && !ownServer(x, base)) throw new Error("cast URL off the server's own host");
  const container = containerId(item.media?.container);
  return {
    url, hls: d.method !== "direct", decision: d, vtt, session,
    contentType: d.method !== "direct" ? "application/x-mpegURL" : container === "webm" ? "video/webm" : "video/mp4",
  };
}

// ── progress sync from the receiver (Android CastProgress) ──────────────────────────────

export type RemoteState = "idle" | "loading" | "buffering" | "playing" | "paused";
export type RemoteIdle = "none" | "finished" | "cancelled" | "interrupted" | "error";
export interface RemoteStatus { state: RemoteState; positionMs: number; durationMs?: number; idle?: RemoteIdle }

export const CAST_REPORT_EVERY_MS = 10_000;

/**
 * The receiver's status → the server's reports for [item]: "start" once it really plays, a
 * progress report every 10 s and at once on pause / resume, "stop" at the runtime when it
 * finishes (Plex scrobbles, Jellyfin / Emby mark it played) or where it was when the session
 * ends early. [sync] off: nothing reported (as the player). Never throws.
 */
export class CastReporter {
  started = false;
  done = false;
  private last = 0;
  private lastReport = 0;
  private duration: number | undefined;
  private lastPaused: boolean | null = null;
  private now: () => number;

  constructor(private api: MediaServerApi | undefined, private item: MediaItem, private session: string, private method: PlayMethod,
    private sync: boolean, now?: () => number, private remember?: (positionMs: number, ended: boolean) => void) {
    this.now = now ?? (() => Date.now());
  }

  get positionMs(): number { return this.last; }

  onStatus(s: RemoteStatus): void {
    if (this.done) return;
    if (s.durationMs && s.durationMs > 0) this.duration = s.durationMs;
    if (s.state === "loading") return;
    if (s.state === "idle") {
      const idle = s.idle ?? "none";
      if (idle === "finished") this.finish();
      else if (idle !== "none") this.end();
      return;
    }
    if (s.positionMs > 0 || s.state === "playing") this.last = s.positionMs;
    const paused = s.state === "paused";
    if (!this.started) {
      if (s.state === "buffering") return;
      this.started = true;
      this.lastPaused = paused;
      this.report("start", this.last, paused);
      return;
    }
    if (s.state !== "buffering" && paused !== this.lastPaused) {
      this.lastPaused = paused;
      this.report("progress", this.last, paused);
      if (this.remember) this.remember(this.last, false);
    } else if (this.now() - this.lastReport > CAST_REPORT_EVERY_MS) {
      this.report("progress", this.last, paused);
      if (this.remember) this.remember(this.last, false);
    }
  }

  /** The session ended (stopped, disconnected): "stop" where it was. */
  end(): void {
    if (this.done) return;
    this.done = true;
    if (!this.started) return;
    this.report("stop", this.last, true);
    if (this.remember) this.remember(this.last, false);
  }

  private finish(): void {
    if (this.done) return;
    this.done = true;
    if (!this.started) return;
    const at = this.duration ?? this.last;
    this.report("stop", at, true);
    if (this.remember) this.remember(at, true);
  }

  private report(event: ReportEvent, positionMs: number, paused: boolean): void {
    this.lastReport = this.now();
    const api = this.api;
    if (!this.sync || !api || !api.report || this.item.type === "other") return;
    void api.report(event, this.item, positionMs, paused, this.session, this.method, event === "stop").catch(() => undefined);
  }
}
