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
import { demoFavorites, demoSetFavorite } from "./demo";
import { failureMessage, favoritable, FavoritesBook, plexRatingKey, targets } from "./favorites";
import { copiesOf } from "./identify";
import type { Api } from "./library";
import type { MediaItem, ServerKind } from "./model";
import { favoritesOn, type ServerConfig } from "./store";
import { serverOf } from "./titleIdentity";

const cfgServer = (c: ServerConfig) => `${c.kind}:${c.kind === "plex" ? c.machineId : c.serverId}`;

let book = FavoritesBook.EMPTY;
let loadedFor: string | null = null;
let loading: Promise<void> | null = null;
const listeners: Array<() => void> = [];

/** The current book (empty until [loadFavorites] answered). */
export function favoritesBook(): FavoritesBook { return book; }

/** Run [fn] whenever the book changes; returns the unsubscribe. */
export function onFavorites(fn: () => void): () => void {
  listeners.push(fn);
  return () => { const i = listeners.indexOf(fn); if (i >= 0) listeners.splice(i, 1); };
}

function publish(next: FavoritesBook): void {
  if (next === book) return;
  book = next;
  for (const fn of listeners.slice()) { try { fn(); } catch { /* a screen gone meanwhile */ } }
}

/** Demo: the two fictional servers. */
const DEMO_SERVERS: Array<[ServerKind, string]> = [["plex", "plex:demo-plex"], ["jellyfin", "jellyfin:demo-jellyfin"]];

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
  loadedFor = sig;
  // servers no longer taking part drop out at once
  publish(book.only(servers));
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
    let b = book;
    // a server that didn't answer keeps what it had
    for (const [key, list] of lists) if (list) b = b.withServer(key, list);
    publish(b.only(favoriteServers(app)));
  })();
  loading = run.then(() => { loading = null; }, () => { loading = null; });
  return loading;
}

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
  const servers = favoriteServers(app);
  const own = await copiesOf(app, item).catch(() => [item]);
  let copies = own.concat((item.versions ?? []).filter((v) => !own.some((o) => o.key === v.key)));
  // a removal also clears every favorite entry of the title the lookup didn't find
  if (!on) for (const v of item.versions ?? [item]) copies = copies.concat(book.entriesFor(v).filter((e) => !copies.some((c) => c.key === e.key)));
  const plan = targets(copies, servers);
  const writes = plan.filter((t) => !t.skip).map((t) => t.item);
  if (!writes.length) {
    const kinds = plan.filter((t) => t.skip === "no-plex-guid").map((t) => t.item.kind);
    return failureMessage(kinds);
  }
  // what each server had (rollback), then the optimistic change
  const before: Record<string, MediaItem[]> = {};
  for (const c of writes) before[serverOf(c)] = book.items.filter((x) => serverOf(x) === serverOf(c));
  let b = book;
  for (const c of writes) b = b.set(c, on);
  publish(b);
  const results = await Promise.all(writes.map((c) => write(app, c, on).then(() => true, () => false)));
  const failed: ServerKind[] = [];
  let back = book;
  writes.forEach((c, i) => {
    if (results[i]) return;
    failed.push(c.kind);
    back = back.withServer(serverOf(c), before[serverOf(c)]);
  });
  publish(back);
  return failureMessage(failed);
}

/** Tests: forget everything. */
export function resetFavorites(): void { book = FavoritesBook.EMPTY; loadedFor = null; loading = null; listeners.length = 0; }
