/**
 * Keeps an endless queue (queue.ts Feed) filled: the long list of songs goes on behind the song chosen from it, and
 * Shuffle all goes on with random ones. Only some songs ahead are ever queued. It only reads from the servers.
 */
import { startOf } from "../libraryFilters";
import type { ServerKind } from "../model";
import { refKey, type MusicRef, type Track } from "./model";
import type { MusicPlayer } from "./player";
import { loadFed, shuffled, topUp, type Feed, type SongOrder } from "./queue";
import { beforeTitle, Mix } from "./songs";
import type { MusicSource, Shelf } from "./source";

/** Fewer songs than this ahead: more are asked for, up to [FULL]. */
const LOW = 10;
const FULL = 30;
const ASK = 50;
const AGAIN_MS = 20_000;
/** Shuffle all starts with the servers that answered, this long after the first. */
const OTHERS_MS = 1500;
/** When most was played, random answers bring little new: the list is read on for what is left, this many pages at a time. */
const WALK = 200, WALK_PAGES = 10;
const SEEN_KEY = "lumenplay.music.mix.v1";

export interface NamedShelf extends Shelf { source: MusicSource; label: string }

export interface FeedDeps {
  player: MusicPlayer;
  sources(): MusicSource[];
  /** The server someone prefers ("Same title on both servers"); null = none. */
  first(): "plex" | "jellyfin" | null;
  memory?: { getItem(k: string): string | null; setItem(k: string, v: string): void } | null;
  rnd?: () => number;
}

export class SongFeed {
  private mix: Mix | null = null;
  private walked: Record<string, number> = {};
  private filling = false;
  private more = false;
  private timer: ReturnType<typeof setTimeout> | undefined;
  /** The list ended here. */
  private ended: Feed | null = null;
  private asked = 0;
  private counted: { by: string; key: string } | null = null;

  constructor(private d: FeedDeps) { d.player.listen((e) => { if (e === "queue" || e === "state") void this.fill(); }); }

  private random(): number { return (this.d.rnd || Math.random)(); }
  private source(r: MusicRef): MusicSource | undefined { return this.d.sources().filter((s) => s.kind === r.kind && s.serverId === r.serverId && !!s.library)[0]; }

  /** Every list of songs there is. A server that fails is left out; [failed] then. */
  async shelves(): Promise<{ list: NamedShelf[]; failed: boolean }> {
    const from = this.d.sources().filter((s) => s.library);
    let failed = false;
    const parts = await Promise.all(from.map((s) => (s.library as NonNullable<MusicSource["library"]>).shelves().catch((): Shelf[] => { failed = true; return []; })));
    const same = (s: MusicSource): boolean => from.some((x) => x !== s && x.name === s.name), kind: Record<ServerKind, string> = { plex: "Plex", jellyfin: "Jellyfin", emby: "Emby" };
    return { failed, list: ([] as NamedShelf[]).concat(...parts.map((l, i) => l.map((x): NamedShelf => { const n = from[i].name || kind[from[i].kind], own = same(from[i]) ? `${n} (${kind[from[i].kind]})` : n; return { ...x, source: from[i], label: x.title ? (from.length > 1 ? `${own} · ${x.title}` : x.title) : own }; }))) };
  }
  /** The one to show first: the preferred server's, else the one with the most songs. */
  async best(list: NamedShelf[]): Promise<NamedShelf | undefined> {
    const want = this.d.first(), some = list.filter((s) => want && (s.ref.kind === "plex") === (want === "plex")), from = some.length ? some : list;
    if (from.length < 2) return from[0];
    const by = from.map((s) => refKey(s.ref)).join();
    if (!this.counted || this.counted.by !== by) {
      const n = await Promise.all(from.map((s) => this.read(s, "title", 0, 1).then((p) => p.total, () => -1)));
      this.counted = { by, key: refKey(from[n.indexOf(Math.max(...n))].ref) };
    }
    return from.filter((s) => refKey(s.ref) === (this.counted as { key: string }).key)[0];
  }
  private read(s: { source: MusicSource; ref: MusicRef }, order: SongOrder | "random", start: number, size: number): Promise<{ items: Track[]; total: number }> {
    return (s.source.library as NonNullable<MusicSource["library"]>).songs(s.ref, order, start, size);
  }

  /** [tracks] of the list, the first standing at [place]; the one at [start] plays, and the list goes on behind them. */
  playList(shelf: MusicRef, order: SongOrder, tracks: Track[], start: number, place: number): void {
    this.asked++;
    this.d.player.playFed(loadFed(this.d.player.queue, tracks, start, { mix: false, shelf, order, next: place + tracks.length }, place));
  }

  /** Random songs of everything. "late": something else was started meanwhile. */
  async shuffleAll(): Promise<"ok" | "none" | "failed" | "late"> {
    const mine = ++this.asked, p = this.d.player, before = p.queue.entries, from = this.d.sources();
    const gone = (): boolean => mine !== this.asked || p.queue.entries !== before || this.d.sources().length !== from.length;
    const all = await this.shelves();
    if (gone()) return "late";
    if (!all.list.length) return all.failed ? "failed" : "none";
    const mix = new Mix();
    mix.shelves(all.list.map((s) => refKey(s.ref)));
    let failed = all.failed;
    await new Promise<void>((done) => {
      let open = all.list.length, soon: ReturnType<typeof setTimeout> | undefined;
      all.list.forEach((s, i) => void this.read(s, "random", 0, ASK).then((a) => { if (mine === this.asked && mix.offer(i, a.items, a.total) && !soon) soon = setTimeout(done, OTHERS_MS); }, () => { failed = true; }).then(() => { if (!--open) { if (soon) clearTimeout(soon); done(); } }));
    });
    if (gone()) return "late";
    const tracks = mix.take(FULL, () => this.random());
    if (!tracks.length) return failed ? "failed" : "none";
    this.mix = mix;
    this.walked = {};
    p.playFed(loadFed(p.queue, tracks, 0, { mix: true, order: "title", next: -1 }));
    this.keep();
    return "ok";
  }

  private keep(): void { try { if (this.d.memory && this.mix) this.d.memory.setItem(SEEN_KEY, this.mix.save()); } catch { /* this session only */ } }

  private async fill(): Promise<void> {
    const p = this.d.player, q = p.queue, f = q.feed;
    if (!f || this.timer) return;
    if (!f.stale && (q.entries.length - 1 - q.at >= LOW || !p.on)) return;
    if (!f.stale && this.ended === f && q.repeat !== "all") return;
    if (this.filling) { this.more = true; return; }
    this.filling = true;
    // what the switch of shuffle takes out again was not played
    if (f.stale && !f.mix && this.mix) { this.mix.back(q.entries.slice(q.at + 1).filter((e) => e.fed === -1).map((e) => e.track)); this.keep(); }
    let got: { tracks: Track[]; feed: Feed; place: number } | null = null;
    try { got = f.mix ? await this.random30(f) : await this.list30(f); } catch { /* asked again below */ }
    this.filling = false;
    const now = p.queue.feed;
    if (now !== f) { if (got && f.mix && this.mix) this.mix.back(got.tracks); this.more = true; } // another queue, or switched again
    else if (!got) { this.timer = setTimeout(() => { this.timer = undefined; void this.fill(); }, AGAIN_MS); return; }
    else if (!got.tracks.length && !f.stale) this.ended = f;
    else {
      if (f.mix) this.keep();
      const next = topUp(p.queue, got.tracks, got.feed, got.place);
      this.ended = got.tracks.length ? null : next.feed as Feed;
      p.refill(next);
    }
    if (this.more) { this.more = false; void this.fill(); }
  }

  private async list30(f: Feed): Promise<{ tracks: Track[]; feed: Feed; place: number }> {
    let feed = f;
    if (f.next < 0 || !f.shelf) feed = { ...f, ...(await this.placeOf(this.d.player.track as Track)) };
    const source = this.source(feed.shelf as MusicRef);
    if (!source) throw new Error("gone");
    const s = { source, ref: feed.shelf as MusicRef };
    let page = await this.read(s, feed.order, feed.next, FULL);
    if (!page.items.length && feed.next > 0 && this.d.player.queue.repeat === "all") { feed = { ...feed, next: 0 }; page = await this.read(s, feed.order, 0, FULL); }
    return { tracks: page.items, place: feed.next, feed: { ...feed, next: feed.next + page.items.length } };
  }
  /** Behind [t] in its server's A–Z; near it, when it isn't where its name says. */
  private async placeOf(t: Track): Promise<{ shelf: MusicRef; order: SongOrder; next: number }> {
    const all = (await this.shelves()).list.filter((s) => t.refs.some((r) => r.kind === s.ref.kind && r.serverId === s.ref.serverId));
    let near: { shelf: MusicRef; order: SongOrder; next: number } | null = null;
    for (const s of all) {
      const how = await (s.source.library as NonNullable<MusicSource["library"]>).sorts();
      const at = await startOf((a, n) => this.read(s, "title", a, n), (x: Track) => beforeTitle(x.title, t.title, how));
      const from = Math.max(0, at - 50), some = (await this.read(s, "title", from, 300)).items;
      const i = some.map((x) => t.refs.some((r) => refKey(r) === refKey(x.refs[0]))).indexOf(true);
      if (i >= 0) return { shelf: s.ref, order: "title", next: from + i + 1 };
      if (!near) near = { shelf: s.ref, order: "title", next: at };
    }
    if (!near) throw new Error("gone");
    return near;
  }

  private async random30(f: Feed): Promise<{ tracks: Track[]; feed: Feed; place: number }> {
    const q = this.d.player.queue, all = await this.shelves();
    if (!all.list.length) throw new Error("gone");
    if (!this.mix) { this.mix = new Mix(); try { this.mix.load(this.d.memory ? this.d.memory.getItem(SEEN_KEY) : null); } catch { /* a new round */ } }
    const mix = this.mix, queued = q.entries.filter((e, i) => i <= q.at || !f.stale || e.fed === undefined).map((e) => e.track);
    mix.shelves(all.list.map((s) => refKey(s.ref)));
    mix.known(queued);
    const want = Math.max(1, FULL - (f.stale ? 0 : q.entries.length - 1 - q.at)), tracks: Track[] = [];
    let failed = 0, round = false;
    for (let turn = 0; turn < 12 && tracks.length < want; turn++) {
      tracks.push(...mix.take(want - tracks.length, () => this.random()));
      if (tracks.length >= want) break;
      const dry = mix.dry();
      if (!dry.length) {
        if (round) break; // fewer songs than are queued ahead
        round = true;
        const few = Math.min(BEHIND_AGAIN, Math.floor(mix.size() / 2));
        mix.again(queued.slice(Math.max(0, queued.length - few)).concat(tracks));
        continue;
      }
      failed = (await Promise.all(dry.map((i) => this.refillPart(mix, i, all.list[i]).then(() => 0, () => 1)))).reduce((a: number, b) => a + b, 0);
      if (failed === dry.length) break;
    }
    if (!tracks.length && failed) throw new Error("away");
    return { tracks, feed: f, place: -1 };
  }
  private async refillPart(mix: Mix, i: number, s: NamedShelf): Promise<void> {
    const a = await this.read(s, "random", 0, ASK);
    const fresh = mix.offer(i, a.items, a.total), key = refKey(s.ref);
    if (fresh >= 10 || fresh >= mix.left(i)) return;
    const pages = Math.max(1, Math.ceil(a.total / WALK));
    const first = this.walked[key] === undefined ? Math.floor(this.random() * pages) : this.walked[key];
    let found: Track[] = [], n = 0;
    for (; n < Math.min(pages, WALK_PAGES) && found.length < ASK * 2; n++) found = found.concat((await this.read(s, "title", ((first + n) % pages) * WALK, WALK)).items.filter((t) => mix.isNew(t)));
    this.walked[key] = (first + n) % pages;
    const got = mix.offer(i, shuffled(found, () => this.random()), a.total);
    this.empty[key] = got + fresh ? 0 : (this.empty[key] || 0) + n;
    if (this.empty[key] >= pages) { mix.through(i); this.empty[key] = 0; }
  }
  /** Pages read on end without anything new. */
  private empty: Record<string, number> = {};
}
/** Of what was queued, this many don't come again at once in a new round. */
const BEHIND_AGAIN = 30;
