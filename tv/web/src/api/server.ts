/**
 * What the player needs from a signed-in server, whichever it is (Plex, Jellyfin, Emby): the
 * playback URLs, the extras (chapters, previews, skip markers), the next episode, the end of a
 * transcode, and — Jellyfin / Emby only — progress reports (none to Plex yet: no [report]).
 */
import type { Chapter } from "../chapters";
import type { MediaItem, ServerKind } from "../model";
import type { Marker } from "../skip";
import type { ThumbSource, TrickplayInfo } from "../trickplay";

export type PlayMethod = "DirectPlay" | "Transcode";
export type ReportEvent = "start" | "progress" | "stop";

/** How the server may convert (Settings → Playback). */
export interface StreamOptions {
  /** Copy video / audio that already fit (direct stream); false = always re-encode. */
  directStream?: boolean;
  /** Jellyfin / Emby: ask for HEVC before H.264. */
  preferHevc?: boolean;
  /** The server draws this subtitle stream (its id) into the picture (forces a conversion). */
  burnSubtitle?: string;
}

export interface PlaybackExtras { chapters: Chapter[]; trickplay: TrickplayInfo | null; markers: Marker[]; seasonId?: string }

export interface MediaServerApi {
  readonly kind: ServerKind;
  readonly cfg: { baseUrl: string };
  /** The file itself (null: nothing to direct-play, e.g. no part). */
  directUrl(item: MediaItem): string | null;
  /** The server's HLS transcode for play session [session]. */
  hlsUrl(item: MediaItem, session: string, opts?: StreamOptions): string;
  /** End the transcode [hlsUrl] started for [session] (never throws). */
  stopTranscode(session: string): Promise<void>;
  playbackExtras(item: MediaItem): Promise<PlaybackExtras>;
  /** [seasonId]: from [playbackExtras] where the server gives it (Plex). */
  nextEpisode(ep: MediaItem, seasonId?: string): Promise<MediaItem | null>;
  thumbSource(): ThumbSource;
  /** Progress reports (Jellyfin / Emby); absent on Plex (no progress sync to Plex yet). Never throws. */
  report?(event: ReportEvent, item: MediaItem, positionMs: number, paused: boolean, session: string, method: PlayMethod, keepalive?: boolean): Promise<void>;
}
