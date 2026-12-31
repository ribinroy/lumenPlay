/**
 * Details' missing / upcoming episodes: episodes Jellyfin / Emby know about but have no file for.
 * Port of core library/MissingEpisodes.kt + MissingEpisodesLoader.kt; spec/cases/missing-episodes.json
 * binds both. A missing episode is deliberately NOT a MediaItem: nothing that plays, counts, marks
 * or casts episodes can take one by mistake. Only Details reads these.
 */
import type { MediaItem, ServerKind } from "./model";
import { orderTabs, seasonLabel, type SeasonTab } from "./seasonTabs";

export const NOT_ON_SERVER = "Not on your server";
/** An empty season's line. */
export const NO_EPISODES = "No episodes on your server";

export interface MissingEpisode {
  /** "missing:<kind>:<serverId>:<id>" — never an item's key. */
  key: string;
  kind: ServerKind;
  serverId: string;
  id: string;
  title: string;
  seriesTitle?: string;
  season: number;
  episode: number;
  /** The last episode of an entry that spans several (`IndexNumberEnd`). */
  episodeEnd?: number;
  overview?: string;
  /** The server's premiere date as sent (`PremiereDate`); read it with [airOf]. */
  premiere?: string;
  /** Still / backdrop URL. */
  art?: string;
}

/** One card of the episode row: an episode that can be played, or one that isn't there. */
export type EpisodeCell = { real: MediaItem; missing?: undefined } | { missing: MissingEpisode; real?: undefined };

/** A file never spans more than this (a wild `IndexNumberEnd`). */
const MAX_SPAN = 100;
function span(from: number, to: number | undefined): number[] {
  const end = Math.min(Math.max(to == null ? from : to, from), from + MAX_SPAN);
  const out: number[] = [];
  for (let n = from; n <= end; n++) out.push(n);
  return out;
}

/**
 * [candidates] of [season] that no server has: an episode in [present] (every server's) with the
 * same season + number — or a multi-episode file spanning it — means it isn't missing. An entry
 * spanning several is dropped only when all of them are there. One per number, in episode order.
 */
export function selectMissing(candidates: MissingEpisode[], present: MediaItem[], season: number): MissingEpisode[] {
  const have: Record<number, true> = {};
  for (const e of present) {
    if (e.type !== "episode" || e.season !== season || e.episode == null) continue;
    for (const n of span(e.episode, e.episodeEnd)) have[n] = true;
  }
  const seen: Record<number, true> = {};
  return byNumber(candidates.filter((c) => c.season === season && span(c.episode, c.episodeEnd).some((n) => !have[n])))
    .filter((c) => (seen[c.episode] ? false : (seen[c.episode] = true)));
}

/** (stable on old engines too) */
function byNumber(list: MissingEpisode[]): MissingEpisode[] {
  return list.map((m, i) => ({ m, i })).sort((a, b) => a.m.episode - b.m.episode || a.i - b.i).map((x) => x.m);
}

/** [real] (kept in its order) with each of [missing] before the first later episode of its season. */
export function episodeCells(real: MediaItem[], missing: MissingEpisode[]): EpisodeCell[] {
  const out: EpisodeCell[] = real.map((e): EpisodeCell => ({ real: e }));
  for (const m of byNumber(missing)) {
    let at = out.length;
    for (let i = 0; i < out.length; i++) {
      const r = out[i].real;
      if (r && r.season === m.season && (r.episode == null ? Infinity : r.episode) > m.episode) { at = i; break; }
    }
    out.splice(at, 0, { missing: m });
  }
  return out;
}

/** [upcoming] = still to air; [date] ("yyyy-mm-dd", the viewer's calendar) null = the server doesn't say. */
export interface Air { upcoming: boolean; date: string | null; today: boolean }

const ISO = /^(\d{4})-(\d{2})-(\d{2})(?:T(\d{2}):(\d{2}):(\d{2})(?:\.\d+)?(Z|[+-]\d{2}:?\d{2})?)?$/;
const MINUTE = 60_000;
const DAY = 86_400_000;
const MIN_YEAR = 1900; // "0001-01-01": the server's empty date

function parsePremiere(s: string | undefined | null): number | null {
  const m = ISO.exec((s || "").trim());
  if (!m || Number(m[1]) < MIN_YEAR) return null;
  const n = (i: number) => Number(m[i] || 0);
  const t = Date.UTC(n(1), n(2) - 1, n(3), n(4), n(5), n(6));
  const d = new Date(t);
  // out-of-range fields roll over in Date.UTC: not a date
  if (d.getUTCMonth() !== n(2) - 1 || d.getUTCDate() !== n(3) || d.getUTCHours() !== n(4) || d.getUTCMinutes() !== n(5)) return null;
  const z = m[7];
  if (!z || z === "Z") return t;
  const digits = z.slice(1).replace(":", "");
  return t - (z[0] === "-" ? -1 : 1) * (Number(digits.slice(0, 2)) * 60 + Number(digits.slice(2))) * MINUTE;
}

const isoDay = (ms: number): string => new Date(ms).toISOString().slice(0, 10);
/** Minutes the device's clock is ahead of UTC at [ms]. */
const deviceOffset = (ms: number): number => -new Date(ms).getTimezoneOffset();

/**
 * What a server's premiere date means at [now] ([offset]: the viewer's minutes ahead of UTC).
 * Midnight (UTC, or the viewer's own) is a bare date: that calendar day, not a time — today still
 * counts as upcoming. Any other time of day is a real moment: upcoming until it has passed.
 */
export function airOf(premiere: string | undefined | null, now: number, offset: (ms: number) => number = deviceOffset): Air {
  const p = parsePremiere(premiere);
  if (p == null) return { upcoming: false, date: null, today: false };
  const today = isoDay(now + offset(now) * MINUTE);
  const local = p + offset(p) * MINUTE;
  let date: string, upcoming: boolean;
  if (p % DAY === 0) { date = isoDay(p); upcoming = date >= today; }
  else if (local % DAY === 0) { date = isoDay(local); upcoming = date >= today; }
  else { date = isoDay(local); upcoming = p > now; }
  return { upcoming, date, today: date === today };
}

// ── the words on the card and its sheet (Android MissingText) ──

export const missingCode = (e: MissingEpisode): string => `S${e.season} · E${e.episode}${e.episodeEnd != null && e.episodeEnd > e.episode ? `–${e.episodeEnd}` : ""}`;
export const missingTitle = (e: MissingEpisode): string => e.title.trim() || `Episode ${e.episode}`;

const NEAR_DAYS = 182;
/** "14 Jan" the way the device's language writes it, with the year only when it is more than half a year away. */
function dayText(date: string, now: number): string {
  const [y, m, d] = date.split("-").map(Number);
  const opts: Intl.DateTimeFormatOptions = { day: "numeric", month: "short" };
  if (Math.abs(new Date(y, m - 1, d).getTime() - now) > NEAR_DAYS * DAY) opts.year = "numeric";
  return new Date(y, m - 1, d).toLocaleDateString(undefined, opts);
}

/** "Not on your server" / "Airs 14 Jan" / "Airs today". */
export function missingStatus(e: MissingEpisode, now = Date.now()): string {
  const a = airOf(e.premiere, now);
  if (!a.upcoming || !a.date) return NOT_ON_SERVER;
  return a.today ? "Airs today" : `Airs ${dayText(a.date, now)}`;
}

/** The sheet's second line: the card's, plus when a missing one aired. */
export function missingSheetSub(e: MissingEpisode, now = Date.now()): string {
  const a = airOf(e.premiere, now);
  return [missingCode(e), missingStatus(e, now), a.date && !a.upcoming ? `Aired ${dayText(a.date, now)}` : null].filter(Boolean).join(" · ");
}

// ── season tabs ──

/** [tabs] plus the entirely missing seasons, in series order; a missing one never counts as something to watch. */
export function withMissingSeasons(tabs: SeasonTab[], missing: SeasonTab[]): SeasonTab[] {
  return orderTabs(tabs.concat(missing.filter((m) => !tabs.some((t) => t.number === m.number)).map((m) => ({ ...m, unwatched: false }))));
}

// ── asking the servers ──

/** A season as a server lists it; [virtual] = no folder of its own (missing, or just not in one). */
export interface KnownSeason { id: string; number: number | null; virtual: boolean }

/** What the loader needs from a server (JellyfinApi; Plex has no such data: [missingEpisodes] absent). */
export interface MissingSource {
  readonly kind: ServerKind;
  /** Every episode of the show that has a file. */
  episodes(show: MediaItem): Promise<MediaItem[]>;
  knownSeasons?(showId: string): Promise<KnownSeason[]>;
  /** The season's episodes without a file. */
  missingEpisodes?(seasonId: string): Promise<MissingEpisode[]>;
}

/**
 * One Details page's questions (GETs, after the page's own data; answers kept for the page).
 * Plex-only titles ask nothing. When a server can't answer whether it has the episodes, none are
 * reported: "not on your server" is never a guess.
 */
export class MissingLoader {
  private seasonLists: Record<string, Promise<KnownSeason[]>> = {};
  private episodeLists: Record<string, Promise<MediaItem[]>> = {};
  private found: Record<number, Promise<MissingEpisode[]>> = {};

  /** [copies]: every server's copy of the show (or of an episode of it). */
  constructor(private copies: MediaItem[], private sources: MissingSource[]) {}

  /** Each server's copy as its show, once per server. */
  private shows(): Array<{ src: MissingSource; show: MediaItem }> {
    const out: Array<{ src: MissingSource; show: MediaItem }> = [];
    for (const c of this.copies) {
      const id = c.type === "show" ? c.id : c.type === "episode" ? c.seriesId : undefined;
      const src = this.sources.filter((s) => s.kind === c.kind)[0];
      if (!id || !src || out.some((o) => o.src === src && o.show.id === id)) continue;
      out.push({ src, show: c.type === "show" ? c : { ...c, id, type: "show" } });
    }
    return out;
  }

  private seasonsOf(src: MissingSource, showId: string): Promise<KnownSeason[]> {
    const k = `${src.kind}|${showId}`;
    return this.seasonLists[k] || (this.seasonLists[k] = src.knownSeasons ? src.knownSeasons(showId).catch(() => [] as KnownSeason[]) : Promise.resolve([]));
  }

  private present(): Promise<MediaItem[]> {
    return Promise.all(this.shows().map(({ src, show }) => {
      const k = `${src.kind}|${show.id}`;
      return this.episodeLists[k] || (this.episodeLists[k] = src.episodes(show));
    })).then((l) => l.reduce((a, b) => a.concat(b), [] as MediaItem[]));
  }

  /** The show's episodes on [item]'s server are known already (the page loaded them). */
  know(item: MediaItem, episodes: MediaItem[]): void {
    const hit = this.shows().filter((s) => s.src.kind === item.kind)[0];
    if (hit) this.episodeLists[`${hit.src.kind}|${hit.show.id}`] = Promise.resolve(episodes);
  }

  private get asks(): boolean { return this.shows().some((s) => !!s.src.missingEpisodes); }

  /** Seasons a server lists that no server has a single episode of. */
  async seasons(): Promise<SeasonTab[]> {
    if (!this.asks) return [];
    const lists = await Promise.all(this.shows().map(({ src, show }) => this.seasonsOf(src, show.id)));
    const virtual = lists.reduce((a, b) => a.concat(b), [] as KnownSeason[]).filter((s) => s.virtual && s.number != null);
    if (!virtual.length) return [];
    let present: MediaItem[];
    try { present = await this.present(); } catch { return []; }
    const out: SeasonTab[] = [];
    for (const s of virtual) {
      if (present.some((e) => e.season === s.number) || out.some((t) => t.number === s.number)) continue;
      out.push({ id: s.id, number: s.number, label: seasonLabel(s.number), unwatched: false });
    }
    return out;
  }

  /** The episodes of [season] no server has. */
  episodes(season: number): Promise<MissingEpisode[]> {
    return this.found[season] || (this.found[season] = this.load(season));
  }

  private async load(season: number): Promise<MissingEpisode[]> {
    if (!this.asks) return [];
    const lists = await Promise.all(this.shows().map(async ({ src, show }) => {
      if (!src.missingEpisodes) return [];
      const ids = (await this.seasonsOf(src, show.id)).filter((s) => s.number === season).map((s) => s.id);
      const per = await Promise.all(ids.map((id) => (src.missingEpisodes as (id: string) => Promise<MissingEpisode[]>)(id).catch(() => [] as MissingEpisode[])));
      return per.reduce((a, b) => a.concat(b), [] as MissingEpisode[]);
    }));
    const candidates = lists.reduce((a, b) => a.concat(b), [] as MissingEpisode[]);
    if (!candidates.length) return [];
    try { return selectMissing(candidates, await this.present(), season); } catch { return []; }
  }
}
