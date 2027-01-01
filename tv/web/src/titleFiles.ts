/**
 * Which file of a title plays, and where its files are (playableFiles.ts has the rules; Android:
 * data/VersionChoices, data/EpisodeFiles, core ShowFiles and HomeRepository.versionsOf): the
 * remembered choice — an episode's own, then its show's — over every copy of it, including
 * several entries on one server. GETs only; what doesn't answer adds nothing.
 */
import { JellyfinApi } from "./api/jellyfin";
import { PlexApi } from "./api/plex";
import type { MediaServerApi } from "./api/server";
import type { App } from "./app";
import { serverKey, type MediaItem } from "./model";
import { chooseFile, copiesOfEntries, expandFiles, fileChoice, nextFiles, pairEpisodes, pickFile, preferredEntry, sameNumber, seriesChoice, seriesChoiceKey, startedEntry, withinCap } from "./playableFiles";
import { onServersChanged } from "./libraryEvents";
import { versionTitleKey } from "./policies";
import { conversionCaps, isLanUrl, preferredSource } from "./prefs";
import { isOffline } from "./serverOffline";
import type { ServerConfig } from "./store";
import { sameEpisodes, sameShows, sameOnServer, sameTitle, serverOf } from "./titleIdentity";
import { rememberedVersion, rememberVersion } from "./versionChoices";

type Api = PlexApi | JellyfinApi;
const cfgServer = (c: ServerConfig): string => serverKey(c.kind, c.kind === "plex" ? c.machineId : c.serverId);
const real = (a: unknown): a is Api => !!a && typeof (a as Api).episodes === "function";

/** [e]'s server, when signed in. */
export function apiOf(app: App, e: MediaItem): Api | undefined {
  if (app.demo) return undefined;
  const list = app.apis() as unknown as Api[];
  return list.filter((a) => a.cfg && cfgServer(a.cfg as ServerConfig) === serverOf(e))[0] ?? list.filter((a) => a.kind === e.kind)[0];
}

/** The library entry behind [e], no file chosen. */
export function copyOf(e: MediaItem): MediaItem {
  return e.fileId === undefined ? e : { ...e, fileId: undefined };
}
export const copiesOf = (entries: MediaItem[]): MediaItem[] => copiesOfEntries(entries).map(copyOf);

// ── the choice ──────────────────────────────────────────────────────────────────────────

/** An episode without provider ids goes by its show and number (each of its files may be an item of its own). */
function ownKey(entries: MediaItem[]): string | null {
  const e = entries[0];
  if (!e) return null;
  if (e.type === "episode" && e.season != null && e.episode != null && entries.every((x) => !Object.keys(x.providerIds ?? {}).length)) {
    const s = seriesChoiceKey(e);
    if (s) return `${s}:${e.season}:${e.episode}`;
  }
  return versionTitleKey(entries);
}

/** Index of the one of [entries] (files of one title) to offer and play. */
export function pickEntry(app: App, entries: MediaItem[]): number {
  if (entries.length < 2) return 0;
  const s = app.store.settings();
  const fits = (e: MediaItem) => {
    const api = apiOf(app, e);
    return !api || withinCap(e.media, conversionCaps(s, isLanUrl(api.cfg.baseUrl)));
  };
  return pickFile(entries, rememberedVersion(ownKey(entries), app.demo) ?? rememberedVersion(versionTitleKey(entries), app.demo), rememberedVersion(seriesChoiceKey(entries[0]), app.demo), fits, (e) => preferredEntry(e, preferredSource(s), !isOffline(e.kind)));
}

/** The copy a card's Play plays from the start: the remembered or default one of those the card stands for. */
export function cardCopy(app: App, item: MediaItem): MediaItem {
  if ((item.type !== "movie" && item.type !== "episode") || !item.versions || item.versions.length < 2) return item;
  const entries = expandFiles(item.versions);
  return { ...entries[pickEntry(app, entries)], positionMs: 0 };
}

/** The user picked [entry], one of [entries]; an episode's show remembers what it was like. */
export function rememberEntry(app: App, entries: MediaItem[], entry: MediaItem): void {
  rememberVersion(ownKey(entries), fileChoice(entry), app.demo);
  rememberVersion(seriesChoiceKey(entry), seriesChoice(entry), app.demo);
}

/** Whether something was picked for this episode or its show. */
export const choiceKnown = (app: App, e: MediaItem): boolean =>
  rememberedVersion(ownKey([e]), app.demo) !== null || rememberedVersion(seriesChoiceKey(e), app.demo) !== null;

/** [item] with its file to play, when none was chosen on the way here and it has several. */
export function ownFile(app: App, item: MediaItem): MediaItem {
  if (item.fileId !== undefined || !item.files || item.files.length < 2) return item;
  const entries = expandFiles([item]);
  return entries[pickEntry(app, entries)] ?? item;
}

// ── looking copies up ───────────────────────────────────────────────────────────────────

/** [title] (a movie / show) on every server, also where a copy is known already: two libraries can have it. Listing rows. */
export async function findCopies(app: App, title: MediaItem, only?: Api): Promise<MediaItem[]> {
  if (app.demo || (title.type !== "movie" && title.type !== "show")) return [];
  const apis = only ? [only] : (app.apis() as unknown as Api[]);
  const ids = title.providerIds ?? {};
  const found = await Promise.all(apis.map(async (a) => {
    let list: MediaItem[] = [];
    if (a.kind === "plex" && (a as PlexApi).byGuids) {
      const guids = Object.keys(ids).map((k) => `${k}://${ids[k]}`);
      list = guids.length ? await (a as PlexApi).byGuids(guids).catch(() => []) : [];
    } else if ((a as JellyfinApi).byTitle) {
      // (Jellyfin ignores an id filter on /Items: by title, then confirmed by the ids)
      list = await (a as JellyfinApi).byTitle(title.title, title.type as "movie" | "show").catch(() => []);
    }
    return list.filter((x) => x.type === title.type && (serverOf(x) === serverOf(title) ? sameOnServer(title, x) : sameTitle(title, x)));
  }));
  return ([] as MediaItem[]).concat(...found);
}

/** Per show key, its other copies on its server (asked once per visit). */
const otherShowsOf: Record<string, Promise<MediaItem[]>> = {};
export function otherShows(app: App, api: Api, seriesId: string): Promise<MediaItem[]> {
  const key = `${cfgServer(api.cfg as ServerConfig)}:${seriesId}`;
  if (!otherShowsOf[key]) {
    otherShowsOf[key] = api.item(seriesId).then((s) => (s && s.type === "show" ? findCopies(app, s, api) : [])).then((l) => l.filter((s) => s.id !== seriesId));
    otherShowsOf[key].catch(() => { delete otherShowsOf[key]; });
  }
  return otherShowsOf[key].catch(() => []);
}
/** Forget what was asked: another user may see other copies. */
export function resetTitleFiles(): void { for (const k of Object.keys(otherShowsOf)) delete otherShowsOf[k]; }
onServersChanged(resetTitleFiles);

/** The episodes of the show's other copies on its server, one list per copy. */
export async function twinEpisodes(app: App, seriesId: string | undefined, of: MediaItem): Promise<MediaItem[][]> {
  const api = apiOf(app, of);
  if (!real(api) || !seriesId) return [];
  const shows = await otherShows(app, api, seriesId);
  return Promise.all(shows.map((s) => api.episodes(s).catch(() => [] as MediaItem[])));
}

/** The same episode on the servers none of [known] is from: inside each one's copy of the show. */
export async function episodeElsewhere(app: App, ep: MediaItem, known: MediaItem[]): Promise<MediaItem[]> {
  const own = apiOf(app, ep);
  if (!real(own) || !ep.seriesId) return [];
  const show = await own.item(ep.seriesId).catch(() => null);
  if (!show || show.type !== "show") return [];
  const have = known.map(serverOf);
  const apis = (app.apis() as unknown as Api[]).filter((a) => have.indexOf(cfgServer(a.cfg as ServerConfig)) < 0);
  const found = await Promise.all(apis.map(async (a) => {
    const copies = sameShows(await findCopies(app, show, a), show);
    const eps = await Promise.all(copies.map((s) => a.episodes(s).catch(() => [] as MediaItem[])));
    return sameEpisodes(([] as MediaItem[]).concat(...eps).filter((e) => sameNumber(e, ep)), ep);
  }));
  return ([] as MediaItem[]).concat(...found);
}

/**
 * Each group's files ([pairEpisodes]) where there is more than one, by its first episode's key. A
 * Plex listing doesn't say HDR or Atmos, which tell two files apart: those titles are read in full.
 */
export async function groupFiles(app: App, groups: MediaItem[][]): Promise<Record<string, MediaItem[]>> {
  const out: Record<string, MediaItem[]> = {};
  const several = groups.filter((g) => g.length > 1 || (g[0].files ?? []).length > 1);
  if (!several.length) return out;
  const api = apiOf(app, several[0][0]);
  const full: Record<string, MediaItem> = {};
  if (api && api.kind === "plex" && (api as PlexApi).files) {
    const ids = ([] as MediaItem[]).concat(...several).map((e) => e.id);
    (await (api as PlexApi).files(ids).catch(() => [] as MediaItem[])).forEach((x) => { full[x.key] = x; });
  }
  for (const g of several) {
    const entries = expandFiles(g.map((e) => { const f = full[e.key]; return f ? { ...e, files: f.files, media: f.media ?? e.media } : e; }));
    if (entries.length > 1) out[g[0].key] = entries;
  }
  return out;
}

async function chosen(app: App, group: MediaItem[]): Promise<MediaItem | null> {
  if (!group.length) return null;
  const entries = (await groupFiles(app, [group]))[group[0].key];
  return entries ? entries[pickEntry(app, entries)] : group[0];
}

/** The episode after [ep], as the file the choices say (its own, its show's, else the best one). */
export async function nextEpisodeFile(app: App, api: MediaServerApi, ep: MediaItem, seasonId?: string): Promise<MediaItem | null> {
  const own = api.following ? await api.following(ep, seasonId) : [await api.nextEpisode(ep, seasonId)].filter((x): x is MediaItem => !!x);
  const others = api.following ? await twinEpisodes(app, ep.seriesId, ep) : [];
  return chosen(app, nextFiles(ep, own, ([] as MediaItem[]).concat(...others)));
}

/** [ep] itself, or the file of it the choices say — maybe another library entry. */
export async function bestEpisodeFile(app: App, ep: MediaItem): Promise<MediaItem> {
  const api = apiOf(app, ep);
  if (!real(api) || ep.type !== "episode" || ep.season == null) return ep;
  const own = api.shelfEpisodes ? await api.shelfEpisodes(ep).catch(() => [] as MediaItem[]) : [];
  const group = pairEpisodes([[ep], own].concat(await twinEpisodes(app, ep.seriesId, ep))).filter((g) => g[0].key === ep.key)[0];
  return (await chosen(app, group)) ?? ep;
}

/**
 * What picking an episode in the player's list plays: [card] stands for its [group] (library
 * entries of one episode). One in progress goes on in the entry it was started in; else the
 * choices decide (with none made here; a known one is followed when the player opens).
 */
export function listEntry(app: App, card: MediaItem, group: MediaItem[] | undefined): MediaItem {
  if (!group) return card;
  const started = startedEntry(group);
  if (started) return started;
  if (choiceKnown(app, card)) return card;
  const files = expandFiles(group);
  return files[pickEntry(app, files)];
}

/** [full] (the title's detail answer) with the file [item] plays. */
export function sameFile(full: MediaItem, item: MediaItem): MediaItem | null {
  if (!full.files) return item.mediaSourceId && full.mediaSourceId && full.mediaSourceId !== item.mediaSourceId ? null : full;
  const f = full.files.filter((x) => (item.fileId !== undefined ? x.media.id === item.fileId
    : item.mediaSourceId ? x.mediaSourceId === item.mediaSourceId : item.partKey ? x.partKey === item.partKey : x === full.files![0]))[0];
  return f ? chooseFile(full, f) : null;
}
