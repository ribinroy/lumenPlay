/**
 * Music, whichever server it comes from: what the Music pages, the queue and the player know.
 * A source (src/music/source.ts) turns its server's answers into these; nothing here names one.
 */
import type { ServerKind } from "../model";

/** One server's own copy of an album, artist, playlist or track. */
export interface MusicRef { kind: ServerKind; serverId: string; id: string }

export const refKey = (r: MusicRef): string => `${r.kind}:${r.serverId}:${r.id}`;

interface Named {
  /** The server's copies (two when both servers hold the same album / artist; merge.ts). */
  refs: MusicRef[];
  title: string;
  /** The picture's address, [ART_SIZE] standing for the wanted edge in px ([artAt]); undefined = none. */
  art?: string;
}
export interface Album extends Named { type: "album"; artist: string; artistRef?: MusicRef; year?: number; tracks?: number }
export interface Artist extends Named { type: "artist" }
export interface Playlist extends Named { type: "playlist"; tracks?: number; durationMs?: number }
export interface Track extends Named {
  type: "track";
  /** Who performs it (may differ from the album's artist). */
  artist: string;
  album: string;
  albumRef?: MusicRef;
  artistRef?: MusicRef;
  disc?: number;
  index?: number;
  durationMs: number;
  /** The source's own hint for playing it (Plex: the file's path on the server). */
  media?: string;
  /** The server said whether it has lyrics for it; undefined = it has to be asked. */
  words?: boolean;
  /** The picture as its server ("kind:id") names it: what [art] is built from, without address or sign-in. */
  pic?: { from: string; path: string };
}
export type MusicItem = Album | Artist | Playlist;

const ART_SIZE = "__PX__";
/** [url] with its size left open: `size` is what the caller wrote where the edge goes. */
export const artTemplate = (make: (size: string) => string): string => make(ART_SIZE);
/** [art] with an edge of about [px] (rounded up to a few sizes, so the same picture is fetched once). */
export function artAt(art: string | undefined, px: number): string | undefined {
  if (!art) return undefined;
  const sizes = [120, 240, 480, 960];
  const size = sizes.filter((s) => s >= px)[0] || 960;
  return art.split(ART_SIZE).join(String(size));
}

/** "3:07", "1:02:45". */
export function clock(ms: number): string {
  const s = Math.max(0, Math.floor(ms / 1000));
  const hh = Math.floor(s / 3600), mm = Math.floor((s % 3600) / 60), ss = s % 60;
  const two = (n: number): string => (n < 10 ? "0" : "") + n;
  return hh ? `${hh}:${two(mm)}:${two(ss)}` : `${mm}:${two(ss)}`;
}

/** "42 min", "1 h 12 min". */
export function longTime(ms: number): string {
  const min = Math.max(1, Math.round(ms / 60_000));
  return min < 60 ? `${min} min` : `${Math.floor(min / 60)} h${min % 60 ? ` ${min % 60} min` : ""}`;
}

export const songs = (n: number): string => (n === 1 ? "1 song" : `${n} songs`);

/** Who a song or an album is by; "" = nobody is named, and its line goes away. */
export const byline = (m: { artist: string }): string => m.artist.trim();
/** An album's songs: those that name nobody are by the album's artist. */
export const credited = (songs: Track[], a: Album): Track[] => (byline(a) ? songs.map((t) => (byline(t) ? t : { ...t, artist: a.artist, artistRef: t.artistRef || a.artistRef })) : songs);
