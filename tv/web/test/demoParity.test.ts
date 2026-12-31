/**
 * Demo parity with Android: `spec/demo.json` is exported from Android's demo library
 * (app DemoSpecExportTest — Android's DemoCatalog / DemoSource are the reference). The web demo
 * (src/demo.ts) must have the same servers, titles per server in the same order (ids, provider
 * ids, year, runtime, seasons, genres, rating, logo, days since added), the same Continue
 * Watching resume points, Up Next and favorites in the same order — so web and Android demo
 * screenshots compare one to one.
 */
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { demoFavorites, demoLibrary } from "../src/demo";
import type { MediaItem } from "../src/model";
import { DEMO_MADE, DEMO_REQUEST_TITLES, type DemoMade, type DemoRequestTitle } from "../src/requests/demo";

interface SpecTitle {
  id: string; title: string; year: number; minutes?: number; seasons?: number[]; imdb: string; tmdb: string;
  genres: string[]; cert: string; logo: boolean; addedDaysAgo: number;
}
interface SpecWatching { id: string; title: string; season?: number; episode?: number; resumeMs: number; hoursAgo?: number }
interface SpecServer {
  kind: "plex" | "jellyfin"; id: string; name: string;
  movies: SpecTitle[]; shows: SpecTitle[]; continueWatching: SpecWatching[]; upNext: SpecWatching[]; favorites: string[];
}

const spec: { servers: SpecServer[]; requests: { titles: DemoRequestTitle[]; made: DemoMade[] } } = JSON.parse(readFileSync(join(process.cwd(), "..", "..", "spec", "demo.json"), "utf8"));

const DAY = 86_400_000;
const HOUR = 3_600_000;
const NOW = 1_800_000_000_000;

function title(i: MediaItem, seasons: number[] | undefined): SpecTitle {
  const out: SpecTitle = {
    id: i.id, title: i.title, year: i.year as number, imdb: i.providerIds.imdb as string, tmdb: i.providerIds.tmdb as string,
    genres: i.genres ?? [], cert: i.rating as string, logo: !!i.logo, addedDaysAgo: Math.floor((NOW - (i.addedAt ?? 0)) / DAY),
  };
  if (seasons) out.seasons = seasons; else out.minutes = Math.floor((i.durationMs ?? 0) / 60_000);
  return out;
}

function watching(i: MediaItem): SpecWatching {
  // key order as in the JSON (toEqual ignores it; kept for readable diffs)
  const out = { id: i.id, title: i.seriesTitle ?? i.title } as SpecWatching;
  if (i.season != null) { out.season = i.season; out.episode = i.episode; }
  out.resumeMs = i.positionMs ?? 0;
  if (i.lastPlayedAt != null) out.hoursAgo = Math.floor((NOW - i.lastPlayedAt) / HOUR);
  return out;
}

describe("web demo = Android demo (spec/demo.json)", () => {
  it("has the same two servers", () => {
    expect(spec.servers.map((s) => s.kind)).toEqual(["plex", "jellyfin"]);
  });

  for (const s of spec.servers) {
    describe(s.kind, () => {
      const d = demoLibrary(s.kind, NOW);

      it("is the same server", () => {
        const items = d.movies.concat(d.shows);
        expect(items.every((i) => i.serverId === s.id && i.serverName === s.name)).toBe(true);
      });

      it("has the same movies, in the same order", () => {
        expect(d.movies.map((m) => title(m, undefined))).toEqual(s.movies);
      });

      it("has the same shows and seasons, in the same order", () => {
        const seasonsOf = (sh: MediaItem): number[] => {
          const slug = (sh.poster ?? "").replace("demo:poster/", "");
          const out: number[] = [];
          for (let n = 1; d.episodes[`${slug}-${n}`]; n++) out.push(d.episodes[`${slug}-${n}`].length);
          return out;
        };
        expect(d.shows.map((sh) => title(sh, seasonsOf(sh)))).toEqual(s.shows);
      });

      it("has the same Continue Watching (resume points, last played)", () => {
        expect(d.cw.map(watching)).toEqual(s.continueWatching);
      });

      it("has the same Up Next", () => {
        expect(d.next.map(watching)).toEqual(s.upNext);
      });

      it("has the same favorites, in the order the server lists them", () => {
        expect(demoFavorites(s.kind).map((f) => f.id)).toEqual(s.favorites);
      });
    });
  }
});

it("the demo request server has Android's titles and requests", () => {
  expect(DEMO_REQUEST_TITLES).toEqual(spec.requests.titles);
  expect(DEMO_MADE).toEqual(spec.requests.made);
});
