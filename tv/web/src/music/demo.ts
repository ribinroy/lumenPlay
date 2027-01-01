/** `?demo` music: made-up artists on the two demo servers, some albums on both. Covers and songs are made on the spot. */
import type { ServerKind } from "../model";
import { demoLength, demoWav } from "./demoSound";
import { demoWords } from "./demoWords";
import type { Lyrics } from "./lyrics";
import { readStarts, saw } from "./heartBook";
import { mergeInto, plainName } from "./merge";
import type { Album, Artist, MusicItem, MusicRef, Playlist, Track } from "./model";
import type { AlbumOrder, MusicHits, MusicPage, MusicSource, Stream } from "./source";

/** artist | album | year | where (p = Home Server, j = Media Room, b = both) | songs */
const SHELF = `
Ada Lowell|Paper Weather|2024|b|First Light;Paper Weather;Kitchen Radio;Small Hours;The Long Way Down;Umbrella Season;Salt on the Window;Leave a Note;Every Other Sunday
Ada Lowell|Harbour Songs|2021|p|Harbour Lights;Ferryman;Low Tide;Rope and Tar;Gulls;The Last Boat;Anchor
Night Ferry|Coastlines|2023|b|Departure;Coastlines;Signal Fires;North Sea Static;Half Awake;Breakwater;Green Water;Arrivals
Night Ferry|Slow Engines|2019|j|Slow Engines;Diesel Hymn;Deck Three;Fog Horn;Sleeper Cabin;Kettle Point
Marlow & the Tides|Second Summer|2022|b|Second Summer;Postcards;Your Brother's Car;Lemonade Stand;Motel Pool;August;Sunburn;Drive Home Slow;Radio On;Goodnight Marlow
Marlow & the Tides|Live at the Boathouse|2024|j|Postcards (Live);August (Live);Motel Pool (Live);Second Summer (Live);Radio On (Live)
Oslo Hours|Blue Room|2020|p|Blue Room;Winter Lamp;Tram 11;Glass Stairs;Quiet Carriage;Snow on the Line;Four in the Morning
Oslo Hours|Northbound|2025|b|Northbound;Station Clock;Birch;Long Platform;Window Seat;Half Past Nine;Terminus;Night Bus
Juniper Vale|Wildflower Radio|2025|j|Wildflower Radio;Honey;Barefoot;Fence Posts;Tall Grass;Cicadas;Porch Light;Rain Dance;One More Mile
Juniper Vale|Kindling|2022|p|Kindling;Matchbook;Cedar;Ash and Ember;Smoke Signals;Warm
The Copper Kites|Tin Roof Dancing|2018|p|Tin Roof Dancing;Brass Monkey Morning;Shoelaces;Left Foot First;Kite String;Hullabaloo;Market Day;Encore
The Copper Kites|Parade|2023|j|Parade;Confetti;Big Bass Drum;Side Street;Umbrella Man;After the Band
Solenne|Velours|2024|b|Velours;Minuit;Rue des Lilas;Café Noir;Lumière;Sans Toi;La Dernière Danse;Aube
Solenne|Encre|2020|j|Encre;Papier;Lettre à Personne;Gris;Marée;Silence
Kestrel Drive|Overpass|2021|p|Overpass;Headlights;Exit 9;Concrete Garden;Rear View;Night Shift;Flyover;Sodium Glow
Kestrel Drive|Midnight Garage|2025|b|Midnight Garage;Ignition;Redline;Velvet Seats;Tape Deck;Neon Diner;Last Exit
Tomas Brandt|Études for Rain|2017|j|No. 1, Drizzle;No. 2, Gutters;No. 3, Umbrellas;No. 4, Thunder Far Off;No. 5, Puddles;No. 6, Clearing
Tomas Brandt|Still Life with Piano|2022|b|Bowl of Pears;Blue Jug;Folded Cloth;Open Window;Table by Morning;The Empty Chair
Mira Okafor|Gold Thread|2023|p|Gold Thread;Needlework;Sunday Best;Hem;Satin;Mother's Hands;Loom;Selvedge
Mira Okafor|Market Street|2019|b|Market Street;Plantain;Umbrella Shade;Haggle;Two for One;Closing Time;Carry Me Home
Paper Lions|Origami|2024|p|Origami;Fold Here;Crane;Crease;Tiger Paper;Unfold
Paper Lions|Loud Houses|2020|j|Loud Houses;Upstairs Neighbours;Doorbell;Bass Through the Wall;Borrowed Sugar;Quiet Hours
Halden Choir|Winter Mass|2016|j|Kyrie of Snow;Candle Hymn;The Frozen Lake;Star Carol;Midnight Bells
Echo Park Union|Rooftop Sessions|2022|b|Rooftop;Water Tower;Pigeons;Fire Escape;Skyline in G;Sundown;Last Call
`.trim().split("\n").map((l) => l.split("|"));

const PLAYLISTS: Array<[string, string, ServerKind, string[]]> = [
  ["morning", "Slow Morning", "plex", ["paper-weather/0", "blue-room/1", "harbour-songs/2", "gold-thread/2", "kindling/5", "blue-room/5", "origami/0", "harbour-songs/6"]],
  ["drive", "Night Drive", "jellyfin", ["midnight-garage/1", "coastlines/2", "slow-engines/0", "midnight-garage/5", "parade/3", "northbound/7", "velours/1", "wildflower-radio/8", "coastlines/0"]],
  ["focus", "Deep Focus", "jellyfin", ["still-life-with-piano/0", "etudes-for-rain/0", "still-life-with-piano/3", "encre/3", "etudes-for-rain/5", "winter-mass/2", "still-life-with-piano/4"]],
  ["sunday", "Sunday Kitchen", "plex", ["market-street/1", "second-summer/3", "tin-roof-dancing/0", "gold-thread/2", "market-street/4", "rooftop-sessions/0", "tin-roof-dancing/6", "second-summer/8"]],
  ["friends", "Friends Over", "plex", ["overpass/1", "midnight-garage/0", "origami/4", "tin-roof-dancing/7", "rooftop-sessions/5", "second-summer/0", "market-street/0"]],
];
const PLAYED = ["northbound", "paper-weather", "velours", "midnight-garage", "still-life-with-piano", "second-summer", "rooftop-sessions", "gold-thread", "coastlines"];
const ADDED = ["wildflower-radio", "midnight-garage", "northbound", "origami", "live-at-the-boathouse", "paper-weather", "velours", "coastlines", "parade", "gold-thread", "second-summer", "still-life-with-piano"];

export const demoSlug = (s: string): string => (typeof s.normalize === "function" ? s.normalize("NFD") : s).replace(/[\u0300-\u036f]/g, "").toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "");
const art = (slug: string, title: string, artist: string): string => `cover:${slug}|${title}|${artist}|__PX__`;

/** What the demo's listener has given a heart, per server; hearts given while it runs are added. */
const LOVED: Record<string, string[]> = {
  plex: ["northbound", "blue-room", "juniper-vale", "paper-weather/3", "northbound/1", "blue-room/2", "tin-roof-dancing/4", "harbour-songs/1", "origami/4"],
  jellyfin: ["northbound", "wildflower-radio", "night-ferry", "northbound/1", "coastlines/2", "wildflower-radio/1", "live-at-the-boathouse/1", "still-life-with-piano/0"],
};

interface Row { slug: string; artist: string; title: string; year: number; where: string; songs: string[] }
const ROWS: Row[] = SHELF.map((r) => ({ slug: demoSlug(r[1]), artist: r[0], title: r[1], year: Number(r[2]), where: r[3], songs: r[4].split(";") }));
const sound = (slug: string, i: number): string => `${slug}/${i}`;

export class DemoMusic implements MusicSource {
  readonly serverId: string;
  private loved: string[];
  constructor(readonly kind: "plex" | "jellyfin", readonly name: string) { this.serverId = `demo-${kind}`; this.loved = LOVED[kind].slice(); }
  private ref(id: string): MusicRef { return { kind: this.kind, serverId: this.serverId, id }; }
  private seen(id: string): MusicRef { const r = this.ref(id); saw(r, this.loved.indexOf(id) >= 0, readStarts()); return r; }
  private rows(): Row[] { return ROWS.filter((r) => r.where === "b" || r.where === this.kind.charAt(0)); }
  private album(r: Row): Album {
    return { type: "album", refs: [this.seen(r.slug)], title: r.title, artist: r.artist, artistRef: this.ref(demoSlug(r.artist)), year: r.year, tracks: r.songs.length, art: art(r.slug, r.title, r.artist) };
  }
  private artist(name: string): Artist { return { type: "artist", refs: [this.seen(demoSlug(name))], title: name, art: `face:${demoSlug(name)}|__PX__` }; }
  private song(r: Row, i: number): Track {
    return {
      type: "track", refs: [this.seen(sound(r.slug, i))], title: r.songs[i], artist: r.slug === "second-summer" && i === 3 ? `${r.artist}, Juniper Vale` : r.artist, album: r.title,
      albumRef: this.ref(r.slug), artistRef: this.ref(demoSlug(r.artist)), disc: 1, index: i + 1, durationMs: demoLength(sound(r.slug, i)), art: art(r.slug, r.title, r.artist), pic: { from: `${this.kind}:${this.serverId}`, path: art(r.slug, r.title, r.artist) },
    };
  }
  private at(id: string): Track | null { const [slug, i] = id.split("/"); const r = this.rows().filter((x) => x.slug === slug)[0]; return r && r.songs[Number(i)] ? this.song(r, Number(i)) : null; }
  private playlist(p: typeof PLAYLISTS[number]): Playlist {
    const first = this.at(p[3][0]);
    return { type: "playlist", refs: [this.ref(p[0])], title: p[1], tracks: p[3].length, durationMs: p[3].reduce((n, s) => n + demoLength(s), 0), art: first ? art(`list-${p[0]}`, p[1], "") : undefined };
  }
  private page<T>(all: T[], start: number, size: number): Promise<MusicPage<T>> {
    return Promise.resolve({ items: all.slice(start, start + size), total: all.length, next: start + size < all.length ? start + size : null });
  }

  available(): Promise<boolean> { return Promise.resolve(true); }
  albums(order: AlbumOrder, start: number, size: number): Promise<MusicPage<Album>> {
    const all = this.rows().map((r) => this.album(r));
    const by = order === "added" ? ADDED : order === "played" ? PLAYED : null;
    const at = (a: Album): number => (by as string[]).indexOf(a.refs[0].id);
    return this.page(by ? all.filter((a) => at(a) >= 0).sort((a, b) => at(a) - at(b)) : all.sort((a, b) => (a.title < b.title ? -1 : 1)), start, size);
  }
  artists(start: number, size: number): Promise<MusicPage<Artist>> {
    const names: string[] = [];
    for (const r of this.rows()) if (names.indexOf(r.artist) < 0) names.push(r.artist);
    return this.page(names.sort().map((n) => this.artist(n)), start, size);
  }
  playlists(start: number, size: number): Promise<MusicPage<Playlist>> { return this.page(PLAYLISTS.filter((p) => p[2] === this.kind).map((p) => this.playlist(p)), start, size); }
  find(type: MusicItem["type"], ref: MusicRef): Promise<MusicItem | null> {
    const r = this.rows().filter((x) => (type === "artist" ? demoSlug(x.artist) : x.slug) === ref.id)[0];
    const p = PLAYLISTS.filter((x) => x[0] === ref.id && x[2] === this.kind)[0];
    return Promise.resolve(type === "playlist" ? (p ? this.playlist(p) : null) : !r ? null : type === "album" ? this.album(r) : this.artist(r.artist));
  }
  tracks(type: "album" | "playlist", ref: MusicRef): Promise<Track[]> {
    const r = this.rows().filter((x) => x.slug === ref.id)[0];
    const p = PLAYLISTS.filter((x) => x[0] === ref.id)[0];
    if (type === "playlist") return Promise.resolve(p ? p[3].map((s) => this.at(s)).filter((t): t is Track => !!t) : []);
    return Promise.resolve(r ? r.songs.map((_, i) => this.song(r, i)) : []);
  }
  artistAlbums(ref: MusicRef): Promise<Album[]> { return Promise.resolve(mergeInto<Album>([], this.rows().filter((r) => demoSlug(r.artist) === ref.id).map((r) => this.album(r)))); }
  artistTracks(ref: MusicRef, limit: number): Promise<Track[]> {
    const out: Track[] = [];
    for (const r of this.rows().filter((x) => demoSlug(x.artist) === ref.id)) for (let i = 0; i < r.songs.length; i += 2) out.push(this.song(r, i));
    return Promise.resolve(out.slice(0, limit));
  }

  search(text: string, limit: number): Promise<MusicHits> {
    const q = plainName(text), has = (s: string): boolean => plainName(s).indexOf(q) >= 0;
    const names = this.rows().map((r) => r.artist).filter((a, i, all) => all.indexOf(a) === i);
    const songs: Track[] = [];
    for (const r of this.rows()) r.songs.forEach((t, i) => { if (has(t) || has(r.artist)) songs.push(this.song(r, i)); });
    return Promise.resolve({
      artists: names.filter(has).slice(0, limit).map((n) => this.artist(n)), albums: this.rows().filter((r) => has(r.title) || has(r.artist)).slice(0, limit).map((r) => this.album(r)),
      songs: songs.sort((a, b) => Number(has(b.title)) - Number(has(a.title))).slice(0, limit), playlists: PLAYLISTS.filter((p) => p[2] === this.kind && has(p[1])).slice(0, limit).map((p) => this.playlist(p)),
    });
  }
  favorites(type: "album" | "artist" | "track", start: number, size: number): Promise<MusicPage<Album | Artist | Track>> {
    const names = this.rows().map((r) => r.artist).filter((a, i, all) => all.indexOf(a) === i);
    const on = (id: string): boolean => this.loved.indexOf(id) >= 0;
    const all: Array<Album | Artist | Track> = type === "artist" ? names.filter((n) => on(demoSlug(n))).map((n) => this.artist(n))
      : type === "album" ? this.rows().filter((r) => on(r.slug)).map((r) => this.album(r)) : this.loved.map((id) => (id.indexOf("/") > 0 ? this.at(id) : null)).filter((t): t is Track => !!t);
    return this.page(all, start, size);
  }
  hearts(ids: string[]): Promise<void> { ids.forEach((id) => this.seen(id)); return Promise.resolve(); }
  setFavorite(ref: MusicRef, on: boolean): Promise<void> {
    this.loved = this.loved.filter((x) => x !== ref.id).concat(on ? [ref.id] : []);
    return Promise.resolve();
  }

  picture(path: string): string { return path; }
  lyrics(t: Track): Promise<Lyrics | null> { const r = t.refs.filter((x) => x.kind === this.kind)[0]; return Promise.resolve(r ? demoWords(r.id, t.durationMs) : null); }

  private made: Array<{ id: string; url: string }> = [];
  stream(t: Track): Promise<Stream | null> {
    const ref = t.refs.filter((r) => r.kind === this.kind)[0];
    if (!ref) return Promise.resolve(null);
    let m = this.made.filter((x) => x.id === ref.id)[0];
    if (!m) {
      m = { id: ref.id, url: URL.createObjectURL(new Blob([demoWav(ref.id)], { type: "audio/wav" })) };
      this.made.push(m);
      while (this.made.length > 4) URL.revokeObjectURL((this.made.shift() as { url: string }).url); // a few MB each
    }
    return Promise.resolve({ url: m.url, converted: false });
  }
}
