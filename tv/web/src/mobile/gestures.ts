/**
 * Touch gestures, pure (unit-tested; src/mobile/index.ts wires them to touch events).
 *
 * LongPress: a finger resting on one spot for LONG_PRESS_MS (the same 450 ms as hold OK /
 * the Magic Remote's long click) is a long press; moving more than SLOP px first (a scroll) or
 * lifting the finger cancels it. A second finger cancels it too (pinch).
 */
import { LONG_PRESS_MS } from "../ui/hold";

/** How far a finger may drift and still be a tap / long press (px). */
export const SLOP = 10;

export interface Clock {
  set(fn: () => void, ms: number): unknown;
  clear(t: unknown): void;
}

const realClock: Clock = {
  set: (fn, ms) => setTimeout(fn, ms),
  clear: (t) => clearTimeout(t as ReturnType<typeof setTimeout>),
};

/** Whether a finger that went down at (x0, y0) and is now at (x, y) has moved (a pan, not a tap). */
export function moved(x0: number, y0: number, x: number, y: number, slop: number = SLOP): boolean {
  const dx = x - x0, dy = y - y0;
  return dx * dx + dy * dy > slop * slop;
}

export class LongPress {
  private timer: unknown = null;
  private x0 = 0;
  private y0 = 0;
  /** The long press fired for the current touch (its click must be dropped). */
  fired = false;

  constructor(private onLong: () => void, private clock: Clock = realClock, readonly ms: number = LONG_PRESS_MS) {}

  /** A touch started at (x, y) with [touches] fingers down. */
  start(x: number, y: number, touches = 1): void {
    this.cancel();
    this.fired = false;
    if (touches !== 1) return;
    this.x0 = x;
    this.y0 = y;
    this.timer = this.clock.set(() => {
      this.timer = null;
      this.fired = true;
      this.onLong();
    }, this.ms);
  }

  /** The finger moved to (x, y): a pan cancels the pending long press. */
  move(x: number, y: number): void {
    if (this.timer !== null && moved(this.x0, this.y0, x, y)) this.cancel();
  }

  /** The finger lifted (or the touch was cancelled). Returns whether the long press fired. */
  end(): boolean {
    this.cancel();
    return this.fired;
  }

  get pending(): boolean { return this.timer !== null; }

  cancel(): void {
    if (this.timer !== null) this.clock.clear(this.timer);
    this.timer = null;
  }
}

/**
 * The smallest scroll offset change that brings [start, start + size) into a viewport showing
 * [view, view + viewSize), with [pad] px breathing room — as `scrollIntoView({ block: "nearest" })`
 * but without scrolling the page's `overflow: hidden` ancestors. Returns the new offset.
 */
export function nearestScroll(view: number, viewSize: number, start: number, size: number, pad = 0): number {
  const lo = start - pad, hi = start + size + pad;
  if (hi - lo >= viewSize) return lo; // bigger than the viewport: show its start
  if (lo < view) return lo;
  if (hi > view + viewSize) return hi - viewSize;
  return view;
}
