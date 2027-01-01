/**
 * Delete (admins only), app side — Android's MediaDeletes: one DeleteService per signed-in
 * server, what each lets the user delete (asked once per session, so the menus decide
 * synchronously), every server's copy of what is deleted at its level (movie, show, season,
 * episode) with its verdict, the delete of the ticked copies, and the deleted copies remembered
 * for the session so Home / grids / Search / Details drop them at once and keep them out of
 * later loads. `?demo`: fake servers — nothing is sent, nothing on any disk changes.
 */
import { kidsActive } from "./kidsState";
import { deleteError, JellyfinDeleteService, PlexDeleteService, type DeleteService } from "./api/deleteMedia";
import type { App } from "./app";
import { demoLibrary } from "./demo";
import { deletable, deleteMessage, deleteReason, mayOfferDelete, planDelete, withoutDeleted, type DeleteAccess, type DeleteCopy, type DeleteResult } from "./deletePlan";
import { resolveMatchTargets } from "./identify";
import { libraryChanged } from "./libraryEvents";
import type { MediaItem } from "./model";
import type { ServerConfig } from "./store";
import { sameEpisodes, serverOf } from "./titleIdentity";

const cfgServer = (c: ServerConfig) => `${c.kind}:${c.kind === "plex" ? c.machineId : c.serverId}`;

const known: Record<string, DeleteAccess> = {};
const asked: Record<string, Promise<void>> = {};
let services: { sig: string; list: DeleteService[] } | null = null;
let gone: MediaItem[] = [];
const listeners: Array<(deleted: MediaItem[]) => void> = [];

/** The delete services of the signed-in, shown servers (demo: the two fictional servers). */
export function deleteServices(app: App): DeleteService[] {
  if (kidsActive()) return []; // not in Kids
  if (app.demo) return DEMO_SERVICES;
  const hidden = app.store.settings().hidden ?? [];
  const cfgs = app.store.servers().filter((c) => hidden.indexOf(c.kind) < 0);
  const sig = cfgs.map((c) => `${cfgServer(c)}@${c.baseUrl}#${c.token.length}`).join(",");
  if (!services || services.sig !== sig) {
    services = { sig, list: cfgs.map((c): DeleteService => (c.kind === "plex" ? new PlexDeleteService(c, app.identity) : new JellyfinDeleteService(c, app.identity))) };
  }
  return services.list;
}

const serviceFor = (app: App, server: string): DeleteService | null => deleteServices(app).filter((s) => s.server === server)[0] ?? null;

/** Ask every server once per session what this user may delete there; resolves when all answered. */
export function primeDeleteCaps(app: App): Promise<void> {
  return Promise.all(deleteServices(app).map((s) => {
    if (!asked[s.server]) {
      asked[s.server] = s.access().then((a) => {
        known[s.server] = a;
        if (a.access === "denied" && a.reason === "unreachable") delete asked[s.server]; // ask again next time
      });
    }
    return asked[s.server];
  })).then(() => undefined);
}

/** Tests: forget the session's answers and deletions. */
export function resetDeletes(): void {
  for (const k of Object.keys(known)) delete known[k];
  for (const k of Object.keys(asked)) delete asked[k];
  services = null;
  gone = [];
  listeners.length = 0;
}

/** Offer Delete for [item] (a card / Details title: any copy at its level on a server that lets the user delete)? */
export function canDeleteTitle(item: MediaItem): boolean {
  if (kidsActive() || !deletable(item.type)) return false;
  const copies = (item.versions && item.versions.length ? item.versions : [item]).filter((v) => v.type === item.type);
  return copies.some((v) => mayOfferDelete(known[serverOf(v)], null));
}

/** Every server's copy of [item] at its level, each with its verdict ([item]'s own first). */
export async function deleteCopiesOf(app: App, item: MediaItem): Promise<DeleteCopy[]> {
  const found = await resolveDeleteCopies(app, item).catch((): DeleteCopy[] => [{ item, reason: "unread" }]);
  const copies = found.map((c) => c.item);
  const access: Record<string, DeleteAccess> = {};
  await Promise.all(copies.map(async (c) => {
    const s = serverOf(c);
    if (!access[s]) { const svc = serviceFor(app, s); access[s] = svc ? await svc.access() : { access: "denied", reason: "signed-out" }; known[s] = access[s]; }
  }));
  return Promise.all(found.map(async ({ item: c, reason: unread }): Promise<DeleteCopy> => {
    const a = access[serverOf(c)];
    const folders = a.access === "folders" ? await (serviceFor(app, serverOf(c))?.libraryIds(c) ?? Promise.resolve(null)).catch(() => null) : null;
    const reason = deleteReason(a, folders) ?? unread;
    return reason ? { item: c, reason } : { item: c };
  }));
}

/** Delete the [ticked] (item keys) copies; never throws. The deleted copies are announced. */
export async function runDelete(app: App, copies: DeleteCopy[], ticked: string[]): Promise<DeleteResult[]> {
  const results = await Promise.all(planDelete(copies, ticked).map(async (st): Promise<DeleteResult> => {
    const item = st.target;
    const base = { item, server: serverOf(item), kind: item.kind };
    if (st.step === "skip") return { ...base, ok: false, message: deleteMessage(st.reason, item.kind) };
    const svc = serviceFor(app, base.server);
    if (!svc) return { ...base, ok: false, message: deleteMessage("signed-out", item.kind) };
    try { await svc.remove(item); return { ...base, ok: true }; } catch (e) { return { ...base, ok: false, message: deleteError(e, item.kind) }; }
  }));
  const deleted = results.filter((r) => r.ok).map((r) => r.item);
  if (deleted.length) {
    gone = gone.concat(deleted);
    libraryChanged();
    for (const fn of listeners.slice()) { try { fn(deleted); } catch { /* a screen gone meanwhile */ } }
  }
  return results;
}

/** Run [fn] with the copies of every delete. Returns the unsubscribe. (Screens drop their cards via
 * the delete sheet's `deleted` callback + [hideDeleted]; nothing subscribes here today.) */
export function onMediaDeleted(fn: (deleted: MediaItem[]) => void): () => void {
  listeners.push(fn);
  return () => { const i = listeners.indexOf(fn); if (i >= 0) listeners.splice(i, 1); };
}

/** [cards] without anything deleted this session (a server's listing can lag behind). */
export function hideDeleted(cards: MediaItem[]): MediaItem[] { return withoutDeleted(gone, cards); }

// ── resolving the copies ─────────────────────────────────────────────────────────────────

/**
 * [item] on every server that has it (DeleteCopies): a movie / show through the lookup
 * Identify uses ([resolveMatchTargets]); a season / episode inside each server's copy of the
 * show (same season / episode numbers, an episode's ids not contradicting [item]'s). Each copy is then
 * read afresh, in full: the confirmation names the files that go, and a card can be older than the
 * files (Home's cache). One that can't be read is "unread" — no delete is offered.
 */
async function resolveDeleteCopies(app: App, item: MediaItem): Promise<DeleteCopy[]> {
  if (!deletable(item.type)) return [];
  if (app.demo) return demoCopies(item).map((c) => ({ item: c }));
  const same = dedupeServers([item].concat((item.versions ?? []).filter((v) => v.type === item.type)));
  const apis = app.apis();
  const apiOf = (c: MediaItem) => apis.filter((a) => cfgServer(a.cfg as ServerConfig) === serverOf(c))[0];
  let found: MediaItem[];
  if (item.type === "movie" || item.type === "show") {
    found = await resolveMatchTargets(app, { ...item, versions: same });
  } else {
    const shows = await resolveMatchTargets(app, { ...item, versions: same });
    found = (await Promise.all(shows.filter((s) => !same.some((x) => serverOf(x) === serverOf(s))).map(async (show) => {
      const api = apiOf(show);
      const eps = api ? await api.episodes(show).catch(() => [] as MediaItem[]) : [];
      return inShow(item, show, eps);
    }))).filter((x): x is MediaItem => !!x);
  }
  const all = dedupeServers(same.concat(found.filter((f) => f.type === item.type)));
  return Promise.all(all.map(async (c): Promise<DeleteCopy> => {
    const api = apiOf(c);
    const now = api ? await api.item(c.id).catch(() => null) : null;
    if (!now || now.type !== c.type) return { item: c, reason: "unread" };
    if (c.type === "show" || c.type === "season") return { item: c }; // (its files aren't named one by one)
    return { item: { ...now, seriesTitle: now.seriesTitle ?? c.seriesTitle, seriesId: now.seriesId ?? c.seriesId } };
  }));
}

/** [item]'s season / episode inside another server's [show], from that show's [episodes]. */
function inShow(item: MediaItem, show: MediaItem, episodes: MediaItem[]): MediaItem | null {
  if (item.season == null) return null;
  if (item.type === "episode") {
    // by number, then sameEpisodes: one whose own ids contradict [item]'s is another episode
    // (a different order / cut), not a copy
    const e = sameEpisodes(episodes.filter((x) => x.season === item.season && x.episode === item.episode), item)[0];
    return e ? { ...e, seriesId: e.seriesId ?? show.id, seriesTitle: e.seriesTitle ?? show.title } : null;
  }
  const sid = episodes.filter((x) => x.season === item.season && x.seasonId)[0]?.seasonId;
  return sid ? seasonItem(show, sid, item.season) : null;
}

/** A show's season as a deletable item (Details' "Delete Season N…"). */
export function seasonItem(show: MediaItem, seasonId: string, season: number): MediaItem {
  return {
    key: `${show.kind}:${show.serverId}:${seasonId}`, kind: show.kind, serverId: show.serverId, serverName: show.serverName,
    id: seasonId, type: "season", title: season === 0 ? "Specials" : `Season ${season}`, seriesTitle: show.title, seriesId: show.id,
    season, poster: show.poster, providerIds: {},
  };
}

function dedupeServers(list: MediaItem[]): MediaItem[] {
  const seen: string[] = [];
  return list.filter((x) => { const s = serverOf(x); if (seen.indexOf(s) >= 0) return false; seen.push(s); return true; });
}

// ── ?demo ──────────────────────────────────────────────────────────────────────────────

/** Demo copies: the same title / season / episode on both fictional servers (by ids, else by name). */
function demoCopies(item: MediaItem): MediaItem[] {
  const out: MediaItem[] = [item];
  const slug = (item.poster ?? "").replace(/^demo:poster\//, "");
  for (const kind of ["plex", "jellyfin"] as const) {
    if (kind === item.kind) continue;
    const lib = demoLibrary(kind);
    if (item.type === "movie") { const m = lib.movies.filter((x) => x.poster === item.poster)[0]; if (m) out.push(m); continue; }
    const show = lib.shows.filter((x) => x.poster === `demo:poster/${slug}`)[0];
    if (!show) continue;
    if (item.type === "show") { out.push(show); continue; }
    const eps = lib.episodes[`${slug}-${item.season}`] ?? [];
    if (item.type === "season") { if (eps.length && item.season != null) out.push(seasonItem(show, `${show.id}-s${item.season}`, item.season)); continue; }
    const e = eps.filter((x) => x.episode === item.episode)[0];
    if (e) out.push(e);
  }
  return out;
}

/** Demo: Plex may delete everywhere; the Jellyfin user only movies (its show / episode copies are greyed). */
function demoService(kind: "plex" | "jellyfin"): DeleteService {
  return {
    kind, server: `${kind}:demo-${kind}`,
    access: () => Promise.resolve<DeleteAccess>(kind === "plex" ? { access: "everywhere" } : { access: "folders", folders: ["films"] }),
    libraryIds: (item) => Promise.resolve(item.type === "movie" ? ["films"] : ["series"]),
    remove: () => new Promise<void>((r) => setTimeout(r, 700)),
  };
}

const DEMO_SERVICES = [demoService("plex"), demoService("jellyfin")];
