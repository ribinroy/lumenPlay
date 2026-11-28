/**
 * The merged library: one Home across Plex, Jellyfin and Emby, the same title shown once
 * (de-duplicated by IMDb / TMDb / TVDb ids, as on Android). Pure functions are unit-tested;
 * [Library] wires them to the signed-in servers.
 */
import { JellyfinApi, type Identity } from "./api/jellyfin";
import { PlexApi } from "./api/plex";
import type { MediaItem } from "./model";
import type { ServerConfig } from "./store";

export interface Row { id: string; title: string; subtitle?: string; items: MediaItem[]; style?: "landscape" | "portrait" }

/** Identity of a title across servers: movies by provider id, episodes by show + S/E. */
export function dedupeKey(item: MediaItem): string | null {
  const p = item.providerIds;
  const ext = p.imdb ? `imdb:${p.imdb}` : p.tmdb ? `tmdb:${p.tmdb}` : p.tvdb ? `tvdb:${p.tvdb}` : null;
  if (item.type === "episode") {
    if (item.season == null || item.episode == null || !item.seriesTitle) return ext ? `ep:${ext}` : null;
    return `ep:${item.seriesTitle.toLowerCase()}:${item.season}:${item.episode}`;
  }
  return ext ? `${item.type}:${ext}` : null;
}

/** Keep the first occurrence of each title (callers order by preference first). */
export function dedupe(items: MediaItem[]): MediaItem[] {
  const seen = new Map<string, MediaItem>();
  const out: MediaItem[] = [];
  for (const it of items) {
    const k = dedupeKey(it) ?? it.key;
    const first = seen.get(k);
    if (first) {
      // the card remembers the other servers that have it (stacked source marks, version picker)
      if (it.kind !== first.kind && (first.alsoOn ?? []).indexOf(it.kind) < 0) first.alsoOn = (first.alsoOn ?? []).concat(it.kind);
      if (it.key !== first.key) first.versions = (first.versions ?? [first]).concat(it);
      continue;
    }
    const copy = { ...it, alsoOn: undefined, versions: undefined };
    seen.set(k, copy);
    out.push(copy);
  }
  return out;
}

/** Continue Watching: every server's in-progress titles, most recently played first, one per title. */
export function mergeContinue(lists: MediaItem[][]): MediaItem[] {
  const all = ([] as MediaItem[]).concat(...lists).filter((i) => (i.positionMs ?? 0) > 0);
  all.sort((a, b) => (b.lastPlayedAt ?? 0) - (a.lastPlayedAt ?? 0));
  return dedupe(all);
}

/** Recently added: newest first, one per title. */
export function mergeRecent(lists: MediaItem[][]): MediaItem[] {
  const all = ([] as MediaItem[]).concat(...lists);
  all.sort((a, b) => (b.addedAt ?? 0) - (a.addedAt ?? 0));
  return dedupe(all);
}

/** Up Next = next episodes not already in Continue Watching. */
export function mergeUpNext(lists: MediaItem[][], continueWatching: MediaItem[]): MediaItem[] {
  const inCw = new Set(continueWatching.map((i) => dedupeKey(i) ?? i.key));
  return dedupe(([] as MediaItem[]).concat(...lists)).filter((i) => !inCw.has(dedupeKey(i) ?? i.key));
}

export type Api = PlexApi | JellyfinApi;

export function apiFor(cfg: ServerConfig, id: Identity): Api {
  return cfg.kind === "plex" ? new PlexApi(cfg, id) : new JellyfinApi(cfg, id);
}

const safe = <T>(p: Promise<T[]>): Promise<T[]> => p.catch(() => [] as T[]);

/** Home rows for the signed-in servers (a server that fails just contributes nothing). */
export async function homeRows(apis: Api[]): Promise<Row[]> {
  const plex = apis.filter((a): a is PlexApi => a.kind === "plex");
  const jf = apis.filter((a): a is JellyfinApi => a.kind !== "plex");
  const [cwPlex, cwJf, upJf, recPlex, recJf, movJf] = await Promise.all([
    Promise.all(plex.map((a) => safe(a.onDeck()))),
    Promise.all(jf.map((a) => safe(a.resume()))),
    Promise.all(jf.map((a) => safe(a.nextUp()))),
    Promise.all(plex.map((a) => safe(a.recentlyAdded()))),
    Promise.all(jf.map((a) => safe(a.latest()))),
    Promise.all(jf.map((a) => safe(a.movies()))),
  ]);
  const cw = mergeContinue([...cwPlex, ...cwJf]);
  // Plex On Deck mixes "next episode" (no position) with resumes: those go to Up Next
  const plexNext = ([] as MediaItem[]).concat(...cwPlex).filter((i) => !(i.positionMs ?? 0));
  const up = mergeUpNext([...upJf, plexNext], cw);
  const recent = mergeRecent([...recPlex, ...recJf]);
  const movies = dedupe(([] as MediaItem[]).concat(...movJf, ...recPlex.map((l) => l.filter((i) => i.type === "movie"))));
  const sources = apis.map((a) => labelOf(a)).join(" + ");
  const rows: Row[] = [
    { id: "continue", title: "Continue Watching", subtitle: sources, items: cw, style: "landscape" },
    { id: "upnext", title: "Up Next", subtitle: "Next episodes", items: up, style: "landscape" },
    { id: "recent", title: "Recently Added", items: recent, style: "portrait" },
    { id: "movies", title: "Movies", subtitle: "Latest releases", items: movies, style: "portrait" },
  ];
  return rows.filter((r) => r.items.length > 0);
}

function labelOf(a: Api): string {
  return a.kind === "plex" ? "Plex" : a.kind === "emby" ? "Emby" : "Jellyfin";
}
