/**
 * Details' season tabs (port of core SeasonTabs.kt; spec/cases/season-tabs.json binds both):
 * a show's seasons in order — numbered ones first, then Specials (season 0), then unnumbered
 * ones — one per id, and the tab the page opens on. One season (or none) = no tabs.
 */
import type { MediaItem } from "./model";
import { isInProgress } from "./policies";

export const SPECIALS = 0;

export interface SeasonTab {
  /** The season's id on its server (web: its episodes' seasonId, else "s<number>"). */
  id: string;
  number: number | null;
  label: string;
  /** Something in it is still to watch. */
  unwatched: boolean;
}

export function seasonLabel(n: number | null, title?: string | null): string {
  if (n == null) { const t = (title || "").trim(); return t || "Season"; }
  return n === SPECIALS ? "Specials" : `Season ${n}`;
}

const group = (n: number | null): number => (n == null ? 2 : n === SPECIALS ? 1 : 0);

/** [tabs] in series order (stable within a group). */
export function orderTabs(tabs: SeasonTab[]): SeasonTab[] {
  return tabs.map((t, i) => ({ t, i }))
    .sort((a, b) => group(a.t.number) - group(b.t.number) || (a.t.number || 0) - (b.t.number || 0) || a.i - b.i)
    .map((x) => x.t);
}

/** A show's children (seasons among them) → its tabs (Android's path; the spec cases). */
export function seasonTabs(children: MediaItem[]): SeasonTab[] {
  const seen: Record<string, true> = {};
  const out: SeasonTab[] = [];
  for (const c of children) {
    if (c.type !== "season" || seen[c.id]) continue;
    seen[c.id] = true;
    const n = c.season == null ? null : c.season;
    out.push({ id: c.id, number: n, label: seasonLabel(n, c.title), unwatched: !c.played && (c.unwatched || 0) > 0 });
  }
  return orderTabs(out);
}

/** The web app's path: a show's episodes (it loads them all at once) → its seasons as tabs. */
export function tabsFromEpisodes(episodes: MediaItem[]): SeasonTab[] {
  const by: Record<string, SeasonTab> = {};
  const out: SeasonTab[] = [];
  for (const e of episodes) {
    if (e.type !== "episode" || e.season == null) continue;
    const key = `s${e.season}`;
    let t = by[key];
    if (!t) { t = { id: e.seasonId || key, number: e.season, label: seasonLabel(e.season), unwatched: false }; by[key] = t; out.push(t); }
    if (!e.played) t.unwatched = true;
  }
  return orderTabs(out);
}

/** The tab a page opens on: an episode's own season (id, else number); a show's first regular season with something left; else 0. -1 = none. */
export function initialTab(tabs: SeasonTab[], item: MediaItem): number {
  if (!tabs.length) return -1;
  if (item.type === "episode") {
    const byId = item.seasonId ? tabs.findIndex((t) => t.id === item.seasonId) : -1;
    if (byId >= 0) return byId;
    const byNumber = item.season != null ? tabs.findIndex((t) => t.number === item.season) : -1;
    return Math.max(0, byNumber);
  }
  const i = tabs.findIndex((t) => t.unwatched && t.number != null && t.number !== SPECIALS);
  return i >= 0 ? i : 0;
}

/**
 * What a show's Play plays, out of [episodes] — the season the page opened on ([initialTab]: Specials
 * skipped): the episode in progress, else the first unwatched one, else the first (core SeasonTabs.playTarget).
 */
export function playTarget(episodes: MediaItem[]): MediaItem | null {
  return episodes.filter(isInProgress)[0] || episodes.filter((e) => !e.played)[0] || episodes[0] || null;
}

/** Tabs show for more than one season. */
export const showTabs = (tabs: SeasonTab[]): boolean => tabs.length > 1;

/** A tab's episodes out of the show's (in episode order). */
export function seasonEpisodes(all: MediaItem[], tab: SeasonTab): MediaItem[] {
  return all.filter((e) => e.type === "episode" && e.season === tab.number)
    .sort((a, b) => (a.episode == null ? 1e9 : a.episode) - (b.episode == null ? 1e9 : b.episode));
}
