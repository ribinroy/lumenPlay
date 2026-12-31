/**
 * `?demo`'s request server (Android data/demo/DemoRequests.kt, the reference: spec/demo.json
 * "requests" holds both to the same titles): invented titles that aren't in the demo libraries,
 * in every state. Requests and cancels change it in memory only.
 */
import { demoTitles } from "../demoArt";
import { REQUEST_SERVER, type MediaItem, type RequestState } from "../model";
import type { RequestBackend } from "./client";
import {
  APPROVED, cancellable, DECLINED, parseRef, PENDING, refId, requestState, seasonState, titleState, type MyRequest, type RequestConnection,
  type RequestEntry, type RequestQuotas, type RequestRef, type RequestTitle,
} from "./rules";

export interface DemoRequestTitle {
  slug: string; id: string; title: string; year: number; genres: string[]; overview: string; rating: number; cert: string; minutes: number;
  seasons: number[]; available: number[];
}
const T = (slug: string, id: string, title: string, year: number, genres: string[], overview: string, rating: number, cert: string, minutes: number,
  seasons: number[] = [], available: number[] = []): DemoRequestTitle => ({ slug, id, title, year, genres, overview, rating, cert, minutes, seasons, available });

export const DEMO_REQUEST_TITLES: DemoRequestTitle[] = [
  T("glass-harbor", "movie:995001", "Glass Harbor", 2025, ["Thriller", "Drama"], "A harbor pilot guiding ships through the fog hears a distress call in her own voice, sent from a boat that won't exist until spring.", 7.8, "PG-13", 116),
  T("north-of-winter", "tv:995002", "North of Winter", 2023, ["Drama", "Mystery"], "Three generations of a ferry family keep an ice road open for a town that insists nobody lives on the other side.", 8.2, "TV-14", 51, [8, 8, 6], [1]),
  T("paper-tiger-club", "movie:995003", "The Paper Tiger Club", 2023, ["Comedy"], "Four shy accountants start a self-defence class for people who would rather apologise, and accidentally win a tournament.", 7.1, "PG", 101),
  T("night-tram", "movie:995004", "Night Tram", 2024, ["Mystery", "Drama"], "The last tram of the night gains one passenger at every stop. By the depot, the driver is the only one who paid.", 7.4, "PG-13", 97),
  T("signal-ridge", "tv:995005", "Signal Ridge", 2024, ["Sci-Fi"], "A mountain relay station starts forwarding messages between two towns that were never connected.", 7.9, "TV-14", 47, [10, 10, 8, 8]),
  T("lantern-coast", "movie:995006", "Lantern Coast", 2022, ["Adventure", "Family"], "Two cousins row from light to light along a dark coast to bring back the colour their village lost in a storm.", 7.6, "PG", 104),
  T("violet-hour", "movie:995007", "The Violet Hour", 2021, ["Romance"], "A piano tuner and a night nurse share one apartment in shifts and fall for each other's notes on the fridge.", 7.3, "PG-13", 109),
  T("harbor-nights", "tv:995008", "Harbor Nights", 2022, ["Crime", "Drama"], "A customs officer and the smuggler she never caught open a restaurant together. The old crew keeps booking tables.", 7.7, "TV-MA", 54, [6, 6]),
];
DEMO_REQUEST_TITLES.forEach((t) => { demoTitles[t.slug] = [t.title, t.year]; });

export interface DemoMade { ref: string; id: number; status: number; is4k: boolean; seasons: number[] }
export const DEMO_MADE: DemoMade[] = [
  { ref: "movie:995007", id: 101, status: DECLINED, is4k: false, seasons: [] },
  { ref: "tv:995002", id: 102, status: APPROVED, is4k: false, seasons: [1] },
  { ref: "movie:995006", id: 103, status: APPROVED, is4k: false, seasons: [] },
  { ref: "movie:995003", id: 104, status: PENDING, is4k: false, seasons: [] },
];

const USER = 7;
export const DEMO_CONNECTION: RequestConnection = {
  info: { url: "http://demo.local:5055", name: "Movie Night", version: "3.5.2", mediaServer: "JELLYFIN", mediaServerName: "Media Room", mediaLogin: true, localLogin: true, movies4k: true, series4k: false, partialRequests: true, specials: false, seerr: true },
  user: { id: USER, name: "Alex", permissions: 32 + 1024 }, // may request, also in 4K
  auth: { type: "session" },
};

const CAST: Array<[string, string]> = [["Mara Ellison", "Wren"], ["Theo Vance", "Captain Hale"], ["Ines Okafor", "Juniper"], ["Jonah Pryce", "The Keeper"], ["Lena Hart", "Odette"], ["Ravi Castell", "August"]];
const FACES = ["mara-ellison", "theo-vance", "ines-okafor", "jonah-pryce", "lena-hart", "ravi-castell"];
const wait = (ms: number) => new Promise<void>((r) => setTimeout(r, ms));

export class DemoRequests implements RequestBackend {
  readonly connection = DEMO_CONNECTION;
  private made: DemoMade[] = DEMO_MADE.slice();
  private nextId = 200;

  private own(id: string): RequestEntry[] {
    return this.made.filter((m) => m.ref === id).map((m) => ({ id: m.id, status: m.status, is4k: m.is4k, userId: USER, seasons: m.seasons }));
  }
  private state(t: DemoRequestTitle, is4k: boolean): RequestState { return titleState(!is4k && t.available.length ? 4 : null, this.own(t.id), is4k, true); }

  private item(t: DemoRequestTitle): MediaItem {
    const ref = parseRef(t.id) as RequestRef;
    return {
      key: `jellyfin:${REQUEST_SERVER}:${t.id}`, kind: "jellyfin", serverId: REQUEST_SERVER, serverName: "Requests", id: t.id, type: ref.tv ? "show" : "movie",
      title: t.title, year: t.year, overview: t.overview, providerIds: { tmdb: String(ref.tmdbId) }, durationMs: t.minutes * 60_000,
      poster: `demo:poster/${t.slug}`, backdrop: `demo:backdrop/${t.slug}`, genres: t.genres, rating: t.cert, score: t.rating,
      people: CAST.map(([name, role], i) => ({ name, role, photo: `demo:person/${FACES[(i + ref.tmdbId) % FACES.length]}` })), request: this.state(t, false),
    };
  }

  async search(query: string): Promise<MediaItem[]> {
    await wait(250);
    const q = query.trim().toLowerCase();
    return DEMO_REQUEST_TITLES.filter((t) => t.title.toLowerCase().indexOf(q) >= 0 || t.genres.some((g) => g.toLowerCase().indexOf(q) === 0)).map((t) => this.item(t));
  }
  async trending(): Promise<MediaItem[]> { return DEMO_REQUEST_TITLES.map((t) => this.item(t)); }

  async details(ref: RequestRef): Promise<RequestTitle> {
    await wait(150);
    const t = DEMO_REQUEST_TITLES.filter((x) => x.id === refId(ref))[0];
    if (!t) throw new Error("no such title");
    const own = this.own(t.id);
    const seasons = t.seasons.map((episodes, i) => ({
      number: i + 1, name: `Season ${i + 1}`, episodes, year: t.year + i,
      state: seasonState(i + 1, t.available.indexOf(i + 1) >= 0 ? 5 : null, own, false), state4k: "NONE" as RequestState,
    }));
    return { item: this.item(t), ref, state: this.state(t, false), state4k: this.state(t, true), seasons, requests: own };
  }

  async mine(): Promise<MyRequest[]> {
    return this.made.slice().sort((a, b) => b.id - a.id).map((m) => {
      const t = DEMO_REQUEST_TITLES.filter((x) => x.id === m.ref)[0];
      const state = requestState(m.status, t.available.length && m.seasons.every((n) => t.available.indexOf(n) >= 0) ? 5 : 3);
      return { id: m.id, item: { ...this.item(t), request: state }, state, is4k: m.is4k, seasons: m.seasons, cancellable: cancellable({ ...m, userId: USER }, this.connection.user) };
    });
  }
  async quotas(): Promise<RequestQuotas> { return { movies: { limit: 10, days: 7, remaining: 8 }, series: {} }; }
  async request(t: RequestTitle, seasons: number[], is4k: boolean): Promise<void> {
    await wait(500);
    this.made = this.made.concat({ ref: refId(t.ref), id: this.nextId++, status: PENDING, is4k, seasons });
  }
  async cancel(id: number): Promise<void> { this.made = this.made.filter((m) => m.id !== id); }
  async refreshed(): Promise<RequestConnection> { return this.connection; }
  async signOut(): Promise<void> { /* nothing to end */ }
}
