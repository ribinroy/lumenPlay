/** `?demo`: Identify / Fix Match on fictional servers that answer after a short wait (identify.ts). */
import { parseMatchQuery, type MatchCandidate, type MatchService } from "./api/match";
import { demoLibrary } from "./demo";
import { matchTargets } from "./matchPlan";
import type { MediaItem } from "./model";
import { sameTitle } from "./titleIdentity";

/** Every movie and show of the two demo servers. */
export function demoTitlesOfAll(): MediaItem[] {
  return (["plex", "jellyfin"] as const).map((k) => demoLibrary(k)).reduce((a, l) => a.concat(l.movies, l.shows), [] as MediaItem[]);
}

/** Demo: the same title on the other fictional server (by id, else by title + year). */
export function demoMatchTargets(own: MediaItem[]): MediaItem[] {
  const all = demoTitlesOfAll();
  const base = own.map((t) => all.filter((x) => x.key === t.key)[0] ?? t);
  return matchTargets(base.concat(all.filter((x) => base.some((b) => sameTitle(b, x)))));
}

const DEMO_ALTS: Array<[string, string]> = [
  ["midnight-atlas", "A paper-folding girl and a clockwork fox follow a star map that only appears on the darkest night of the year."],
  ["kite-season", "A grandfather and his granddaughter enter the windiest kite festival on the coast with a kite made from old maps."],
];

/** Demo candidates for [target] and [text] from [server]: the title itself first, then two near misses. */
export function demoCandidates(target: MediaItem, text: string, server: string): MatchCandidate[] {
  const q = parseMatchQuery(text);
  const slug = (target.poster ?? "").replace(/^demo:poster\//, "") || "glass-orchard";
  const name = q.title || target.title;
  const year = q.year ?? target.year;
  const ids: Record<string, string> = { imdb: q.ids.imdb ?? "tt9000101", tmdb: q.ids.tmdb ?? "990101" };
  const at = (n: number) => (year ? { year: year + n } : {});
  return [
    { server, name, ...at(0), overview: target.overview, poster: `demo:poster/${slug}`, ids, source: "TheMovieDb", ref: "demo:1" },
    { server, name: `${name}: Director's Cut`, ...at(1), overview: DEMO_ALTS[0][1], poster: `demo:poster/${DEMO_ALTS[0][0]}`, ids: { tmdb: "990102" }, source: "TheMovieDb", ref: "demo:2" },
    { server, name: `The ${name.replace(/^The /, "")} Story`, ...at(-3), overview: DEMO_ALTS[1][1], poster: `demo:poster/${DEMO_ALTS[1][0]}`, ids: { imdb: "tt9000103" }, source: "The Open Movie Database", ref: "demo:3" },
  ];
}

function demoService(kind: "plex" | "jellyfin"): MatchService {
  const wait = <T>(v: T) => new Promise<T>((r) => setTimeout(() => r(v), 350));
  const server = `${kind}:demo-${kind}`;
  return {
    kind, server, serverName: kind === "plex" ? "Home Server" : "Media Room",
    canEdit: () => Promise.resolve(true),
    search: (t, q) => wait(demoCandidates(t, q.title ? (q.year ? `${q.title} (${q.year})` : q.title) : q.ids.imdb ?? q.ids.tmdb ?? q.ids.tvdb ?? "", server)),
    apply: () => wait(undefined),
    refresh: () => wait(undefined),
    unmatch: () => wait(undefined),
  };
}

export const DEMO_MATCH_SERVICES = [demoService("plex"), demoService("jellyfin")];
