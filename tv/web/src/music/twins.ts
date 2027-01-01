/**
 * The other server's copies. A list comes from one server, so what plays starts at once; the same album on the
 * others is looked up behind it, and its songs gain their copies there, in place: then they have a heart, and the
 * preferred server can play them. Only what surely is the same is joined (merge.ts sameMusic, [pairOf]).
 */
import { sameMusic, plainName } from "./merge";
import { refKey, type Album, type Artist, type MusicItem, type MusicRef, type Track } from "./model";
import type { MusicSource } from "./source";

const SAME_MS = 2500;
const AT_ONCE = 2;
const AGAIN_MS = 30_000;

/** [t]'s copy among the other server's songs of the same album: place, title and length agree, and only one does. Pure. */
export function pairOf(t: Track, other: Track[]): Track | null {
  const same = other.filter((x) => plainName(x.title) === plainName(t.title) && !!x.durationMs && !!t.durationMs && Math.abs(x.durationMs - t.durationMs) < SAME_MS
    && (!x.index || !t.index || x.index === t.index && (x.disc || 1) === (t.disc || 1)));
  return same.length === 1 ? same[0] : null;
}
const sits = (r: MusicRef, s: { kind: string; serverId: string }): boolean => r.kind === s.kind && r.serverId === s.serverId;
function join(t: Track, x: Track): boolean {
  const add = x.refs.filter((r) => !t.refs.some((o) => sits(o, r)));
  if (!add.length) return false;
  t.refs = t.refs.concat(add);
  if (!t.media) t.media = x.media;
  return true;
}

export interface TwinDeps { sources(): MusicSource[]; /** Songs or an item gained a copy. */ joined(tracks: Track[]): void }

export class Twins {
  /** Albums known to be on several servers, by each copy. */
  private known: Record<string, MusicRef[]> = Object.create(null);
  /** By an album: its songs on the other servers. */
  private done: Record<string, Track[][]> = Object.create(null);
  private waiting: Record<string, Track[]> = Object.create(null);
  private failed: Record<string, number> = Object.create(null);
  private line: Array<[string, MusicRef]> = [];
  private busy = 0;
  private life = 0;

  constructor(private d: TwinDeps) {}

  /** Other servers, other users: all of it anew. */
  forget(): void { this.life++; this.known = Object.create(null); this.done = Object.create(null); this.waiting = Object.create(null); this.failed = Object.create(null); this.line = []; }
  /** [m] is on several servers, as the lists already found. */
  know(m: MusicItem): void { if (m.type === "album" && m.refs.length > 1) for (const r of m.refs) this.known[refKey(r)] = m.refs; }

  /** [t] gets its other copies, now if they are known, else when they are. [first]: before all that wait. */
  want(t: Track | null, first = false): void {
    const from = t && t.albumRef;
    if (!t || !from || this.d.sources().every((s) => t.refs.some((r) => sits(r, s)))) return;
    const k = refKey(from), have = this.done[k];
    if (have) { if (this.match(t, have)) this.d.joined([t]); return; }
    if (this.failed[k] > Date.now() - AGAIN_MS) return;
    const wait = this.waiting[k];
    if (wait) { if (wait.indexOf(t) < 0) wait.push(t); } else { this.waiting[k] = [t]; this.line.push([k, from]); }
    if (first) this.line = this.line.filter((x) => x[0] === k).concat(this.line.filter((x) => x[0] !== k));
    this.pump();
  }
  private match(t: Track, lists: Track[][]): boolean {
    let any = false;
    for (const l of lists) { const x = pairOf(t, l); if (x && join(t, x)) any = true; }
    return any;
  }
  private pump(): void {
    while (this.busy < AT_ONCE && this.line.length) {
      const [k, ref] = this.line.shift() as [string, MusicRef], life = this.life;
      this.busy++;
      void this.songsOf(ref).then((lists) => {
        if (life !== this.life) return;
        this.done[k] = lists;
        const got = (this.waiting[k] || []).filter((t) => this.match(t, lists));
        if (got.length) this.d.joined(got);
      }, () => { if (life === this.life) this.failed[k] = Date.now(); }).then(() => {
        if (life === this.life) delete this.waiting[k];
        this.busy--;
        this.pump();
      });
    }
  }
  private source(r: MusicRef): MusicSource | undefined { return this.d.sources().filter((s) => sits(r, s))[0]; }
  private async songsOf(ref: MusicRef): Promise<Track[][]> {
    let refs = this.known[refKey(ref)];
    if (!refs) {
      const own = this.source(ref), album = own ? await own.find("album", ref) : null;
      refs = album ? album.refs.concat(await this.elsewhere(album as Album)) : [];
    }
    return Promise.all(refs.filter((r) => !sits(r, ref)).map((r) => { const s = this.source(r); return s ? s.tracks("album", r) : Promise.resolve([] as Track[]); }));
  }
  /** [m]'s copies on the servers it isn't from: one that is the same, and no second. */
  async elsewhere(m: Album | Artist): Promise<MusicRef[]> {
    const got = await Promise.all(this.d.sources().filter((s) => !m.refs.some((r) => sits(r, s))).map(async (s): Promise<MusicRef[]> => {
      const hits = await s.search(m.title, 20), same = (m.type === "album" ? hits.albums as MusicItem[] : hits.artists).filter((x) => sameMusic(m, x));
      return same.length === 1 ? same[0].refs : [];
    }));
    return ([] as MusicRef[]).concat(...got);
  }
}
