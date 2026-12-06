/**
 * Browser build, mouse wheel / trackpad (ui/pointer.ts web rules → Screen.wheel): the screens
 * move their translated rails and lists by the gesture, as a web page scrolls, focus untouched.
 * The rails' spring transitions would make a trackpad feel rubbery: while the wheel runs the
 * moved element gets `.wheeling` (styles/browser.css: a short linear follow).
 */

/** The wheel moves along x (a rail) rather than y (the page). */
export function horizontal(dx: number, dy: number): boolean { return Math.abs(dx) > Math.abs(dy); }

/** The wheel stopped this long ago: the element's own transition is back (ms). */
const SETTLE_MS = 180;
const timers = new WeakMap<HTMLElement, ReturnType<typeof setTimeout>>();

/** Set [el]'s transform as a wheel scroll (a short linear follow instead of its spring). */
export function wheelMove(el: HTMLElement, transform: string): void {
  el.classList.add("wheeling");
  el.style.transform = transform;
  const t = timers.get(el);
  if (t) clearTimeout(t);
  timers.set(el, setTimeout(() => { timers.delete(el); el.classList.remove("wheeling"); }, SETTLE_MS));
}

/** How far [track]'s children reach: its scroll width (the last child's right edge + [pad]). */
export function contentWidth(track: HTMLElement, pad = 0): number {
  const last = track.lastElementChild as HTMLElement | null;
  return last ? last.offsetLeft + last.offsetWidth + pad : 0;
}
