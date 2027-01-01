/**
 * What the player needs from a signed-in server, whichever it is (Plex, Jellyfin, Emby): the
 * playback URLs, the extras (chapters, previews, skip markers), the next episode, the end of a
 * transcode, and progress reports (Jellyfin / Emby sessions, Plex timeline).
 */
import type { Chapter } from "../chapters";
import type { MediaItem, ServerKind, ServerSubtitle } from "../model";
import type { OnlineSubtitle } from "../serverSubtitles";
import type { Marker } from "../skip";
import type { ThumbSource, TrickplayInfo } from "../trickplay";

/** Android PlayMethod: the file itself; the server remuxes it, copying the video (Direct Stream); the server re-encodes it. */
export type PlayMethod = "DirectPlay" | "DirectStream" | "Transcode";
export type ReportEvent = "start" | "progress" | "stop";

/** The streams playing, for the server's "now playing" (Jellyfin / Emby; Plex ignores them). */
export interface ReportStreams {
  /** The server's index of the subtitle stream shown; -1 = none (off, or a file of this TV); absent = unknown. */
  subtitleIndex?: number;
}

/** How the server may convert (Settings → Playback). */
export interface StreamOptions {
  /** Copy video / audio that already fit (direct stream); false = always re-encode. */
  directStream?: boolean;
  /** Jellyfin / Emby: ask for HEVC before H.264. */
  preferHevc?: boolean;
  /** The server draws this subtitle stream (its id) into the picture (forces a conversion). */
  burnSubtitle?: string;
  /** The audio stream (its id) the conversion carries; unset = the server's choice. */
  audioStream?: string;
}

export interface PlaybackExtras { chapters: Chapter[]; trickplay: TrickplayInfo | null; markers: Marker[]; seasonId?: string }

export interface MediaServerApi {
  readonly kind: ServerKind;
  readonly cfg: { baseUrl: string };
  /** The file itself (null: nothing to direct-play, e.g. no part). */
  directUrl(item: MediaItem): string | null;
  /**
   * A server subtitle as a text file the app can draw itself (null: the server can't hand it
   * out as text — a picture format, or Plex's subtitles inside the file: burned in instead).
   * Plex: the token in the query; Jellyfin / Emby: none — fetched with [subtitleHeaders].
   */
  subtitleUrl?(item: MediaItem, sub: ServerSubtitle): string | null;
  /** Headers for fetching a [subtitleUrl] (Jellyfin / Emby: X-Emby-Token, so the token stays out of URLs). */
  subtitleHeaders?(): Record<string, string>;
  /** The title with its file's details (subtitle streams), when the item came from a listing. */
  item?(id: string): Promise<MediaItem | null>;
  /** The server's HLS transcode for play session [session]. */
  hlsUrl(item: MediaItem, session: string, opts?: StreamOptions): string;
  /** End the transcode [hlsUrl] started for [session] (never throws). */
  stopTranscode(session: string): Promise<void>;
  playbackExtras(item: MediaItem): Promise<PlaybackExtras>;
  /** [seasonId]: from [playbackExtras] where the server gives it (Plex). */
  nextEpisode(ep: MediaItem, seasonId?: string): Promise<MediaItem | null>;
  /** What the server lists after [ep] in its show, a few: the first may be [ep]'s other file (playableFiles nextFiles). */
  following?(ep: MediaItem, seasonId?: string): Promise<MediaItem[]>;
  thumbSource(): ThumbSource;
  // Subtitles through the server (Plex, Jellyfin / Emby; serverSubtitles.ts).
  /** The server's own subtitle search in [languages]; throws ServerSubtitlesError when it can't help. */
  remoteSubtitles?(item: MediaItem, languages: string[]): Promise<OnlineSubtitle[]>;
  /** The server downloads [subtitleId] (an OnlineSubtitle id) for [item] (an external stream from then on); throws ServerSubtitlesError. */
  downloadRemoteSubtitle?(item: MediaItem, subtitleId: string): Promise<void>;
  /** [item]'s subtitle streams as the server lists them now. */
  subtitleStreams?(item: MediaItem): Promise<ServerSubtitle[]>;
  /** Progress reports (Jellyfin / Emby sessions, Plex timeline + a scrobble at a finished stop). Never throws. */
  report?(event: ReportEvent, item: MediaItem, positionMs: number, paused: boolean, session: string, method: PlayMethod, keepalive?: boolean, streams?: ReportStreams): Promise<void>;
}
