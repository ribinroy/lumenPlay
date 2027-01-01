/** One finger on [el], followed until it is lifted: what Now playing's cover and the now-playing bar share (rules: swipes.ts). */
import { axis, Speed } from "./swipes";

/** The click comes this soon after the finger is lifted. */
const CLICK_MS = 80;

export interface Finger {
  /** A finger went down: follow it? */
  down(e: PointerEvent): boolean;
  /** It moved for the first time, more than a tap's shake: go on? [swiped] is true from here on either way. */
  begin(way: "x" | "y", dx: number, dy: number): boolean;
  move(dx: number, dy: number): void;
  /** Lifted, with its speed (px per ms); [off]: the system or the browser took it, or [drop] was called. */
  end(dx: number, dy: number, vx: number, vy: number, off: boolean): void;
}

/** [swiped]: this touch moved, or just did: the click it may end in is none. [drop]: let go of the finger that is down. */
export function finger(el: HTMLElement, o: Finger): { readonly swiped: boolean; drop(): void } {
  let id = -1, x = 0, y = 0, dx = 0, dy = 0, on = false, idle = false, swiped = false;
  let vx = new Speed(), vy = new Speed();
  const move = (e: PointerEvent): void => {
    if (e.pointerId !== id) return;
    dx = e.clientX - x; dy = e.clientY - y;
    vx.add(dx, Date.now()); vy.add(dy, Date.now());
    if (!on) {
      const way = axis(dx, dy);
      if (!way) return;
      swiped = true;
      if (!o.begin(way, dx, dy)) { on = true; idle = true; return; }
      on = true;
    }
    if (!idle) o.move(dx, dy);
  };
  const finish = (off: boolean): void => {
    const was = on && !idle, now = Date.now();
    forget();
    if (swiped) setTimeout(() => { if (id < 0) swiped = false; }, CLICK_MS);
    if (was) o.end(dx, dy, vx.get(now), vy.get(now), off);
  };
  const up = (e: PointerEvent): void => {
    if (e.pointerId !== id) return;
    // (a slow frame: it may have moved only as it was lifted)
    if (e.clientX - x !== dx || e.clientY - y !== dy) move(e);
    finish(false);
  };
  const cancel = (e: PointerEvent): void => { if (e.pointerId === id) finish(true); };
  const forget = (): void => {
    id = -1; on = idle = false;
    window.removeEventListener("pointermove", move);
    window.removeEventListener("pointerup", up);
    window.removeEventListener("pointercancel", cancel);
  };
  el.addEventListener("pointerdown", (e) => {
    if (id >= 0) return; // a second finger is none of ours
    swiped = false;
    if (e.pointerType === "mouse" || !o.down(e)) return;
    id = e.pointerId; x = e.clientX; y = e.clientY; dx = dy = 0;
    vx = new Speed(); vy = new Speed();
    vx.add(0, Date.now()); vy.add(0, Date.now());
    window.addEventListener("pointermove", move);
    window.addEventListener("pointerup", up);
    window.addEventListener("pointercancel", cancel);
  });
  return { get swiped() { return swiped; }, drop() { if (id >= 0) finish(true); } };
}
