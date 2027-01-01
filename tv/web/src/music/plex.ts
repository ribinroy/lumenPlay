/**
 * Music on a Plex server. The calls follow python-plexapi; they have only been run against fakes.
 * Favorites: Plex keeps none for music (its Watchlist is for films and shows), only star ratings,
 * which Plex's own music app and radios use. So a heart is exactly 5 stars (10 of 10): giving one
 * rates it 5 stars, taking it away gives back the rating it had before (as far as it was seen here), else none.
 * A lower rating is never shown as a heart, nor changed unless the user gives the heart.
 */
import { PlexApi, plexHeaders } from "../api/plex";
import type { Identity } from "../api/jellyfin";
import { cappedText, HttpError, json, qs, request } from "../http";
import { fromPlex, type Lyrics } from "./lyrics";
import { readStarts, saw } from "./heartBook";
import { asMedia } from "./jellyfin";
import { artTemplate, type Album, type Artist, type MusicItem, type MusicRef, type Playlist, type Track } from "./model";
import type { AlbumOrder, MusicHits, MusicPage, MusicSource, Stream } from "./source";

type O = Record<string, unknown>;
const str = (v: unknown): string => (typeof v === "string" ? v : typeof v === "number" ? String(v) : "");
const num = (v: unknown): number | undefined => { const n = Number(v); return v !== undefined && v !== null && v !== "" && isFinite(n) ? n : undefined; };
const HEART = 10;
/** The star ratings seen ("server:id"), out of 10, 0 = none: to give back what a heart replaced. */
const rated: Record<string, number> = Object.create(null);
const list = (v: unknown): O[] => (Array.isArray(v) ? (v as O[]) : []);

export class PlexMusic implements MusicSource {
  readonly kind = "plex" as const;
  readonly serverId: string;
  readonly name: string;
  private sections: string[] | null = null;
  /** A song played twice counts twice: PlexApi marks a title played once per instance, so each play has its own. */
  private reporter: PlexApi | null = null;
  constructor(private api: PlexApi, private id: Identity) { this.serverId = api.cfg.machineId; this.name = api.cfg.serverName; }

  private async get(path: string, params: Record<string, string | number | undefined> = {}): Promise<O> {
    const since = readStarts();
    const o = await json<O>(`${this.api.cfg.baseUrl}${path}${qs(params)}`, { headers: plexHeaders(this.id, this.api.cfg.token) });
    const c = (o.MediaContainer || {}) as O;
    for (const x of list(c.Metadata).concat(...list(c.Hub).map((b) => list(b.Metadata)))) {
      if (!x.ratingKey || ["artist", "album", "track"].indexOf(str(x.type)) < 0) continue;
      const stars = num(x.userRating) || 0;
      if (stars !== HEART) rated[`${this.serverId}:${str(x.ratingKey)}`] = stars;
      saw(this.ref(x.ratingKey), stars === HEART, since);
    }
    return c;
  }
  private ref(id: unknown): MusicRef { return { kind: "plex", serverId: this.serverId, id: str(id) }; }
  private art(...paths: unknown[]): string | undefined {
    return this.picture(paths.map(str).filter(Boolean)[0] || "");
  }
  picture(p: string): string | undefined {
    return p ? artTemplate((px) => `${this.api.cfg.baseUrl}/photo/:/transcode?width=${px}&height=${px}&minSize=1&upscale=1${qs({ url: p, "X-Plex-Token": this.api.cfg.token }).replace("?", "&")}`) : undefined;
  }

  private album(o: O): Album {
    return {
      type: "album", refs: [this.ref(o.ratingKey)], title: str(o.title), artist: str(o.parentTitle), artistRef: o.parentRatingKey ? this.ref(o.parentRatingKey) : undefined,
      year: num(o.year), tracks: num(o.leafCount) || undefined, art: this.art(o.thumb, o.parentThumb),
    };
  }
  private artist(o: O): Artist { return { type: "artist", refs: [this.ref(o.ratingKey)], title: str(o.title), art: this.art(o.thumb) }; }
  private playlist(o: O): Playlist {
    return { type: "playlist", refs: [this.ref(o.ratingKey)], title: str(o.title), tracks: num(o.leafCount), durationMs: num(o.duration), art: this.art(o.composite, o.thumb) };
  }
  private track(o: O): Track {
    const pic = str(o.parentThumb) || str(o.thumb) || str(o.grandparentThumb);
    const part = list((list(o.Media)[0] || {}).Part)[0];
    return {
      type: "track", refs: [this.ref(o.ratingKey)], title: str(o.title), artist: str(o.originalTitle) || str(o.grandparentTitle), album: str(o.parentTitle),
      albumRef: o.parentRatingKey ? this.ref(o.parentRatingKey) : undefined, artistRef: o.grandparentRatingKey ? this.ref(o.grandparentRatingKey) : undefined,
      disc: num(o.parentIndex), index: num(o.index), durationMs: num(o.duration) || 0, art: this.picture(pic), pic: pic ? { from: `plex:${this.serverId}`, path: pic } : undefined, media: part ? str(part.key) : undefined,
    };
  }

  private async libs(): Promise<string[]> {
    if (!this.sections) this.sections = list((await this.get("/library/sections")).Directory).filter((d) => str(d.type) === "artist").map((d) => str(d.key));
    return this.sections;
  }
  async available(): Promise<boolean> { this.sections = null; return (await this.libs()).length > 0; }

  /** One page over all music libraries: each is asked for the same window. */
  private async all<T>(type: number, sort: string, start: number, size: number, map: (o: O) => T, keep: (o: O) => boolean = () => true, only: Record<string, number> = {}): Promise<MusicPage<T>> {
    const parts = await Promise.all((await this.libs()).map((id) =>
      this.get(`/library/sections/${encodeURIComponent(id)}/all`, { type, sort, ...only, includeCollections: 0, "X-Plex-Container-Start": start, "X-Plex-Container-Size": size })));
    let total = 0, more = false;
    const items: O[] = [];
    for (const p of parts) {
      const got = list(p.Metadata), t = num(p.totalSize) ?? start + got.length;
      total += t;
      if (got.length && start + got.length < t) more = true;
      items.push(...got);
    }
    return { items: items.filter(keep).map(map), total, next: more ? start + size : null };
  }
  albums(order: AlbumOrder, start: number, size: number): Promise<MusicPage<Album>> {
    const sort = order === "added" ? "addedAt:desc" : order === "played" ? "lastViewedAt:desc" : "titleSort";
    return this.all(9, sort, start, size, (o) => this.album(o), (o) => order !== "played" || !!o.lastViewedAt);
  }
  artists(start: number, size: number): Promise<MusicPage<Artist>> { return this.all(8, "titleSort", start, size, (o) => this.artist(o)); }
  async playlists(start: number, size: number): Promise<MusicPage<Playlist>> {
    const o = await this.get("/playlists", { playlistType: "audio", "X-Plex-Container-Start": start, "X-Plex-Container-Size": size });
    const got = list(o.Metadata), total = num(o.totalSize) ?? start + got.length;
    return { items: got.map((x) => this.playlist(x)), total, next: got.length && start + got.length < total ? start + got.length : null };
  }
  async find(type: MusicItem["type"], ref: MusicRef): Promise<MusicItem | null> {
    const o = list((await this.get(`/${type === "playlist" ? "playlists" : "library/metadata"}/${encodeURIComponent(ref.id)}`)).Metadata)[0];
    if (!o || str(o.type) !== type) return null;
    return type === "album" ? this.album(o) : type === "artist" ? this.artist(o) : this.playlist(o);
  }
  async tracks(type: "album" | "playlist", ref: MusicRef): Promise<Track[]> {
    const path = type === "playlist" ? `/playlists/${encodeURIComponent(ref.id)}/items` : `/library/metadata/${encodeURIComponent(ref.id)}/children`;
    const out: Track[] = [];
    for (let start = 0; start < 5000;) {
      const o = await this.get(path, { "X-Plex-Container-Start": start, "X-Plex-Container-Size": 300 });
      const got = list(o.Metadata);
      out.push(...got.filter((x) => str(x.type) === "track").map((x) => this.track(x)));
      start += got.length;
      if (!got.length || start >= (num(o.totalSize) ?? start)) break;
    }
    return out;
  }
  async artistAlbums(ref: MusicRef): Promise<Album[]> {
    return list((await this.get(`/library/metadata/${encodeURIComponent(ref.id)}/children`)).Metadata).filter((x) => str(x.type) === "album").map((x) => this.album(x)).sort((a, b) => (b.year || 0) - (a.year || 0));
  }
  async artistTracks(ref: MusicRef, limit: number): Promise<Track[]> {
    const parts = await Promise.all((await this.libs()).map((id) =>
      this.get(`/library/sections/${encodeURIComponent(id)}/all`, { type: 10, "artist.id": ref.id, sort: "viewCount:desc", "X-Plex-Container-Start": 0, "X-Plex-Container-Size": limit })));
    const out: Track[] = [];
    for (const p of parts) out.push(...list(p.Metadata).map((x) => this.track(x)));
    return out.slice(0, limit);
  }

  async search(text: string, limit: number): Promise<MusicHits> {
    const out: MusicHits = { artists: [], albums: [], songs: [], playlists: [] };
    for (const hub of list((await this.get("/hubs/search", { query: text, limit, includeCollections: 0, includeExternalMedia: 0 })).Hub)) {
      const type = str(hub.type), got = list(hub.Metadata);
      if (type === "artist") out.artists.push(...got.map((x) => this.artist(x)));
      else if (type === "album") out.albums.push(...got.map((x) => this.album(x)));
      else if (type === "track") out.songs.push(...got.map((x) => this.track(x)));
      else if (type === "playlist") out.playlists.push(...got.filter((x) => str(x.playlistType) === "audio").map((x) => this.playlist(x)));
    }
    return out;
  }
  favorites(type: "album" | "artist" | "track", start: number, size: number): Promise<MusicPage<Album | Artist | Track>> {
    const kind = { artist: 8, album: 9, track: 10 }[type];
    return this.all<Album | Artist | Track>(kind, "titleSort", start, size, (o) => (type === "album" ? this.album(o) : type === "artist" ? this.artist(o) : this.track(o)),
      (o) => num(o.userRating) === HEART, { "userRating>>": HEART - 1 });
  }
  async hearts(ids: string[]): Promise<void> { for (let i = 0; i < ids.length; i += 100) await this.get(`/library/metadata/${ids.slice(i, i + 100).map(encodeURIComponent).join(",")}`); }
  async setFavorite(ref: MusicRef, on: boolean): Promise<void> {
    const rating = on ? HEART : rated[`${this.serverId}:${ref.id}`] || -1; // -1 = no rating
    const res = await request(`${this.api.cfg.baseUrl}/:/rate${qs({ key: ref.id, identifier: "com.plexapp.plugins.library", rating })}`, { method: "PUT", headers: plexHeaders(this.id, this.api.cfg.token) });
    if (!res.ok) throw new HttpError(res.status, `HTTP ${res.status}`);
  }

  /**
   * Lyrics are streams of the song's file (streamType 4), listed only when it is asked for by itself: local
   * .lrc / .txt files, or those Plex finds for Plex Pass owners. Timed ones first.
   */
  async lyrics(t: Track): Promise<Lyrics | null> {
    const ref = this.own(t);
    if (!ref) return null;
    const o = list((await this.get(`/library/metadata/${encodeURIComponent(ref.id)}`)).Metadata)[0] || {};
    const streams = ([] as O[]).concat(...list(o.Media).map((m) => ([] as O[]).concat(...list(m.Part).map((p) => list(p.Stream))))).filter((s) => num(s.streamType) === 4 && str(s.key).charAt(0) === "/");
    const timed = (s: O): number => (s.timed === true || str(s.timed) === "1" || str(s.format || s.codec) === "lrc" ? 0 : 1);
    for (const s of streams.sort((a, b) => timed(a) - timed(b))) {
      const res = await request(this.api.cfg.baseUrl + str(s.key), { headers: plexHeaders(this.id, this.api.cfg.token) });
      const found = res.ok ? fromPlex(await cappedText(res)) : null;
      if (found) return found;
    }
    return null;
  }

  private own(t: Track): MusicRef | undefined { return t.refs.filter((r) => r.kind === "plex" && r.serverId === this.serverId)[0]; }

  async stream(t: Track, converted: boolean, fromMs: number, session: string): Promise<Stream | null> {
    const ref = this.own(t);
    if (!ref) return null;
    if (!converted) return t.media ? { url: this.api.cfg.baseUrl + t.media + qs({ "X-Plex-Token": this.api.cfg.token }), converted } : null;
    return {
      url: `${this.api.cfg.baseUrl}/music/:/transcode/universal/start.mp3${qs({
        path: `/library/metadata/${ref.id}`, mediaIndex: 0, partIndex: 0, protocol: "http", directPlay: 0, directStream: 0, musicBitrate: 256, offset: Math.floor(fromMs / 1000),
        session, "X-Plex-Client-Identifier": this.id.deviceId, "X-Plex-Product": this.id.product, "X-Plex-Platform": "Web", "X-Plex-Token": this.api.cfg.token,
      })}`, converted,
    };
  }
  report(event: "start" | "progress" | "stop", t: Track, positionMs: number, paused: boolean, session: string, converted: boolean, leaving = false): void {
    const ref = this.own(t);
    if (event === "start" || !this.reporter) this.reporter = new PlexApi(this.api.cfg, this.id);
    if (ref) void this.reporter.report(event, asMedia(ref, t), positionMs, paused, session, converted ? "Transcode" : "DirectPlay", leaving);
  }
}
