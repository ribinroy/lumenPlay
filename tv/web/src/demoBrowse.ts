/**
 * `?demo` for the Movies / Shows grids and Search: the Android demo servers' libraries
 * (data/demo/DemoCatalog.kt + DemoSource.kt) — Plex "Movies" + "TV Shows", Jellyfin "Films" +
 * "Series" — browsed, sorted and searched the way DemoSource answers them.
 */
import { onServersChanged } from "./libraryEvents";
import { comparator, filterGenre, stableSort, type BrowseSort, type Library, type Page } from "./browse";
import { demoLibrary, demoWatched } from "./demo";
import type { MediaItem } from "./model";
import type { PersonDetails, PersonSource } from "./person";
import type { PersonRef, SearchHits, SearchSource } from "./search";
import { beforeLetter, isWatchedTitle, matchesFilters, type BrowseMore } from "./libraryFilters";

/** DemoCatalog.PEOPLE (Search → People). */
const PEOPLE = ["Mara Ellison", "Theo Vance", "Ines Okafor", "Jonah Pryce", "Lena Hart", "Ravi Castell", "Saoirse Lund", "Mateo Brandt",
  "Yuki Haldane", "Corin Ashby", "Priya Nolan", "Elias Mercer", "Noor Calloway", "Felix Arden", "Hana Rowe", "Dmitri Vale"];

const SERVER = { plex: "Home Server", jellyfin: "Media Room" };

interface DemoData { movies: MediaItem[]; shows: MediaItem[]; episodes: MediaItem[] }
const cache: Partial<Record<"plex" | "jellyfin", DemoData>> = {};

onServersChanged(() => { delete cache.plex; delete cache.jellyfin; }); // Kids on / off: other titles

function data(kind: "plex" | "jellyfin"): DemoData {
  const hit = cache[kind];
  if (hit) return hit;
  const lib = demoLibrary(kind);
  const seasons = Object.keys(lib.episodes).map((k) => lib.episodes[k]).filter((l) => l.length > 0);
  // DemoCatalog keeps seasons in a java.util.HashMap ("<showId>-s<n>"): search walks them in its order
  const eps = ([] as MediaItem[]).concat(...javaHashMapOrder(seasons.map((l) => `${l[0].seriesId}-s${l[0].season}`)).map((i) => seasons[i]));
  return (cache[kind] = { movies: lib.movies, shows: lib.shows, episodes: eps });
}

/**
 * The iteration order of a java.util.HashMap holding [keys] (inserted in this order): buckets by
 * the spread String.hashCode, insertion order within a bucket (resizes keep it). Indices into [keys].
 */
export function javaHashMapOrder(keys: string[]): number[] {
  let cap = 16;
  while (keys.length > cap * 0.75) cap *= 2;
  const bucket = keys.map((k) => {
    let hc = 0;
    for (let i = 0; i < k.length; i++) hc = (Math.imul(31, hc) + k.charCodeAt(i)) | 0;
    return (hc ^ (hc >>> 16)) & (cap - 1);
  });
  return keys.map((_, i) => i).sort((a, b) => bucket[a] - bucket[b] || a - b);
}

/** The demo servers' libraries (DemoCatalog.libraries). */
export function demoLibraries(): Library[] {
  const lib = (kind: "plex" | "jellyfin", id: string, title: string, type: "movies" | "shows"): Library =>
    ({ kind, serverId: `demo-${kind}`, serverName: SERVER[kind], id, title, type });
  return [lib("plex", "1", "Movies", "movies"), lib("plex", "2", "TV Shows", "shows"), lib("jellyfin", "jm", "Films", "movies"), lib("jellyfin", "js", "Series", "shows")];
}

const itemsOf = (lib: Library): MediaItem[] => { const d = data(lib.kind === "plex" ? "plex" : "jellyfin"); return lib.type === "shows" ? d.shows : d.movies; };

/** DemoSource.browse: genre filter, the sort's comparator, one page. */
export function demoBrowse(lib: Library, sort: BrowseSort, genre: string | null, start: number, size: number, more?: BrowseMore): Promise<Page> {
  const letter = more && sort === "title" ? more.letter : null;
  const all = stableSort(filterGenre(itemsOf(lib), genre), comparator(sort)).map(demoWatched)
    .filter((i) => !more || (matchesFilters(more.filters, i) && (!letter || !beforeLetter(i, letter))));
  return Promise.resolve({ items: all.slice(start, start + size), total: all.length });
}
export const demoWatchedTitles = (lib: Library): Promise<MediaItem[]> => Promise.resolve(itemsOf(lib).map(demoWatched).filter(isWatchedTitle));

/** DemoSource.genres: the library's genres, A–Z. */
export function demoGenres(lib: Library): Promise<string[]> {
  const out: string[] = [];
  for (const i of itemsOf(lib)) for (const g of i.genres ?? []) if (out.indexOf(g) < 0) out.push(g);
  return Promise.resolve(out.sort());
}

/** DemoSource.search / personTitles for each demo server. */
export function demoSearchSources(): SearchSource[] {
  return (["plex", "jellyfin"] as const).map((kind) => ({
    search(query: string, limit: number): Promise<SearchHits> {
      const q = query.trim().toLowerCase();
      const d = data(kind);
      const items = !q ? [] : d.movies.concat(d.shows, d.episodes).filter((i) => i.title.toLowerCase().indexOf(q) >= 0).slice(0, limit).map(demoWatched);
      const people: PersonRef[] = PEOPLE.filter((n) => !!q && n.toLowerCase().indexOf(q) >= 0)
        .map((n) => ({ kind, serverId: `demo-${kind}`, id: n, name: n, photo: `demo:person/${n.toLowerCase().replace(/ /g, "-")}` }));
      return new Promise((resolve) => setTimeout(() => resolve({ items, people }), 120));
    },
    personTitles(ref: PersonRef): Promise<MediaItem[]> {
      const d = data(kind);
      return Promise.resolve(d.movies.concat(d.shows).filter((t) => (t.people ?? []).some((p) => p.name === ref.name)).map(demoWatched));
    },
    owns: (ref: PersonRef) => ref.kind === kind,
  }));
}

const PLACES = ["Lyon, France", "Cork, Ireland", "Lagos, Nigeria", "Portland, Oregon, USA", "Gothenburg, Sweden", "Pune, India",
  "Melbourne, Australia", "Hamburg, Germany"];
const personSlug = (n: string) => n.toLowerCase().replace(/ /g, "-");

/** The demo person's Jellyfin details (Plex servers have none, as for real). Invented people, invented lives. */
export function demoPersonDetails(name: string): PersonDetails | null {
  const i = PEOPLE.indexOf(name);
  if (i < 0) return null;
  const year = 1958 + ((i * 7) % 36);
  const pad = (n: number) => (n < 10 ? "0" : "") + n;
  const place = PLACES[i % PLACES.length];
  const first = name.split(" ")[0];
  return {
    kind: "jellyfin", serverId: "demo-jellyfin", id: personSlug(name), name,
    birthDate: `${year}-${pad(1 + (i % 12))}-${pad(2 + ((i * 3) % 26))}`,
    deathDate: i === 13 ? "2021-03-14" : undefined,
    birthPlace: place,
    overview: `${name} grew up in ${place.split(",")[0]} and started out on the stage before moving to film. ` +
      `${first} is known for quiet, precise performances in character-driven dramas and for a long run of ensemble work ` +
      "with the same small circle of directors, often playing people who say less than they mean.",
    photo: `demo:person/${personSlug(name)}`,
    imdb: `nm${9000000 + i * 137}`, tmdb: String(5000000 + i),
  };
}

/** The person page's demo servers: people by name, Jellyfin details, titles by cast name. */
export function demoPersonSources(): PersonSource[] {
  return demoSearchSources().map((s, n) => {
    const kind = n === 0 ? "plex" : "jellyfin";
    return {
      owns: s.owns,
      findPeople: (name: string) => Promise.resolve(PEOPLE.filter((p) => p.toLowerCase() === name.trim().toLowerCase())
        .map((p): PersonRef => ({ kind, serverId: `demo-${kind}`, id: personSlug(p), name: p, photo: `demo:person/${personSlug(p)}`, role: "actor" }))),
      personDetails: (ref: PersonRef) => new Promise<PersonDetails | null>((r) => setTimeout(() => r(kind === "jellyfin" ? demoPersonDetails(ref.name) : null), 120)),
      personTitles: (ref: PersonRef) => s.personTitles(ref),
    };
  });
}
