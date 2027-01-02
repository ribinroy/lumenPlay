/**
 * Movies / Shows grids, as on Android (core library/Browse.kt + LibraryPager.kt): the sorts and
 * their comparators, the genre merge, and one merged, paged listing over several libraries
 * (possibly on different servers). Every library is paged server-side with the same sort; the
 * pager k-way merges the streams by the equivalent comparator and shows a title that is in
 * several libraries once (same IMDb / TMDb / TVDb id, or title + year across servers), the
 * other copies becoming its versions. Pure: the fetches are injected (unit-tested).
 */
import { asTitle, Grouper } from "./titleIdentity";
import type { MediaItem, ServerKind } from "./model";
import { scoreText } from "./titleMeta";

export type BrowseSort = "added" | "title" | "year" | "rating" | "lastPlayed";

/** Sort ids + labels in Android's order (BrowseSort.entries). */
export const SORTS: Array<[BrowseSort, string]> = [
  ["added", "Recently added"], ["title", "A–Z"], ["year", "Year"], ["rating", "Rating"], ["lastPlayed", "Last played"],
];
export const sortLabel = (s: BrowseSort): string => (SORTS.filter((x) => x[0] === s)[0] ?? SORTS[0])[1];

export type BrowseKind = "movies" | "shows";

export interface Library { kind: ServerKind; serverId: string; serverName: string; id: string; title: string; type: BrowseKind | "other" }
export const libraryKey = (l: Library): string => `${l.kind}:${l.serverId}:${l.id}`;

/** [scanned]: server rows the page covered, when some were dropped (e.g. collections); default items.length. */
export interface Page { items: MediaItem[]; total: number; scanned?: number }

// ── ordering ────────────────────────────────────────────────────────────────────────────

const ARTICLES = ["the ", "a ", "an "];

/** "The Matrix" → "matrix": what both servers sort by (articles dropped, case folded). */
export function normalizeTitle(raw: string): string {
  const t = raw.trim().toLowerCase();
  for (const a of ARTICLES) if (t.indexOf(a) === 0 && t.length > a.length) return t.slice(a.length).replace(/^\s+/, "");
  return t;
}
export const sortKey = (i: MediaItem): string => normalizeTitle(i.sortTitle ?? i.title);

/** "2024-03-01" / "2024" → comparable string (release date first, else year). */
export function releaseKey(i: MediaItem): string | undefined {
  if (i.releaseDate) return i.releaseDate;
  return i.year != null ? ("000" + i.year).slice(-4) : undefined;
}

const byTitle = (a: MediaItem, b: MediaItem): number => { const x = sortKey(a), y = sortKey(b); return x < y ? -1 : x > y ? 1 : 0; };

/** Descending with missing values last (Kotlin nullsLast(reverseOrder())). */
function descNullsLast<T extends number | string>(get: (i: MediaItem) => T | undefined): (a: MediaItem, b: MediaItem) => number {
  return (a, b) => {
    const x = get(a), y = get(b);
    if (x == null && y == null) return 0;
    if (x == null) return 1;
    if (y == null) return -1;
    return x < y ? 1 : x > y ? -1 : 0;
  };
}

/** Newest release first, undated last. */
export const byRelease = descNullsLast(releaseKey);

/** The order the servers return for [sort] (ties fall back to the title). */
export function comparator(sort: BrowseSort): (a: MediaItem, b: MediaItem) => number {
  const first = sort === "added" ? descNullsLast((i) => i.addedAt)
    : sort === "year" ? byRelease
    : sort === "rating" ? descNullsLast((i) => i.score)
    : sort === "lastPlayed" ? descNullsLast((i) => i.lastPlayedAt)
    : null;
  return first ? (a, b) => first(a, b) || byTitle(a, b) : byTitle;
}

/** A stable sort (Array.prototype.sort isn't stable on Chrome < 70). */
export function stableSort<T>(list: T[], cmp: (a: T, b: T) => number): T[] {
  return list.map((v, i) => ({ v, i })).sort((a, b) => cmp(a.v, b.v) || a.i - b.i).map((x) => x.v);
}

/** Only titles of [genre] (case-insensitive); null = all. */
export function filterGenre(items: MediaItem[], genre: string | null): MediaItem[] {
  if (!genre) return items;
  const g = genre.toLowerCase();
  return items.filter((i) => (i.genres ?? []).some((x) => x.toLowerCase() === g));
}

/** Genre names across libraries, de-duplicated case-insensitively and sorted A–Z. */
export function mergeGenres(perLibrary: string[][]): string[] {
  const byKey: Record<string, string> = {};
  const order: string[] = [];
  for (const list of perLibrary) for (const raw of list) {
    const name = raw.trim();
    const k = name.toLowerCase();
    if (name && !(k in byKey)) { byKey[k] = name; order.push(k); }
  }
  return order.map((k) => byKey[k]).sort((a, b) => (a.toLowerCase() < b.toLowerCase() ? -1 : a.toLowerCase() > b.toLowerCase() ? 1 : 0));
}

// ── identity across servers: TitleIdentity (titleIdentity.ts), the one rule Home and Search use too

export { idKeys, mergeTitles, sameTitle, titleYearKey } from "./titleIdentity";

/** Round-robin over several lists (keeps every server visible). */
export function interleave<T>(lists: T[][]): T[] {
  const out: T[] = [];
  const max = Math.max(0, ...lists.map((l) => l.length));
  for (let i = 0; i < max; i++) for (const l of lists) if (i < l.length) out.push(l[i]);
  return out;
}

// ── the pager ───────────────────────────────────────────────────────────────────────────

export interface Stream { id: string; fetch(start: number, size: number): Promise<Page> }

interface Cursor { index: number; stream: Stream; buffer: MediaItem[]; next: number; total: number; done: boolean; errors: number; failedThisRound: boolean }

const MAX_ERRORS = 3;
/** A round that has found something ends after this. */
const ROUND_MS = 2_500;

/**
 * One merged, paged listing over several streams (LibraryPager.kt): [loadMore] appends up to
 * `count` NEW titles (versions merged into existing ones don't count). A stream's next page is
 * fetched only when its buffer runs dry (all dry streams concurrently). Calls are serialised.
 */
export class LibraryPager {
  private cursors: Cursor[];
  /** One slot per Grouper group; null = folded into an earlier title, or [hidden]. */
  private list: (MediaItem | null)[] = [];
  private grouper = new Grouper();
  /** Groups of watched titles ([watched]): their later copies stay out too. */
  private hidden: Record<number, true> = {};
  private chain: Promise<unknown> = Promise.resolve();
  titles: MediaItem[] = [];
  exhausted: boolean;
  failedStreams: string[] = [];
  /** Bumped whenever an existing title gained a version (cards re-draw their source marks). */
  revision = 0;

  constructor(streams: Stream[], private cmp: (a: MediaItem, b: MediaItem) => number, private fetchSize = 60, private timeoutMs = 20_000,
    /**
     * Unwatched / In progress: the titles watched on any server (read once, before the first page).
     * A server's filtered stream just leaves its watched copy out; without this the copy on the
     * other server would pass for an unwatched title.
     */
    private watched: (() => Promise<MediaItem[]>) | null = null) {
    this.cursors = streams.map((stream, index) => ({ index, stream, buffer: [], next: 0, total: -1, done: false, errors: 0, failedThisRound: false }));
    this.exhausted = this.cursors.length === 0;
  }

  loadMore(count = this.fetchSize): Promise<MediaItem[]> {
    const run = this.chain.then(() => this.load(count));
    this.chain = run.catch(() => undefined);
    return run;
  }

  private async load(count: number): Promise<MediaItem[]> {
    this.cursors.forEach((c) => { c.failedThisRound = false; });
    if (this.watched) {
      const seen = await this.watched();
      this.watched = null;
      for (const w of seen) {
        const p = this.grouper.place(w);
        if (p.kind === "created") { this.hidden[p.group] = true; this.list.push(null); }
      }
    }
    let added = 0;
    const since = Date.now();
    while (added < count) {
      const dry = this.cursors.filter((c) => !c.buffer.length && !c.done && !c.failedThisRound);
      if (dry.length) await Promise.all(dry.map((c) => this.fill(c)));
      // a stream that failed this round could hold the next item in order: stop rather than emit out of order
      if (this.cursors.some((c) => c.failedThisRound && !c.done && !c.buffer.length)) break;
      const live = this.cursors.filter((c) => c.buffer.length > 0);
      // a page whose titles were all left out (Kids): on to the next one, it is not the end
      if (this.cursors.some((c) => !c.done && !c.buffer.length)) continue;
      if (!live.length) break;
      let best = live[0];
      for (const c of live) {
        const d = this.cmp(c.buffer[0], best.buffer[0]);
        if (d < 0 || (d === 0 && c.index < best.index)) best = c;
      }
      if (this.absorb(best.buffer.shift() as MediaItem)) added++;
      // matches far apart (a filter the server doesn't have): show what there is, the caller asks on
      if (added > 0 && Date.now() - since > ROUND_MS) break;
    }
    this.exhausted = this.cursors.every((c) => c.done && !c.buffer.length);
    this.failedStreams = this.cursors.filter((c) => c.done && c.errors >= MAX_ERRORS).map((c) => c.stream.id);
    this.titles = this.snapshot();
    return this.titles;
  }

  private async fill(c: Cursor): Promise<void> {
    let page: Page | null = null;
    try {
      page = await Promise.race([
        c.stream.fetch(c.next, this.fetchSize),
        new Promise<null>((resolve) => setTimeout(() => resolve(null), this.timeoutMs)),
      ]);
    } catch { page = null; }
    if (!page) {
      c.errors++;
      c.failedThisRound = true;
      if (c.errors >= MAX_ERRORS) c.done = true;
      return;
    }
    c.errors = 0;
    c.buffer.push(...page.items);
    const scanned = page.scanned ?? page.items.length;
    c.next += scanned;
    c.total = page.total;
    if (scanned <= 0 || c.next >= page.total) c.done = true;
  }

  /** A copy changed on its server (watched state from the card menu): its title re-derives. */
  update(key: string, fn: (it: MediaItem) => MediaItem): void {
    this.grouper.members.forEach((cs, i) => {
      const j = cs.findIndex((v) => v.key === key);
      if (j < 0) return;
      cs[j] = fn(cs[j]);
      if (!this.hidden[i]) this.list[i] = asTitle(cs);
    });
    this.titles = this.snapshot();
  }

  private snapshot(): MediaItem[] {
    return this.list.filter((t): t is MediaItem => t !== null);
  }

  /** Adds [item] as a new title (true) or as another version of an existing one (false) — TitleIdentity.Grouper. */
  private absorb(item: MediaItem): boolean {
    const p = this.grouper.place(item);
    if (p.kind === "duplicate") return false;
    if (p.kind === "joined" || p.kind === "merged") {
      // merged: the item bridged later titles into this one; they leave the list
      if (p.kind === "merged") for (const b of p.absorbed) { this.list[b] = null; if (this.hidden[b]) this.hidden[p.group] = true; }
      if (this.hidden[p.group]) { this.list[p.group] = null; return false; }
      this.list[p.group] = asTitle(this.grouper.members[p.group]);
      this.revision++;
      return false;
    }
    this.list.push(asTitle([item]));
    return true;
  }
}

/** A whole list as a paged stream (demo libraries; servers answer pages themselves). */
export function listStream(id: string, all: MediaItem[]): Stream {
  return { id, fetch: (start, size) => Promise.resolve({ items: all.slice(start, start + size), total: all.length }) };
}

// ── labels (BrowseScreen.kt) ────────────────────────────────────────────────────────────

/** "33 films" / "120+ films" / "12 Action films"; [more]: "12 films · Unwatched · 4K". */
export function countLabel(n: number, exhausted: boolean, genre: string | null, noun: string, more: string[] = []): string | null {
  if (n <= 0) return null;
  const count = exhausted ? `${n}` : `${n}+`;
  const word = n === 1 && exhausted ? noun.replace(/s$/, "") : noun;
  return [[count, genre, word].filter(Boolean).join(" ")].concat(more).join(" · ");
}

/** "today" · "yesterday" · "3d ago" · "2w ago" · "5mo ago" · "2y ago". */
export function ago(ms: number): string {
  const d = Math.max(0, Math.floor(ms / 86_400_000));
  if (d === 0) return "today";
  if (d === 1) return "yesterday";
  if (d < 7) return `${d}d ago`;
  if (d < 60) return `${Math.floor(d / 7)}w ago`;
  if (d < 730) return `${Math.floor(d / 30)}mo ago`;
  return `${Math.floor(d / 365)}y ago`;
}

function baseSub(i: MediaItem): string {
  if (i.type === "show" && (i.unwatched ?? 0) > 0) return `${i.unwatched} unwatched`;
  if (i.year != null) return String(i.year);
  return i.type === "show" ? "Series" : "Movie";
}

/** A grid card's second line, chosen to explain the current sort. */
export function gridSub(i: MediaItem, sort: BrowseSort, now = Date.now()): string {
  const score = sort === "rating" ? scoreText(i.score) : null;
  if (score) return score;
  if (sort === "lastPlayed" && i.lastPlayedAt != null) return "Played " + ago(now - i.lastPlayedAt);
  return baseSub(i);
}

// ── grid geometry (BrowseScreen.gridSpec, dp) ───────────────────────────────────────────

export interface GridSpec { cols: number; cellW: number; cellH: number; gapX: number; gapY: number; pitch: number; anchor: number }

/**
 * Posters 101 × 152 dp at card size L (Display → Card artwork = Landscape: thumbs 190 × 107, 18 dp
 * row gap), as many columns as fit with ≥ 20 dp gutters. [desktop] (a browser window): the width between its
 * margins; narrower gutters, and the posters grow a little to fill it.
 */
export function gridSpec(scale: number, landscape = false, desktop = 0): GridSpec {
  let w = (landscape ? 190 : 101) * scale, hh = (landscape ? 107 : 152) * scale;
  const avail = desktop || 960 - 48 * 2;
  const min = desktop ? 12 : 20;
  const cols = Math.max(2, Math.floor((avail + min) / (w + min)));
  if (desktop) { const k = Math.max(1, Math.min(1.16, (avail - 14 * (cols - 1)) / cols / w)); w *= k; hh *= k; }
  const gapY = Math.max(landscape ? 18 : 16, 16 - 9 + hh * 0.05);
  return { cols, cellW: w, cellH: hh, gapX: (avail - w * cols) / (cols - 1), gapY, pitch: hh + gapY, anchor: 16 + hh * 0.05 };
}

/** Grid navigation (BrowseScreen's key handler): the target index, "chips" (Up from row 0) or null (wall). */
export function gridMove(i: number, dir: "left" | "right" | "up" | "down", cols: number, count: number): number | "chips" | null {
  const last = count - 1;
  if (dir === "down") {
    if (i + cols <= last) return i + cols;
    return Math.floor(i / cols) < Math.floor(last / cols) ? last : null; // partial last row
  }
  if (dir === "up") return i < cols ? "chips" : i - cols;
  if (dir === "left") return i % cols !== 0 ? i - 1 : null;
  return i % cols !== cols - 1 && i < last ? i + 1 : null;
}
