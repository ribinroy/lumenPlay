/**
 * Where music comes from: one signed-in server (or anything else later). The pages and the player
 * only ever talk to this; jellyfin.ts, plex.ts and demo.ts implement it.
 */
import type { Album, Artist, MusicItem, MusicRef, Playlist, Track } from "./model";
import type { Folder, FolderPart, Listing } from "./folders";
import type { Lyrics } from "./lyrics";
import type { ServerKind } from "../model";
import type { SongOrder } from "./queue";
import type { TitleSort } from "./songs";

export type Section = "albums" | "artists" | "playlists";
/** What a search found, the server's best first. */
export interface MusicHits { artists: Artist[]; albums: Album[]; songs: Track[]; playlists: Playlist[] }

export type AlbumOrder = "title" | "added" | "played";

/** One page of a listing; [next] = where the following page starts, null = that was the last. */
export interface MusicPage<T> { items: T[]; next: number | null; total?: number }

/** How a track is asked for: the file itself, or converted by the server to something any browser plays. */
export interface Stream { url: string; converted: boolean }

/** One server-sorted list of songs: a Jellyfin server's, or one Plex library's. [title]: its name among the server's; "" = the only one. */
export interface Shelf { ref: MusicRef; title: string }

export interface MusicSource {
  readonly kind: ServerKind;
  readonly serverId: string;
  readonly name: string;
  /** This user can see a music library here. Throws when the server didn't answer. */
  available(): Promise<boolean>;
  albums(order: AlbumOrder, start: number, size: number): Promise<MusicPage<Album>>;
  artists(start: number, size: number): Promise<MusicPage<Artist>>;
  playlists(start: number, size: number): Promise<MusicPage<Playlist>>;
  /** One of them by its id (a link, the album of the playing track); null = not there. */
  find(type: MusicItem["type"], ref: MusicRef): Promise<MusicItem | null>;
  /** An album's or a playlist's tracks, in order. */
  tracks(type: "album" | "playlist", ref: MusicRef): Promise<Track[]>;
  artistAlbums(ref: MusicRef): Promise<Album[]>;
  /** The artist's most played songs first. */
  artistTracks(ref: MusicRef, limit: number): Promise<Track[]>;
  /** At most [limit] of each. Throws when the server didn't answer. */
  search(text: string, limit: number): Promise<MusicHits>;
  /** This and the next two: only where the server keeps favorites for music. Plex doesn't, so its songs have no heart. */
  favorites?(type: "album" | "artist" | "track", start: number, size: number): Promise<MusicPage<Album | Artist | Track>>;
  setFavorite?(ref: MusicRef, on: boolean): Promise<void>;
  /** Ask which of these songs are favorites (heartBook.ts hears it): a queue kept over a reload doesn't know. */
  hearts?(ids: string[]): Promise<void>;
  /** The music as it lies on the server, where it can say so. */
  readonly folders?: {
    /** The music libraries this user can see. */
    roots(): Promise<Folder[]>;
    /** What lies directly in [ref] (a library or a folder), in the server's order. Throws when it didn't answer. */
    list(ref: MusicRef, start: number, size: number): Promise<FolderPart>;
    /** Only where [list] may name the songs of subfolders too: [ref]'s own path; undefined = it has none. */
    where?(ref: MusicRef): Promise<string | undefined>;
    /** There too: what was listed last, for the subfolders in it (folders.ts). */
    readonly listings?: Listing[];
  };
  /** Every song, as the server sorts it. The server's order is the list's: nothing is merged or left out, so places stay true. */
  readonly library?: {
    shelves(): Promise<Shelf[]>;
    /** Songs [start]… of [total]. Throws when it didn't answer. */
    songs(shelf: MusicRef, order: SongOrder | "random", start: number, size: number): Promise<{ items: Track[]; total: number }>;
    /** How it sorts titles. */
    sorts(): Promise<TitleSort>;
  };
  /** The song's words as this server has them; null = none. Throws when it didn't answer. */
  lyrics(track: Track): Promise<Lyrics | null>;
  /** The address of a picture as [Track.pic] names it. */
  picture(path: string): string | undefined;
  /** The track's address; [fromMs]: a converted stream starts there (it can't be sought). Null = can't. */
  stream(track: Track, converted: boolean, fromMs: number, session: string): Promise<Stream | null>;
  /** What is playing, for the server's own history ("Sync progress & watched"). Never throws. */
  report?(event: "start" | "progress" | "stop", track: Track, positionMs: number, paused: boolean, session: string, converted: boolean, leaving?: boolean): void;
}
