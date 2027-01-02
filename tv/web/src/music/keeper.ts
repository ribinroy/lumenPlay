/**
 * Keeps the queue over a reload (saved.ts: what is kept) and keeps two tabs out of each other's way.
 *
 * Tabs: one plays at a time, and the saved queue is that one's. Pressing Play here pauses the other
 * tab. A tab that isn't playing saves its changes only while no other tab is; else they stay its own
 * until it plays. A new tab starts with a paused copy and writes nothing before it is used. Queue and
 * place are each written whole, and a place names the queue it is for, so the two can't be mixed up.
 */
import type { MusicPlayer } from "./player";
import { MAX_SAVED, read, write, writePlace, type Owner } from "./saved";
import type { Track } from "./model";
import { newEntryId, type Queue } from "./queue";

export interface Memory { getItem(k: string): string | null; setItem(k: string, v: string): void; removeItem(k: string): void }
const QUEUE = "lumenplay.music.queue.v1", PLACE = "lumenplay.music.place.v1", TAB = "lumenplay.music.tab.v1";
const PLACE_MS = 5000;
/** A playing tab not heard of for this long is gone (it says so every [PLACE_MS]; hidden tabs are slowed down to a minute). */
const GONE_MS = 90_000;

export interface KeeperDeps {
  player: MusicPlayer;
  memory: Memory;
  /** The servers signed in and shown, with their users. */
  owners(): Owner[];
  art(t: Track): string | undefined;
  now?(): number;
}

export class Keeper {
  private me = Math.random().toString(36).slice(2, 10);
  private mine = false;
  private stamp = "";
  private written: Queue | null = null;
  private placedAt = 0;
  /** The queue is being put away or brought back by the app itself: nothing to write. */
  private quiet = false;
  constructor(private d: KeeperDeps) {
    d.player.listen((e) => {
      if (this.quiet) return;
      if (e === "state" && d.player.on) this.claim(true);
      if (e === "queue") this.changed();
      else if (e === "state" || e === "seek") this.place();
      else if (e === "time" && this.time() - this.placedAt > PLACE_MS) this.place();
    });
  }
  private time(): number { return this.d.now ? this.d.now() : Date.now(); }
  private get(k: string): string | null { try { return this.d.memory.getItem(k); } catch { return null; } }
  private put(k: string, v: string): boolean { try { this.d.memory.setItem(k, v); return true; } catch { return false; } }
  private del(k: string): void { try { this.d.memory.removeItem(k); } catch { /* */ } }

  /** [tab, playing, when] */
  private holder(): [string, number, number] | null { try { const v = JSON.parse(this.get(TAB) || "null"); return Array.isArray(v) ? v as [string, number, number] : null; } catch { return null; } }
  private claim(playing: boolean): boolean {
    if (!playing) {
      const h = this.holder();
      if (h && h[0] !== this.me && h[1] && Math.abs(this.time() - h[2]) < GONE_MS) { this.mine = false; return false; }
    }
    const fresh = !this.mine;
    this.mine = true;
    this.put(TAB, JSON.stringify([this.me, playing ? 1 : 0, this.time()]));
    if (fresh) this.written = null; // what is saved may be another tab's
    return true;
  }
  /** Another tab wrote (the window's storage event). */
  heard(key: string | null): void {
    if (key !== TAB) return;
    const h = this.holder();
    if (!h || h[0] === this.me) return;
    this.mine = false;
    if (h[1] && this.d.player.on) { this.quiet = true; this.d.player.pause(); this.quiet = false; }
  }

  private changed(): void {
    const q = this.d.player.queue;
    if (!this.claim(this.d.player.on)) return;
    if (q.at < 0) { this.forget(); return; }
    const w = this.written;
    if (w && w.entries === q.entries && w.order === q.order && w.shuffle === q.shuffle && w.repeat === q.repeat && w.feed === q.feed) { this.place(); return; }
    this.save();
  }
  private save(): void {
    const p = this.d.player;
    this.stamp = `${this.me}${this.time().toString(36)}${Math.floor(Math.random() * 1e6).toString(36)}`;
    this.written = p.queue;
    this.placedAt = this.time();
    // full: fewer songs; nothing at all rather than an older queue
    for (const n of [MAX_SAVED, 100]) {
      const text = write(p.queue, p.positionMs, this.stamp, this.d.owners(), n);
      if (!text) break;
      if (this.put(QUEUE, text)) { this.del(PLACE); this.cut = (JSON.parse(text) as { at: number }).at - p.queue.at; return; }
    }
    this.forget();
  }
  /** Places in the saved queue are this much off the live one's (it was cut). */
  private cut = 0;
  /** Where it is now. */
  place(): void {
    const p = this.d.player;
    if (!this.mine || this.quiet || p.queue.at < 0) return;
    if (!this.written) { this.save(); return; }
    const at = p.queue.at + this.cut;
    if (at < 0 || at >= MAX_SAVED) { this.save(); return; } // played past what was kept
    this.placedAt = this.time();
    this.put(PLACE, writePlace(this.stamp, at, p.positionMs));
    if (p.on) this.put(TAB, JSON.stringify([this.me, 1, this.time()]));
  }
  /** A song in the queue was found on another server too: kept with it. */
  learnt(): void { if (!this.mine || this.quiet || !this.written) return; this.written = null; this.place(); }
  private forget(): void { this.written = null; this.del(QUEUE); this.del(PLACE); }

  /** The page goes: where it is, and that it no longer plays. */
  leaving(): void { if (!this.mine) return; this.place(); this.put(TAB, JSON.stringify([this.me, 0, this.time()])); }
  /** Put the queue away without forgetting it (Kids came, its server is away). */
  suspend(): void { this.place(); this.quiet = true; this.d.player.stop(); this.quiet = false; this.written = null; }

  /** Bring it back, paused, if [ready] says its song can be played now. Never starts a sound, asks no server. */
  restore(ready: (t: Track) => boolean): boolean {
    const p = this.d.player;
    if (p.queue.at >= 0) return false;
    const r = read(this.get(QUEUE), this.get(PLACE), this.d.owners(), this.d.art, newEntryId);
    if (!r || !ready(r.queue.entries[r.queue.at].track)) return false;
    this.quiet = true;
    p.restore(r.queue, r.positionMs);
    this.quiet = false;
    return true;
  }
  /** A server was signed out or hidden, or someone else signed in: what was theirs goes from the saved queue too. */
  prune(): void {
    const text = this.get(QUEUE);
    if (!text) return;
    const r = read(text, this.get(PLACE), this.d.owners(), () => undefined, newEntryId);
    if (!r) { this.forget(); return; }
    if (!r.dropped) return;
    this.del(PLACE);
    if (!this.put(QUEUE, write(r.queue, r.positionMs, `p${this.time().toString(36)}`, this.d.owners()))) this.forget();
    this.written = null;
  }
}
