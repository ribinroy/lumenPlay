/**
 * The Movies / Shows filters besides library and genre (core library/LibraryFilters.kt; both
 * replay spec/cases/library-filters.json). They combine, and ONE copy of a title has to meet all
 * of them; the watched state alone is the title's: watched on any server = watched, so neither
 * Unwatched nor In progress shows it (LibraryPager's `watched`). A show is watched when no
 * episode is left, in progress once one is watched; it is 4K / HDR when an episode is.
 */
import type { Page } from "./browse";
import { sortKey } from "./browse";
import { ageLabel, KIDS_AGES, minAge } from "./kids";
import { KIND_LABEL, type MediaItem, type ServerKind } from "./model";

export type WatchFilter = "unwatched" | "in_progress";
export interface LibraryFilters {
  watch?: WatchFilter; uhd?: boolean; hdr?: boolean;
  /** First year of a decade; 0 = everything before 1950. */
  decade?: number;
  /** One year of [decade]. */
  year?: number;
  /** Rated for this age or younger, whatever the country; unrated titles never are. */
  maxAge?: number;
}
/** What a grid asks for besides library, sort and genre. [letter]: where an A–Z listing starts. */
export interface BrowseMore { filters: LibraryFilters; letter: string | null }

const WATCH: Array<[WatchFilter, string]> = [["unwatched", "Unwatched"], ["in_progress", "In progress"]];
const FIRST_DECADE = 1950;
const OLDER = 0;
const FIRST_YEAR = 1888;

const decadeLabel = (d: number): string => (d === OLDER ? `Before ${FIRST_DECADE}` : `${d}s`);

function span(f: LibraryFilters): [number, number] | null {
  if (f.year != null) return [f.year, f.year];
  if (f.decade == null) return null;
  return f.decade === OLDER ? [FIRST_YEAR, FIRST_DECADE - 1] : [f.decade, f.decade + 9];
}

/** What is on, in the sheet's order: "Unwatched", "4K", "2010s", "Up to 12". */
export function filterWords(f: LibraryFilters): string[] {
  const out: string[] = [];
  for (const [id, label] of WATCH) if (f.watch === id) out.push(label);
  if (f.uhd) out.push("4K");
  if (f.hdr) out.push("HDR");
  if (f.year != null) out.push(String(f.year));
  else if (f.decade != null) out.push(decadeLabel(f.decade));
  if (f.maxAge != null) out.push(ageLabel(f.maxAge));
  return out;
}
export const noFilters = (f: LibraryFilters): boolean => !filterWords(f).length;
/** The same filters = the same key. */
export const filtersKey = (f: LibraryFilters): string => filterWords(f).join("+") || "*";

export const isWatchedTitle = (i: MediaItem): boolean =>
  i.type === "show" ? (i.unwatched != null ? i.unwatched === 0 : !!i.played) : !!i.played && !((i.positionMs ?? 0) > 0); // (being watched again = in progress)
const inProgress = (i: MediaItem): boolean => (i.type === "show" ? !isWatchedTitle(i) && !!i.started : (i.positionMs ?? 0) > 0);

/** [item] (one copy) meets the filters it can be judged by itself; picture: only with [picture]. */
export function matchesFilters(f: LibraryFilters, item: MediaItem, picture = true): boolean {
  if (f.watch === "unwatched" && isWatchedTitle(item)) return false;
  if (f.watch === "in_progress" && !inProgress(item)) return false;
  const y = span(f);
  if (y && (item.year == null || item.year < y[0] || item.year > y[1])) return false;
  if (f.maxAge != null) { const a = minAge(item.rating); if (a === null || a > f.maxAge) return false; }
  if (!picture || (!f.uhd && !f.hdr)) return true;
  // one file has to be both (4K beside an HDR 1080p file isn't "4K HDR")
  return (item.files ?? [{ media: item.media }]).some(({ media: m }) => !!m && (!f.uhd || m.resolution === "4K") && (!f.hdr || !!m.hdr));
}

/** The server's rating labels (any country's) that the age lets through. */
export const ratingsFor = (f: LibraryFilters, labels: string[]): string[] =>
  labels.filter((l) => { const a = minAge(l); return f.maxAge != null && a !== null && a <= f.maxAge; });

/** Plex's own filters (`/library/sections/{id}/all`), fields of a show's episodes scoped `episode.`. */
export function plexFilterParams(f: LibraryFilters, shows: boolean): Record<string, string> {
  const of = shows ? "episode." : "";
  const p: Record<string, string> = {};
  if (f.watch === "unwatched") p[`${of}unwatched`] = "1";
  // (a show in progress: episodes left; that some are watched is checked on the answer)
  if (f.watch === "in_progress") p[shows ? "episode.unwatched" : "inProgress"] = "1";
  if (f.uhd) p[`${of}resolution`] = "4k";
  if (f.hdr) p[`${of}hdr`] = "1";
  if (f.year != null) p.year = String(f.year);
  else if (f.decade === OLDER) p["year<<"] = String(FIRST_DECADE);
  else if (f.decade != null) p.decade = String(f.decade);
  return p;
}

/**
 * Jellyfin's / Emby's own filters (`/Items`). Left to [matchesFilters] because the server can't or
 * isn't reliable: a show's watched state (Jellyfin 10.11 takes one watched episode for all), HDR,
 * and on Emby 4K.
 */
export function jellyfinFilterParams(f: LibraryFilters, shows: boolean, emby: boolean): Record<string, string> {
  const p: Record<string, string> = {};
  if (!shows && f.watch === "unwatched") p.IsPlayed = "false";
  if (!shows && f.watch === "in_progress") p.Filters = "IsResumable";
  if (f.uhd && !shows && !emby) p.Is4K = "true";
  const y = span(f);
  if (y) { const all: number[] = []; for (let i = y[0]; i <= y[1]; i++) all.push(i); p.Years = all.join(","); }
  return p;
}

/** Shows whose picture this server can't tell: with that filter on, its shows are left out. */
export const pictureUnknown = (f: LibraryFilters, server: ServerKind): boolean => (!!f.hdr && server !== "plex") || (!!f.uhd && server === "emby");

/** The sheet's line about it, null = nothing to say. */
export function filterNote(f: LibraryFilters, shows: boolean, servers: ServerKind[]): string | null {
  const out = shows ? (["plex", "jellyfin", "emby"] as ServerKind[]).filter((k) => servers.indexOf(k) >= 0 && pictureUnknown(f, k)) : [];
  return out.length ? `${out.map((k) => KIND_LABEL[k]).join(" and ")} can't tell which shows are in ${f.hdr ? "HDR" : "4K"}, so their shows are left out.` : null;
}

// ── the sheet ───────────────────────────────────────────────────────────────────────────

export interface ChipOption { id: string; label: string; on: boolean }
export interface ChipSection { title: string; options: ChipOption[] }

/** The Filter sheet's groups. A chosen decade opens its years. */
export function filterSections(f: LibraryFilters, thisYear: number): ChipSection[] {
  const all = (id: string, on: boolean): ChipOption => ({ id, label: "All", on });
  const decades: number[] = [];
  for (let d = Math.floor(thisYear / 10) * 10; d >= FIRST_DECADE; d -= 10) decades.push(d);
  decades.push(OLDER);
  const out: ChipSection[] = [
    { title: "Watched", options: [all("watch:", !f.watch)].concat(WATCH.map(([id, label]) => ({ id: `watch:${id}`, label, on: f.watch === id }))) },
    { title: "Picture", options: [all("picture:", !f.uhd && !f.hdr), { id: "picture:4k", label: "4K", on: !!f.uhd }, { id: "picture:hdr", label: "HDR", on: !!f.hdr }] },
    { title: "Year", options: [all("decade:", f.decade == null)].concat(decades.map((d) => ({ id: `decade:${d}`, label: decadeLabel(d), on: f.decade === d }))) },
  ];
  if (f.decade) {
    const years: number[] = [];
    for (let y = f.decade; y <= Math.min(f.decade + 9, thisYear); y++) years.push(y);
    out.push({ title: decadeLabel(f.decade), options: [all("year:", f.year == null)].concat(years.map((y) => ({ id: `year:${y}`, label: String(y), on: f.year === y }))) });
  }
  out.push({ title: "Age rating", options: [all("age:", f.maxAge == null)].concat(KIDS_AGES.map((a) => ({ id: `age:${a}`, label: ageLabel(a), on: f.maxAge === a }))) });
  return out;
}

/** [f] after the option [id] was pressed; an option that is on goes off. */
export function pickFilter(f: LibraryFilters, id: string): LibraryFilters {
  const [what, v] = id.split(":");
  const n = v ? Number(v) : undefined;
  const to: LibraryFilters = { ...f };
  if (what === "watch") to.watch = v && v !== f.watch ? (v as WatchFilter) : undefined;
  else if (what === "picture") { if (v === "4k") to.uhd = !f.uhd; else if (v === "hdr") to.hdr = !f.hdr; else to.uhd = to.hdr = false; }
  else if (what === "decade") { to.decade = n !== f.decade ? n : undefined; to.year = undefined; }
  else if (what === "year") to.year = n !== f.year ? n : undefined;
  else if (what === "age") to.maxAge = n !== f.maxAge ? n : undefined;
  return to;
}

/** The Filter chip: "All" / the one that is on / how many are. */
export function filterChipValue(f: LibraryFilters): string { const w = filterWords(f); return !w.length ? "All" : w.length === 1 ? w[0] : `${w.length} on`; }

/** Nothing to show: what was asked for, null = no filter is on. */
export function filterEmptyText(noun: string, genre: string | null, f: LibraryFilters, letter: string | null): string | null {
  const what = (genre ? [genre] : []).concat(filterWords(f));
  const from = letter ? ` from ${letter} on` : "";
  return what.length ? `No ${noun}${from} match ${what.join(" · ")}` : letter ? `No ${noun}${from}` : null;
}

// ── jump to a letter ────────────────────────────────────────────────────────────────────

export const LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ".split("");
const WINDOW = 60;

/** [item] sorts before [letter]: articles and accents don't count, digits come first. */
export function beforeLetter(item: MediaItem, letter: string): boolean {
  const c = sortKey(item).slice(0, 1);
  return (c.normalize("NFD").slice(0, 1) || c) < letter.toLowerCase();
}

/**
 * Where [letter] starts in a server's A–Z listing: a search over its own order with one-row pages
 * (the servers' "name starts with" filters disagree about articles and, on Jellyfin 10.11, skip
 * the letter itself). A handful of requests, three at a time.
 */
export function letterStart(letter: string, page: (start: number, size: number) => Promise<Page>): Promise<number> {
  return startOf(page, (i) => beforeLetter(i, letter));
}
/** The first row of a sorted listing that isn't [before]. */
export async function startOf<T>(page: (start: number, size: number) => Promise<{ items: T[]; total: number }>, before: (x: T) => boolean): Promise<number> {
  const first = await page(0, 1);
  let lo = 0, hi = first.total;
  if (hi <= 0 || (first.items[0] && !before(first.items[0]))) return 0;
  while (hi - lo > WINDOW) {
    const at = [1, 2, 3].map((n) => lo + Math.floor(((hi - lo) * n) / 4));
    const is = await Promise.all(at.map((p) => page(p, 1).then((r) => !!r.items[0] && before(r.items[0]))));
    const i = is.indexOf(false), n = i < 0 ? at.length : i;
    if (n > 0) lo = at[n - 1];
    if (n < at.length) hi = at[n];
  }
  return lo + (await page(lo, Math.max(1, hi - lo))).items.filter(before).length;
}

/** Pages of a filtered listing, from a letter on: where it starts is looked up once per listing ([key]). */
export class FilteredPages {
  private starts: Record<string, number> = {};
  async page(key: string, letter: string | null, start: number, size: number, matches: (i: MediaItem) => boolean, read: (start: number, size: number) => Promise<Page>): Promise<Page> {
    let skip = 0;
    if (letter) {
      if (start === 0 || this.starts[key] === undefined) this.starts[key] = await letterStart(letter, read);
      skip = this.starts[key];
    }
    const p = await read(start + skip, size);
    return { items: p.items.filter((i) => matches(i) && (!letter || !beforeLetter(i, letter))), total: Math.max(0, p.total - skip), scanned: p.scanned ?? p.items.length };
  }
}

/** Every row of a paged answer (500 at a time; a library beyond 20 000 rows is cut there). */
export async function allRows(read: (start: number, size: number) => Promise<Page>): Promise<MediaItem[]> {
  const out: MediaItem[] = [];
  for (let start = 0; start < 20_000;) {
    const p = await read(start, 500);
    out.push(...p.items);
    const n = p.scanned ?? p.items.length;
    start += n;
    if (n <= 0 || start >= p.total) break;
  }
  return out;
}
