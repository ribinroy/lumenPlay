/**
 * Both servers' music as one list: an album is shown once only when its name and its artist are the
 * same on both and nothing they both say (year, number of tracks) speaks against it; an artist when
 * the name is the same. Anything else stays two entries: never a guess. Playlists are never merged.
 */
import type { MusicItem, Track } from "./model";
import type { MusicPage } from "./source";

/** A name for comparing: case, accents' encoding, quote / dash styles and spacing don't matter; words do. */
export function plainName(s: string): string {
  const n = typeof s.normalize === "function" ? s.normalize("NFC") : s;
  return n.toLowerCase().replace(/[\u2018\u2019\u02bc`]/g, "'").replace(/[\u201c\u201d]/g, '"').replace(/[\u2010-\u2015]/g, "-").replace(/\s+/g, " ").trim();
}

const bare = (name: string): string => name.replace(/ *[([][^()[\]]*[)\]]/g, "").trim();
/**
 * Is a song that names [album] on the album its server filed it under ([filed])? Only then is that album's
 * cover the song's. No name, or the server's "[Unknown Album]", is no album. One of the two may say more in
 * brackets ("Arrival" / "Arrival (Deluxe)").
 */
export function onAlbum(album: string, filed: string): boolean {
  const a = plainName(album), b = plainName(filed);
  return !!a && !!b && a !== "[unknown album]" && (a === b || a === bare(b) || b === bare(a));
}

/** The same album / artist on two servers? */
export function sameMusic(a: MusicItem, b: MusicItem): boolean {
  if (a.type !== b.type || a.type === "playlist") return false;
  // two copies on one server are two things there
  if (a.refs.some((x) => b.refs.some((y) => x.kind === y.kind && x.serverId === y.serverId))) return false;
  const name = plainName(a.title);
  if (!name || name !== plainName(b.title)) return false;
  if (a.type === "artist" || b.type !== "album") return a.type === b.type;
  const artist = plainName(a.artist);
  if (!artist || artist !== plainName(b.artist)) return false;
  if (a.year && b.year && a.year !== b.year) return false;
  return !(a.tracks && b.tracks && a.tracks !== b.tracks);
}

/** [add] into [into] (order kept): a match gains the other server's copy, the rest are appended. */
export function mergeInto<T extends MusicItem>(into: T[], add: T[]): T[] {
  const byName: Record<string, T[]> = Object.create(null);
  for (const i of into) (byName[plainName(i.title)] = byName[plainName(i.title)] || []).push(i);
  for (const x of add) {
    const near = byName[plainName(x.title)] || (byName[plainName(x.title)] = []);
    const hit = near.filter((i) => sameMusic(i, x))[0];
    if (hit) { hit.refs = hit.refs.concat(x.refs); if (!hit.art) hit.art = x.art; continue; }
    const copy = { ...x };
    near.push(copy);
    into.push(copy);
  }
  return into;
}

const SAME_MS = 2500;
/** [add] into [into]: a song both servers hold (title, artist, album and length agree) is one entry with two copies. */
export function mergeSongs(into: Track[], add: Track[]): Track[] {
  const key = (t: Track): string => `${plainName(t.title)}\n${plainName(t.artist)}\n${plainName(t.album)}`;
  const by: Record<string, Track[]> = Object.create(null);
  for (const t of into) (by[key(t)] = by[key(t)] || []).push(t);
  for (const t of add) {
    const near = by[key(t)] || (by[key(t)] = []);
    const hit = near.filter((x) => Math.abs(x.durationMs - t.durationMs) < SAME_MS && !x.refs.some((a) => t.refs.some((b) => a.kind === b.kind && a.serverId === b.serverId)))[0];
    if (hit) { hit.refs = hit.refs.concat(t.refs); hit.media = hit.media || t.media; if (!hit.art) { hit.art = t.art; hit.pic = t.pic; } continue; }
    const copy = { ...t };
    near.push(copy);
    into.push(copy);
  }
  return into;
}
/** The servers' lists taken in turns: each one's best stay near the front. */
export function inTurns<T>(parts: T[][]): T[] {
  const out: T[] = [];
  for (let i = 0; parts.some((p) => i < p.length); i++) for (const p of parts) if (i < p.length) out.push(p[i]);
  return out;
}

/** What a list is sorted by: the name without a leading article, as the servers sort. */
export function sortName(s: string): string { return plainName(s).replace(/^[\s'"([{.\-#*!?]+/, "").replace(/^(the|a|an) /, ""); }

export const byTitle = (a: { title: string }, b: { title: string }): number => {
  const x = sortName(a.title), y = sortName(b.title);
  return x < y ? -1 : x > y ? 1 : 0;
};

/**
 * A long A–Z list read page by page from several servers at once. Only what every server has reached
 * is shown, so a later page never lands above what is already on screen.
 */
export class MergedList<T extends MusicItem> {
  readonly items: T[] = [];
  private waiting: T[][];
  private next: Array<number | null>;
  private busy: Promise<void> | null = null;
  /** A server failed to answer: its part is missing. */
  failed = false;
  total = 0;
  constructor(private sources: Array<(start: number, size: number) => Promise<MusicPage<T>>>, private size = 100) {
    this.waiting = sources.map(() => []);
    this.next = sources.map(() => 0);
  }
  get done(): boolean { return this.next.every((n) => n === null) && this.waiting.every((w) => !w.length); }

  /** Read on: one more page from each server that has nothing left waiting. */
  more(): Promise<void> {
    if (this.busy) return this.busy;
    if (this.done) return Promise.resolve();
    const run = Promise.all(this.sources.map((read, i) => {
      const at = this.next[i];
      if (at === null || this.waiting[i].length) return Promise.resolve();
      return read(at, this.size).then((p) => {
        if (at === 0 && p.total) this.total += p.total;
        this.waiting[i] = p.items.slice().sort(byTitle);
        this.next[i] = p.next !== null && p.next > at ? p.next : null;
      }, () => { this.next[i] = null; this.failed = true; });
    })).then(() => { this.busy = null; this.take(); });
    this.busy = run;
    return run;
  }

  private take(): void {
    // a server with more to come and nothing read: where its names start isn't known yet
    if (this.waiting.some((w, i) => this.next[i] !== null && !w.length)) return;
    // the nearest "last name read" of the servers with more to come
    let upTo: T | null = null;
    this.waiting.forEach((w, i) => {
      if (this.next[i] === null || !w.length) return;
      const last = w[w.length - 1];
      if (!upTo || byTitle(last, upTo) < 0) upTo = last;
    });
    const out: T[] = [];
    this.waiting = this.waiting.map((w) => {
      const ready = upTo ? w.filter((x) => byTitle(x, upTo as T) <= 0) : w;
      out.push(...ready);
      return upTo ? w.filter((x) => byTitle(x, upTo as T) > 0) : [];
    });
    // the list so far may hold a copy that waited for this one
    mergeInto(this.items, out.sort(byTitle));
  }
}
