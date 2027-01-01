/**
 * `?demo` Home sources: the two demo servers (demo.ts — "Home Server" on Plex, "Media Room" on
 * Jellyfin) answering every Home row the way a real server would, so the optional rows can be
 * checked without servers: fictional Plex collections + Jellyfin box sets (one of each named
 * alike, merged into one card), Jellyfin favourites, a Plex Watchlist (titles on either server,
 * and two that are in no library), per-library and genre rows. The Up Next options act on the
 * demo too: each next episode was last watched some days ago (the look-back drops the older
 * ones), and "Include rewatches" brings back the first episode of a finished show.
 */
import { kidsGate } from "./kidsState";
import type { NextUpOptions } from "./api/jellyfin";
import type { Library } from "./browse";
import { demoFavorites, demoLibrary, demoWatched } from "./demo";
import { demoTitles } from "./demoArt";
import { demoGenres, demoLibraries } from "./demoBrowse";
import type { HomeSource } from "./homeLoad";
import { demoOnNow } from "./live/demo";
import { onNowChannels } from "./live/store";
import { channelItem } from "./live/guide";
import { BUILT_IN, type RowSetting } from "./homeRows";
import { sameTitle, WATCHLIST_SERVER, type WatchlistEntry } from "./library";
import type { MediaItem } from "./model";
import { demoWatcher } from "./demoProfiles";
import type { ServerConfig } from "./store";

type Kind = "plex" | "jellyfin";

/** Collections per server: [slug, name, title slugs]. "Sea & Shore" exists on both (merged by name). */
const COLLECTIONS: Record<Kind, Array<[string, string, string[]]>> = {
  plex: [
    ["sea-and-shore", "Sea & Shore Collection", ["saltwater-hymn", "last-lighthouse", "low-tide-motel", "paper-lanterns", "harbor-line"]],
    ["night-owls", "Night Owls", ["small-hours", "low-tide-motel", "night-bakery", "quiet-frequencies"]],
    ["signals", "Signals from Elsewhere", ["static-bloom", "quiet-meridian", "northern-static"]],
  ],
  jellyfin: [
    ["sea-and-shore-box", "Sea & Shore", ["paper-lanterns", "cartographers-daughter", "driftwood-county"]],
    ["star-charts", "Star Charts", ["midnight-atlas", "quiet-meridian", "copper-moon", "orbit-diaries"]],
    ["family-adventures", "Family Adventures", ["kite-season", "midnight-atlas", "lanternfall"]],
  ],
};


/** The Plex Watchlist: titles on either server, and two in no library (slug, name, year, show?). */
const WATCHLIST: Array<[string, string?, number?, boolean?]> = [
  ["copper-moon"], ["winter-almanac", "The Winter Almanac", 2026], ["ridgeline"], ["iron-orchids"],
  ["borrowed-light", "Borrowed Light", 2026, true], ["harbor-line"],
];

/** Up Next: days since each show was last watched (the look-back), and the rewatch candidates. */
const LAST_WATCHED_DAYS: Record<string, number> = {
  ridgeline: 2, "starfall-academy": 12, "night-bakery": 75, "fable-and-fern": 200, "ninth-signal": 4, "driftwood-county": 40, "northern-static": 6,
};
const REWATCH: Record<Kind, string> = { plex: "glasswater-bay", jellyfin: "salt-and-cedar" };

for (const k of ["plex", "jellyfin"] as Kind[]) for (const [slug, name] of COLLECTIONS[k]) demoTitles[slug] = [name, undefined];
for (const [slug, name, year] of WATCHLIST) if (name) demoTitles[slug] = [name, year];

const slugOf = (i: MediaItem) => (i.poster ?? "").replace("demo:poster/", "");
const wait = <T>(ms: number, v: () => T): Promise<T> => new Promise((r) => setTimeout(() => r(v()), ms));

export function demoSources(): HomeSource[] { return [source("plex"), source("jellyfin")]; }

function source(kind: Kind): HomeSource {
  const d = demoLibrary(kind);
  const titles = () => d.movies.concat(d.shows).map(demoWatched);
  const bySlug = (slug: string) => titles().filter((t) => slugOf(t) === slug)[0];
  const itemsOf = (lib: Library) => (lib.type === "shows" ? d.shows : d.movies).map(demoWatched);
  const newest = (l: MediaItem[]) => l.slice().sort((a, b) => (b.addedAt ?? 0) - (a.addedAt ?? 0));
  const serverId = `demo-${kind}`;
  const collection = ([slug, name, list]: [string, string, string[]]): MediaItem => ({
    key: `${kind}:${serverId}:col-${slug}`, kind, serverId, serverName: kind === "plex" ? "Home Server" : "Media Room", id: `col-${slug}`,
    type: "collection", title: name, childCount: list.filter((s) => !!bySlug(s)).length, poster: `demo:poster/${slug}`,
    backdrop: `demo:backdrop/${list[0]}`, providerIds: {},
    overview: `${name}: ${list.filter((s) => !!bySlug(s)).length} titles from the ${kind === "plex" ? "Home Server" : "Media Room"} library.`,
  });
  return {
    kind,
    serverId,
    libraries: () => wait(30, () => demoLibraries().filter((l) => l.kind === kind)),
    watching: (o: NextUpOptions) => wait(0, () => {
      const days = o.maxDays ?? 0;
      // an episode's poster is its show's
      let next = d.next.filter((e) => !days || (LAST_WATCHED_DAYS[slugOf(e)] ?? 0) <= days);
      if (o.rewatching) {
        const first = (d.episodes[`${REWATCH[kind]}-1`] ?? [])[0];
        if (first) next = next.concat(first);
      }
      return { cw: d.cw.map(demoWatched), next: next.map(demoWatched) };
    }),
    recentlyAdded: () => wait(40, () => newest(titles())),
    libraryItems: (lib, sort, limit) => wait(60, () => {
      const l = itemsOf(lib);
      const sorted = sort === "added" ? newest(l) : l.slice().sort((a, b) => (b.releaseDate ?? "").localeCompare(a.releaseDate ?? ""));
      return sorted.slice(0, limit);
    }),
    randomItems: (lib, size) => wait(60, () => {
      const l = itemsOf(lib).slice(), total = l.length;
      for (let i = total - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); const t = l[i]; l[i] = l[j]; l[j] = t; }
      return { items: l.slice(0, size), total };
    }),
    genres: (lib) => demoGenres(lib),
    genreItems: (lib, genre, limit) => wait(80, () => newest(itemsOf(lib).filter((t) => (t.genres ?? []).some((g) => g.toLowerCase() === genre.toLowerCase()))).slice(0, limit)),
    collections: () => wait(90, () => {
      const g = kidsGate();
      const all = COLLECTIONS[kind].map(collection);
      if (g) for (const c of all) g.collections.set(c.key, (c.childCount ?? 0) > 0);
      return g ? all.filter((c) => g.allows(c)) : all;
    }),
    collectionItems: (c) => wait(60, () => {
      const def = COLLECTIONS[kind].filter(([slug]) => c.id === `col-${slug}`)[0];
      return def ? def[2].map(bySlug).filter((x): x is MediaItem => !!x) : [];
    }),
    favourites: () => wait(70, () => demoFavorites(kind)),
    onNow: () => onNowChannels(() => wait(60, () => (kind === "jellyfin" ? demoOnNow(Date.now()) : []))).then((l) => l.map((c) => channelItem(c, Date.now()))),
    watchlist: () => wait(110, () => {
      const g = kidsGate();
      const l = kind === "plex" ? WATCHLIST.map(watchlistEntry) : [];
      return g ? l.filter((e) => e.item.title !== slugOf(e.item) && g.allows(e.item)) : l;
    }),
    matchWatchlist: (entries: WatchlistEntry[]) => wait(50, () => {
      const all = titles();
      const out: MediaItem[] = [];
      for (const e of entries) { const m = all.filter((t) => sameTitle(e.item, t))[0]; if (m) out.push(m); }
      return out;
    }),
  };
}

/** A Watchlist entry as plex.tv lists it: on the Watchlist pseudo server, with the title's ids. */
function watchlistEntry([slug, name, year, show]: [string, string?, number?, boolean?], i: number): WatchlistEntry {
  const known = demoLibrary("plex").movies.concat(demoLibrary("plex").shows, demoLibrary("jellyfin").movies, demoLibrary("jellyfin").shows)
    .filter((t) => slugOf(t) === slug)[0];
  const base: MediaItem = known
    ? { ...known, media: undefined, chips: undefined, people: undefined, unwatched: undefined }
    : { key: "", kind: "plex", serverId: "", serverName: "", id: "", type: show ? "show" : "movie", title: name ?? slug, year,
      overview: show ? "A new series on your Watchlist — none of your servers has it yet." : "On your Watchlist — none of your servers has it yet.",
      genres: ["Drama"], poster: `demo:poster/${slug}`, backdrop: `demo:backdrop/${slug}`, providerIds: { imdb: `tt8${String(i + 100).padStart(6, "0")}` } };
  const id = `wl-${slug}`;
  return { item: { ...base, key: `plex:${WATCHLIST_SERVER}:${id}`, kind: "plex", serverId: WATCHLIST_SERVER, serverName: "Plex Watchlist", id, addedAt: undefined, positionMs: undefined, played: undefined }, guid: `plex://${show ? "show" : "movie"}/${slug}` };
}

/** `?demo&rows=continue,collections,genre:Drama`: preview a Home row set (demo only; nothing is stored). */
export function demoRowsParam(): RowSetting[] | null {
  const m = /[?&]rows=([^&]+)/.exec(location.search);
  if (!m) return null;
  const keys = decodeURIComponent(m[1]).split(",").filter(Boolean);
  // the built-in rows not listed are off
  return keys.map((key) => ({ key, enabled: true })).concat(BUILT_IN.filter((k) => keys.indexOf(k) < 0).map((key) => ({ key, enabled: false })));
}

/** Demo art draws Manrope into canvases: wait for the faces first. */
export function demoReady(): Promise<void> {
  const fonts = (document as Document & { fonts?: { load(f: string): Promise<unknown> } }).fonts;
  if (!fonts) return Promise.resolve();
  return Promise.all([fonts.load("800 20px Manrope"), fonts.load("600 20px Manrope")]).then(() => undefined, () => undefined);
}

/** The demo servers' sign-ins as the header shows them (user "Alex"). */
export function demoUsers() {
  return [
    { kind: "plex" as const, baseUrl: "", token: "", machineId: "", serverName: "Home Server", userName: demoWatcher() },
    { kind: "jellyfin" as const, baseUrl: "", token: "", userId: "", serverId: "", serverName: "Media Room", userName: demoWatcher() },
  ];
}

/** Settings' demo servers (addresses shown in Servers / Diagnostics). */
export function demoServers(): ServerConfig[] {
  return [
    { kind: "plex", baseUrl: "http://media.local:32400", token: "", machineId: "demo-plex", serverName: "Home Server", userName: "Alex" },
    { kind: "jellyfin", baseUrl: "http://media.local:8096", token: "", userId: "", serverId: "demo-jellyfin", serverName: "Media Room", userName: "Alex" },
  ];
}
