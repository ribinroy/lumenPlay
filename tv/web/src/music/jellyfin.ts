/** Music on a Jellyfin or Emby server (the same calls; Emby is untested). */
import { authHeaders, TICKS_PER_MS, tokenParam, type Identity, type JellyfinApi } from "../api/jellyfin";
import { HttpError, json, qs } from "../http";
import { fromJellyfin, type Lyrics } from "./lyrics";
import type { MediaItem, ServerKind } from "../model";
import { fileName, type Folder, type FolderPart, type Listing } from "./folders";
import { readStarts, saw } from "./heartBook";
import { onAlbum } from "./merge";
import { artTemplate, type Album, type Artist, type MusicItem, type MusicRef, type Playlist, type Track } from "./model";
import type { SongOrder } from "./queue";
import type { TitleSort } from "./songs";
import type { AlbumOrder, MusicHits, MusicPage, MusicSource, Shelf, Stream } from "./source";

type O = Record<string, unknown>;
const str = (v: unknown): string => (typeof v === "string" ? v : "");
const num = (v: unknown): number | undefined => (typeof v === "number" && isFinite(v) ? v : undefined);
const list = (v: unknown): O[] => (Array.isArray(v) ? (v as O[]) : []);

export class JellyfinMusic implements MusicSource {
  readonly kind: ServerKind;
  readonly serverId: string;
  readonly name: string;
  constructor(private api: JellyfinApi, private id: Identity) {
    this.kind = api.cfg.kind;
    this.serverId = api.cfg.serverId;
    this.name = api.cfg.serverName;
  }

  private async get(path: string, params: Record<string, string | number | boolean | undefined>): Promise<O> {
    const since = readStarts();
    const o = await json<O>(`${this.api.cfg.baseUrl}/${path}${qs(params)}`, { headers: authHeaders(this.api.cfg.kind, this.id, this.api.cfg.token) });
    for (const x of Array.isArray(o.Items) ? list(o.Items) : [o]) { const u = x.UserData as O | undefined; if (u && x.Id && typeof u.IsFavorite === "boolean") saw(this.ref(x.Id), u.IsFavorite, since); }
    return o;
  }
  private get user(): string { return encodeURIComponent(this.api.cfg.userId); }
  private items(params: Record<string, string | number | boolean | undefined>): Promise<O> {
    return this.get(`Users/${this.user}/Items`, { Recursive: true, EnableImageTypes: "Primary", ...params });
  }
  private ref(id: unknown): MusicRef { return { kind: this.kind, serverId: this.serverId, id: str(id) }; }

  private pic(o: O): string | undefined {
    const tag = str(((o.ImageTags || {}) as O).Primary);
    return tag && o.Id ? `${str(o.Id)}|${tag}` : undefined;
  }
  /** Albums' names by id, as far as songs without a picture of their own needed them ([nameAlbums]). */
  private albumNames: Record<string, string> = {};
  /** The song's own picture, else its album's. The server makes an album of any folder with songs, and gives each of them its cover: only for those that name it. */
  private cover(o: O): string | undefined {
    const id = str(o.AlbumId), tag = str(o.AlbumPrimaryImageTag);
    return this.pic(o) || (id && tag && onAlbum(str(o.Album), this.albumNames[id] || "") ? `${id}|${tag}` : undefined);
  }
  /** What the albums of [o]'s songs are called, asked once an album; without an answer they have no cover. */
  private async nameAlbums(o: O): Promise<O> {
    const ids: string[] = [];
    for (const x of list(o.Items)) {
      const id = str(x.AlbumId);
      if (id && !this.pic(x) && x.AlbumPrimaryImageTag && str(x.Album).trim() && this.albumNames[id] === undefined && ids.indexOf(id) < 0) ids.push(id);
    }
    for (let i = 0; i < ids.length; i += 100) {
      try { for (const a of list((await this.items({ Ids: ids.slice(i, i + 100).join(",") })).Items)) this.albumNames[str(a.Id)] = str(a.Name); } catch { /* asked again with the next list */ }
    }
    return o;
  }
  private art(o: O): string | undefined { return this.picture(this.pic(o) || ""); }
  picture(path: string): string | undefined {
    const at = path.indexOf("|"), id = path.slice(0, at), t = path.slice(at + 1);
    if (at < 1) return undefined;
    return artTemplate((px) => `${this.api.cfg.baseUrl}/Items/${encodeURIComponent(id)}/Images/Primary?maxHeight=${px}&maxWidth=${px}&quality=90&tag=${encodeURIComponent(t)}`);
  }

  private album(o: O): Album {
    const by = list(o.AlbumArtists)[0];
    return {
      type: "album", refs: [this.ref(o.Id)], title: str(o.Name), artist: str(o.AlbumArtist) || str((by || {}).Name),
      artistRef: by && by.Id ? this.ref(by.Id) : undefined, year: num(o.ProductionYear), tracks: num(o.ChildCount) || undefined, art: this.art(o),
    };
  }
  private artist(o: O): Artist { return { type: "artist", refs: [this.ref(o.Id)], title: str(o.Name), art: this.art(o) }; }
  private playlist(o: O): Playlist {
    return { type: "playlist", refs: [this.ref(o.Id)], title: str(o.Name), tracks: num(o.ChildCount), durationMs: (num(o.RunTimeTicks) || 0) / TICKS_PER_MS || undefined, art: this.art(o) };
  }
  private track(o: O): Track {
    const by = list(o.ArtistItems)[0] || list(o.AlbumArtists)[0];
    const pic = this.cover(o);
    const names = Array.isArray(o.Artists) ? (o.Artists as string[]).filter((n) => str(n).trim()) : [];
    return {
      type: "track", refs: [this.ref(o.Id)], title: str(o.Name), artist: names.join(", ") || str(o.AlbumArtist).trim() || str((list(o.AlbumArtists)[0] || {}).Name), album: str(o.Album),
      albumRef: o.AlbumId ? this.ref(o.AlbumId) : undefined, artistRef: by && by.Id ? this.ref(by.Id) : undefined,
      disc: num(o.ParentIndexNumber), index: num(o.IndexNumber), durationMs: Math.round((num(o.RunTimeTicks) || 0) / TICKS_PER_MS), art: this.picture(pic || ""), pic: pic ? { from: `${this.kind}:${this.serverId}`, path: pic } : undefined,
      words: typeof o.HasLyrics === "boolean" ? o.HasLyrics : undefined,
    };
  }
  private page<T>(o: O, start: number, map: (x: O) => T, keep: (x: O) => boolean = () => true): MusicPage<T> {
    const all = list(o.Items);
    const total = num(o.TotalRecordCount);
    const end = start + all.length;
    return { items: all.filter(keep).map(map), total, next: all.length && (total === undefined || end < total) ? end : null };
  }

  private async libs(): Promise<O[]> { return list((await this.get(`Users/${this.user}/Views`, {})).Items).filter((v) => str(v.CollectionType).toLowerCase() === "music"); }
  async available(): Promise<boolean> { return (await this.libs()).length > 0; }

  /** Folders' own paths, as listed; "" = a library, which has none. */
  private paths: Record<string, string> = Object.create(null);
  /**
   * Every folder of a music library comes as what the server takes it for: an album, an artist or a plain
   * Folder. An album is named by its songs' tags, and its subfolders' songs come as its own: the paths tell.
   */
  readonly folders = {
    listings: [] as Listing[],
    roots: async (): Promise<Folder[]> => (await this.libs()).map((v) => { this.paths[str(v.Id)] = ""; return { ref: this.ref(v.Id), title: str(v.Name) }; }),
    list: async (ref: MusicRef, start: number, size: number): Promise<FolderPart> => {
      const o = await this.items({ ParentId: ref.id, Recursive: false, Fields: "Path", SortBy: "IsFolder,SortName", SortOrder: "Ascending", StartIndex: start, Limit: size }).then((x) => this.nameAlbums(x));
      const part: FolderPart = { folders: [], songs: [], next: this.page(o, start, (x) => x).next, total: num(o.TotalRecordCount) };
      for (const x of list(o.Items)) {
        const path = str(x.Path), type = str(x.Type);
        if (type === "Audio") part.songs.push({ track: this.track(x), path: path || undefined });
        // (a playlist file counts as a folder there)
        else if (x.IsFolder === true && type !== "Playlist" && type !== "BoxSet") { if (path) this.paths[str(x.Id)] = path; part.folders.push({ ref: this.ref(x.Id), title: path ? fileName(path) : str(x.Name) }); }
      }
      return part;
    },
    where: async (ref: MusicRef): Promise<string | undefined> => {
      if (this.paths[ref.id] === undefined) {
        const o = await this.get(`Users/${this.user}/Items/${encodeURIComponent(ref.id)}`, {});
        this.paths[ref.id] = str(o.Type) === "CollectionFolder" || str(o.Type) === "UserView" ? "" : str(o.Path);
      }
      return this.paths[ref.id] || undefined;
    },
  };

  /**
   * Songs' own SortName starts with their track number: they are sorted by Name. Jellyfin before 10.11 compares
   * it by character code. (Emby has no Name to sort by; untested.) Ties go by album and number, so pages don't overlap.
   */
  readonly library = {
    shelves: (): Promise<Shelf[]> => Promise.resolve([{ ref: this.ref("songs"), title: "" }]),
    songs: async (_: MusicRef, order: SongOrder | "random", start: number, size: number): Promise<{ items: Track[]; total: number }> => {
      const name = this.kind === "emby" ? "SortName" : "Name", place = `ParentIndexNumber,IndexNumber,${name}`;
      const by = { title: `${name},Album,SortName`, artist: `Artist,Album,${place}`, album: `Album,AlbumArtist,${place}`, added: `DateCreated,Album,${place}`, random: "Random" }[order];
      const o = await this.items({ IncludeItemTypes: "Audio", SortBy: by, SortOrder: order === "added" ? "Descending,Ascending" : "Ascending", StartIndex: start, Limit: size }).then((x) => this.nameAlbums(x));
      const items = list(o.Items).map((x) => this.track(x));
      return { items, total: num(o.TotalRecordCount) ?? start + items.length };
    },
    sorts: async (): Promise<TitleSort> => {
      if (this.kind === "emby") return "bare";
      if (!this.version) this.version = str((await this.get("System/Info/Public", {})).Version);
      const [a, b] = this.version.split(".").map(Number);
      return a === 10 && b < 11 ? "raw" : "plain";
    },
  };
  private version = "";

  async albums(order: AlbumOrder, start: number, size: number): Promise<MusicPage<Album>> {
    if (order === "played") {
      // an album carries no play date of its own: the songs played last tell
      const o = await this.items({ IncludeItemTypes: "Audio", SortBy: "DatePlayed", SortOrder: "Descending", Filters: "IsPlayed", Limit: 120 });
      const ids: string[] = [];
      for (const t of list(o.Items)) { const id = str(t.AlbumId); if (id && ids.indexOf(id) < 0) ids.push(id); }
      if (!ids.length) return { items: [], next: null };
      const found = list((await this.items({ Ids: ids.slice(0, size).join(","), Fields: "ChildCount" })).Items).map((x) => this.album(x));
      return { items: found.sort((a, b) => ids.indexOf(a.refs[0].id) - ids.indexOf(b.refs[0].id)), next: null };
    }
    const o = await this.items({
      IncludeItemTypes: "MusicAlbum", SortBy: order === "added" ? "DateCreated,SortName" : "SortName", SortOrder: order === "added" ? "Descending" : "Ascending",
      Fields: "ChildCount", StartIndex: start, Limit: size,
    });
    return this.page(o, start, (x) => this.album(x));
  }
  async artists(start: number, size: number): Promise<MusicPage<Artist>> {
    const o = await this.get("Artists/AlbumArtists", { UserId: this.api.cfg.userId, SortBy: "SortName", SortOrder: "Ascending", EnableImageTypes: "Primary", StartIndex: start, Limit: size });
    return this.page(o, start, (x) => this.artist(x));
  }
  async playlists(start: number, size: number): Promise<MusicPage<Playlist>> {
    const o = await this.items({ IncludeItemTypes: "Playlist", SortBy: "SortName", Fields: "ChildCount", StartIndex: start, Limit: size });
    return this.page(o, start, (x) => this.playlist(x), (x) => str(x.MediaType) === "Audio");
  }
  async find(type: MusicItem["type"], ref: MusicRef): Promise<MusicItem | null> {
    const o = await this.get(`Users/${this.user}/Items/${encodeURIComponent(ref.id)}`, {});
    const t = str(o.Type);
    if (type === "album" && t === "MusicAlbum") return this.album(o);
    if (type === "artist" && t === "MusicArtist") return this.artist(o);
    return type === "playlist" && t === "Playlist" ? this.playlist(o) : null;
  }
  async tracks(type: "album" | "playlist", ref: MusicRef): Promise<Track[]> {
    const out: Track[] = [];
    for (let start: number | null = 0; start !== null && start < 5000;) {
      const o: O = type === "playlist"
        ? await this.get(`Playlists/${encodeURIComponent(ref.id)}/Items`, { UserId: this.api.cfg.userId, EnableImageTypes: "Primary", StartIndex: start, Limit: 300 })
        : await this.items({ ParentId: ref.id, IncludeItemTypes: "Audio", SortBy: "ParentIndexNumber,IndexNumber,SortName", StartIndex: start, Limit: 300 });
      await this.nameAlbums(o);
      const p: MusicPage<Track> = this.page(o, start, (x) => this.track(x), (x) => str(x.Type) === "Audio");
      out.push(...p.items);
      start = p.next;
    }
    return out;
  }
  async artistAlbums(ref: MusicRef): Promise<Album[]> {
    const o = await this.items({ AlbumArtistIds: ref.id, IncludeItemTypes: "MusicAlbum", SortBy: "ProductionYear,SortName", SortOrder: "Descending", Fields: "ChildCount", Limit: 300 });
    return list(o.Items).map((x) => this.album(x));
  }
  async artistTracks(ref: MusicRef, limit: number): Promise<Track[]> {
    const o = await this.items({ ArtistIds: ref.id, IncludeItemTypes: "Audio", SortBy: "PlayCount,SortName", SortOrder: "Descending,Ascending", Limit: limit }).then((x) => this.nameAlbums(x));
    return list(o.Items).map((x) => this.track(x));
  }

  async search(text: string, limit: number): Promise<MusicHits> {
    const find = (type: string): Promise<O> => this.items({ searchTerm: text, IncludeItemTypes: type, Fields: "ChildCount", Limit: limit });
    const none = (): O => ({});
    // the albums' answer says whether the server is there; any other may be missing
    const [albums, artists, songs, lists] = await Promise.all([
      find("MusicAlbum"), this.get("Artists", { searchTerm: text, UserId: this.api.cfg.userId, EnableImageTypes: "Primary", Limit: limit }).catch(none),
      find("Audio").then((x) => this.nameAlbums(x)).catch(none), find("Playlist").catch(none),
    ]);
    return {
      albums: list(albums.Items).map((x) => this.album(x)), artists: list(artists.Items).map((x) => this.artist(x)), songs: list(songs.Items).map((x) => this.track(x)),
      playlists: list(lists.Items).filter((x) => str(x.MediaType) === "Audio").map((x) => this.playlist(x)),
    };
  }
  async favorites(type: "album" | "artist" | "track", start: number, size: number): Promise<MusicPage<Album | Artist | Track>> {
    const range = { SortBy: "SortName", SortOrder: "Ascending", StartIndex: start, Limit: size };
    // Artists, not AlbumArtists: a guest on one song can be a favorite too
    if (type === "artist") return this.page<Artist>(await this.get("Artists", { IsFavorite: true, UserId: this.api.cfg.userId, EnableImageTypes: "Primary", ...range }), start, (x) => this.artist(x));
    const o = await this.items({ IsFavorite: true, IncludeItemTypes: type === "album" ? "MusicAlbum" : "Audio", Fields: "ChildCount", ...range });
    if (type === "track") await this.nameAlbums(o);
    return this.page<Album | Track>(o, start, (x) => (type === "album" ? this.album(x) : this.track(x)));
  }
  async hearts(ids: string[]): Promise<void> { for (let i = 0; i < ids.length; i += 100) await this.items({ Ids: ids.slice(i, i + 100).join(",") }); }
  setFavorite(ref: MusicRef, on: boolean): Promise<void> { return this.api.setFavorite(ref.id, on); }

  async stream(track: Track, converted: boolean, fromMs: number, session: string): Promise<Stream | null> {
    const ref = this.own(track);
    if (!ref) return null;
    const base = `${this.api.cfg.baseUrl}/Audio/${encodeURIComponent(ref.id)}/stream`;
    const token = { [tokenParam(this.api.cfg.kind)]: this.api.cfg.token };
    if (!converted) return { url: base + qs({ static: true, ...token }), converted };
    return { url: `${base}.mp3${qs({ audioCodec: "mp3", audioBitRate: 256000, startTimeTicks: Math.round(fromMs * TICKS_PER_MS), playSessionId: session, deviceId: this.id.deviceId, ...token })}`, converted };
  }

  /** Jellyfin 10.9 and later; an older one answers 404, as for a song without any. Emby has no such call. */
  async lyrics(t: Track): Promise<Lyrics | null> {
    const ref = this.own(t);
    if (!ref || this.kind !== "jellyfin" || (t.words === false && t.refs[0] === ref)) return null;
    try { return fromJellyfin(await this.get(`Audio/${encodeURIComponent(ref.id)}/Lyrics`, {})); } catch (e) { if (e instanceof HttpError && e.status === 404) return null; throw e; }
  }

  private own(t: Track): MusicRef | undefined { return t.refs.filter((r) => r.kind === this.kind && r.serverId === this.serverId)[0]; }

  report(event: "start" | "progress" | "stop", t: Track, positionMs: number, paused: boolean, session: string, converted: boolean, leaving = false): void {
    const ref = this.own(t);
    if (ref) void this.api.report(event, asMedia(ref, t), positionMs, paused, session, converted ? "Transcode" : "DirectPlay", leaving);
  }
}

/** The song as the servers' progress reports take it. */
export function asMedia(ref: MusicRef, t: Track): MediaItem {
  return { id: ref.id, kind: ref.kind, serverId: ref.serverId, title: t.title, type: "other", durationMs: t.durationMs } as MediaItem;
}
