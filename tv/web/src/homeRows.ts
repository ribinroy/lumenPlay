/**
 * Settings → Home screen (Android HomeRowsSection.kt / HomeRowsConfig / HomeRowKeys): which Home
 * rows show, in what order. The config is a list of { key, enabled } in display order:
 * - built-in rows (Continue Watching, Up Next, Recently Added, Movies, Shows) — on by default;
 * - optional rows (Collections, Watchlist, Favourites, On now) — off until added, offered when a server
 *   that has them is signed in;
 * - a row per library ("lib:<kind>:<serverId>:<libraryId>") — off by default;
 * - genre rows ("genre:<Name>") — only once the user adds one (Add row).
 * Rows the config doesn't list yet (new rows, a fresh install) follow in their default place.
 * Home applies it with [applyHomeRows]. Pure: unit-tested.
 */
import type { Library } from "./browse";
import type { Row } from "./library";
import { KIND_LABEL, REQUEST_SERVER, type ServerKind } from "./model";
import { isInProgress } from "./policies";
import { getBool, P } from "./prefs";
import type { Settings } from "./store";

export interface RowSetting { key: string; enabled: boolean }

/** Row keys — Android's HomeRowKeys (spec/settings.json `homeRows`; test/settingsParity.test.ts). */
export const K = {
  CONTINUE: "continue_watching", UP_NEXT: "up_next", RECENT: "recently_added", MOVIES: "movies", SHOWS: "shows",
  COLLECTIONS: "collections", WATCHLIST: "watchlist", FAVOURITES: "favourites", ON_NOW: "on_now",
  REQUESTS_TRENDING: "requests_trending", REQUESTS_MINE: "requests_mine",
} as const;
const LIB = "lib:";
const GENRE = "genre:";

export const BUILT_IN = [K.CONTINUE, K.UP_NEXT, K.RECENT, K.MOVIES, K.SHOWS] as string[];
/** Off until the user adds them (Settings → Home screen). */
export const OPTIONAL = [K.COLLECTIONS, K.WATCHLIST, K.FAVOURITES, K.ON_NOW] as string[];

/** Only with a request server connected (src/requests/); off until added. */
export const REQUEST_ROWS = [K.REQUESTS_TRENDING, K.REQUESTS_MINE] as string[];

export const libraryKey = (l: Pick<Library, "kind" | "serverId" | "id">): string => `${LIB}${l.kind}:${l.serverId}:${l.id}`;
export const isLibraryKey = (k: string): boolean => k.indexOf(LIB) === 0;
/** "genre:Comedy" — every movie + show library on every server, filtered by genre. */
export const genreKey = (name: string): string => GENRE + name.trim().replace(/[|=]/g, "");
export const isGenreKey = (k: string): boolean => k.indexOf(GENRE) === 0;
export const genreName = (k: string): string | null => (isGenreKey(k) ? k.slice(GENRE.length) || null : null);

/** HomeRowKeys.optionalFor: the optional rows that make sense for the signed-in servers. */
export function optionalFor(kinds: ServerKind[]): string[] {
  const out: string[] = [];
  if (kinds.length) out.push(K.COLLECTIONS);
  if (kinds.indexOf("plex") >= 0) out.push(K.WATCHLIST);
  // every server: Jellyfin / Emby favorites, Plex's Watchlist titles in the library
  if (kinds.length) out.push(K.FAVOURITES);
  // Live TV (Settings lists it only while a server really offers it)
  if (kinds.some((k) => k !== "plex")) out.push(K.ON_NOW);
  return out;
}

/** The web app's first built-in row keys (before they matched Android's) → today's keys. */
export const LEGACY_KEYS: Record<string, string> = { continue: K.CONTINUE, upnext: K.UP_NEXT, recent: K.RECENT };
const legacy = (key: string): boolean => Object.prototype.hasOwnProperty.call(LEGACY_KEYS, key);

/**
 * Saved rows with the legacy keys renamed, order and on/off kept. Idempotent; the same array
 * when nothing changes. A legacy entry whose new key is saved too is dropped (the new one wins).
 */
export function migrateRowKeys(rows: RowSetting[] | undefined): RowSetting[] | undefined {
  if (!Array.isArray(rows) || !rows.some((r) => r && legacy(r.key))) return rows;
  const out: RowSetting[] = [];
  for (const r of rows) {
    if (!r) continue;
    const key = legacy(r.key) ? LEGACY_KEYS[r.key] : r.key;
    if (key !== r.key && rows.some((o) => o && o.key === key)) continue;
    if (out.some((o) => o.key === key)) continue;
    out.push({ key, enabled: r.enabled });
  }
  return out;
}

/** [s] with its saved Home rows migrated (the same object when nothing changes); main.ts saves it at start-up. */
export function migrateHomeRows(s: Settings): Settings {
  const rows = migrateRowKeys(s.homeRows);
  return rows === s.homeRows ? s : { ...s, homeRows: rows };
}

/** What the rows can be built from: the shown servers' kinds and libraries (unknown yet = keep stored rows). */
/**
 * [liveTv] false: there is no Live TV (Kids), so its row isn't built, nor its skeleton.
 * [requests]: a request server is connected (undefined = not said: stored rows are kept).
 */
export interface RowContext { kinds?: ServerKind[]; libraries?: Library[]; liveTv?: boolean; requests?: boolean }

export const DEFAULT_ROWS: RowSetting[] = BUILT_IN.map((key) => ({ key, enabled: true }));

/**
 * The full, ordered row list (HomeRowsConfig.resolve): the saved order first (rows that can't be
 * built dropped), then any missing row with its default — a built-in after its default
 * predecessor, the servers' optional rows and every library's row at the end (off). Without
 * [ctx.kinds] / [ctx.libraries] (not known yet) stored optional / library rows are kept as they are.
 */
export function resolveRows(saved: RowSetting[] | undefined, ctx: RowContext = {}): RowSetting[] {
  const libs = ctx.libraries ?? [];
  const optional = (ctx.kinds ? optionalFor(ctx.kinds) : OPTIONAL).concat(REQUEST_ROWS);
  const libKeys = libs.map(libraryKey);
  const known = (key: string) => BUILT_IN.indexOf(key) >= 0 || optional.indexOf(key) >= 0 || isGenreKey(key) && !!genreName(key) ||
    (libs.length ? libKeys.indexOf(key) >= 0 : isLibraryKey(key));
  const out: RowSetting[] = [];
  for (const r of migrateRowKeys(saved) ?? []) {
    if (r && typeof r.key === "string" && known(r.key) && !out.some((o) => o.key === r.key)) out.push({ key: r.key, enabled: r.enabled !== false });
  }
  DEFAULT_ROWS.forEach((d, i) => {
    if (out.some((o) => o.key === d.key)) return;
    // a built-in row the config doesn't know yet goes after its default predecessor
    const prev = BUILT_IN.slice(0, i);
    let at = 0;
    out.forEach((o, j) => { if (prev.indexOf(o.key) >= 0) at = j + 1; });
    out.splice(at, 0, { ...d });
  });
  // (the request rows are kept while disconnected, but only offered with a server: Settings hides them)
  const extra = (ctx.kinds ? optional.filter((k) => ctx.requests || REQUEST_ROWS.indexOf(k) < 0) : []).concat(libKeys);
  for (const key of extra) if (!out.some((o) => o.key === key)) out.push({ key, enabled: false });
  return out;
}

/** Ordered keys of the rows Home shows. */
export function enabledKeys(saved: RowSetting[] | undefined, ctx: RowContext = {}): string[] {
  return resolveRows(saved, ctx).filter((r) => r.enabled && !(r.key === K.ON_NOW && ctx.liveTv === false)).map((r) => r.key);
}

export function toggleRow(rows: RowSetting[], key: string): RowSetting[] {
  return rows.map((r) => (r.key === key ? { key: r.key, enabled: !r.enabled } : r));
}

/** Swap [key] with its neighbour ([delta] −1 = up, +1 = down); unchanged at an end. */
export function moveRow(rows: RowSetting[], key: string, delta: number): RowSetting[] {
  const i = rows.findIndex((r) => r.key === key);
  const j = i + delta;
  if (i < 0 || j < 0 || j >= rows.length) return rows;
  const out = rows.slice();
  const t = out[i]; out[i] = out[j]; out[j] = t;
  return out;
}

/** [moveRow] in a list that doesn't show every row: past the ones [shown] leaves out; unchanged at an end. */
export function moveShownRow(rows: RowSetting[], key: string, delta: number, shown: (key: string) => boolean): RowSetting[] {
  let out = rows;
  for (;;) {
    const i = out.findIndex((r) => r.key === key);
    const passed = out[i + delta];
    if (i < 0 || !passed) return rows;
    out = moveRow(out, key, delta);
    if (shown(passed.key)) return out;
  }
}

/** "Add row": switch [key] on (adding it if it is a new genre row) and place it after the last enabled row. */
export function addRow(rows: RowSetting[], key: string): RowSetting[] {
  const row = rows.filter((r) => r.key === key)[0];
  if (!row && !isGenreKey(key)) return rows;
  const rest = rows.filter((r) => r.key !== key);
  let at = 0;
  rest.forEach((r, i) => { if (r.enabled) at = i + 1; });
  rest.splice(at, 0, { key, enabled: true });
  return rest;
}

/** How Settings lists a row (SettingsViewModel.publishRows): title, source line, its servers' marks, card shape. */
export interface RowInfo { title: string; source: string; marks: ServerKind[]; landscape: boolean }

/**
 * [favoritesOff]: servers whose "Use favorites" is off (Settings → Servers): the Favorites row lists
 * only the servers it reads (all of them when none has it on), as Android's SettingsViewModel.
 */
export function rowInfo(key: string, kinds: ServerKind[], libraries: Library[] = [], favoritesOff: ServerKind[] = [], requestServer = ""): RowInfo {
  const both = kinds.length > 2 ? "All servers" : kinds.length === 2 ? "Both servers" : kinds.length ? KIND_LABEL[kinds[0]] : "Your servers";
  const info = (title: string, source: string, marks: ServerKind[], landscape = false): RowInfo => ({ title, source, marks, landscape });
  switch (key) {
    case K.CONTINUE: return info("Continue Watching", both, kinds, true);
    case K.UP_NEXT: return info("Up Next", "Next episodes", kinds, true);
    case K.RECENT: return info("Recently Added", both, kinds);
    case K.MOVIES: return info("Movies", kinds.length > 1 ? "Merged" : "All movie libraries", kinds);
    case K.SHOWS: return info("Shows", kinds.length > 1 ? "Merged" : "All show libraries", kinds);
    case K.COLLECTIONS: return info("Collections", kinds.length > 1 ? "Collections · box sets" : "Collections", kinds);
    case K.REQUESTS_TRENDING: return info("Trending", requestServer ? `From ${requestServer}` : "Request server", []);
    case K.REQUESTS_MINE: return info("My requests", requestServer || "Request server", []);
    case K.WATCHLIST: return info("Watchlist", "Plex Watchlist", ["plex"]);
    case K.ON_NOW: return info("On now", "Live TV", kinds.filter((k) => k !== "plex"), true);
    case K.FAVOURITES: {
      // the servers whose "Use favorites" is on (Plex: its Watchlist)
      const on = kinds.filter((k) => favoritesOff.indexOf(k) < 0);
      const fav = on.length ? on : kinds;
      return info("Favorites", fav.length ? fav.map((k) => KIND_LABEL[k]).join(" + ") + " favorites" : "Your servers", fav);
    }
  }
  const g = genreName(key);
  if (g) return info(g, "Genre", []);
  const lib = libraries.filter((l) => libraryKey(l) === key)[0];
  if (lib) return info(lib.title, `${KIND_LABEL[lib.kind]} library`, [lib.kind]);
  return info(key.slice(key.lastIndexOf(":") + 1), "Library", []);
}

/**
 * Home's rows as Settings say: enabled rows in the configured order, items of hidden servers
 * left out (a title another visible server also has stays), watched titles dropped from every
 * row but Continue Watching / Up Next when "Hide watched" is on. Rows the settings don't know
 * keep their place at the end.
 */
export function applyHomeRows(rows: Row[], s: Settings): Row[] {
  const hideWatched = getBool(s, P.HIDE_WATCHED);
  const order = resolveRows(s.homeRows);
  const hidden = s.hidden ?? [];
  const visible = (kind: ServerKind, also?: ServerKind[]) => hidden.indexOf(kind) < 0 || (also ?? []).some((k) => hidden.indexOf(k) < 0);
  const fix = (r: Row): Row => {
    let items = hidden.length ? r.items.filter((i) => i.serverId === REQUEST_SERVER || visible(i.kind, i.alsoOn)) : r.items;
    if (hideWatched && r.id !== K.CONTINUE && r.id !== K.UP_NEXT) items = items.filter((i) => !i.played);
    return items === r.items ? r : { ...r, items };
  };
  const out: Row[] = [];
  for (const o of order) {
    if (!o.enabled) continue;
    const r = rows.filter((x) => x.id === o.key)[0];
    if (r) out.push(fix(r));
  }
  for (const r of rows) if (!order.some((o) => o.key === r.id)) out.push(fix(r));
  return out;
}

/** Up Next's second line in Settings → Home screen while it has no row of its own (Android ContinueRow.SHOWN_IN). */
export const SHOWN_IN_CONTINUE = "Shown in Continue Watching";

/** ContinueRow.applies: the setting is on and both rows are enabled — Home shows one row for them. */
export function oneContinueRow(s: Settings): boolean {
  if (!getBool(s, P.NEXT_IN_CONTINUE)) return false;
  const on = resolveRows(s.homeRows).filter((r) => r.enabled).map((r) => r.key);
  return on.indexOf(K.CONTINUE) >= 0 && on.indexOf(K.UP_NEXT) >= 0;
}

/**
 * ContinueRow.merge (spec/cases/home-rows.json `continueRow`): Up Next inside Continue Watching —
 * everything in progress, last played first, then the next episodes — at Continue Watching's
 * place, or Up Next's when nothing is in the other. [rows] still loading are empty, their ids in
 * [pending]: one placeholder at most, Continue Watching's. Display only, applied last.
 */
export function mergeNextEpisodes(rows: Row[], pending: string[] = []): { rows: Row[]; pending: string[] } {
  const up = rows.filter((r) => r.id === K.UP_NEXT)[0];
  if (!up) return { rows, pending };
  const cw = rows.filter((r) => r.id === K.CONTINUE)[0];
  if (!cw) {
    const named: Row = { id: K.CONTINUE, title: up.items.length ? "Continue Watching" : "", items: startedFirst(up.items), style: "landscape" };
    return { rows: rows.map((r) => (r === up ? named : r)), pending: pending.map((k) => (k === K.UP_NEXT ? K.CONTINUE : k)) };
  }
  // (one of them still loading: the other waits, or shows, alone)
  const waits = pending.indexOf(K.CONTINUE) >= 0 || pending.indexOf(K.UP_NEXT) >= 0;
  const merged = waits ? cw : { ...cw, items: startedFirst(cw.items.concat(up.items)) };
  return { rows: rows.filter((r) => r !== up).map((r) => (r === cw ? merged : r)), pending: pending.filter((k) => k !== K.UP_NEXT) };
}

function startedFirst(items: Row["items"]): Row["items"] {
  const at = (x: { i: Row["items"][0] }) => x.i.lastPlayedAt ?? -Infinity;
  // (old TV engines: Array.sort isn't stable there)
  const started = items.filter(isInProgress).map((i, n) => ({ i, n })).sort((a, b) => (at(a) === at(b) ? a.n - b.n : at(b) > at(a) ? 1 : -1)).map((x) => x.i);
  return started.concat(items.filter((i) => !isInProgress(i)));
}
