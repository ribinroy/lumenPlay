/**
 * The app's favorites (Android's FavoriteWrites + the favorites book): which servers take part
 * (signed in, shown, Settings → Servers "Use favorites" on), what is a favorite where (read from
 * every participating server: Jellyfin / Emby favorites, Plex Watchlist titles in the library),
 * and the ♡ toggle — written to every participating server that has the title (identify.copiesOf,
 * the lookup Mark as watched uses), shown at once and rolled back per server that refuses.
 * In demo mode only the in-memory book changes.
 */
import { JellyfinApi } from "./api/jellyfin";
import { PlexApi } from "./api/plex";
import type { App } from "./app";
import { DEMO_SERVERS, demoFavorites, demoSetFavorite } from "./demo";
import { failureMessage, favoritable, FavoritesBook, plexRatingKey, targets } from "./favorites";
import { copiesOf } from "./identify";
import type { Api } from "./library";
import type { MediaItem, ServerKind } from "./model";
import { configKey, favoritesOn, type ServerConfig } from "./store";
import { serverOf } from "./titleIdentity";

const cfgServer = configKey;

let book = FavoritesBook.EMPTY;
let loadedFor: string | null = null;
/** Counts [forgetFavorites]. */
let people = 0;
let loading: Promise<void> | null = null;
const listeners: Array<() => void> = [];
const serverListeners: Array<(on: boolean) => void> = [];

/** Run [fn] when favorites turn on / off as a whole (a switch, a sign-in, a server shown / hidden). */
export function onFavoritesActive(fn: (on: boolean) => void): void { serverListeners.push(fn); }

/** The current book (empty until [loadFavorites] answered). */
export function favoritesBook(): FavoritesBook { return book; }

/** Run [fn] whenever the book changes; returns the unsubscribe. */
export function onFavorites(fn: () => void): () => void {
  listeners.push(fn);
  return () => { const i = listeners.indexOf(fn); if (i >= 0) listeners.splice(i, 1); };
}

/**
 * One ♡ toggle's changes to the book, in order (optimistic flip, copies found, roll-backs).
 * A load re-applies them over what it read, so a read that started before (or raced) the toggle
 * can't flip the heart back. Kept until the next load *starts* after its writes ended (that read
 * sees the servers' new state). Android Favorites.Pending.
 */
interface Pending { sets: Array<[MediaItem, boolean]>; done: boolean }
let pending: Pending[] = [];

function reapplyPending(b: FavoritesBook): FavoritesBook {
  for (const p of pending) for (const [c, on] of p.sets) b = b.set(c, on);
  return b;
}

/** [c] set to [on] in [b], recorded in [p] (re-applied over a racing load). */
function setRecorded(p: Pending, b: FavoritesBook, c: MediaItem, on: boolean): FavoritesBook {
  p.sets.push([c, on]);
  return b.set(c, on);
}

function publish(next: FavoritesBook): void {
  if (next === book) return;
  book = next;
  for (const fn of listeners.slice()) { try { fn(); } catch { /* a screen gone meanwhile */ } }
}

/** The APIs of the servers that take part (signed in, shown, "Use favorites" on). */
function participatingApis(app: App): Api[] {
  const s = app.store.settings();
  return app.apis().filter((a) => favoritesOn(s, a.kind));
}

/** Server keys ("<kind>:<serverId>") that take part in favorites. */
export function favoriteServers(app: App): string[] {
  if (app.demo) { const s = app.store.settings(); return DEMO_SERVERS.filter(([k]) => favoritesOn(s, k)).map(([, key]) => key); }
  return participatingApis(app).map((a) => cfgServer(a.cfg as ServerConfig));
}

/** Any server takes part: the Favorites nav item, the ♡ button and the menu entries show. */
export function favoritesActive(app: App): boolean { return favoriteServers(app).length > 0; }

/** Can [item] be a favorite here (a movie / show on a server, favorites active)? */
export function canFavorite(app: App, item: MediaItem): boolean {
  return favoritable(item.type) && item.serverId !== "plex-watchlist" && favoritesActive(app);
}

/** Is [item] (a card, any of its versions) a favorite on a participating server? */
export function isFavorite(item: MediaItem): boolean { return book.isFavorite(item); }

/** Read every participating server's favorites ([force]: again even if loaded for these servers). */
export function loadFavorites(app: App, force = false): Promise<void> {
  const servers = favoriteServers(app);
  const sig = servers.join(",");
  if (!force && loadedFor === sig) return loading ?? Promise.resolve();
  if (loadedFor !== null && (loadedFor === "") !== (sig === "")) for (const fn of serverListeners.slice()) fn(sig !== "");
  loadedFor = sig;
  // servers no longer taking part drop out at once
  publish(book.only(servers));
  // toggles whose writes have ended are on the servers now: this read sees them
  pending = pending.filter((p) => !p.done);
  const who = people;
  const run = (async () => {
    if (app.demo) {
      let b = book;
      for (const [kind, key] of DEMO_SERVERS) if (servers.indexOf(key) >= 0 && (force || b.servers.indexOf(key) < 0)) b = b.withServer(key, demoFavorites(kind));
      publish(b);
      return;
    }
    const lists = await Promise.all(participatingApis(app).map((a) => {
      const q = a instanceof PlexApi ? a.favorites(200) : a instanceof JellyfinApi ? a.favourites(200) : Promise.resolve([] as MediaItem[]);
      return q.then((l): [string, MediaItem[] | null] => [cfgServer(a.cfg as ServerConfig), l], (): [string, MediaItem[] | null] => [cfgServer(a.cfg as ServerConfig), null]);
    }));
    if (who !== people) return;
    let b = book;
    // a server that didn't answer keeps what it had
    for (const [key, list] of lists) if (list) b = b.withServer(key, list);
    // toggles made meanwhile win over what this (possibly older) read says
    publish(reapplyPending(b).only(favoriteServers(app)));
  })();
  const ended = (): void => { if (who === people) loading = null; };
  loading = run.then(ended, ended);
  return loading;
}

/** Someone else is watching: nobody's hearts until theirs are read (an older read or write no longer counts). */
export function forgetFavorites(): void { people++; pending = []; loadedFor = null; loading = null; publish(FavoritesBook.EMPTY); }

/** Settings → Servers: a "Use favorites" switch (or a server's sign-in / visibility) changed. */
export function favoritesChanged(app: App): void { void loadFavorites(app, true); }

/** One server's write: Jellyfin / Emby FavoriteItems, Plex Watchlist. */
async function write(app: App, c: MediaItem, on: boolean): Promise<void> {
  if (app.demo) { demoSetFavorite(c, on); return; }
  const api = participatingApis(app).filter((a) => cfgServer(a.cfg as ServerConfig) === serverOf(c))[0];
  if (api instanceof JellyfinApi) return api.setFavorite(c.id, on);
  if (api instanceof PlexApi) {
    const key = plexRatingKey(c.plexGuid);
    if (!key) throw new Error("no plex:// guid");
    return api.setWatchlisted(key, on);
  }
  throw new Error("favorites are off");
}

/**
 * The ♡ toggle: [item] (a card: any of its versions) made a favorite ([on]) or not on every
 * participating server that has it. The book changes at once; a server that refuses is rolled
 * back. Resolves with the notice to show (null = every server took it).
 */
export async function toggleFavorite(app: App, item: MediaItem, on: boolean): Promise<string | null> {
  if (!favoritable(item.type)) return null;
  const servers = favoriteServers(app);
  const before = book;
  // optimistic (Android Favorites.toggle): the card's own copies on participating servers flip
  // now; a removal clears every entry the book holds for the title
  const known = (item.versions ?? [item]).filter((c) => servers.indexOf(serverOf(c)) >= 0);
  const p: Pending = { sets: [], done: false };
  pending.push(p);
  try {
    return await writeToggle(app, item, on, servers, before, known, p);
  } finally {
    p.done = true;
  }
}

async function writeToggle(app: App, item: MediaItem, on: boolean, servers: string[], before: FavoritesBook, known: MediaItem[], p: Pending): Promise<string | null> {
  const who = people;
  let b = book;
  for (const c of known) b = setRecorded(p, b, c, on);
  if (!on) for (const v of item.versions ?? [item]) for (const e of b.entriesFor(v)) b = setRecorded(p, b, e, false);
  publish(b);
  // then the copies on every participating server (a server with "Use favorites" off isn't asked)
  const scoped = Object.create(app) as App;
  scoped.apis = () => participatingApis(app);
  const found = await copiesOf(scoped, item).catch(() => [] as MediaItem[]);
  if (who !== people) return null; // someone else is watching now: nothing is written in their name
  let all = (item.versions ?? [item]).concat(found);
  if (!on) for (const v of item.versions ?? [item]) all = all.concat(before.entriesFor(v));
  all = all.filter((c) => c.type === item.type);
  // a Plex copy without a plex:// GUID (legacy agent) can't be on the Watchlist: skipped, no request
  const writes = targets(all, servers).filter((t) => !t.skip).map((t) => t.item);
  b = book;
  for (const c of writes) b = setRecorded(p, b, c, on);
  publish(b);
  const results = await Promise.all(writes.map((c) => write(app, c, on).then(() => true, () => false)));
  if (who !== people) return null;
  // a server that refused: its entry goes back to what it was
  const failed: ServerKind[] = [];
  b = book;
  writes.forEach((c, i) => {
    if (results[i]) return;
    failed.push(c.kind);
    b = setRecorded(p, b, c, before.has(c));
  });
  publish(b);
  return failureMessage(failed);
}

/** Tests: forget everything. */
export function resetFavorites(): void { book = FavoritesBook.EMPTY; loadedFor = null; loading = null; pending = []; }
