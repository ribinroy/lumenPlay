/**
 * Which title the screensaver shows next, out of the whole library, without ever holding it (port
 * of :core ScreensaverDeck, bound by spec/cases/screensaver.json): each movie / show library keeps
 * a small pool of titles its server picked at random ([add]), and [next] picks a library in
 * proportion to how many titles it can show, then one from its pool — so every title has the same
 * chance, whichever library or server it is in. A title that was shown waits until three quarters
 * of its library has been on, and a third of everything (at most [MAX_SHOWN] are remembered); the
 * same title on another server or in another library (titleIdentity.ts) waits with it. When all
 * there is was on, the ones shown longest ago come again. Titles without a backdrop are skipped.
 * Pure.
 */
import type { MediaItem } from "./model";
import { idKeys, nameKey, sameWithinServer, titleYearKey } from "./titleIdentity";
import { pickLogo } from "./titleLogo";

/**
 * One slide (core ScreensaverSlide); its caption is only the title (a show's name for an episode),
 * no line under it. [logo] = the copy whose title logo replaces [title] (`pickLogo` over the
 * versions; null = the name shows). The caption of a slide with a logo waits until the logo has
 * loaded and decoded; a logo that fails falls back to the name.
 */
export interface Slide { key: string; item: MediaItem; art: string; title: string; logo: MediaItem | null }

export function slideOf(it: MediaItem): Slide | null {
  const versions = it.versions ?? [it];
  const v = versions.filter((x) => !!x.backdrop)[0];
  if (!v || !v.backdrop) return null;
  const title = v.type === "episode" ? v.seriesTitle ?? v.title : v.title;
  return { key: v.key, item: v, art: v.backdrop, title, logo: pickLogo(versions) };
}

/** Same show = one slide (by series id per server, else series title). */
export function slideIdentity(i: MediaItem): string {
  if (i.type === "episode" && i.seriesId) return `${i.kind}:${i.serverId}:s:${i.seriesId}`;
  if (i.type === "episode") { const n = nameKey(i.seriesTitle); if (n !== null) return `t:${n}`; }
  return i.key;
}

/** Titles asked of a library at a time. */
export const BATCH = 24;
/** A pool this small is topped up (over a minute ahead, also when a batch brings little new). */
const LOW = 8;
/** The most titles a pool holds (Kids asks for more per batch; a whole library is one batch). */
const MAX_POOL = 60;
/** Titles remembered as shown, all libraries together. */
const MAX_SHOWN = 1_500;
/** Of them, the ones that came from Home's rows. */
const HOME_SHOWN = 30;
/** Slides between two asks of one library; after no answer, or when nothing new is left. */
const ASK_TURNS = 3;
const RETRY_TURNS = 20;

interface Lib {
  /** Titles that can be shown: exact for a [whole] library, else estimated from what came back. */
  size: number; total: number; scanned: number; usable: number;
  /** One answer held all of it: nothing more to ask for, the pool is kept. */
  whole: boolean;
  /** The last batch had nothing that wasn't on already. */
  dry: boolean;
  pool: Slide[]; ask: boolean; askAt: number;
}
interface Shown { lib: string; item: MediaItem; keys: string[]; at: number }

const keysOf = (i: MediaItem): string[] => {
  const t = titleYearKey(i);
  return [i.key].concat(t === null ? [] : [t], idKeys(i));
};
/** What a slide needs: pools and the memory of shown titles stay small. */
const light = (i: MediaItem): MediaItem => ({
  key: i.key, kind: i.kind, serverId: i.serverId, serverName: i.serverName, id: i.id, type: i.type, title: i.title, year: i.year,
  backdrop: i.backdrop, logo: i.logo, rating: i.rating, providerIds: i.providerIds,
});

export class ScreensaverDeck {
  private libs = new Map<string, Lib>();
  private shown: Shown[] = [];
  private shownBy = new Map<string, Shown[]>();
  private turns = 0;

  constructor(private random: () => number = Math.random) {}

  /** The libraries to draw from: new ones start empty, the others' pools go. */
  libraries(keys: string[]): void {
    this.libs.forEach((_, k) => { if (keys.indexOf(k) < 0) this.libs.delete(k); });
    for (const k of keys) if (!this.libs.has(k)) this.libs.set(k, { size: 0, total: 0, scanned: 0, usable: 0, whole: false, dry: false, pool: [], ask: true, askAt: 0 });
  }

  /** Titles the server says [library] has (0 = not asked yet). */
  total(library: string): number { const l = this.libs.get(library); return l ? l.total : 0; }

  /** The libraries to ask for another random batch now. */
  needs(): string[] {
    const out: string[] = [];
    this.libs.forEach((l, k) => { if (l.ask || (!l.whole && this.turns >= l.askAt && l.pool.filter((s) => !this.isShown(s.item)).length <= LOW)) out.push(k); });
    return out;
  }

  /** Ask every library again (new titles may have come). */
  refresh(): void { this.libs.forEach((l) => { l.ask = true; }); }

  /**
   * A random batch of [library]: [items] are what may be shown of the [scanned] titles the server
   * sent, of [total] in the library (Kids: the filter took some out).
   */
  add(library: string, items: MediaItem[], scanned: number, total: number): void {
    const l = this.libs.get(library);
    if (!l) return;
    const seen: Record<string, true> = {};
    const slides = items.filter((i) => !seen[i.key] && (seen[i.key] = true)).map((i) => slideOf(light(i))).filter((s): s is Slide => s !== null);
    l.ask = false;
    l.total = total;
    l.whole = scanned >= total;
    if (l.whole) { l.size = slides.length; l.pool = slides; return; }
    l.scanned += scanned;
    l.usable += slides.length;
    l.size = l.scanned === 0 ? 0 : Math.floor((total * l.usable) / l.scanned + 0.5);
    // hardly anything new in a full batch: nearly all was on (other libraries have the same titles),
    // so the ones shown longest ago may come again before the pools run dry
    if (slides.length >= BATCH / 2 && slides.filter((s) => !this.isShown(s.item)).length <= 1) for (let n = Math.ceil(this.shown.length / 8); n > 0; n--) this.forget(0);
    l.pool = l.pool.filter((s) => !this.isShown(s.item));
    const held = l.pool.map((s) => s.key);
    const fresh = slides.filter((s) => held.indexOf(s.key) < 0 && !this.isShown(s.item)).slice(0, Math.max(0, MAX_POOL - l.pool.length));
    l.pool = l.pool.concat(fresh);
    l.dry = slides.length > 0 && !l.pool.length;
    // (nothing new although titles are left: bad luck, asked again soon)
    l.askAt = this.turns + (fresh.length || this.shown.filter((s) => s.lib === library).length < l.size ? ASK_TURNS : RETRY_TURNS);
  }

  /** [library] didn't answer: asked again a few slides later. */
  failed(library: string): void {
    const l = this.libs.get(library);
    if (!l) return;
    l.ask = false;
    l.whole = false;
    l.dry = false;
    l.askAt = this.turns + RETRY_TURNS;
  }

  /** The next slide; null = nothing at hand (not asked yet, or no server answers). */
  next(): Slide | null {
    this.turns++;
    const s = this.draw();
    if (s) return s;
    // everything there is was on (copies of one title in several libraries count for each): the
    // titles shown longest ago may come again
    const some: Lib[] = [];
    this.libs.forEach((l) => { if (l.size > 0) some.push(l); });
    if (!some.length || !some.every((l) => l.whole || l.dry)) return null;
    while (this.shown.length) {
      for (let n = Math.ceil(this.shown.length / 4); n > 0; n--) this.forget(0);
      some.forEach((l) => { l.askAt = this.turns; });
      const again = this.draw();
      if (again) return again;
      if (some.some((l) => !l.whole)) break; // the next batch has them
    }
    return null;
  }

  private draw(): Slide | null {
    const open: Array<{ key: string; lib: Lib; slides: Slide[] }> = [];
    this.libs.forEach((lib, key) => { const slides = lib.pool.filter((s) => !this.isShown(s.item)); if (slides.length) open.push({ key, lib, slides }); });
    if (!open.length) return null;
    const weight = (l: Lib) => Math.max(1, l.size);
    let at = this.random() * open.reduce((n, o) => n + weight(o.lib), 0);
    const from = open.filter((o) => at >= 0 && (at -= weight(o.lib)) < 0)[0] ?? open[open.length - 1];
    const slide = from.slides[Math.min(from.slides.length - 1, Math.floor(this.random() * from.slides.length))];
    if (!from.lib.whole) from.lib.pool.splice(from.lib.pool.indexOf(slide), 1);
    this.remember(from.key, slide.item);
    return slide;
  }

  /** A slide that came from elsewhere (Home's rows) was on: not again soon. */
  noteShown(slide: Slide): void {
    const i = slide.item;
    // an episode's slide is its show's
    this.remember("", i.type === "episode" && i.seriesId
      ? { ...light(i), key: `${i.kind}:${i.serverId}:${i.seriesId}`, id: i.seriesId, type: "show", title: i.seriesTitle ?? "", year: undefined, providerIds: {} } : light(i));
  }

  private remember(lib: string, item: MediaItem): void {
    const s: Shown = { lib, item, keys: keysOf(item), at: this.turns };
    this.shown.push(s);
    for (const k of s.keys) { const l = this.shownBy.get(k); if (l) l.push(s); else this.shownBy.set(k, [s]); }
    // a title may come again once most of its library was on since (three quarters), and a good part
    // of everything (a third: a small library's few titles would else come close together now and then)
    let all = 0;
    this.libs.forEach((l) => { all += l.size; });
    const before = this.turns - Math.floor(all / 3);
    const trim = (key: string, keep: number): void => {
      let over = this.shown.filter((x) => x.lib === key).length - keep;
      for (let i = 0; over > 0 && i < this.shown.length && this.shown[i].at <= before;) { if (this.shown[i].lib === key) { this.forget(i); over--; } else i++; }
    };
    this.libs.forEach((l, key) => trim(key, Math.floor((l.size * 3) / 4)));
    trim("", HOME_SHOWN);
    while (this.shown.length > MAX_SHOWN) this.forget(0);
  }

  private forget(index: number): void {
    const s = this.shown.splice(index, 1)[0];
    for (const k of s.keys) {
      const l = this.shownBy.get(k);
      if (!l) continue;
      const at = l.indexOf(s);
      if (at >= 0) l.splice(at, 1);
      if (!l.length) this.shownBy.delete(k);
    }
  }

  private isShown(item: MediaItem): boolean {
    return keysOf(item).some((k) => (this.shownBy.get(k) ?? []).some((s) => sameWithinServer(s.item, item)));
  }
}
