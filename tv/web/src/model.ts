/** The shared media model (mirrors the Android :core MediaItem, trimmed to what the TV app shows). */
export type ServerKind = "plex" | "jellyfin" | "emby";

export type MediaType = "movie" | "episode" | "show" | "season" | "other";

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
  season?: number;
  episode?: number;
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
  /** Episode still (landscape cards of episodes). */
  still?: string;
  /** "2024-03-15" — Movies / Shows rows sort by it. */
  releaseDate?: string;
  /** Tech chips of the default version ("4K", "HDR10", "ATMOS"). */
  chips?: string[];
  /** Shows: unwatched episodes. */
  unwatched?: number;
  /** Other servers that also have this title (set when rows de-duplicate it). */
  alsoOn?: ServerKind[];
  /** imdb / tmdb / tvdb ids (lower-case keys) — de-duplicates the same title across servers. */
  providerIds: Record<string, string>;
  /** Plex: Media/Part key for direct play. */
  partKey?: string;
  /** Jellyfin / Emby: the media source to play. */
  mediaSourceId?: string;
}

export const KIND_LABEL: Record<ServerKind, string> = { plex: "Plex", jellyfin: "Jellyfin", emby: "Emby" };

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

export function formatClock(ms: number): string {
  const s = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const sec = s % 60;
  const pad = (n: number) => (n < 10 ? "0" + n : "" + n);
  return h > 0 ? `${h}:${pad(m)}:${pad(sec)}` : `${m}:${pad(sec)}`;
}
