/** The shared media model (mirrors the Android :core MediaItem, trimmed to what the TV app shows). */
export type ServerKind = "plex" | "jellyfin" | "emby";

/** "collection" = a Plex collection / Jellyfin box set (Home's Collections row). */
export type MediaType = "movie" | "episode" | "show" | "season" | "collection" | "channel" | "other";

/** The pseudo server of titles from a request server (Android Requests.SERVER; src/requests/). */
export const REQUEST_SERVER = "requests";
/** Where a request for a title stands (Android core RequestState). */
export type RequestState = "NONE" | "REQUESTED" | "PROCESSING" | "PARTIAL" | "AVAILABLE" | "DECLINED" | "FAILED" | "BLOCKED";

export interface MediaItem {
  /** "<kind>:<serverId>:<itemId>" — unique across servers. */
  key: string;
  kind: ServerKind;
  serverId: string;
  serverName: string;
  id: string;
  type: MediaType;
  title: string;
  seriesTitle?: string;
  seriesId?: string;
  /** Episodes: their season's id (Up Next looks up the following episode). */
  seasonId?: string;
  season?: number;
  episode?: number;
  /** A file holding several episodes: the last one's number (Jellyfin / Emby `IndexNumberEnd`). */
  episodeEnd?: number;
  year?: number;
  overview?: string;
  rating?: string;
  genres?: string[];
  durationMs?: number;
  /** Resume point (Continue Watching). */
  positionMs?: number;
  /** Last played (ms since epoch) — orders the merged Continue Watching row. */
  lastPlayedAt?: number;
  addedAt?: number;
  /** Watched to the end on its server. */
  played?: boolean;
  /** Absolute image URLs (token in the query where the server needs it: <img> can't send headers). */
  poster?: string;
  backdrop?: string;
  thumb?: string;
  /** Ambient colour hints from the server's metadata, used when the art's pixels can't be read
   *  (CORS): Jellyfin's BlurHash of the poster; Plex's UltraBlur corner colours ("rrggbb"). */
  blurHash?: string;
  ultraBlur?: string[];
  /** Plex: the poster's library path (for /services/ultrablur/colors when the metadata has none). */
  artPath?: string;
  /** Episode still (landscape cards of episodes). */
  still?: string;
  /** Clear logo / title art (episodes: the series'), shown in place of the name once loaded (titleLogo.ts). */
  logo?: string;
  /** "2024-03-15" — Movies / Shows rows sort by it. */
  releaseDate?: string;
  /** Tech chips of the default version ("4K", "HDR10", "ATMOS"). */
  chips?: string[];
  /** Shows: unwatched episodes. */
  unwatched?: number;
  /** Shows: an episode is watched, when the listing says (libraryFilters.ts). */
  started?: boolean;
  /** Collections: how many titles they hold ("Collection · 4 titles"). */
  childCount?: number;
  /** Community / audience rating 0–10 (Movies / Shows "Rating" sort). */
  score?: number;
  /** The server's sort title ("Matrix, The"), when it differs from the title. */
  sortTitle?: string;
  /** Other servers that also have this title (set when rows de-duplicate it). */
  alsoOn?: ServerKind[];
  /** Every copy of this title across servers, this one first (the Details version picker). */
  versions?: MediaItem[];
  /** The default version's file (Details: chips, version picker). */
  media?: MediaInfo;
  /** Cast & crew (Details), when the server sent them. */
  people?: Person[];
  /** imdb / tmdb / tvdb ids (lower-case keys) — de-duplicates the same title across servers. */
  providerIds: Record<string, string>;
  /** Plex: the agent GUID `plex://movie/…` / `plex://show/…` (maps a title to the plex.tv Watchlist). */
  plexGuid?: string;
  /** Titles from the request server ([REQUEST_SERVER]) only: where a request for them stands. */
  request?: RequestState;
  /** Jellyfin / Emby `UserData.IsFavorite` as the server sent it (favorites live in favorites.ts). */
  favorite?: boolean;
  /** Plex: Media/Part key for direct play. */
  partKey?: string;
  /** Jellyfin / Emby: the media source to play. */
  mediaSourceId?: string;
  /** Plex: which of the title's Media plays (the transcoder's `mediaIndex`; 0 when unset). */
  mediaIndex?: number;
  /** Every file of this copy, when it has more than one (playableFiles.ts); [media] and the ids above are the one that plays. */
  files?: MediaFile[];
  /** One of [files] was chosen for playing ([MediaInfo.id]): the player doesn't pick again. */
  fileId?: string;
  /**
   * Browser build: the title's YouTube trailers from Jellyfin / Emby `RemoteTrailers`, the pick
   * first (src/youtubeTrailer.ts); Details' Trailer button opens them when the server has no
   * local trailer. Unset in the TV builds and for Plex.
   */
  youtubeTrailers?: Array<{ id: string; name: string }>;
}

/** One file of a copy: what to put on the item to play it. */
export interface MediaFile { mediaSourceId?: string; partKey?: string; mediaIndex?: number; media: MediaInfo }

export interface MediaInfo {
  /** The server's id for the file (MediaSource / Plex Media), its own name, its length. */
  id?: string; name?: string; durationMs?: number;
  /** Jellyfin / Emby: another entry of the library, merged into this title by hand; deleting the title leaves it. */
  linked?: boolean;
  resolution?: string; hdr?: string; audio?: string; container?: string; sizeBytes?: number;
  /** The file's overall bitrate and picture height, when the server says (direct play vs the quality caps). */
  bitrateKbps?: number; height?: number;
  /** The server's subtitle streams of the file and the default audio's language, when it says (burn-in decision). */
  subtitles?: ServerSubtitle[]; audioLanguage?: string;
  /** The server's audio streams of the file, in file order (audioTracks.ts; undefined: not listed yet). */
  audioStreams?: ServerAudio[];
  /** Default audio track for the player's chip: "English Stereo" + "AAC". */
  audioLabel?: string; audioCodec?: string;
  /** "H.264", "HEVC" (the player's tech line). */
  videoCodec?: string;
}
/** An audio stream as the server lists it ([id]: Jellyfin stream Index / Plex stream id; [codec] normalised). */
export interface ServerAudio {
  id: string; codec: string; channels?: number; language?: string; languageName?: string; title?: string;
  isDefault?: boolean; isSelected?: boolean; atmos?: boolean;
}
/** A subtitle stream as the server lists it ([id]: Jellyfin stream Index / Plex stream id). */
export interface ServerSubtitle {
  id: string; codec: string; language?: string;
  isForced?: boolean; isDefault?: boolean; isHearingImpaired?: boolean; isSelected?: boolean; external?: boolean;
  /** The server's own name for it ("English (SDH)", "Commentary"), when it has one. */
  title?: string;
  /** Plex: the server path of an external subtitle file (`/library/streams/{id}`). */
  path?: string;
}
/**
 * Cast / crew. [id] is the person's id on the item's server as the API returns it (Jellyfin /
 * Emby `People[].Id`, Plex the `Role` / `Director` tag `id`, usable as an `actor=` / `director=`
 * filter); undefined when the server sent none. [kind] + [serverId] name that server.
 */
export interface Person {
  name: string; role?: string; photo?: string;
  id?: string; kind?: ServerKind; serverId?: string;
  /** "actor" · "director" (Plex filter key; Jellyfin People[].Type lower-cased). */
  job?: "actor" | "director" | "writer";
}

/** "4K", "HDR10", "ATMOS" chips for a version (Format.chips). */
export function chipsOf(m?: MediaInfo): string[] {
  if (!m) return [];
  return [m.resolution === "4K" ? "4K" : null, m.hdr ?? null, m.audio === "Atmos" ? "ATMOS" : null].filter((x): x is string => !!x);
}

/** Version chip line 1: "4K HDR10 · Atmos", "1080p · 5.1" (Format.versionTitle). */
export function versionTitle(m?: MediaInfo): string {
  if (!m) return "Original";
  const video = [m.resolution, m.hdr].filter(Boolean).join(" ");
  return [video || null, m.audio ?? null].filter(Boolean).join(" · ") || (m.container ? m.container.toUpperCase() : "Original");
}

/** "58.2 GB" / "740 MB". */
export function formatSize(bytes?: number): string | null {
  if (!bytes) return null;
  const gb = bytes / 1e9;
  return gb >= 1 ? `${gb.toFixed(1)} GB` : `${Math.floor(bytes / 1e6)} MB`;
}

export const KIND_LABEL: Record<ServerKind, string> = { plex: "Plex", jellyfin: "Jellyfin", emby: "Emby" };

/** A server's key, "kind:id" (Android core Server.key): every per-server map / set uses it. */
export function serverKey(kind: ServerKind, id: string): string { return `${kind}:${id}`; }

/** The kind in a [serverKey]. */
export function serverKind(key: string): ServerKind { return key.slice(0, key.indexOf(":")) as ServerKind; }

/** ServerKind's enum order (Plex, Jellyfin, Emby): how servers are listed in a row subtitle. */
const KIND_ORDER: ServerKind[] = ["plex", "jellyfin", "emby"];

/**
 * A row's "Plex + Jellyfin" subtitle: the servers [kinds] come from, in enum order, or undefined
 * when there are none or per-title marks are off ([named] false: one server connected). Android
 * core ServerMarks.rowSubtitle (spec/cases/server-marks.json `rowSubtitle`).
 */
export function rowSubtitle(kinds: readonly ServerKind[], named: boolean): string | undefined {
  if (!named) return undefined;
  const ks = KIND_ORDER.filter((k) => kinds.indexOf(k) >= 0);
  return ks.length ? ks.map((k) => KIND_LABEL[k]).join(" + ") : undefined;
}

/** [item] as its server shows it once marked watched / unwatched: no resume point; a show's count. */
export function asWatched(item: MediaItem, played: boolean): MediaItem {
  const out: MediaItem = { ...item, played, positionMs: 0 };
  if (item.type === "show") out.unwatched = played ? 0 : undefined;
  return out;
}

export function progress(item: MediaItem): number {
  if (!item.durationMs || !item.positionMs) return 0;
  return Math.max(0, Math.min(1, item.positionMs / item.durationMs));
}

/** "S1 · E5 · Title" for episodes, else "2023 · 2h 6m". */
export function subtitleOf(item: MediaItem): string {
  if (item.type === "episode") {
    const se = [item.season != null ? `S${item.season}` : null, item.episode != null ? `E${item.episode}` : null].filter(Boolean).join(" · ");
    return [se, item.title].filter(Boolean).join(" · ");
  }
  return [item.year, item.durationMs ? formatDuration(item.durationMs) : null].filter(Boolean).join(" · ");
}

export function formatDuration(ms: number): string {
  const m = Math.round(ms / 60000);
  const h = Math.floor(m / 60);
  return h > 0 ? `${h}h ${m % 60}m` : `${m}m`;
}

/** "S1 · E5" (or "E5" without a season), null for anything without an episode number. */
export function episodeCode(item: MediaItem): string | null {
  if (item.season != null && item.episode != null) return `S${item.season} · E${item.episode}`;
  return item.episode != null ? `E${item.episode}` : null;
}

export function formatClock(ms: number): string {
  const s = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const sec = s % 60;
  const pad = (n: number) => (n < 10 ? "0" + n : "" + n);
  return h > 0 ? `${h}:${pad(m)}:${pad(sec)}` : `${m}:${pad(sec)}`;
}
