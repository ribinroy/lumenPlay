/**
 * Songs and Shuffle all, the rules (shared with Android: spec/cases/music-songs.json). Pure: a long list of which
 * only the pages near the view are held, where a title stands in a server's own order, and random songs without repeats.
 */
import { plainName } from "./merge";
import { refKey, type Track } from "./model";

// ── a long list, page by page ──

export const PAGE = 100;
const KEEP = 30;
const AT_ONCE = 2;
export const AGAIN_MS = 5000;

/** The rows that are known of a list as long as the server says. [ask] fetches a page; its answer comes back by [got] or [lost]. */
export class SongPages<T> {
  /** Undefined = nobody answered yet. */
  total: number | undefined;
  /** No page came at all. */
  down = false;
  private pages: Record<number, T[]> = {};
  private seen: number[] = [];
  private asked: number[] = [];
  private failed: Record<number, number> = {};
  private wanted: number[] = [];
  constructor(private ask: (page: number) => void, readonly size = PAGE, private keep = KEEP, private now: () => number = Date.now) {}

  at(i: number): T | undefined { const p = this.pages[Math.floor(i / this.size)]; return p && p[i % this.size]; }

  /** Rows [from] to [to] (without it) are in view: their pages first, then the one below, then the one above. */
  want(from: number, to: number): void {
    const a = Math.max(0, Math.floor(from / this.size)), b = Math.max(a, Math.floor((to - 1) / this.size));
    const l: number[] = [];
    for (let p = a; p <= b; p++) l.push(p);
    l.push(b + 1, a - 1);
    this.wanted = l.filter((p) => p >= 0);
    for (const p of this.wanted.slice().reverse()) this.touch(p);
    this.pump();
  }
  got(page: number, items: T[], total: number): void {
    this.asked = this.asked.filter((p) => p !== page);
    delete this.failed[page];
    this.down = false;
    this.total = total;
    this.pages[page] = items;
    if (this.seen.indexOf(page) < 0) this.seen.unshift(page);
    for (let i = this.seen.length - 1; i >= 0 && this.seen.length > this.keep; i--) if (this.wanted.indexOf(this.seen[i]) < 0) { delete this.pages[this.seen[i]]; this.seen.splice(i, 1); }
    this.pump();
  }
  lost(page: number): void {
    this.asked = this.asked.filter((p) => p !== page);
    this.failed[page] = this.now();
    if (this.total === undefined && !this.asked.length) this.down = true;
    this.pump();
  }
  /** Something that failed is wanted still. */
  get waits(): boolean { return this.wanted.some((p) => this.failed[p] !== undefined); }

  private touch(p: number): void { const i = this.seen.indexOf(p); if (i > 0) { this.seen.splice(i, 1); this.seen.unshift(p); } }
  private pump(): void {
    for (const p of this.wanted) {
      if (this.asked.length >= AT_ONCE) return;
      if (this.pages[p] || this.asked.indexOf(p) >= 0 || (this.total !== undefined && p * this.size >= this.total)) continue;
      if (this.failed[p] !== undefined && this.now() - this.failed[p] < AGAIN_MS) continue;
      delete this.failed[p];
      this.asked.push(p);
      this.ask(p);
    }
  }
}

// ── where a title stands ──

/** How a server sorts titles: without a leading article, case and accents; with the article; by character code. */
export type TitleSort = "bare" | "plain" | "raw";

function sortKey(title: string, how: TitleSort): string {
  if (how === "raw") return title;
  const s = plainName(title), flat = typeof s.normalize === "function" ? s.normalize("NFD").replace(/[\u0300-\u036f]/g, "") : s;
  return how === "bare" ? flat.replace(/^(the|a|an) /, "") : flat;
}
/** [title] stands before every name with [letter]. */
export const beforeLetter = (title: string, letter: string, how: TitleSort): boolean => sortKey(title, how).charAt(0) < (how === "raw" ? letter : letter.toLowerCase());
export const beforeTitle = (title: string, other: string, how: TitleSort): boolean => sortKey(title, how) < sortKey(other, how);

// ── random songs ──

/** Short and the same every time. */
function hash(s: string): string {
  let n = 0x811c9dc5;
  for (let i = 0; i < s.length; i++) n = Math.imul(n ^ s.charCodeAt(i), 0x01000193) >>> 0;
  return ("00000" + (n % 2176782336).toString(36)).slice(-6);
}
const SAME_MS = 2500;
const MAX_KEPT = 60_000;

interface Part { key: string; total: number | undefined; used: number; pool: Track[] }

/**
 * Random songs of several lists as if they were one: whose turn it is goes by how many songs each has left, and
 * none comes twice before all were there. A song two servers hold (merge.ts mergeSongs) counts as one.
 */
export class Mix {
  private parts: Part[] = [];
  private seen: Record<string, true> = Object.create(null);

  /** The lists there are now, by key; what was played of them stays known. */
  shelves(keys: string[]): void { const was = this.parts; this.parts = keys.map((key) => was.filter((p) => p.key === key)[0] || { key, total: undefined, used: 0, pool: [] }); }

  private id(t: Track): string { return hash(refKey(t.refs[0])); }
  /** Its names and length, for the copies on other servers. */
  private names(t: Track, server: string, step = 0): string { return hash(`${plainName(t.title)}\n${plainName(t.artist)}\n${plainName(t.album)}\n${Math.floor(t.durationMs / SAME_MS) + step}\n${server}`); }
  private server(t: Track): string { return `${t.refs[0].kind}:${t.refs[0].serverId}`; }
  private servers(): string[] { return this.parts.map((p) => p.key.slice(0, p.key.lastIndexOf(":"))).filter((s, i, l) => l.indexOf(s) === i); }
  private copyPlayed(t: Track): boolean { return this.servers().some((s) => s !== this.server(t) && [0, -1, 1].some((d) => this.seen[this.names(t, s, d)])); }
  private mark(p: Part, t: Track): void { if (this.seen[this.id(t)]) return; this.seen[this.id(t)] = true; if (this.parts.length > 1) this.seen[this.names(t, this.server(t))] = true; p.used++; }
  private of(t: Track): Part | undefined { const s = this.server(t), own = this.parts.filter((p) => p.key.indexOf(s + ":") === 0); return own.length === 1 ? own[0] : own.filter((p) => p.pool.indexOf(t) >= 0)[0] || own[0]; }

  /** Songs list [i] answered with, and how many it has. How many of them are new. */
  offer(i: number, tracks: Track[], total: number): number {
    const p = this.parts[i];
    let n = 0;
    p.total = total;
    for (const t of tracks) {
      const id = this.id(t);
      if (this.seen[id] || p.pool.some((x) => this.id(x) === id)) continue;
      if (this.copyPlayed(t)) { this.mark(p, t); continue; }
      p.pool.push(t);
      n++;
    }
    return n;
  }
  isNew(t: Track): boolean { return !this.seen[this.id(t)]; }
  size(): number { return this.parts.reduce((n, p) => n + (p.total || 0), 0); }
  left(i: number): number { const p = this.parts[i]; return p.total === undefined ? 0 : Math.max(0, p.total - p.used); }
  /** List [i] was read through and has nothing new. */
  through(i: number): void { const p = this.parts[i]; p.used = Math.max(p.used, p.total || 0); }
  /** The lists that have to be asked before they can have a turn. */
  dry(): number[] { return this.parts.map((_, i) => i).filter((i) => !this.parts[i].pool.length && (this.parts[i].total === undefined || this.left(i) > 0)); }

  /** Up to [n] songs; fewer when the list whose turn it is has nothing ready. */
  take(n: number, rnd: () => number = Math.random): Track[] {
    const out: Track[] = [];
    while (out.length < n) {
      const left = this.parts.map((_, i) => this.left(i)), sum = left.reduce((a, b) => a + b, 0);
      if (!sum) break;
      let r = rnd() * sum, i = 0;
      while (i < left.length - 1 && r >= left[i]) r -= left[i++];
      while (!left[i]) i--;
      const p = this.parts[i], t = p.pool.shift();
      if (!t) break;
      const twice = this.copyPlayed(t);
      this.mark(p, t);
      if (!twice) out.push(t);
    }
    return out;
  }
  /** These were taken and not played after all. */
  back(tracks: Track[]): void {
    for (const t of tracks) { const p = this.of(t); if (!p || !this.seen[this.id(t)]) continue; delete this.seen[this.id(t)]; delete this.seen[this.names(t, this.server(t))]; p.used = Math.max(0, p.used - 1); }
  }
  /** These were played or are queued: not again in this round. */
  known(tracks: Track[]): void { for (const t of tracks) { const p = this.of(t); if (p) this.mark(p, t); } }
  /** All were played: from the beginning, except [queued]. */
  again(queued: Track[]): void { this.seen = Object.create(null); for (const p of this.parts) { p.used = 0; p.pool = []; } this.known(queued); }

  /** What was played, to go on after a restart; "" = too much to keep. */
  save(): string { const k = Object.keys(this.seen); return k.length > MAX_KEPT ? "" : JSON.stringify({ used: this.parts.map((p) => [p.key, p.used]), seen: k.join("") }); }
  load(text: string | null): void {
    try {
      const o = JSON.parse(text || "null") as { used: Array<[string, number]>; seen: string } | null;
      if (!o || !Array.isArray(o.used) || typeof o.seen !== "string") return;
      this.parts = o.used.filter((x) => typeof x[0] === "string" && x[1] >= 0).map(([key, used]) => ({ key, used, total: undefined, pool: [] }));
      for (let i = 0; i + 6 <= o.seen.length; i += 6) this.seen[o.seen.slice(i, i + 6)] = true;
    } catch { /* a new round */ }
  }
}
