/**
 * `?demo`: the Android app's fictional demo library (data/demo/DemoCatalog.kt) — the same
 * titles, servers ("Home Server" on Plex, "Media Room" on Jellyfin), resume points and rows —
 * with the same generated artwork (demoArt.ts), so web and Android demo screenshots compare
 * one to one. Image fields hold `demo:<kind>/<slug>` and are drawn on demand (see artUrl.ts).
 * Android's demo is the reference: its key facts are exported to spec/demo.json
 * (app DemoSpecExportTest) and test/demoParity.test.ts holds this copy to them.
 */
import type { MissingEpisode, MissingSource } from "./missingEpisodes";
import { asExtra, type Extra, type ExtraKind } from "./extras";
import { kidsGate } from "./kidsState";
import { dedupe, type Row } from "./library";
import { asWatched, chipsOf, type MediaInfo, type MediaItem, type Person, type ServerKind } from "./model";
import { demoTitles } from "./demoArt";

interface Title { slug: string; name: string; year: number; genres: string[]; overview: string; cert: string; minutes: number; on: string; seasons?: number[] }
const T = (slug: string, name: string, year: number, genres: string[], overview: string, cert: string, minutes: number, on: string, seasons?: number[]): Title =>
  ({ slug, name, year, genres, overview, cert, minutes, on, seasons });

const MOVIES: Title[] = [
  T("glass-orchard", "The Glass Orchard", 2024, ["Drama", "Mystery"], "When a storm shatters the greenhouse her grandmother built, a botanist finds letters buried under the roots — and a family secret that grew for fifty years.", "PG-13", 124, "pj"),
  T("northbound", "Northbound", 2023, ["Adventure", "Thriller"], "Two estranged brothers drive a failing truck across the tundra to deliver a cargo nobody will name, racing the last ferry before the ice closes in.", "R", 112, "pj"),
  T("paper-lanterns", "Paper Lanterns", 2022, ["Romance", "Drama"], "Every summer a lantern maker and a night-ferry pilot meet on the same pier for one evening. This year, one of them doesn't come.", "PG", 108, "pj"),
  T("quiet-meridian", "The Quiet Meridian", 2025, ["Sci-Fi", "Drama"], "Aboard a research station drifting along the terminator line of a tidally locked world, a linguist decodes a signal that answers before it's asked.", "PG-13", 131, "pj"),
  T("cobalt-summer", "Cobalt Summer", 2024, ["Comedy", "Drama"], "Four friends spend the last summer before college restoring a lakeside cinema — and screening one impossible film.", "PG-13", 98, "pj"),
  T("saltwater-hymn", "Saltwater Hymn", 2021, ["Drama"], "A choir director returns to her fishing village to rebuild the chapel choir, one stubborn voice at a time.", "PG", 117, "p"),
  T("ember-and-ash", "Ember & Ash", 2019, ["Fantasy", "Action"], "The last smith of a fire-worshipping order must forge a blade that can cut the smoke-king's shadow from the sky.", "PG-13", 126, "p"),
  T("low-tide-motel", "Low Tide Motel", 2020, ["Thriller", "Comedy"], "A night clerk, a lost wedding party and a suitcase that keeps coming back: nobody checks out of the Low Tide before sunrise.", "R", 101, "p"),
  T("small-hours", "A Map of Small Hours", 2023, ["Drama"], "An insomniac cartographer starts mapping the city only as it exists between 2 and 5 a.m. — and someone starts following the map.", "PG-13", 113, "p"),
  T("last-lighthouse", "The Last Lighthouse Keeper", 2018, ["Drama", "History"], "In 1962 the final keeper of an automated light refuses to leave his island, logging ships that no longer pass.", "PG", 119, "p"),
  T("static-bloom", "Static Bloom", 2025, ["Sci-Fi", "Thriller"], "A radio astronomer discovers that the interference ruining her data is shaped exactly like a flower opening.", "PG-13", 109, "p"),
  T("velvet-circuit", "Velvet Circuit", 2021, ["Action", "Sci-Fi"], "A getaway driver with a borrowed memory races through a neon city that rewrites its own streets every night.", "R", 104, "p"),
  T("marrow-hill", "Wolves of Marrow Hill", 2022, ["Thriller", "Mystery"], "A wildlife ranger tracking a missing pack uncovers a town that would rather the wolves stayed lost.", "R", 115, "p"),
  T("kite-season", "Kite Season", 2020, ["Family", "Comedy"], "A grandfather and his eight-year-old granddaughter enter the windiest kite festival on the coast with a kite made from old maps.", "G", 94, "j"),
  T("iron-orchids", "Iron Orchids", 2024, ["Action", "Drama"], "Three retired stunt performers reunite for one last job: rescuing the film set that made them famous.", "PG-13", 107, "j"),
  T("midnight-atlas", "Midnight Atlas", 2023, ["Animation", "Adventure"], "A paper-folding girl and a clockwork fox follow a star map that only appears on the darkest night of the year.", "PG", 96, "j"),
  T("cartographers-daughter", "The Cartographer's Daughter", 2019, ["Drama", "History"], "Charting an uncharted coastline in 1789, a young mapmaker hides her name — and the island her father swore never to draw.", "PG-13", 128, "j"),
  T("copper-moon", "Under a Copper Moon", 2025, ["Western", "Drama"], "A retired stagecoach guard escorts a stolen telescope across the desert so a schoolteacher can watch one eclipse.", "PG-13", 118, "j"),
];

const SHOWS: Title[] = [
  T("northern-static", "Northern Static", 2022, ["Sci-Fi", "Mystery"], "In a remote Arctic town every radio picks up the same broadcast — from a station that closed forty years ago.", "TV-14", 52, "pj", [8, 8]),
  T("harbor-line", "The Harbor Line", 2021, ["Drama"], "The crew of a failing ferry company fights to keep the last line between three islands running.", "TV-14", 48, "p", [8, 8, 6]),
  T("fable-and-fern", "Fable & Fern", 2023, ["Comedy"], "Two rival booksellers share one tiny shop after a lease mix-up and discover they're writing the same novel.", "TV-PG", 28, "pj", [10]),
  T("starfall-academy", "Starfall Academy", 2024, ["Fantasy", "Adventure"], "Students at a school built inside a fallen star learn to bend light — and why the star fell.", "TV-PG", 44, "p", [8]),
  T("ridgeline", "Ridgeline", 2020, ["Thriller"], "A mountain rescue team on a remote ridge realises the hikers they save keep describing the same stranger.", "TV-MA", 50, "p", [6, 6]),
  T("night-bakery", "The Night Bakery", 2023, ["Comedy", "Drama"], "Between midnight and dawn, a bakery feeds the city's night workers — and keeps their secrets.", "TV-14", 32, "p", [8]),
  T("ninth-signal", "Ninth Signal", 2025, ["Mystery", "Sci-Fi"], "Nine lighthouses along one coast start blinking in a pattern no keeper programmed.", "TV-14", 46, "j", [6]),
  T("driftwood-county", "Driftwood County", 2019, ["Drama", "Crime"], "A small-town sheriff and a big-city reporter untangle a decades-old flood that changed the river's course.", "TV-MA", 55, "j", [8, 8]),
  T("glasswater-bay", "Glasswater Bay", 2021, ["Drama"], "Three generations of a boatbuilding family weather one storm season on a bay that freezes like glass.", "TV-PG", 47, "p", [6]),
  T("orbit-diaries", "The Orbit Diaries", 2024, ["Comedy", "Sci-Fi"], "Six strangers win a lottery for a year on an orbital hotel that is very much still under construction.", "TV-14", 30, "j", [8]),
  T("lanternfall", "Lanternfall", 2022, ["Fantasy", "Adventure"], "When the sky lanterns that guard a valley start falling, an apprentice lamplighter climbs to find out why.", "TV-PG", 49, "pj", [6, 6]),
  T("quiet-frequencies", "Quiet Frequencies", 2023, ["Mystery"], "A late-night radio host takes calls from listeners describing events that haven't happened yet.", "TV-14", 44, "p", [8]),
  T("salt-and-cedar", "Salt & Cedar", 2020, ["Drama", "Romance"], "Two rival restaurants on the same harbour pier, one shared kitchen garden and a decade of grudges.", "TV-PG", 41, "j", [10]),
  T("coldharbour", "Coldharbour", 2025, ["Crime", "Thriller"], "A harbour-master turned detective reopens the case of a ship that docked with no crew aboard.", "TV-MA", 54, "pj", [6]),
];

const EPISODE_WORDS = ["Pilot Light", "The Long Hour", "Undertow", "Paper Walls", "Signal Fire", "Cold Open", "Low Orbit", "Weathervane",
  "Second Tide", "The Quiet Part", "Glass Houses", "Static", "Northern Lights", "Thaw", "Driftwood", "Overture",
  "Lantern Hour", "Small Mercies", "Crosswind", "The Far Shore", "Afterglow", "Dead Reckoning", "Fault Lines", "Homecoming"];
const EPISODE_LINES = [
  "an old friend arrives with a warning nobody wants to hear.", "the crew splits up to chase two leads before the storm hits.",
  "a long-buried recording surfaces at the worst possible moment.", "everyone keeps a secret for one more night.",
  "a deal is struck that will cost more than anyone admits.", "the town gathers for a festival while something waits offshore.",
];

/** DemoCatalog's community ratings (Title.rating): movies and shows, not episodes. */
const SCORES: Record<string, number> = {
  "glass-orchard": 8.1, northbound: 7.6, "paper-lanterns": 7.9, "quiet-meridian": 8.4, "cobalt-summer": 7.2, "saltwater-hymn": 7.4,
  "ember-and-ash": 6.9, "low-tide-motel": 7.0, "small-hours": 7.8, "last-lighthouse": 7.5, "static-bloom": 7.3, "velvet-circuit": 6.8,
  "marrow-hill": 7.1, "kite-season": 7.7, "iron-orchids": 6.7, "midnight-atlas": 8.0, "cartographers-daughter": 7.6, "copper-moon": 7.4,
  "northern-static": 8.3, "harbor-line": 7.9, "fable-and-fern": 7.6, "starfall-academy": 7.8, ridgeline: 7.5, "night-bakery": 7.7,
  "ninth-signal": 8.0, "driftwood-county": 7.4, "glasswater-bay": 7.3, "orbit-diaries": 7.5, lanternfall: 8.1, "quiet-frequencies": 7.7,
  "salt-and-cedar": 7.2, coldharbour: 7.9,
};

for (const t of MOVIES.concat(SHOWS)) demoTitles[t.slug] = [t.name, t.year];

const DAY = 86_400_000;
const pad = (n: number) => (n < 10 ? "0" : "") + n;
const SERVER: Record<"plex" | "jellyfin", string> = { plex: "Home Server", jellyfin: "Media Room" };

/** versionsFor(): Plex every 3rd = 4K HDR10 Atmos, else 1080p 5.1; Jellyfin the other way round. */
function mediaFor(kind: ServerKind, i: number): MediaInfo {
  if (kind === "plex") return i % 3 === 0 ? { resolution: "4K", hdr: "HDR10", audio: "Atmos", container: "mkv", sizeBytes: 38_400_000_000, audioLabel: "English Atmos", audioCodec: "TRUEHD", videoCodec: "HEVC" } : { resolution: "1080p", audio: "5.1", container: "mkv", sizeBytes: 9_800_000_000, audioLabel: "English 5.1", audioCodec: "AC3", videoCodec: "H.264" };
  return i % 3 === 0 ? { resolution: "1080p", audio: "5.1", container: "mkv", sizeBytes: 7_600_000_000, audioLabel: "English 5.1", audioCodec: "EAC3", videoCodec: "HEVC" } : { resolution: "4K", hdr: "Dolby Vision", audio: "7.1", container: "mkv", sizeBytes: 41_200_000_000, audioLabel: "English 7.1", audioCodec: "EAC3", videoCodec: "HEVC" };
}

const PEOPLE = ["Mara Ellison", "Theo Vance", "Ines Okafor", "Jonah Pryce", "Lena Hart", "Ravi Castell", "Saoirse Lund", "Mateo Brandt",
  "Yuki Haldane", "Corin Ashby", "Priya Nolan", "Elias Mercer", "Noor Calloway", "Felix Arden", "Hana Rowe", "Dmitri Vale"];
const CHARACTERS = ["Wren", "Captain Hale", "Dr. Ivo Marsh", "Juniper", "Sheriff Dunn", "Odette", "Cass", "Father Lowell",
  "Mika", "The Keeper", "Rosalind", "Tobias", "Agent Sorrel", "Nell", "August", "Vera"];
const slugOf = (n: string) => n.toLowerCase().replace(/[^a-z0-9 ]/g, "").replace(/ /g, "-");

function people(i: number, kind: "plex" | "jellyfin"): Person[] {
  const out: Person[] = [];
  // ids as the servers give them: a person id per server (the person page opens from them)
  const who = (name: string, role: string, job: "actor" | "director"): Person =>
    ({ name, role, photo: `demo:person/${slugOf(name)}`, id: slugOf(name), kind, serverId: `demo-${kind}`, job });
  for (let k = 0; k < 6; k++) {
    const p = PEOPLE[(i * 5 + k * 3) % PEOPLE.length];
    out.push(who(p, CHARACTERS[(i + k * 7) % CHARACTERS.length], "actor"));
  }
  const d = PEOPLE[(i * 7 + 11) % PEOPLE.length];
  out.push(who(d, "Director", "director"));
  return out;
}

/** Watched / unwatched set from the card menu in demo mode (item key → played), in memory only. */
const WATCHED: Record<string, boolean> = {};

/** The card menu's Mark as watched / unwatched in demo mode; a show's mark covers its episodes. */
export function demoSetWatched(item: MediaItem, played: boolean): void {
  if (item.type === "show") for (const k of Object.keys(WATCHED)) if (k.indexOf(`${item.key}-s`) === 0) delete WATCHED[k];
  WATCHED[item.key] = played;
}

/** [item] with the demo watched marks applied. */
export function demoWatched(item: MediaItem): MediaItem {
  let v: boolean | undefined = WATCHED[item.key];
  if (v === undefined && item.type === "episode" && item.seriesId) v = WATCHED[`${item.kind}:demo-${item.kind}:${item.seriesId}`];
  return v === undefined ? item : asWatched(item, v);
}

/**
 * Demo favorites (the same seed as Android's demo): "glass-orchard" on both servers,
 * "paper-lanterns" on Plex, "northern-static" (a show) and "kite-season" on Jellyfin. The ♡
 * toggle changes this memory only.
 */
const FAV_SEED: Record<"plex" | "jellyfin", string[]> = {
  plex: ["glass-orchard", "paper-lanterns"],
  jellyfin: ["glass-orchard", "northern-static", "kite-season"],
};
const FAV: Partial<Record<ServerKind, MediaItem[]>> = {};

/**
 * A demo server's favorites (movies + shows), newest added first as a Jellyfin server sends them
 * (Android DemoSource.favourites: the same order).
 */
export function demoFavorites(kind: ServerKind): MediaItem[] {
  if (kind !== "plex" && kind !== "jellyfin") return [];
  let list = FAV[kind];
  if (!list) {
    const d = build(kind, DEMO_NOW, false);
    const all = d.movies.concat(d.shows);
    list = FAV[kind] = FAV_SEED[kind].map((slug) => all.filter((t) => t.poster === `demo:poster/${slug}`)[0]).filter((x): x is MediaItem => !!x);
  }
  const g = kidsGate();
  return list.filter((x) => !g || g.allows(x)).sort((a, b) => (b.addedAt ?? 0) - (a.addedAt ?? 0)).map(demoWatched);
}

/** `?demo&nofav`: no demo favorites (the empty Favorites grid). */
export function demoClearFavorites(): void { FAV.plex = []; FAV.jellyfin = []; }

/** The ♡ toggle in demo mode: [item] (one server's copy) added to / removed from its server's favorites. */
export function demoSetFavorite(item: MediaItem, on: boolean): void {
  const rest = demoFavorites(item.kind).filter((x) => x.key !== item.key);
  FAV[item.kind] = on ? [item].concat(rest) : rest;
}

/** Episodes per show and season ("<item key of the show>|<season>"), for Details. */
const EPISODES: Record<string, MediaItem[]> = {};
/** A season's episodes ([show key]|[season]), the allowed ones in Kids (one show = one rating, so places stay). */
const eps = (key: string): MediaItem[] => { const g = kidsGate(); return (EPISODES[key] ?? []).filter((e) => !g || g.allows(e)); };

/** Details' episodes row in demo mode: a show's first season, an episode's own season. */
export function demoEpisodes(item: MediaItem): MediaItem[] {
  const show = item.type === "show" ? item.key : `${item.kind}:demo-${item.kind}:${item.seriesId}`;
  return eps(`${show}|${item.type === "episode" ? item.season : 1}`).map(demoWatched);
}

/**
 * Demo clear logos (Android DemoCatalog, same lists): most titles have one; NO_LOGO titles show
 * their name, and JELLYFIN_ONLY_LOGO titles have one on Jellyfin only (the merged card takes it).
 */
/** Titles with several files, to try the picker (Android DemoCatalog.moreFiles: the same). */
function filesFor(kind: "plex" | "jellyfin", first: MediaInfo, slug: string, s = 0, e = 0): Pick<MediaItem, "media" | "files"> {
  const more: MediaInfo[] = kind === "jellyfin" && slug === "glass-orchard" ? [
    { id: "v2", name: "1080p Directors Cut", resolution: "1080p", audio: "5.1", container: "mkv", sizeBytes: 9_100_000_000, audioLabel: "English 5.1", audioCodec: "EAC3", videoCodec: "HEVC" },
    { id: "v3", name: "720p", resolution: "720p", audio: "Stereo", container: "mp4", sizeBytes: 2_300_000_000, audioLabel: "English Stereo", audioCodec: "AAC", videoCodec: "H.264" },
  ] : kind === "plex" && slug === "northern-static" && s === 2 && e % 2 === 0 ? [
    { id: "v2", name: "720p", resolution: "720p", audio: "Stereo", container: "mp4", sizeBytes: 1_200_000_000, audioLabel: "English Stereo", audioCodec: "AAC", videoCodec: "H.264" },
  ] : [];
  if (!more.length) return { media: first };
  const all = [{ ...first, id: "v1" }].concat(more as Array<MediaInfo & { id: string }>);
  return { media: all[0], files: all.map((media) => ({ mediaSourceId: media.id, media })) };
}

const NO_LOGO = ["northbound", "harbor-line", "small-hours", "kite-season", "ridgeline", "salt-and-cedar"];
const JELLYFIN_ONLY_LOGO = ["quiet-meridian"];
function demoLogo(kind: "plex" | "jellyfin", slug: string): string | undefined {
  return NO_LOGO.indexOf(slug) >= 0 || (JELLYFIN_ONLY_LOGO.indexOf(slug) >= 0 && kind !== "jellyfin") ? undefined : `demo:logo/${slug}`;
}

function base(kind: "plex" | "jellyfin", t: Title, id: string): MediaItem {
  return {
    key: `${kind}:demo-${kind}:${id}`, kind, serverId: `demo-${kind}`, serverName: SERVER[kind], id, type: "movie",
    title: t.name, year: t.year, overview: t.overview, rating: t.cert, genres: t.genres, durationMs: t.minutes * 60_000,
    poster: `demo:poster/${t.slug}`, backdrop: `demo:backdrop/${t.slug}`, logo: demoLogo(kind, t.slug), providerIds: {},
  };
}

function build(kind: "plex" | "jellyfin", now: number, gated = true) {
  const c = kind === "plex" ? "p" : "j";
  const movies: MediaItem[] = [];
  MOVIES.forEach((t, i) => {
    if (t.on.indexOf(c) < 0) return;
    movies.push({
      ...base(kind, t, `${c}m${i}`), score: SCORES[t.slug],
      providerIds: { imdb: `tt9${String(i + 100).padStart(6, "0")}`, tmdb: String(990_000 + i) },
      plexGuid: kind === "plex" ? `plex://movie/demo${t.slug.replace(/-/g, "")}` : undefined,
      releaseDate: `${t.year}-${pad(1 + (i % 12))}-${pad(3 + (i % 25))}`,
      addedAt: now - (i * 2 + (kind === "plex" ? 1 : 3)) * DAY,
      ...filesFor(kind, mediaFor(kind, i), t.slug), chips: chipsOf(mediaFor(kind, i)), people: people(i, kind),
    });
  });
  const shows: MediaItem[] = [];
  const episodes: Record<string, MediaItem[]> = {};
  SHOWS.forEach((t, i) => {
    if (t.on.indexOf(c) < 0) return;
    const seasons = t.seasons ?? [];
    const sh: MediaItem = {
      ...base(kind, t, `${c}s${i}`), type: "show", durationMs: undefined, score: SCORES[t.slug],
      providerIds: { imdb: `tt9${String(i + 500).padStart(6, "0")}`, tmdb: String(990_000 + i + 500) },
      plexGuid: kind === "plex" ? `plex://show/demo${t.slug.replace(/-/g, "")}` : undefined,
      releaseDate: `${t.year}-${pad(1 + (i % 12))}-${pad(5 + (i % 20))}`,
      addedAt: now - (i * 3 + (kind === "plex" ? 2 : 4)) * DAY,
      unwatched: seasons.reduce((a, b) => a + b, 0) - 3, started: true, people: people(i + 20, kind),
    };
    shows.push(sh);
    seasons.forEach((n, si) => {
      const s = si + 1;
      const list: MediaItem[] = [];
      for (let e = 1; e <= n; e++) {
        list.push({
          ...base(kind, t, `${sh.id}-s${s}-e${e}`), type: "episode",
          title: EPISODE_WORDS[(i * 7 + s * 5 + e) % EPISODE_WORDS.length], year: t.year + s - 1,
          overview: `${t.name}, season ${s}: ${EPISODE_LINES[(i + s + e) % EPISODE_LINES.length]}`,
          still: `demo:still/${t.slug}-${s}-${e}`, seriesTitle: t.name, seriesId: sh.id, season: s, episode: e,
          ...filesFor(kind, mediaFor(kind, i + e), t.slug, s, e), chips: chipsOf(mediaFor(kind, i + e)),
        });
      }
      episodes[`${t.slug}-${s}`] = list;
      EPISODES[`${sh.key}|${s}`] = list;
    });
  });
  const ep = (slug: string, s: number, e: number) => (episodes[`${slug}-${s}`] ?? [])[e - 1];
  const mv = (slug: string) => movies.filter((m) => m.poster === `demo:poster/${slug}`)[0];
  const at = (m: MediaItem | undefined, fraction: number, hoursAgo: number): MediaItem | undefined =>
    m && { ...m, positionMs: Math.floor((m.durationMs ?? 0) * fraction), lastPlayedAt: now - hoursAgo * 3_600_000 };
  const some = (l: Array<MediaItem | undefined>) => l.filter((x): x is MediaItem => !!x);
  const cw = kind === "plex"
    ? some([at(mv("glass-orchard"), 0.46, 2), at(ep("northern-static", 2, 4), 0.31, 5), at(ep("harbor-line", 3, 2), 0.62, 20), at(mv("small-hours"), 0.18, 30), at(mv("quiet-meridian"), 0.55, 44)])
    : some([at(mv("paper-lanterns"), 0.22, 3), at(ep("fable-and-fern", 1, 5), 0.4, 9), at(mv("midnight-atlas"), 0.71, 26), at(mv("quiet-meridian"), 0.55, 44)]);
  const next = kind === "plex"
    ? some([ep("ridgeline", 1, 3), ep("starfall-academy", 1, 2), ep("night-bakery", 1, 5), ep("fable-and-fern", 1, 6)])
    : some([ep("ninth-signal", 1, 2), ep("driftwood-county", 2, 1), ep("northern-static", 2, 5)]);
  // Kids: only allowed titles leave this server, as with a real one (kidsGate.ts)
  const g = gated ? kidsGate() : null;
  if (!g) return { movies, shows, cw, next, episodes };
  const ok = (l: MediaItem[]) => l.filter((x) => g.allows(x));
  for (const k of Object.keys(episodes)) episodes[k] = ok(episodes[k]);
  return { movies: ok(movies), shows: ok(shows), cw: ok(cw), next: ok(next), episodes };
}

/**
 * The demo's "now", fixed for the page's life: every load builds the same dates (a refresh then
 * finds nothing changed, and the Plex / Jellyfin copies of a title don't swap places by a few ms).
 */
const DEMO_NOW = Date.now();

/** One demo server's library (Movies / Shows grids, Search): see demoBrowse.ts. */
export function demoLibrary(kind: "plex" | "jellyfin", now = DEMO_NOW) { return build(kind, now); }

const interleave = <X>(lists: X[][]): X[] => {
  const out: X[] = [];
  const max = Math.max(0, ...lists.map((l) => l.length));
  for (let i = 0; i < max; i++) for (const l of lists) if (i < l.length) out.push(l[i]);
  return out;
};
const byRelease = (a: MediaItem, b: MediaItem) => (b.releaseDate ?? "").localeCompare(a.releaseDate ?? "") || (b.addedAt ?? 0) - (a.addedAt ?? 0);

/** Home rows as HomeRowsBuilder builds them from the two demo servers (default row set). */
export function demoRows(): Row[] {
  const now = DEMO_NOW;
  const p = marked(build("plex", now)), j = marked(build("jellyfin", now));
  const cw = dedupe(p.cw.concat(j.cw).filter((i) => (i.positionMs ?? 0) > 0).sort((a, b) => (b.lastPlayedAt ?? 0) - (a.lastPlayedAt ?? 0)));
  const inCw = new Set(cw.map((i) => `${i.seriesTitle}:${i.season}:${i.episode}`));
  const seenShows = new Set<string>();
  const up = dedupe(interleave([p.next, j.next]).filter((e) => !e.played && !inCw.has(`${e.seriesTitle}:${e.season}:${e.episode}`)))
    .filter((e) => { const k = (e.seriesTitle ?? "").toLowerCase(); if (seenShows.has(k)) return false; seenShows.add(k); return true; });
  const all = p.movies.concat(p.shows, j.movies, j.shows);
  const recent = dedupe(all.slice().sort((a, b) => (b.addedAt ?? 0) - (a.addedAt ?? 0))).slice(0, 30);
  const movies = dedupe(p.movies.concat(j.movies).sort(byRelease)).slice(0, 30);
  const shows = dedupe(p.shows.concat(j.shows).sort(byRelease)).slice(0, 30);
  return [
    { id: "continue_watching", title: "Continue Watching", subtitle: "Plex + Jellyfin", items: cw, style: "landscape" },
    { id: "up_next", title: "Up Next", subtitle: "Next episodes", items: up, style: "landscape" },
    { id: "recently_added", title: "Recently Added", items: recent, style: "portrait" },
    { id: "movies", title: "Movies", subtitle: "Latest releases", items: movies, style: "portrait" },
    { id: "shows", title: "Shows", subtitle: "Latest releases", items: shows, style: "portrait" },
  ];
}

function marked<D extends { movies: MediaItem[]; shows: MediaItem[]; cw: MediaItem[]; next: MediaItem[] }>(d: D): D {
  return { ...d, movies: d.movies.map(demoWatched), shows: d.shows.map(demoWatched), cw: d.cw.map(demoWatched), next: d.next.map(demoWatched) };
}

/** A demo title by slug, as Continue Watching has it (resume point included) — `?demo&screen=player`. */
export function demoPlayable(slug: string): MediaItem | undefined {
  // a show plays an episode: `northern-static` (its Continue Watching episode, else S1 E1),
  // `northern-static:s2e8` (that one); `@seconds` starts there (screenshots of the end)
  const parsed = /^([a-z0-9-]+)(?::s(\d+)e(\d+))?(?:@(\d+))?$/.exec(slug);
  if (!parsed) return undefined;
  const name = parsed[1];
  const at = (m: MediaItem | undefined) => (m && parsed[4] ? { ...m, positionMs: Number(parsed[4]) * 1000 } : m);
  const hit = (l: MediaItem[]) => l.filter((m) => m.backdrop === `demo:backdrop/${name}` && m.type === "movie")[0];
  const rows = demoRows();
  const all = rows.reduce((a, r) => a.concat(r.items), [] as MediaItem[]);
  const movie = hit(rows[0].items) ?? hit(all);
  if (movie) return at(movie);
  const show = all.filter((m) => m.backdrop === `demo:backdrop/${name}` && m.type === "show")[0];
  if (!show) return undefined;
  if (parsed[2]) return at(eps(`${show.key}|${Number(parsed[2])}`)[Number(parsed[3]) - 1]);
  const cw = rows[0].items.filter((m) => m.type === "episode" && m.kind === show.kind && m.seriesId === show.id)[0];
  return at(cw ?? eps(`${show.key}|1`)[0]);
}

/**
 * Every episode of [item]'s show in demo mode (the player's episode shelf): the ones before the
 * show's Continue Watching episode count as watched, that one carries its resume point (Android's
 * DemoEpisodes does the same, so the screenshots compare).
 */
export function demoShowEpisodes(item: MediaItem): MediaItem[] {
  const show = `${item.kind}:demo-${item.kind}:${item.seriesId}`;
  const all: MediaItem[] = [];
  for (let s = 1; EPISODES[`${show}|${s}`]; s++) all.push(...eps(`${show}|${s}`));
  const cw = demoRows()[0].items.filter((m) => m.type === "episode" && m.kind === item.kind && m.seriesId === item.seriesId)[0];
  return all.map((e) => {
    if (!cw || cw.season == null || cw.episode == null || e.season == null || e.episode == null) return demoWatched(e);
    if (e.season < cw.season || (e.season === cw.season && e.episode < cw.episode)) return demoWatched({ ...e, played: true });
    return demoWatched(e.key === cw.key ? { ...e, positionMs: cw.positionMs } : e);
  });
}

/**
 * What the demo's Jellyfin knows about but doesn't have (Android DemoCatalog.missingEpisodes, the
 * same two): after "Fable & Fern"'s ten episodes one that aired five days ago and one that
 * airs in nine — always relative to today.
 */
export function demoMissing(seasonId: string): MissingEpisode[] {
  const show = demoLibrary("jellyfin").shows.filter((s) => s.poster === "demo:poster/fable-and-fern" && seasonId === `${s.id}-s1`)[0];
  if (!show) return [];
  const day = (n: number): string => { const d = new Date(); d.setDate(d.getDate() + n); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`; };
  const ep = (n: number, title: string, overview: string, premiere: string): MissingEpisode => ({
    key: `missing:${show.key}-s1-e${n}`, kind: "jellyfin", serverId: show.serverId, id: `${seasonId}-e${n}`, title, seriesTitle: show.title,
    season: 1, episode: n, overview, premiere, art: `demo:still/fable-and-fern-1-${n}`,
  });
  return [
    ep(11, "The Borrowed Ending", "A customer returns a novel with its last chapter rewritten — in both booksellers' handwriting.", day(-5)),
    ep(12, "Last Page First", "With the lease up for renewal, the shop opens for one night only, and the shelves run backwards.", day(9)),
  ];
}

/** The demo's two servers as MissingLoader asks them (only the Jellyfin one knows about missing episodes). */
export function demoMissingSources(): MissingSource[] {
  const all = (show: MediaItem): MediaItem[] => demoShowEpisodes({ ...show, seriesId: show.id });
  return [
    { kind: "plex", episodes: (show) => Promise.resolve(all(show)) },
    {
      kind: "jellyfin", episodes: (show) => Promise.resolve(all(show)),
      knownSeasons: (id) => { const n: number[] = []; for (let s = 1; EPISODES[`jellyfin:demo-jellyfin:${id}|${s}`]; s++) n.push(s); return Promise.resolve(n.map((s) => ({ id: `${id}-s${s}`, number: s, virtual: false }))); },
      missingEpisodes: (id) => Promise.resolve(demoMissing(id)),
    },
  ];
}

/** The episode after [item] in demo mode: the next in its season, else the next season's first. */
export function demoNextEpisode(item: MediaItem): MediaItem | null {
  if (item.type !== "episode" || item.season == null || item.episode == null) return null;
  const show = `${item.kind}:demo-${item.kind}:${item.seriesId}`;
  const next = eps(`${show}|${item.season}`)[item.episode] ?? eps(`${show}|${item.season + 1}`)[0];
  return next ? demoWatched(next) : null;
}

/**
 * "More like this" in demo mode (Android DemoSource.similar, the same rule): the item's server's
 * titles of the same kind sharing a genre, most shared genres first, then catalogue order.
 */
export function demoSimilar(item: MediaItem, limit: number): MediaItem[] {
  if (item.kind !== "plex" && item.kind !== "jellyfin") return [];
  const d = marked(build(item.kind, DEMO_NOW));
  const pool = item.type === "movie" ? d.movies : item.type === "show" ? d.shows : [];
  const own = pool.filter((m) => m.id === item.id)[0] ?? item;
  const genres = own.genres ?? [];
  return pool.filter((m) => m.id !== item.id)
    .map((m, i) => ({ m, i, n: (m.genres ?? []).filter((g) => genres.indexOf(g) >= 0).length }))
    .filter((x) => x.n > 0)
    .sort((a, b) => b.n - a.n || a.i - b.i)
    .slice(0, limit)
    .map((x) => x.m);
}

/** Demo extras per slug (Android DemoCatalog.EXTRAS, the same): name, kind, seconds, servers. */
const EXTRAS: Record<string, Array<[string, ExtraKind, number, string]>> = {
  "glass-orchard": [
    ["Building the Greenhouse", "behind", 744, "pj"], ["Glass and Light", "featurette", 333, "j"], ["The Letters We Cut", "deleted", 161, "p"],
    ["A Conversation in the Orchard", "interview", 487, "j"], ["Official Trailer", "trailer", 125, "pj"], ["Teaser", "trailer", 58, "j"],
  ],
  "northern-static": [["Inside the Station", "behind", 552, "pj"], ["The Missing Hour", "deleted", 200, "j"]],
};

/** What a demo server keeps with [item]; the title is allowed, so in Kids they are too. */
export function demoExtras(item: MediaItem): Extra[] {
  const slug = (item.poster ?? "").replace("demo:poster/", "");
  const list = (EXTRAS[slug] ?? []).map(([title, kind, sec], i): Extra => asExtra({
    ...item, id: `${item.id}-x${i + 1}`, key: `${item.key}-x${i + 1}`, title, overview: undefined, durationMs: sec * 1000, poster: undefined,
    thumb: `demo:still/${slug}-9-${i + 1}`, versions: undefined, alsoOn: undefined, files: undefined,
  }, kind, item)).filter((_, i) => EXTRAS[slug][i][3].indexOf(item.kind === "plex" ? "p" : "j") >= 0);
  list.forEach((e) => kidsGate()?.vouchTrailer(e.item));
  return list;
}

/**
 * Browser build, `?demo`: fictional Jellyfin `RemoteTrailers` for "Kite Season" (Jellyfin only,
 * no local trailer), so Details shows the YouTube trailer button and its shelf. Made-up video ids
 * (they don't play); a promo first, as real servers list them. Called behind BROWSER_BUILD only.
 */
export function demoRemoteTrailers(item: MediaItem): Array<{ url: string; name: string }> {
  if (item.backdrop !== "demo:backdrop/kite-season" || kidsGate()) return [];
  return [
    { url: "https://www.youtube.com/watch?v=LumenDemo01", name: "Tickets on sale now!" },
    { url: "https://www.youtube.com/watch?v=LumenDemo02", name: "Teaser Trailer" },
    { url: "https://youtu.be/LumenDemo03", name: "Official Trailer" },
    { url: "https://www.youtube.com/watch?v=LumenDemo04", name: "Final Trailer" },
    { url: "https://m.youtube.com/watch?v=LumenDemo05", name: "Behind the Kites — a featurette about building the map kite" },
  ];
}

/** `?demo`: a demo title (movie, show or episode) by id. */
export function demoTitle(kind: string, id: string): MediaItem | null {
  if (kind !== "plex" && kind !== "jellyfin") return null;
  const lib = demoLibrary(kind);
  const all = lib.movies.concat(lib.shows);
  for (const k of Object.keys(lib.episodes)) all.push(...lib.episodes[k]);
  return all.filter((m) => m.id === id)[0] ?? null;
}

/** Demo: every season's episodes of a show (or of an episode's show) — the season tabs. */
export function demoSeasons(item: MediaItem): MediaItem[] {
  const seriesId = item.type === "show" ? item.id : item.seriesId;
  let out: MediaItem[] = [];
  for (let s = 1; s <= 30; s++) {
    const eps = demoEpisodes({ ...item, type: "episode", season: s, seriesId });
    if (!eps.length && s > 1) break;
    out = out.concat(eps);
  }
  return out;
}

/** The two fictional servers ("<kind>:<serverId>"), as the favorites know them. */
export const DEMO_SERVERS: Array<[ServerKind, string]> = [["plex", "plex:demo-plex"], ["jellyfin", "jellyfin:demo-jellyfin"]];
