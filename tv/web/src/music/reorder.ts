/**
 * Moving a song in the queue: dragged by its handle (mouse, finger, the TV's pointer), or picked up
 * from its menu and moved with the arrows. The others slide aside to show where it would land; the
 * queue itself changes once, when it is let go.
 */
import { h } from "../ui/dom";
import type { Windowed } from "./shell";

/** Scrolling starts this near an edge, px. */
const EDGE = 90;
const SPEED = 15;

export interface Reorder {
  readonly busy: boolean;
  /** Picked up with the keys (else by a pointer). */
  readonly carrying: boolean;
  carry(el: HTMLElement): void;
  step(by: number): void;
  drop(): void;
  cancel(): void;
}

export function reorder(o: { list: Windowed; scroller: HTMLElement; grip: string; moved(from: number, to: number): void; held(el: HTMLElement | null): void; show(i: number): void }): Reorder {
  const { list, scroller } = o;
  const slot = h("i", { class: "np-slot" });
  let el: HTMLElement | null = null, from = -1, to = -1, carrying = false;
  let pointer = -1, y0 = 0, top0 = 0, y = 0, by = 0, frame = 0;

  const clampTo = (i: number): number => Math.max(0, Math.min(list.size - 1, i));
  /** Everyone's place while it is held. */
  function lay(): void {
    const p = list.pitch;
    list.each((i, e) => {
      if (e === el) { e.style.transform = `translateY(${by.toFixed(1)}px)`; return; }
      const d = i > from && i <= to ? -p : i < from && i >= to ? p : 0;
      e.style.transform = d ? `translateY(${d}px)` : "";
    });
    slot.style.transform = `translateY(${to * p}px)`;
  }
  function take(e: HTMLElement, keys: boolean): void {
    from = to = list.indexOf(e);
    if (from < 0) return;
    el = e; carrying = keys; by = 0;
    slot.style.height = `${e.offsetHeight}px`;
    list.el.appendChild(slot);
    list.el.classList.add("sorting");
    e.classList.add(keys ? "carried" : "dragged");
    o.held(e);
    lay();
  }
  function done(keep: boolean): void {
    const e = el;
    if (!e) return;
    const a = from, b = to;
    el = null; pointer = -1;
    if (frame) cancelAnimationFrame(frame);
    frame = 0;
    if (slot.parentNode) slot.parentNode.removeChild(slot);
    list.el.classList.remove("sorting");
    e.classList.remove("carried", "dragged");
    o.held(null);
    if (keep && a !== b) o.moved(a, b); // the list takes its new order from where everything is now (Windowed.reset)
    else list.each((_, x) => { x.style.transform = ""; });
  }
  /** Follow the pointer; at an edge the list runs under it. */
  function follow(): void {
    frame = 0;
    if (!el || pointer < 0) return;
    const r = scroller.getBoundingClientRect(), k = list.scale();
    const over = (y - r.top) / k < EDGE ? (y - r.top) / k - EDGE : (r.bottom - y) / k < EDGE ? EDGE - (r.bottom - y) / k : 0;
    const was = scroller.scrollTop;
    if (over) scroller.scrollTop = was + Math.max(-1, Math.min(1, over / EDGE)) * SPEED;
    by = (y - y0) / k + scroller.scrollTop - top0;
    const p = list.pitch;
    by = Math.max(-from * p - 12, Math.min((list.size - 1 - from) * p + 12, by));
    to = clampTo(Math.round(from + by / p));
    lay();
    if (scroller.scrollTop !== was) frame = requestAnimationFrame(follow);
  }

  scroller.addEventListener("pointerdown", (e) => {
    const t = e.target as Element, grip = t.closest(o.grip);
    const row = grip && grip.closest("[data-row]") as HTMLElement | null;
    if (!row || e.button || el) return;
    e.preventDefault(); // no text selection, no long press of the row
    take(row, false);
    if (!el) return;
    pointer = e.pointerId; y = y0 = e.clientY; top0 = scroller.scrollTop;
    try { scroller.setPointerCapture(e.pointerId); } catch { /* */ }
  });
  scroller.addEventListener("pointermove", (e) => { if (e.pointerId !== pointer) return; y = e.clientY; if (!frame) frame = requestAnimationFrame(follow); });
  const up = (keep: boolean) => (e: PointerEvent): void => { if (e.pointerId !== pointer) return; if (keep) { y = e.clientY; if (frame) cancelAnimationFrame(frame); follow(); } done(keep); };
  scroller.addEventListener("pointerup", up(true));
  scroller.addEventListener("pointercancel", up(false));

  return {
    get busy() { return !!el; },
    get carrying() { return !!el && carrying; },
    carry(e) { if (!el) take(e, true); },
    step(d) { if (!el || !carrying) return; to = clampTo(to + d); by = (to - from) * list.pitch; lay(); o.show(to); },
    drop: () => done(true),
    cancel: () => done(false),
  };
}
