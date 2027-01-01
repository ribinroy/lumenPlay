/**
 * Fills the [ScreensaverDeck] from the servers (port of :core ScreensaverFeed.kt): a small random
 * batch per movie / show library ([HomeSource.randomItems]), the next one shortly before the last
 * runs out. Kept for the session, so the screensaver goes on where it stopped and doesn't repeat
 * itself. [ScreensaverSlides] is one run of it, with Home's rows as the start and the fallback.
 */
import type { Library } from "./browse";
import type { HomeSource } from "./homeLoad";
import { serverKey } from "./model";
import { BATCH, ScreensaverDeck, type Slide } from "./screensaverDeck";

/** A server's libraries (and the small ones' titles) are read again after this. */
const LIST_TTL_MS = 30 * 60_000;
const LIST_RETRY_MS = 60_000;
/** Batches in flight at once (a light TV). */
const PARALLEL = 3;
/** The longest a slide waits for the first batch (the one before it is on meanwhile). */
const SETTLE_MS = 6_000;

const sourceKey = (s: HomeSource): string => serverKey(s.kind, s.serverId);
const keyOf = (l: Library): string => `${serverKey(l.kind, l.serverId)}/${l.id}`;

export class ScreensaverFeed {
  private tag: string | null = null;
  /** The servers that may be shown ([use]). */
  private open: string[] = [];
  private deck: ScreensaverDeck;
  private listed = new Map<string, { libraries: Library[]; at: number }>();
  /** When a server last failed to list its libraries. */
  private failedAt = new Map<string, number>();
  private refill: Promise<void> | null = null;

  constructor(private random: () => number = Math.random, private clock: () => number = () => Date.now()) { this.deck = new ScreensaverDeck(random); }

  /**
   * Who is watching, on which servers, with which Kids filter: anything else than last time drops
   * every title held. [sources]: the servers that may be shown now; another one's titles go.
   */
  use(tag: string, sources: HomeSource[]): void {
    if (tag !== this.tag) {
      this.tag = tag;
      this.refill = null;
      this.deck = new ScreensaverDeck(this.random);
      this.listed.clear();
      this.failedAt.clear();
    }
    this.open = sources.map(sourceKey);
    let gone = false;
    this.listed.forEach((_, k) => { if (this.open.indexOf(k) < 0) { this.listed.delete(k); gone = true; } });
    if (gone) this.deck.libraries(this.libraries().map(keyOf));
  }

  private libraries(): Library[] {
    const out: Library[] = [];
    this.listed.forEach((l) => out.push(...l.libraries));
    return out;
  }

  /** The servers whose libraries aren't known, or not since a while. */
  private unlisted(sources: HomeSource[]): HomeSource[] {
    const t = this.clock();
    return sources.filter((s) => {
      const l = this.listed.get(sourceKey(s)), f = this.failedAt.get(sourceKey(s));
      return this.open.indexOf(sourceKey(s)) >= 0 && (!l || t - l.at >= LIST_TTL_MS) && (f === undefined || t - f >= LIST_RETRY_MS);
    });
  }

  /** Ask for what is running out (one round at a time). */
  fill(sources: HomeSource[]): void {
    if (this.refill || (!this.unlisted(sources).length && !this.deck.needs().length)) return;
    const done = (): void => { if (this.refill === mine) this.refill = null; };
    const mine: Promise<void> = this.round(sources, this.deck).then(done, done);
    this.refill = mine;
  }

  /** The round under way, if any, is waited for (at most [timeoutMs]). */
  settle(timeoutMs: number): Promise<void> {
    const r = this.refill;
    if (!r) return Promise.resolve();
    return new Promise((resolve) => { const t = setTimeout(resolve, timeoutMs); void r.then(() => { clearTimeout(t); resolve(); }); });
  }

  /** Another [use] meanwhile: [into] is no longer the deck, its answers go nowhere. */
  private async round(sources: HomeSource[], into: ScreensaverDeck): Promise<void> {
    await Promise.all(this.unlisted(sources).map(async (s) => {
      const k = sourceKey(s);
      const libraries = await s.libraries().catch(() => null);
      if (into !== this.deck || this.open.indexOf(k) < 0) return;
      if (!libraries) { this.failedAt.set(k, this.clock()); return; }
      const again = this.listed.has(k);
      this.listed.set(k, { libraries: libraries.filter((l) => l.type !== "other"), at: this.clock() });
      into.libraries(this.libraries().map(keyOf));
      if (again) into.refresh();
    }));
    if (into !== this.deck) return;
    const libraries = this.libraries();
    const asks = into.needs();
    const ask = async (key: string): Promise<void> => {
      const lib = libraries.filter((l) => keyOf(l) === key)[0];
      const source = lib && sources.filter((s) => sourceKey(s) === serverKey(lib.kind, lib.serverId))[0];
      if (!lib || !source) return;
      const room = into.total(key) - BATCH;
      const start = room > 0 ? Math.min(room, Math.floor(this.random() * (room + 1))) : 0;
      try { const p = await source.randomItems(lib, BATCH, start); into.add(key, p.items, p.scanned ?? p.items.length, p.total); } catch { into.failed(key); }
    };
    const run = async (): Promise<void> => { while (asks.length) await ask(asks.shift() as string); };
    await Promise.all(asks.slice(0, PARALLEL).map(run));
  }

  next(): Slide | null { return this.deck.next(); }
  noteShown(s: Slide): void { this.deck.noteShown(s); }
}

/** Who is watching on which servers ([ScreensaverFeed.use]), and those servers now. */
export interface Now { tag: string; sources: HomeSource[] }

/**
 * One run of the screensaver: its slides in order. The first comes at once — from what the [feed]
 * still holds, else from Home's rows ([home]); after that the whole library, with Home's rows only
 * while no server answers.
 */
export class ScreensaverSlides {
  private ahead: { slide: Slide; tag: string } | null = null;
  private first = true;
  private homeAt = -1;

  constructor(private feed: ScreensaverFeed, private now: () => Now, private home: () => Slide[], private random: () => number = Math.random) {}

  /** The next slide; null = nothing to show right now. */
  next(): Promise<Slide | null> {
    const n = this.now(), a = this.ahead;
    this.ahead = null;
    // (drawn before a switch of profile / servers: not shown)
    if (a && a.tag === n.tag && shows(n, a.slide)) return Promise.resolve(a.slide);
    return this.draw(n);
  }

  /** The slide [next] will give (its logo can load early). */
  async peek(): Promise<Slide | null> {
    if (this.ahead) return this.ahead.slide;
    const n = this.now();
    const slide = await this.draw(n);
    if (slide) this.ahead = { slide, tag: n.tag };
    return slide;
  }

  private async draw(n: Now): Promise<Slide | null> {
    this.feed.use(n.tag, n.sources);
    this.feed.fill(n.sources);
    const s = this.feed.next();
    if (s) { this.first = false; return s; }
    if (this.first) { this.first = false; const own = this.homeSlide(n); if (own) return own; }
    await this.feed.settle(SETTLE_MS);
    // (the profile or the servers changed while it waited)
    return this.now().tag === n.tag ? this.feed.next() ?? this.homeSlide(n) : null;
  }

  private homeSlide(n: Now): Slide | null {
    const list = this.home().filter((s) => shows(n, s));
    if (!list.length) return null;
    this.homeAt = this.homeAt < 0 ? Math.floor(this.random() * list.length) : this.homeAt + 1; // somewhere else each time
    const s = list[this.homeAt % list.length];
    this.feed.noteShown(s);
    return s;
  }
}

const shows = (n: Now, s: Slide): boolean => n.sources.some((x) => sourceKey(x) === serverKey(s.item.kind, s.item.serverId));
