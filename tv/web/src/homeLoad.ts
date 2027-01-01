/**
 * Home's rows from the signed-in servers, as the Android HomeRepository loads them: only the
 * enabled rows are fetched, every server in parallel, and a server that fails just contributes
 * nothing. Home loads AS YOU GO (a [LoadGate], homeLoadWindow.ts): Continue Watching / Up Next,
 * then the rows on screen + 2 from the focused row down, following focus, one row at a time with
 * the next one prefetched; the rest once input has rested. Without a gate (the screensaver) a
 * few rows are in flight at a time and each row is published as soon as it and the rows above
 * it are in. Continue Watching and Up Next share one call per server; the library list (for
 * Movies / Shows, Collections, library and genre rows) starts at once alongside it.
 *
 * [HomeSource] is one server, shaped for Home (GETs only): adapters for
 * the Plex and Jellyfin / Emby APIs here, the demo servers in demoHome.ts.
 */
import { serverMarksVisible } from "./serverMarks";
import { onServersChanged, serversEpoch } from "./libraryEvents";
import { isKindSignedOut } from "./serverAuth";
import { failed, HOME_CALL_TIMEOUT_MS, offlineKinds, onlineItems, reachable } from "./serverOffline";
import { JellyfinApi, type NextUpOptions } from "./api/jellyfin";
import { plexTypeFilter, type PlexApi } from "./api/plex";
import type { App } from "./app";
import type { Library, Page } from "./browse";
import { demoSources } from "./demoHome";
import { LiveTvApi } from "./live/api";
import { channelItem } from "./live/guide";
import { onNowChannels } from "./live/store";
import { genreName, isGenreKey, isLibraryKey, K, libraryKey } from "./homeRows";
import {
  collectionTitles, interleave, mergeByRelease, mergeCollections, mergeContinue, mergeInOrder, mergeRecent, mergeUpNext,
  mergeWatchlist, ROW_LIMIT, watchedAnywhere, type Api, type Row, type WatchlistEntry,
} from "./library";
import { kidsTag } from "./kidsState";
import { profileSuffix } from "./profileScope";
import { KIND_LABEL, rowSubtitle, serverKey, type MediaItem, type ServerKind } from "./model";
import { getBool, getNum, P } from "./prefs";
import { favoritesOn, type Settings } from "./store";
import { nextRow, type WindowRow } from "./homeLoadWindow";

/** In-progress items and the next episodes to watch, from one server. */
export interface Watching { cw: MediaItem[]; next: MediaItem[] }

export interface HomeSource {
  readonly kind: ServerKind;
  readonly serverId: string;
  libraries(): Promise<Library[]>;
  watching(o: NextUpOptions): Promise<Watching>;
  recentlyAdded(): Promise<MediaItem[]>;
  /** A library's newest titles: "added" (library rows) or "release" (Movies / Shows). */
  libraryItems(lib: Library, sort: "added" | "release", limit: number): Promise<MediaItem[]>;
  /**
   * The screensaver's backdrops: [size] titles of [lib] the server picks at random, each call
   * others (`total` = all it picks from), with few fields. [start]: a random offset for a server
   * whose random order isn't certain (Plex).
   */
  randomItems(lib: Library, size: number, start: number): Promise<Page>;
  genres(lib: Library): Promise<string[]>;
  /** Newest-added titles of [genre] in [lib]. */
  genreItems(lib: Library, genre: string, limit: number): Promise<MediaItem[]>;
  collections(libs: Library[]): Promise<MediaItem[]>;
  collectionItems(collection: MediaItem): Promise<MediaItem[]>;
  favourites(): Promise<MediaItem[]>;
  /** plex.tv Watchlist (Plex only; a failure never counts against the server). */
  watchlist(): Promise<WatchlistEntry[]>;
  /** The channels with what they show now, favourites first (none without Live TV). */
  onNow(): Promise<MediaItem[]>;
  /** This server's titles matching the Watchlist entries. */
  matchWatchlist(entries: WatchlistEntry[]): Promise<MediaItem[]>;
}

/** What a lazy Home load follows (Android HomeLoadGate): focus, the rows on screen, input. */
export interface LoadGate {
  /** The focused row's key (null / not a row = the top). */
  focus(): string | null;
  /** Rows on screen at once, the focused one included. */
  visible(): number;
  /** No input for homeLoadWindow IDLE_MS. */
  idle(): boolean;
  /** Resolves when focus moves or input has rested (the window may want another row then). */
  changed(): Promise<void>;
  /** The screen is gone: stop (resolves with the rows so far, not done). */
  cancelled?(): boolean;
}

/** Android RequestRowSource. */
export interface RequestRows { name: string; trending(): Promise<MediaItem[]>; mineRow(): Promise<MediaItem[]> }

export interface LoadOptions {
  nextUp: NextUpOptions; watchedAnywhere: boolean;
  /** rows in flight at once (without a [gate]) */
  ahead?: number;
  /** Load as you go (homeLoadWindow.ts); without it every row loads now. */
  gate?: LoadGate;
  /** The rows on screen (cache / last load): kept until their refresh lands. */
  previous?: Row[];
  /** Rows still skeletons when the last load stopped (skeletons again). */
  unknown?: string[];
  /** The connected request server (src/requests/hub.ts): its two rows. */
  requests?: RequestRows;
}

/** A step of a lazy load: rows still skeletons, and whether the screen's rows are in. */
export interface LoadStep { pending: string[]; settled: boolean }

/** Settings → Home's Up Next options + "watched anywhere", as the loader takes them. */
export function loadOptions(s: Settings): LoadOptions {
  return { nextUp: { maxDays: getNum(s, P.NEXT_UP_DAYS), rewatching: getBool(s, P.NEXT_UP_REWATCH) }, watchedAnywhere: getBool(s, P.WATCHED_ANYWHERE) };
}

/** The servers [items]' copies are on (a row subtitle's input). */
function kindsOf(items: MediaItem[]): ServerKind[] {
  const kinds: ServerKind[] = [];
  for (const t of items) for (const v of t.versions ?? [t]) if (kinds.indexOf(v.kind) < 0) kinds.push(v.kind);
  return kinds;
}
const ownsLib = (s: HomeSource, l: Library) => l.kind === s.kind && l.serverId === s.serverId;

/**
 * Load [keys] (enabled rows, in order) from [sources]. [onStep] gets the rows so far after each
 * row lands (empty rows left out), `done` on the last. Resolves with the final rows. With a
 * [LoadOptions.gate] the rows include [LoadOptions.previous]' rows not refreshed yet, and
 * [LoadStep.pending] lists the rows to draw as skeletons (not loaded, nothing to show: every
 * row with no previous rows, else the [LoadOptions.unknown] ones).
 */
export async function loadHome(sources: HomeSource[], keys: string[], opts: LoadOptions, onStep?: (rows: Row[], done: boolean, step?: LoadStep) => void): Promise<Row[]> {
  // Continue Watching / Up Next need no library list: their shared call starts now
  const wantWatching = keys.indexOf(K.CONTINUE) >= 0 || keys.indexOf(K.UP_NEXT) >= 0;
  const watching = wantWatching ? Promise.all(sources.map((s) => s.watching(opts.nextUp).catch(() => ({ cw: [], next: [] } as Watching)))) : null;
  // always asked, whatever rows are on (Android HomeRepository): it is how a server is found
  // offline / back (trackFailures), and which servers answered ([live]) names the rows
  const libs = librariesOf(sources);
  // one server connected: no "Jellyfin" row subtitles (every title is evidently from it; ServerMarks)
  // (only the servers that could list their libraries count: an offline one's titles are left out)
  const naming = libs.then(({ live }) => {
    const named = serverMarksVisible(live.map((s) => s.kind));
    return { named, labels: named ? live.map((s) => KIND_LABEL[s.kind]).filter((l, i, a) => a.indexOf(l) === i) : [] };
  });

  /** Each server's titles in progress (feeds Continue Watching and leads Up Next). */
  const inProgressOf = (w: Watching[]) => w.map((x) => x.cw);
  async function perLive<T>(f: (s: HomeSource, libraries: Library[]) => Promise<T[]>): Promise<T[][]> {
    const { live, libraries } = await libs;
    return Promise.all(live.map((s) => f(s, libraries.filter((l) => ownsLib(s, l))).catch(() => [] as T[])));
  }
  const row = (id: string, title: string, subtitle: string | undefined, items: MediaItem[], landscape = false): Row | null =>
    items.length ? { id, title, subtitle, items, style: landscape ? "landscape" : "portrait" } : null;

  async function loadRow(key: string): Promise<Row | null> {
    switch (key) {
      case K.CONTINUE: { const w = await watching!; return row(key, "Continue Watching", (await naming).labels.join(" + ") || undefined, mergeContinue(inProgressOf(w)), true); }
      case K.UP_NEXT: { const w = await watching!; return row(key, "Up Next", "Next episodes", mergeUpNext(w.map((x) => x.next), inProgressOf(w)), true); }
      case K.RECENT: return row(key, "Recently Added", undefined, mergeRecent(await Promise.all(sources.map((s) => s.recentlyAdded().catch(() => [])))));
      case K.MOVIES: case K.SHOWS: {
        const type = key === K.MOVIES ? "movies" : "shows";
        const lists = await perLive((s, ls) => Promise.all(ls.filter((l) => l.type === type).map((l) => s.libraryItems(l, "release", ROW_LIMIT).catch(() => [])))
          .then((x) => ([] as MediaItem[]).concat(...x)));
        return row(key, key === K.MOVIES ? "Movies" : "Shows", "Latest releases", mergeByRelease(lists));
      }
      case K.COLLECTIONS: {
        const items = mergeCollections(await perLive((s, ls) => s.collections(ls)));
        // only the servers that actually have collections
        return row(key, "Collections", rowSubtitle(kindsOf(items), (await naming).named), items);
      }
      case K.FAVOURITES: {
        const items = mergeInOrder(interleave(await Promise.all(sources.map((s) => s.favourites().catch(() => [])))));
        // the servers the favorites come from
        return row(key, "Favorites", rowSubtitle(kindsOf(items), (await naming).named), items);
      }
      case K.ON_NOW: {
        // each server's channels stay together, in their own order
        const lists = await Promise.all(sources.map((s) => s.onNow().catch(() => [])));
        return row(key, "On now", "Live TV", ([] as MediaItem[]).concat(...lists).slice(0, ROW_LIMIT), true);
      }
      // (the request server being down marks no media server as failed)
      case K.REQUESTS_TRENDING: return opts.requests ? row(key, "Trending", `From ${opts.requests.name}`, (await opts.requests.trending()).slice(0, ROW_LIMIT)) : null;
      case K.REQUESTS_MINE: return opts.requests ? row(key, "My requests", opts.requests.name, (await opts.requests.mineRow()).slice(0, ROW_LIMIT)) : null;
      case K.WATCHLIST: {
        const entries: WatchlistEntry[] = [];
        for (const list of await Promise.all(sources.map((s) => s.watchlist().catch(() => [])))) {
          for (const e of list) if (!entries.some((x) => x.item.key === e.item.key)) entries.push(e);
        }
        if (!entries.length) return null;
        const head = entries.slice(0, ROW_LIMIT);
        const matched = await Promise.all(sources.map((s) => s.matchWatchlist(head).catch(() => [])));
        return row(key, "Watchlist", (await naming).named ? "Plex" : undefined, mergeWatchlist(head, matched));
      }
    }
    if (isGenreKey(key)) {
      const name = genreName(key) ?? "";
      // every movie + show library on every server, newest added first
      const lists = await perLive((s, ls) => Promise.all(ls.filter((l) => l.type !== "other").map((l) => s.genreItems(l, name, ROW_LIMIT).catch(() => [])))
        .then((x) => ([] as MediaItem[]).concat(...x)));
      return row(key, name, "Genre", mergeRecent([([] as MediaItem[]).concat(...lists)]));
    }
    if (isLibraryKey(key)) {
      const { live, libraries } = await libs;
      const lib = libraries.filter((l) => libraryKey(l) === key)[0];
      const src = lib ? live.filter((s) => ownsLib(s, lib))[0] : undefined;
      if (!lib || !src) return null;
      return row(key, lib.title, (await naming).named ? KIND_LABEL[lib.kind] : undefined, mergeInOrder(await src.libraryItems(lib, "added", ROW_LIMIT).catch(() => [])));
    }
    return null;
  }

  if (opts.gate) {
    // undefined = nobody answered (every server down, or the row failed): the old row stays
    return loadAsYouGo(keys, opts, opts.gate, async (k) => {
      const { live } = await libs;
      return sources.length && !live.length ? undefined : loadRow(k).catch(() => undefined);
    }, onStep);
  }

  const results: Array<Row | null> = [];
  const pending: Array<Promise<void>> = [];
  const ahead = Math.max(1, opts.ahead ?? 3);
  const start = (i: number) => { pending[i] = loadRow(keys[i]).catch(() => null).then((r) => { results[i] = r; }); };
  for (let i = 0; i < Math.min(ahead, keys.length); i++) start(i);
  let rows: Row[] = [];
  /** The rows down to [upTo] (later rows that landed early wait for the ones above them). */
  const publish = (upTo: number, done: boolean) => {
    rows = results.slice(0, upTo + 1).filter((r): r is Row => !!r);
    if (opts.watchedAnywhere) rows = watchedAnywhere(rows);
    if (onStep) onStep(rows, done);
  };
  for (let i = 0; i < keys.length; i++) {
    await pending[i];
    if (i + ahead < keys.length) start(i + ahead);
    publish(i, i === keys.length - 1);
  }
  if (!keys.length) publish(-1, true);
  return rows;
}

/**
 * The lazy load (Android HomeRepository.loadProgressively with a gate): the row [nextRow] picks,
 * one at a time, the following one prefetched while this one is published; waits on
 * [LoadGate.changed] when nothing is due until every row is in.
 */
async function loadAsYouGo(keys: string[], opts: LoadOptions, gate: LoadGate, fetchRow: (key: string) => Promise<Row | null | undefined>,
  onStep?: (rows: Row[], done: boolean, step?: LoadStep) => void): Promise<Row[]> {
  const prev: Record<string, Row> = {};
  const unknown = opts.unknown ?? [];
  for (const r of opts.previous ?? []) if (unknown.indexOf(r.id) < 0) prev[r.id] = r;
  const placeholders = !Object.keys(prev).length;
  const resolved: Record<string, Row | null> = {};
  const has = (k: string) => Object.prototype.hasOwnProperty.call(resolved, k);
  const inFlight: Record<string, Promise<Row | null | undefined>> = {};
  const state = (): Record<string, WindowRow> => {
    const m: Record<string, WindowRow> = {};
    for (const k of keys) m[k] = has(k) ? (resolved[k] ? "filled" : "empty") : prev[k] ? "stale" : "unknown";
    return m;
  };
  const windowNext = () => nextRow(keys, state(), gate.focus(), gate.visible(), false);
  const anyNext = (): string | null => windowNext() ?? (gate.idle() ? keys.filter((k) => !has(k))[0] ?? null : null);
  let rows: Row[] = [];
  let settled = false;
  const publish = (done: boolean) => {
    const out: Row[] = [];
    const pending: string[] = [];
    for (const k of keys) {
      const r = has(k) ? resolved[k] : prev[k];
      if (r) out.push(r);
      else if (!has(k) && (placeholders || unknown.indexOf(k) >= 0)) pending.push(k);
    }
    rows = opts.watchedAnywhere ? watchedAnywhere(out) : out;
    if (onStep) onStep(rows, done, { pending, settled });
  };
  publish(false);
  for (;;) {
    if (gate.cancelled && gate.cancelled()) return rows;
    const key = anyNext();
    if (key === null) {
      if (keys.every(has)) break;
      // the screen's rows are in: say so once, then wait for focus to move / input to rest
      if (!settled) { settled = true; publish(false); }
      await gate.changed();
      continue;
    }
    const got = await (inFlight[key] ?? fetchRow(key));
    delete inFlight[key];
    // (a row nobody could load keeps what was on screen: Android's !ok → old)
    resolved[key] = got === undefined ? prev[key] ?? null : got;
    // prefetch the following row's data while this one is drawn
    const n = anyNext();
    if (n !== null && !inFlight[n]) inFlight[n] = fetchRow(n);
    publish(false);
  }
  publish(true);
  return rows;
}

// ── libraries (shared with Settings → Home screen, which lists a row per library) ─────────

let libCache: { sig: string; libraries: Library[] } | null = null;
const sigOf = (sources: HomeSource[]) => sources.map((s) => `${s.kind}:${s.serverId}`).join(",");
// another user on the same server sees other libraries: loaded again after a sign-in change
onServersChanged(() => { libCache = null; });

/** Every source's libraries; [live] = the sources that answered (a server that can't list them is down). */
async function librariesOf(sources: HomeSource[]): Promise<{ live: HomeSource[]; libraries: Library[] }> {
  const asked = serversEpoch();
  const res = await Promise.all(sources.map((s) => s.libraries().then((l) => l, () => null)));
  const live = sources.filter((_, i) => res[i] !== null);
  const libraries = ([] as Library[]).concat(...res.map((l) => l ?? []));
  if (live.length === sources.length && asked === serversEpoch()) libCache = { sig: sigOf(sources), libraries };
  return { live, libraries };
}

/** The libraries last loaded for these sources (null = not loaded yet). */
export function knownLibraries(sources: HomeSource[]): Library[] | null {
  return libCache && libCache.sig === sigOf(sources) ? libCache.libraries : null;
}

/** Load (or reuse) the sources' libraries. */
export async function fetchLibraries(sources: HomeSource[]): Promise<Library[]> {
  return knownLibraries(sources) ?? (await librariesOf(sources)).libraries;
}

/** Genres across every movie + show library, A–Z, case-insensitively distinct (Add row → Genre). */
export async function fetchGenres(sources: HomeSource[]): Promise<string[]> {
  const libs = await fetchLibraries(sources);
  const lists = await Promise.all(libs.filter((l) => l.type !== "other").map((l) => {
    const s = sources.filter((x) => ownsLib(x, l))[0];
    return s ? s.genres(l).catch(() => [] as string[]) : Promise.resolve([] as string[]);
  }));
  const out: string[] = [];
  for (const g of ([] as string[]).concat(...lists)) if (!out.some((x) => x.toLowerCase() === g.toLowerCase())) out.push(g);
  return out.sort((a, b) => (a.toLowerCase() < b.toLowerCase() ? -1 : a.toLowerCase() > b.toLowerCase() ? 1 : 0));
}

/** The titles of a (possibly merged) collection, from every server that has it; null when all failed. */
export async function loadCollection(sources: HomeSource[], collection: MediaItem): Promise<MediaItem[] | null> {
  const res = await Promise.all((collection.versions ?? [collection]).map((v) => {
    const s = sources.filter((x) => x.kind === v.kind && x.serverId === v.serverId)[0];
    return s ? s.collectionItems(v).then((l) => l, () => null) : Promise.resolve(null);
  }));
  return res.every((r) => r === null) ? null : collectionTitles(res.map((r) => r ?? []));
}

/**
 * [rows] without the titles of servers found offline (Android HomeView.compose's `shown`): rows
 * left empty go; unchanged rows stay the same objects (Home compares them by identity).
 */
export function onlineRows(rows: Row[], off: readonly ServerKind[] = offlineKinds()): Row[] {
  if (!off.length) return rows;
  const out: Row[] = [];
  let changed = false;
  for (const r of rows) {
    const items = onlineItems(r.items, off);
    if (items === r.items) { out.push(r); continue; }
    changed = true;
    if (items.length) out.push({ ...r, items });
  }
  return changed ? out : rows;
}

const TRACKED: Array<keyof HomeSource> = ["libraries", "watching", "recentlyAdded", "libraryItems", "genres", "genreItems", "collections", "favourites"];

/**
 * [sources] wrapped to tell whether every server failed (HomeViewModel's `offline`: Android's
 * "Can't reach your server — retrying…"). A server counts as failed when its requests failed
 * and none succeeded; the Watchlist (plex.tv) never counts against a server.
 */
export function trackFailures(sources: HomeSource[]): { sources: HomeSource[]; allFailed(): boolean; listed(): string[] } {
  const stats = sources.map(() => ({ ok: 0, failed: 0 }));
  /** The servers ([serverKey]) whose libraries call answered in this load. */
  const listed: string[] = [];
  const wrapped = sources.map((s, i) => {
    const w = Object.create(s) as Record<string, unknown>;
    for (const m of TRACKED) {
      const f = (s as unknown as Record<string, (...a: unknown[]) => Promise<unknown>>)[m];
      // the libraries call tells whether the server can be reached (serverOffline.ts; Android
      // HomeRepository reports the same call): a network error / timeout = offline, an answer = back
      w[m] = (...args: unknown[]) => f.apply(s, args).then(
        (v) => { stats[i].ok++; if (m === "libraries") { listed.push(serverKey(s.kind, s.serverId)); reachable(serverKey(s.kind, s.serverId)); } return v; },
        (e) => { stats[i].failed++; if (m === "libraries") failed(serverKey(s.kind, s.serverId), e); throw e; });
    }
    return w as unknown as HomeSource;
  });
  return { sources: wrapped, allFailed: () => stats.length > 0 && stats.every((x) => x.failed > 0 && x.ok === 0), listed: () => listed.slice() };
}

/**
 * The app's sources: the demo servers in `?demo`, else the shown servers — without those found
 * offline, unless [withOffline] (Home's load: how one is found offline / back; it filters their
 * titles itself).
 */
export function sourcesFor(app: App, withOffline = false): HomeSource[] {
  const s = app.store.settings();
  // (the demo's signed-out server, `?demo&signedout=jellyfin`, isn't asked either: as allApis)
  const list = app.demo ? demoSources().filter((d) => !isKindSignedOut(d.kind)) : (withOffline ? app.allApis() : app.apis()).map(sourceOf);
  // Settings → Servers "Use favorites" off: that server's favorites aren't read
  return list.map((src) => (favoritesOn(s, src.kind) ? src : withoutFavorites(src)));
}

/** What saved Home rows are tagged with: the servers they came from and the Kids filter (homeCache.ts). */
export const homeCacheTag = (sources: HomeSource[]): string => sources.map((s) => `${s.kind}:${s.serverId}`).join(",") + profileSuffix() + kidsTag();

function withoutFavorites(src: HomeSource): HomeSource {
  const w = Object.create(src) as HomeSource & { favourites(): Promise<MediaItem[]> };
  w.favourites = () => Promise.resolve([]);
  return w;
}

/** Home rows of the default set (the screensaver's backdrops while the whole library doesn't answer; Settings' card preview). */
export function homeRows(apis: Api[]): Promise<Row[]> {
  return loadHome(apis.map(sourceOf), [K.CONTINUE, K.UP_NEXT, K.RECENT, K.MOVIES], { nextUp: {}, watchedAnywhere: false, ahead: 4 });
}

// ── adapters ────────────────────────────────────────────────────────────────────────────

export function sourceOf(api: Api): HomeSource {
  return api instanceof JellyfinApi ? jellyfinSource(api) : plexSource(api);
}

const chunks = <T>(list: T[], n: number): T[][] => { const out: T[][] = []; for (let i = 0; i < list.length; i += n) out.push(list.slice(i, i + n)); return out; };

const MAX_FOLLOW_UPS = 8;

function plexSource(api: PlexApi): HomeSource {
  /** The episode after [ep] (same season, else the first of the next season), if unwatched. */
  async function nextEpisodeAfter(ep: MediaItem): Promise<MediaItem | null> {
    if (!ep.seasonId || ep.episode == null) return null;
    const eps = (await api.children(ep.seasonId)).filter((e) => e.type === "episode").sort((a, b) => (a.episode ?? 1e9) - (b.episode ?? 1e9));
    let next = eps.filter((e) => (e.episode ?? -1) > (ep.episode as number))[0] ?? null;
    if (!next && ep.seriesId && ep.season != null) {
      const seasons = (await api.seasons(ep.seriesId)).filter((s) => s.index > (ep.season as number)).sort((a, b) => a.index - b.index);
      if (seasons[0]) next = (await api.children(seasons[0].id)).filter((e) => e.type === "episode").sort((a, b) => (a.episode ?? 1e9) - (b.episode ?? 1e9))[0] ?? null;
    }
    if (!next || next.played) return null;
    // season listings carry the episode's own thumb, not the show's poster / art
    return { ...next, poster: ep.poster ?? next.poster, backdrop: next.backdrop ?? ep.backdrop, seriesTitle: next.seriesTitle ?? ep.seriesTitle, seriesId: next.seriesId ?? ep.seriesId };
  }
  return {
    kind: "plex",
    serverId: api.cfg.machineId,
    libraries: () => api.libraries(HOME_CALL_TIMEOUT_MS),
    /**
     * On Deck holds both in-progress items and Plex's own "next episode" picks; in-progress
     * episodes also get their following episode looked up, so Up Next is filled even when Plex
     * only lists the in-progress one. (Up Next's look-back is the server's own setting on Plex.)
     */
    async watching() {
      const deck = await api.onDeck(30);
      const cw = deck.filter((i) => (i.positionMs ?? 0) > 0);
      const deckNext = deck.filter((i) => i.type === "episode" && !(i.positionMs ?? 0) && !i.played);
      const seen: string[] = [];
      const eps = cw.filter((i) => i.type === "episode").filter((i) => { const k = i.seriesId ?? i.key; if (seen.indexOf(k) >= 0) return false; seen.push(k); return true; });
      const follow = await Promise.all(eps.slice(0, MAX_FOLLOW_UPS).map((e) => nextEpisodeAfter(e).catch(() => null)));
      const next: MediaItem[] = [];
      for (const n of deckNext.concat(follow.filter((x): x is MediaItem => !!x))) if (!next.some((x) => x.key === n.key)) next.push(n);
      return { cw, next };
    },
    recentlyAdded: () => api.recentlyAdded(40),
    libraryItems: (lib, sort, limit) => api.libraryItems(lib.id, 0, limit, sort === "added" ? "addedAt:desc" : "originallyAvailableAt:desc", plexTypeFilter(lib.type)).then((p) => p.items),
    randomItems: (lib, size, start) => api.randomItems(lib, size, start),
    genres: (lib) => api.genres(lib.id),
    async genreItems(lib, genre, limit) {
      const keys = await api.genreMap(lib.id);
      const k = Object.keys(keys).filter((t) => t.toLowerCase() === genre.toLowerCase())[0];
      return k ? (await api.libraryItems(lib.id, 0, limit, "addedAt:desc", { ...plexTypeFilter(lib.type), genre: keys[k] })).items : [];
    },
    async collections(libs) {
      const res = await Promise.all(libs.filter((l) => l.type !== "other").map((l) => api.collections(l.id).then((x) => x, () => null)));
      // one library failing doesn't hide the others' collections; all failing is a failure
      if (res.length && res.every((r) => r === null)) throw new Error("collections failed");
      return ([] as MediaItem[]).concat(...res.map((r) => r ?? []));
    },
    collectionItems: (c) => api.collectionItems(c.id),
    /** Plex has no server-side favorite: the Watchlist titles in this server's libraries. */
    favourites: () => api.favorites(),
    watchlist: () => api.watchlist(),
    onNow: () => Promise.resolve([]), // Plex Live TV: not supported
    async matchWatchlist(entries) {
      const guids = entries.map((e) => e.guid).filter((g, i, a): g is string => !!g && a.indexOf(g) === i);
      return ([] as MediaItem[]).concat(...await Promise.all(chunks(guids, 20).map((c) => api.byGuids(c))));
    },
  };
}

function jellyfinSource(api: JellyfinApi): HomeSource {
  return {
    kind: api.kind,
    serverId: api.cfg.serverId,
    libraries: () => api.libraries(HOME_CALL_TIMEOUT_MS),
    async watching(o) {
      const [cw, next] = await Promise.all([api.resume(30), api.nextUp(30, o).catch(() => [] as MediaItem[])]);
      return { cw, next };
    },
    recentlyAdded: () => api.latest(40),
    libraryItems: (lib, sort, limit) => api.libraryRow(lib, sort === "added" ? "DateCreated,SortName" : "PremiereDate,SortName", limit),
    randomItems: (lib, size) => api.randomItems(lib, size),
    genres: (lib) => api.genres(lib.id),
    genreItems: (lib, genre, limit) => api.libraryRow(lib, "DateCreated,SortName", limit, genre),
    /** Box sets from the user's root; some servers list them only under a mixed view, so those are asked too. */
    async collections(libs) {
      const root = await api.boxSets();
      if (root.length) return root;
      const lists = await Promise.all(libs.filter((l) => l.type === "other").map((l) => api.boxSets(l.id).catch(() => [] as MediaItem[])));
      const out: MediaItem[] = [];
      for (const c of ([] as MediaItem[]).concat(...lists)) if (!out.some((x) => x.id === c.id)) out.push(c);
      return out;
    },
    /** A box set's movies + shows: its direct (linked) children, else a recursive look. */
    async collectionItems(c) {
      const direct = await api.boxSetItems(c.id);
      return direct.length ? direct : api.boxSetItems(c.id, true).catch(() => [] as MediaItem[]);
    },
    favourites: () => api.favourites(200),
    onNow: () => onNowChannels(() => new LiveTvApi(api.cfg, api.id).onNow()).then((l) => l.map((c) => channelItem(c, Date.now()))),
    watchlist: () => Promise.resolve([]),
    async matchWatchlist(entries) {
      const ids = entries.map((e) => e.item.providerIds).filter((p) => !!(p.imdb || p.tmdb || p.tvdb));
      return ([] as MediaItem[]).concat(...await Promise.all(chunks(ids, 25).map((c) => api.byAnyProviderIds(c))));
    },
  };
}
