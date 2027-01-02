/**
 * Music by finger on phones: the cover on Now playing swiped to another song, and the now-playing bar pulled up
 * into Now playing. CSS px and px per ms; right and down are positive. Pure; the same rules as Android's
 * PhoneSwipes.kt (spec/cases/phone-swipes.json).
 */
import { nextAt, prevAt, type Queue } from "./queue";

/** A finger may shake this much and still tap. */
const SLOP = 10;
/** At the window's sides the system's back gesture begins. */
const EDGE = 24;
/** A flick is this quick, and has gone at least this far. */
const FLICK = 0.4, FLICK_MIN = 24;
const COVER_SHARE = 0.35;
/** As far as Android's Now playing has to be pulled down to close. */
const PULL = 110;

/** What a finger that moved by ([dx], [dy]) is doing; null = nothing yet. */
export const axis = (dx: number, dy: number): "x" | "y" | null => (dx * dx + dy * dy < SLOP * SLOP ? null : Math.abs(dx) >= Math.abs(dy) ? "x" : "y");
export const atEdge = (x: number, width: number): boolean => x < EDGE || x > width - EDGE;

/** The place in [q] a swipe leads to ([dir]: 1 = next, -1 = previous, whatever has played of this one); null = there is no other song that way. */
export function neighbour(q: Queue, dir: 1 | -1): number | null {
  const i = dir > 0 ? nextAt(q, false) : prevAt(q);
  return i === q.at ? null : i;
}

const flicked = (d: number, speed: number): boolean => Math.abs(d) >= FLICK_MIN && d > 0 === speed > 0;

/** The cover, [width] wide, is let go after the finger went [dx]: 1 = next, -1 = previous, 0 = it springs back. */
export function coverTo(dx: number, speed: number, width: number, next: boolean, prev: boolean): 1 | 0 | -1 {
  const far = Math.abs(speed) >= FLICK ? flicked(dx, speed) : Math.abs(dx) >= width * COVER_SHARE;
  if (!far) return 0;
  return dx < 0 ? (next ? 1 : 0) : prev ? -1 : 0;
}

/** Where the cover is drawn: under the finger, or giving only a little where no song follows. */
export function pulled(offset: number, width: number, next: boolean, prev: boolean): number {
  return (offset < 0 ? next : prev) ? offset : Math.max(-width * 0.12, Math.min(width * 0.12, offset * 0.25));
}

/** The bar is let go after the finger went [dy]: Now playing opens. */
export const opens = (dy: number, speed: number): boolean => dy < 0 && (Math.abs(speed) >= FLICK ? flicked(dy, speed) : -dy >= PULL);

/** How far up Now playing is (0..1); [travel]: from the bar to the top. */
export const follow = (dy: number, travel: number): number => (travel <= 0 ? 1 : Math.max(0, Math.min(1, -dy / travel)));

/** A finger's speed as it is let go: over its last moments, 0 once it rested. */
export class Speed {
  private at: Array<[number, number]> = [];
  add(v: number, now: number): void { this.at.push([v, now]); if (this.at.length > 20) this.at.shift(); }
  get(now: number): number {
    const a = this.at.filter((p) => now - p[1] <= 90), l = a[a.length - 1];
    return a.length < 2 || l[1] === a[0][1] ? 0 : (l[0] - a[0][0]) / (l[1] - a[0][1]);
  }
}

const DISC = 20;
/**
 * How a cover lies on its way, in parts of the way to the next one's place: [x] aside, [y] down, [turn] in degrees.
 * The covers lie round a large disc that the finger turns, one at its top: [at] = how far this one is from there
 * (0 = it is the cover, 1 / -1 = a neighbour's place, where it is small and gone).
 */
export function disc(at: number): { x: number; y: number; turn: number; scale: number; alpha: number } {
  // (aside it is where the finger is; the disc gives the rest)
  const p = Math.max(-1, Math.min(1, at)), r = 1 / Math.sin(DISC * Math.PI / 180), a = Math.asin(p / r), off = Math.abs(p);
  const t = Math.max(0, Math.min(1, (off - 0.1) / 0.8));
  return { x: p, y: r * (1 - Math.cos(a)), turn: a * 180 / Math.PI, scale: 1 - 0.4 * off, alpha: 1 - t * t * (3 - 2 * t) };
}
