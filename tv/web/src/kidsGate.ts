/**
 * THE Kids choke point (core KidsGate.kt + KidsLibrarySource.kt): while Kids is active App.apis()
 * hands out every server API wrapped by [guardApi], so whatever a screen asks for, only titles
 * the filter allows come back. The wrapper answers a method it doesn't know with a failure: one
 * added to an API later shows nothing in Kids until it is listed here. The demo's titles pass
 * the same [KidsGate] in demo.ts; [KidsGate.title] / [KidsGate.allows] are the last-line checks
 * where Details, the player, trailers, casting and theme music open.
 */
import { BROWSER_OR_TEST } from "./buildTarget";
import type { BrowseSort, Library, Page } from "./browse";
import type { Extra } from "./extras";
import { filterAllows, inheritsRating, KIDS_COPY, minAge, type KidsFilter } from "./kids";
import type { Api, WatchlistEntry } from "./library";
import { REQUEST_SERVER, type MediaItem } from "./model";
import type { SearchHits } from "./search";

/** A title Kids doesn't show was asked for. */
export class KidsBlockedError extends Error {
  readonly kidsBlocked = true;
  constructor() { super(KIDS_COPY.BLOCKED); }
}
export const isKidsBlocked = (e: unknown): boolean => !!e && (e as KidsBlockedError).kidsBlocked === true;

type ShowOf = (id: string) => Promise<MediaItem | null>;
const PARALLEL = 4;
const showKey = (i: MediaItem, id: string): string => `${i.kind}:${i.serverId}:${id}`;

/** [f] over [list], [PARALLEL] at a time. */
async function each<T>(list: T[], f: (x: T) => Promise<unknown>): Promise<void> {
  let i = 0;
  const run = async (): Promise<void> => { while (i < list.length) await f(list[i++]); };
  await Promise.all(list.slice(0, PARALLEL).map(run));
}

export class KidsGate {
  /** Shows' ratings: episodes and seasons without their own inherit them ("" = the show has none). */
  private shows = new Map<string, string>();
  /** Trailers of allowed titles (a trailer is its own unrated item on the servers). */
  private trailers = new Set<string>();
  /** Collection key → has at least one allowed title. */
  readonly collections = new Map<string, boolean>();

  constructor(readonly filter: KidsFilter) {}

  /** [items] that may be shown, an inherited rating written into the item. A show that can't be read = unrated. */
  async allowed(items: MediaItem[], show: ShowOf): Promise<MediaItem[]> {
    await this.learn(items.filter((i) => inheritsRating(i) && !!i.seriesId).map((i) => [showKey(i, i.seriesId as string), i.seriesId as string]), show);
    return items.map((i) => this.inherit(i)).filter((i) => this.allows(i)).map(clean);
  }

  /** Show cards folded from a new episode carry THAT rating: replaced by the show's own. */
  async withShowRatings(items: MediaItem[], show: ShowOf): Promise<MediaItem[]> {
    await this.learn(items.filter((i) => i.type === "show").map((i) => [i.key, i.id]), show);
    return items.map((i) => (i.type === "show" ? { ...i, rating: this.shows.get(i.key) || undefined } : i));
  }

  private async learn(shows: Array<[string, string]>, show: ShowOf): Promise<void> {
    const seen: Record<string, true> = {};
    await each(shows.filter(([k]) => !this.shows.has(k) && !seen[k] && (seen[k] = true)), async ([k, id]) => {
      const s = await show(id).catch(() => null);
      if (s && s.type === "show") this.shows.set(k, s.rating ?? "");
    });
  }

  private inherit(i: MediaItem): MediaItem {
    const r = inheritsRating(i) && i.seriesId ? this.shows.get(showKey(i, i.seriesId)) : undefined;
    return r ? { ...i, rating: r } : i;
  }

  /** The last-line check, without any lookup. */
  allows(i: MediaItem): boolean {
    // a channel shows whatever comes next: no Live TV in Kids (live/store.ts liveTvBlocked)
    if (i.type === "channel") return false;
    if (i.serverId === REQUEST_SERVER) return false; // whatever its rating: Kids has no requests
    if (this.trailers.has(i.key)) return true;
    // a collection has no say of its own: [guardApi] looks inside; a known rating still counts
    if (i.type === "collection") return this.collections.get(i.key) === true && (minAge(i.rating) ?? 0) <= this.filter.maxAge;
    return filterAllows(this.filter, this.inherit(i).rating);
  }

  /** A merged title with only the copies that may be shown; null = none. */
  title(t: MediaItem): MediaItem | null {
    const all = t.versions && t.versions.length ? t.versions : [t];
    const ok = all.filter((v) => this.allows(v));
    if (ok.length === all.length && this.allows(t)) return t;
    if (!ok.length) return null;
    const first = this.allows(t) ? t : ok[0];
    return { ...first, versions: ok.length > 1 ? ok : undefined, alsoOn: ok.map((v) => v.kind).filter((k) => k !== first.kind) };
  }

  vouchTrailer(trailer: MediaItem): void { this.trailers.add(trailer.key); }
}

/** YouTube trailers open outside the filter (YouTube suggests more): not offered in Kids. */
const clean = (i: MediaItem): MediaItem => (BROWSER_OR_TEST && i.youtubeTrailers ? { ...i, youtubeTrailers: undefined } : i);

// ── the wrapped server API ───────────────────────────────────────────────────────────────

/** No titles in these answers (or only what plays an item already let through). */
const PASS = ["kind", "cfg", "id", "accountToken", "libraries", "genres", "genreMap", "seasons", "ultraBlur", "findPeople", "personDetails",
  "playbackExtras", "thumbSource", "subtitleUrl", "stopTranscode", "report", "remoteSubtitles", "downloadRemoteSubtitle", "subtitleStreams",
  "subtitleHeaders", "image", "setPlayed", "setFavorite", "setWatchlisted"];
/** Lists of titles: argument index of a limit to raise (more is asked for, the answer is cut back) or -1. */
const LISTS: Record<string, number> = {
  watchedTitles: -1, onDeck: 0, resume: 0, nextUp: 0, children: -1, episodes: -1, shelfEpisodes: -1, similar: 1, personTitles: -1,
  byGuids: -1, byAnyProviderIds: -1, byTitle: -1, files: -1, following: -1, favorites: -1, favourites: -1, movies: 0, collectionItems: -1, boxSetItems: -1,
};
/** The most rows asked of a server at once. */
const MAX_ASK = 200;
const PULL_PAGE = 120;
/** A Home row stops filling up after this. */
const ROW_BUDGET_MS = 8_000;

type Fn = (...a: unknown[]) => unknown;

export function guardApi<A extends Api>(api: A, gate: KidsGate, clock: () => number = Date.now): A {
  const raw = api as unknown as Record<string, Fn>;
  const show: ShowOf = (id) => raw.item(id) as Promise<MediaItem | null>;
  const ok = (items: MediaItem[]) => gate.allowed(items, show);
  const one = async (i: MediaItem | null): Promise<MediaItem | null> => (i ? (await ok([i]))[0] ?? null : null);
  const call = <T>(name: string, ...args: unknown[]): Promise<T> => raw[name].apply(api, args) as Promise<T>;

  /** Pages on until [limit] allowed titles, the library's end or the time for a row is up. */
  async function pull(limit: number, page: (start: number, size: number) => Promise<Page>): Promise<MediaItem[]> {
    const out: MediaItem[] = [];
    const until = clock() + ROW_BUDGET_MS;
    for (let start = 0; ;) {
      let p: Page;
      try { p = await page(start, PULL_PAGE); } catch (e) { if (start === 0) throw e; break; }
      out.push(...await ok(p.items));
      const scanned = p.scanned ?? p.items.length;
      start += scanned;
      if (out.length >= limit || scanned <= 0 || start >= p.total || clock() >= until) break;
    }
    return out.slice(0, limit);
  }

  async function hasAllowed(c: MediaItem): Promise<boolean> {
    const known = gate.collections.get(c.key);
    if (known !== undefined) return known;
    try {
      let items: MediaItem[];
      if (api.kind === "plex") items = await call<MediaItem[]>("collectionItems", c.id);
      else { items = await call<MediaItem[]>("boxSetItems", c.id); if (!items.length) items = await call<MediaItem[]>("boxSetItems", c.id, true); }
      const yes = (await ok(items)).length > 0;
      gate.collections.set(c.key, yes);
      return yes;
    } catch { return false; }
  }
  async function collections(all: MediaItem[]): Promise<MediaItem[]> {
    const out: MediaItem[] = [];
    const until = clock() + ROW_BUDGET_MS;
    for (let i = 0; i < all.length && out.length < 30 && clock() < until; i += PARALLEL) {
      const some = all.slice(i, i + PARALLEL);
      await Promise.all(some.map(hasAllowed));
      out.push(...some.filter((c) => gate.allows(c)));
    }
    return out;
  }
  async function recent(name: string, limit: number): Promise<MediaItem[]> {
    const all = await call<MediaItem[]>(name, Math.min(MAX_ASK, limit * 5));
    const out: MediaItem[] = [];
    for (let i = 0; i < all.length && out.length < limit; i += limit) out.push(...await ok(await gate.withShowRatings(all.slice(i, i + limit), show)));
    return out.slice(0, limit);
  }

  const own: Record<string, Fn> = {
    async item(id) {
      const i = await call<MediaItem | null>("item", id);
      if (!i) return null;
      const got = i.type !== "collection" ? await one(i) : await hasAllowed(i) && gate.allows(i) ? i : null;
      if (!got) throw new KidsBlockedError();
      return got;
    },
    async trailer(item) {
      if (!await one(item as MediaItem)) return null;
      const t = await call<MediaItem | null>("trailer", item);
      if (t) gate.vouchTrailer(t);
      return t;
    },
    // an allowed title's extras (unrated on the servers) may be shown and played, like its trailer
    async extras(item) {
      if (!await one(item as MediaItem)) return [];
      const list = await call<Extra[]>("extras", item);
      list.forEach((e) => gate.vouchTrailer(e.item));
      return list;
    },
    firstEpisode: async (s) => { const eps = await ok(await call<MediaItem[]>("episodes", s)); return eps.filter((e) => !e.played)[0] ?? eps[0] ?? null; },
    nextEpisode: async (...a) => one(await call<MediaItem | null>("nextEpisode", ...a)),
    recentlyAdded: (n) => recent("recentlyAdded", (n as number) || 30),
    latest: (n) => recent("latest", (n as number) || 30),
    // Home's library / genre rows (grids use browse)
    async libraryItems(section, start, size, sort, filters) {
      const items = await pull(size as number, (s, n) => call<Page>("libraryItems", section, (start as number) + s, n, sort, filters));
      return { items, total: items.length };
    },
    libraryRow(lib, sortBy, limit, genre) {
      const sort: BrowseSort = String(sortBy).indexOf("PremiereDate") === 0 ? "year" : "added";
      return pull((limit as number) || 30, (s, n) => call<Page>("browse", lib as Library, sort, (genre as string | undefined) ?? null, s, n));
    },
    /** scanned / total stay the server's, so a page with nothing left moves on instead of looking like the end. */
    async browse(...a) {
      const p = await call<Page>("browse", ...a);
      return { items: await ok(p.items), total: p.total, scanned: p.scanned ?? p.items.length };
    },
    /** Asks for more at once: most may go. scanned / total stay the server's. */
    async randomItems(lib, size, start) {
      const p = await call<Page>("randomItems", lib, Math.max(MAX_ASK, size as number), start);
      return { items: await ok(p.items), total: p.total, scanned: p.scanned ?? p.items.length };
    },
    async search(q, limit) {
      const n = (limit as number) || 20;
      const h = await call<SearchHits>("search", q, Math.min(100, n * 3));
      return { items: (await ok(h.items)).slice(0, n * 2), people: h.people.slice(0, n) };
    },
    // no rating to go by and nothing to play: Kids has no missing episodes or seasons
    missingEpisodes: async () => [],
    knownSeasons: async () => [],
    collections: async (...a) => collections(await call<MediaItem[]>("collections", ...a)),
    boxSets: async (...a) => collections(await call<MediaItem[]>("boxSets", ...a)),
    watchlist: async (...a) => (await call<WatchlistEntry[]>("watchlist", ...a)).filter((e) => gate.allows(e.item)),
    directUrl: (i) => { if (!gate.allows(i as MediaItem)) throw new KidsBlockedError(); return raw.directUrl.call(api, i); },
    hlsUrl: (...a) => { if (!gate.allows(a[0] as MediaItem)) throw new KidsBlockedError(); return raw.hlsUrl.apply(api, a); },
  };
  for (const name of Object.keys(LISTS)) {
    own[name] = async (...a) => {
      const at = LISTS[name];
      const want = at >= 0 && typeof a[at] === "number" ? (a[at] as number) : 0;
      if (want) a[at] = Math.min(MAX_ASK, want * 3);
      const got = await ok(await call<MediaItem[]>(name, ...a));
      return want ? got.slice(0, want) : got;
    };
  }

  return new Proxy(api, {
    get(target, prop) {
      const v = (target as unknown as Record<PropertyKey, unknown>)[prop as string];
      if (typeof prop !== "string") return v;
      if (typeof v !== "function") return PASS.indexOf(prop) >= 0 ? v : undefined;
      if (prop === "constructor") return v;
      if (Object.prototype.hasOwnProperty.call(own, prop)) return own[prop];
      if (PASS.indexOf(prop) >= 0) return (v as Fn).bind(target);
      return () => Promise.reject(new KidsBlockedError());
    },
  });
}

/** Tests: every method of an API has a rule here. */
export function guardedMethods(): string[] {
  return PASS.concat(Object.keys(LISTS), ["item", "trailer", "extras", "firstEpisode", "nextEpisode", "recentlyAdded", "latest", "libraryItems", "libraryRow", "browse", "randomItems", "search", "collections", "boxSets", "watchlist", "directUrl", "hlsUrl", "missingEpisodes", "knownSeasons"]);
}
