/**
 * Live TV on Jellyfin and Emby (the same REST API; Android core livetv/LiveTvClient.kt): access,
 * channels, guide, and a stream's whole life. Watching always goes through the server's HLS: it
 * keeps what was sent since tuning in (pause and rewind), and it frees the tuner by itself when
 * the app vanishes.
 *
 * Endpoints: Jellyfin LiveTvController, MediaInfoController (PlaybackInfo with AutoOpenLiveStream,
 * LiveStreams/Close), PlaystateController; Emby dev.emby.media LiveTvService / MediaInfoService.
 */
import { jellyfinAudioStreams } from "../audioTracks";
import { BROWSER_BUILD } from "../buildTarget";
import { allPages, HttpError, json, qs, request } from "../http";
import type { ServerAudio, ServerSubtitle } from "../model";
import type { JellyfinLikeConfig } from "../store";
import { authHeaders, subtitleStreams, tokenParam, withToken, type Identity } from "../api/jellyfin";
import { sortChannels, type LiveChannel, type LiveProgram } from "./guide";

type J = Record<string, unknown>;

/** An opened live stream: it holds a tuner until it is released ([LiveTvApi.release]). */
export interface LiveStream {
  channel: LiveChannel;
  /** The server's HLS playlist, with the token (a <video> can't send headers). */
  url: string;
  mediaSourceId: string; playSessionId: string; liveStreamId?: string;
  audio: ServerAudio[]; subtitles: ServerSubtitle[];
  /** The picks in [url] (stream ids); unset = the server's own choice / none. */
  audioId?: string; subtitleId?: string;
}

/** The server answered, but has no stream for us; the message is for the screen. */
export class LiveTvError extends Error {
  readonly liveTv = true;
  constructor(message: string) { super(message); Object.setPrototypeOf(this, LiveTvError.prototype); }
}

/** What the player can decode from a live HLS stream (the server converts the rest). */
export interface LiveCaps { hevc: boolean; ac3: boolean; eac3: boolean }
/** TVs decode these natively; a browser's Media Source surely takes H.264 + AAC. */
export function liveCaps(browser: boolean = BROWSER_BUILD): LiveCaps { return { hevc: !browser, ac3: !browser, eac3: !browser }; }

/** Jellyfin answers a busy tuner and a dead channel with the same bare 500. */
export const TUNE_FAILED = "The server couldn't tune in: every tuner may be in use, or the channel has no signal.";
const MAX_BITRATE = 40_000_000;
/** Tuning can take a while (lock on, first picture); the open must not be given up early. */
const TUNE_TIMEOUT_MS = 75_000;
const RELEASE_TRIES = 3;

const str = (v: unknown): string | undefined => (typeof v === "string" && v ? v : undefined);
const obj = (v: unknown): J => (v && typeof v === "object" ? (v as J) : {});
const list = (v: unknown): J[] => (Array.isArray(v) ? (v as J[]) : []);
/** Jellyfin's 7-digit fractions ("…00.0000000Z") are cut to what every Date.parse reads. */
const time = (v: unknown): number => (typeof v === "string" ? Date.parse(v.replace(/(\.\d{3})\d+/, "$1")) : NaN);

/** `Policy.EnableLiveTvAccess`: the admin's switch for this user. Pure. */
export function liveAccess(user: unknown): boolean { return obj(obj(user).Policy).EnableLiveTvAccess === true; }

export function parseProgram(o: J, channelId?: string): LiveProgram | null {
  const startMs = time(o.StartDate), endMs = time(o.EndDate);
  const title = str(o.Name), ch = str(o.ChannelId) || channelId;
  if (isNaN(startMs) || isNaN(endMs) || !title || !ch) return null;
  return { id: str(o.Id) || String(startMs), channelId: ch, title, startMs, endMs, episodeTitle: str(o.EpisodeTitle), overview: str(o.Overview) };
}

/** A channel of the listing (null for radio). Pure. */
export function parseChannel(o: J, cfg: Pick<JellyfinLikeConfig, "kind" | "serverId" | "serverName" | "baseUrl">): LiveChannel | null {
  const id = str(o.Id), name = str(o.Name);
  if (!id || !name || o.ChannelType === "Radio" || o.MediaType === "Audio") return null;
  const tag = str(obj(o.ImageTags).Primary);
  return {
    key: `${cfg.kind}:${cfg.serverId}:${id}`, kind: cfg.kind, serverId: cfg.serverId, serverName: cfg.serverName, id, name,
    number: str(o.ChannelNumber) || str(o.Number),
    logo: tag ? `${cfg.baseUrl}/Items/${encodeURIComponent(id)}/Images/Primary${qs({ maxHeight: 160, tag, quality: 90 })}` : undefined,
    favorite: obj(o.UserData).IsFavorite === true,
    now: (o.CurrentProgram ? parseProgram(obj(o.CurrentProgram), id) : null) || undefined,
  };
}

const REFUSAL: Record<string, string> = {
  NotAllowed: "This account may not watch this channel.",
  RateLimitExceeded: "Too many streams are open for this account.",
};

/**
 * PlaybackInfo's answer. A stream that was opened but has no playlist for us comes back with an
 * empty url: it still holds the tuner, so the caller has to release it. Pure.
 */
export function parseStream(o: J, channel: LiveChannel, cfg: Pick<JellyfinLikeConfig, "kind" | "baseUrl" | "token">): LiveStream {
  const src = list(o.MediaSources)[0];
  if (!src) throw new LiveTvError(REFUSAL[String(o.ErrorCode)] || "The server has no stream for this channel.");
  const streams = list(src.MediaStreams);
  // index −1: the server hasn't looked into the stream (M3U sources), nothing to pick by
  const known = (x: { id: string }) => Number(x.id) >= 0;
  return {
    channel, url: playlist(str(src.TranscodingUrl), cfg),
    mediaSourceId: str(src.Id) || channel.id, playSessionId: str(o.PlaySessionId) || "", liveStreamId: str(src.LiveStreamId),
    audio: jellyfinAudioStreams(streams).filter(known), subtitles: (subtitleStreams(streams) || []).filter(known),
  };
}

/** `/videos/…?api_key=…` → absolute, with our own token parameter; another host's address is refused (""). */
function playlist(path: string | undefined, cfg: Pick<JellyfinLikeConfig, "kind" | "baseUrl" | "token">): string {
  if (!path) return "";
  try {
    const u = new URL(path.charAt(0) === "/" ? cfg.baseUrl + path : path);
    if (u.origin !== new URL(cfg.baseUrl).origin) return "";
    drop(u, "api_key"); drop(u, "ApiKey");
    return withToken(u.toString(), cfg.kind === "emby" ? "emby" : "jellyfin", cfg.token);
  } catch { return ""; }
}

/** Remove a query parameter whatever its case. */
function drop(u: URL, name: string): void {
  const keys: string[] = [];
  u.searchParams.forEach((_v, k) => { if (k.toLowerCase() === name.toLowerCase()) keys.push(k); });
  keys.forEach((k) => u.searchParams.delete(k));
}

/** [url] with another audio or (burned in) subtitle track under a new play session. Pure. */
export function trackUrl(url: string, audioId: string | undefined, subtitleId: string | undefined, session: string): string {
  const u = new URL(url);
  const set = (k: string, v: string | undefined) => { drop(u, k); if (v !== undefined) u.searchParams.set(k, v); };
  set("AudioStreamIndex", audioId);
  set("SubtitleStreamIndex", subtitleId);
  set("SubtitleMethod", subtitleId !== undefined ? "Encode" : undefined);
  set("PlaySessionId", session);
  set("AllowVideoStreamCopy", subtitleId !== undefined ? "false" : undefined); // a burned-in picture can't be copied
  return u.toString();
}

/** Only HLS: picture and sound are copied when the device takes them, else converted. */
function profile(c: LiveCaps): J {
  return {
    MaxStreamingBitrate: MAX_BITRATE, DirectPlayProfiles: [], ContainerProfiles: [], CodecProfiles: [],
    TranscodingProfiles: [{
      Type: "Video", Context: "Streaming", Protocol: "hls", Container: "ts",
      VideoCodec: c.hevc ? "h264,hevc" : "h264", AudioCodec: ["aac"].concat(c.ac3 ? "ac3" : [], c.eac3 ? "eac3" : []).join(","),
      MaxAudioChannels: c.ac3 ? "6" : "2", MinSegments: 1, BreakOnNonKeyFrames: true,
    }],
    SubtitleProfiles: ["dvbsub", "dvdsub", "pgssub"].map((f) => ({ Format: f, Method: "Encode" })),
  };
}

export class LiveTvApi {
  constructor(readonly cfg: JellyfinLikeConfig, private id: Identity) {}

  private headers(body = false): Record<string, string> {
    const h = authHeaders(this.cfg.kind, this.id, this.cfg.token);
    if (body) h["Content-Type"] = "application/json";
    return h;
  }
  private get(path: string, params: Record<string, string | number | boolean | undefined> = {}): Promise<J> {
    return json<J>(`${this.cfg.baseUrl}/${path}${qs(params)}`, { headers: this.headers() });
  }
  private user(): Promise<J> { return this.get(`Users/${encodeURIComponent(this.cfg.userId)}`); }
  private page(params: Record<string, string | number | boolean | undefined>): Promise<J> {
    return this.get("LiveTv/Channels", { UserId: this.cfg.userId, Type: "TV", ...params });
  }
  private channelsOf(o: J): LiveChannel[] { return list(o.Items).map((x) => parseChannel(x, this.cfg)).filter((x): x is LiveChannel => !!x); }

  /** Does the server offer Live TV to this user: allowed, and at least one channel. */
  async available(): Promise<boolean> {
    if (!liveAccess(await this.user())) return false;
    const o = await this.page({ Limit: 1 });
    return Number(o.TotalRecordCount ?? list(o.Items).length) > 0;
  }

  /** Every TV channel (no radio), sorted. */
  async channels(): Promise<LiveChannel[]> {
    return sortChannels(await allPages(500, 5000, async (start, size) => {
      const o = await this.page({ StartIndex: start, Limit: size, AddCurrentProgram: false });
      const scanned = list(o.Items).length;
      return { items: this.channelsOf(o), total: Number(o.TotalRecordCount ?? start + scanned), scanned };
    }));
  }

  /** Home's "On now": the favourite channels first, each with its current programme. */
  async onNow(limit = 30): Promise<LiveChannel[]> {
    if (!liveAccess(await this.user())) return [];
    const read = async (fav?: boolean) => this.channelsOf(await this.page({ IsFavorite: fav, Limit: limit, AddCurrentProgram: true, Fields: "CurrentProgram,Overview" }));
    const seen: Record<string, true> = {};
    const all = (await read(true)).concat(await read()).filter((c) => (seen[c.id] ? false : (seen[c.id] = true)));
    return sortChannels(all).slice(0, limit);
  }

  /** What [channelIds] show between [fromMs] and [toMs] (anything overlapping it). */
  async programs(channelIds: string[], fromMs: number, toMs: number): Promise<LiveProgram[]> {
    const o = await this.get("LiveTv/Programs", {
      UserId: this.cfg.userId, ChannelIds: channelIds.join(","), MinEndDate: new Date(fromMs).toISOString(), MaxStartDate: new Date(toMs).toISOString(),
      SortBy: "StartDate", Fields: "Overview", EnableImages: false, EnableUserData: false, EnableTotalRecordCount: false,
    });
    return list(o.Items).map((p) => parseProgram(p)).filter((p): p is LiveProgram => !!p);
  }

  /** Where the server's guide ends; null when it doesn't say. */
  async guideEnd(): Promise<number | null> {
    try { const t = time((await this.get("LiveTv/GuideInfo")).EndDate); return isNaN(t) ? null : t; } catch { return null; }
  }

  // ── a stream's life ──

  /**
   * Tune: the server opens the channel and answers with an HLS playlist. Whoever calls this must
   * wait for the answer (a dropped request leaves the tuner on) — [LiveTuner] does. The start is
   * reported right away: newer servers only close what was reported.
   */
  async open(channel: LiveChannel, caps: LiveCaps = liveCaps()): Promise<LiveStream> {
    // Emby reads these from the query
    const emby = this.cfg.kind === "emby" ? { AutoOpenLiveStream: true, IsPlayback: true, MaxStreamingBitrate: MAX_BITRATE } : {};
    let o: J;
    try {
      o = await json<J>(`${this.cfg.baseUrl}/Items/${encodeURIComponent(channel.id)}/PlaybackInfo${qs({ UserId: this.cfg.userId, ...emby })}`, {
        method: "POST", headers: this.headers(true), timeoutMs: TUNE_TIMEOUT_MS,
        body: JSON.stringify({ UserId: this.cfg.userId, AutoOpenLiveStream: true, DeviceProfile: profile(caps) }),
      });
    } catch (e) {
      throw e instanceof HttpError && e.status >= 500 ? new LiveTvError(TUNE_FAILED) : e;
    }
    const s = parseStream(o, channel, this.cfg);
    if (!s.url) { await this.release(s); throw new LiveTvError("The server can't convert this channel for this device."); }
    await this.report(s, "Sessions/Playing");
    return s;
  }

  /** Every few seconds while watching, paused too: the server's sign of life. */
  progress(s: LiveStream): Promise<boolean> { return this.report(s, "Sessions/Playing/Progress"); }

  /**
   * Give the tuner back. The stop report closes the live stream (and ends the conversion); only
   * when the server didn't take it, the stream is closed directly — never both, the server counts
   * the closes per viewer. Never throws.
   */
  async release(s: LiveStream): Promise<void> {
    void this.endEncoding(s);
    for (let n = 0; n < RELEASE_TRIES; n++) {
      if (n > 0) await new Promise((r) => setTimeout(r, 1500 * n));
      if (await this.report(s, "Sessions/Playing/Stopped")) return;
      if (await this.close(s)) return;
    }
  }

  /**
   * The page is being unloaded: one request that outlives it. LiveStreams/Close without headers
   * or a JSON body, so it needs no CORS preflight — older TV engines refuse those with keepalive.
   */
  closing(s: LiveStream): void {
    if (s.liveStreamId) void request(`${this.closeUrl(s)}&${tokenParam(this.cfg.kind)}=${encodeURIComponent(this.cfg.token)}`, { method: "POST", keepalive: true }).catch(() => undefined);
  }

  /** The same tuner, a new playlist. The old conversion is ended by the caller once the new one plays. */
  async switchTracks(s: LiveStream, audioId: string | undefined, subtitleId: string | undefined, session: string): Promise<LiveStream> {
    const next: LiveStream = { ...s, url: trackUrl(s.url, audioId, subtitleId, session), playSessionId: session, audioId, subtitleId };
    await this.report(next, "Sessions/Playing");
    return next;
  }

  /** Ends the server's conversion (not the tuner). */
  async endEncoding(s: LiveStream): Promise<void> {
    await request(`${this.cfg.baseUrl}/Videos/ActiveEncodings${qs({ DeviceId: this.id.deviceId, PlaySessionId: s.playSessionId })}`, { method: "DELETE", headers: this.headers() }).catch(() => undefined);
  }

  private closeUrl(s: LiveStream): string { return `${this.cfg.baseUrl}/LiveStreams/Close${qs({ LiveStreamId: s.liveStreamId, PlaySessionId: s.playSessionId })}`; }

  private async close(s: LiveStream): Promise<boolean> {
    if (!s.liveStreamId) return true;
    try { return (await request(this.closeUrl(s), { method: "POST", headers: this.headers() })).ok; } catch { return false; }
  }

  private async report(s: LiveStream, path: string): Promise<boolean> {
    // No position: a channel has nothing to resume, and none must be stored for it. Always
    // "paused": for a playing session the server reports progress to itself every second, which
    // would keep the tuner on for minutes after the app was killed. Paused, the conversion ends
    // a minute after our last request and the tuner is free.
    try {
      return (await request(`${this.cfg.baseUrl}/${path}`, {
        method: "POST", headers: this.headers(true),
        body: JSON.stringify({
          ItemId: s.channel.id, MediaSourceId: s.mediaSourceId, PlaySessionId: s.playSessionId, LiveStreamId: s.liveStreamId,
          IsPaused: true, CanSeek: true, PlayMethod: "Transcode",
        }),
      })).ok;
    } catch { return false; }
  }
}
