/**
 * LG Magic Remote (and a mouse in a desktop browser): the pointer drives the same Focus engine
 * as the remote's arrows, so it looks identical.
 * - hover = focus: moving over a focusable `[data-row]` element focuses it (`Focus.set(el, true)`);
 * - click = OK: focus what was clicked, then the screen's "ok" (App.click);
 * - long click (mousedown held ≥ 450 ms on a focusable) = the screen's long press (App.longPress,
 *   e.g. a card's menu); the click that ends it is dropped (ui/hold.ts);
 * - wheel = Up / Down (Left / Right for horizontal deltas), about one step per 120 ms;
 * - mode: webOS fires `cursorStateChange` (detail.visibility) when its cursor shows / hides; any
 *   real mouse move counts as shown, any arrow key as hidden. `html.pointer-on` while shown.
 * The delta → direction mapping, the throttle and the OK de-duplication are pure (unit-tested).
 *
 * Browser build (mouse / trackpad, [setWebPointer]): a web page's rules instead — hover only
 * highlights (`.hover`, drawn as `.focused`: vite.config.ts mirrors the CSS) and never focuses or
 * selects, except on a title card (`.pcard`), whose hover still drives the hero and the ambient
 * colour; a click selects; the wheel / trackpad scrolls the content under the pointer (the
 * screen's [Screen.wheel]) without moving focus. The TV builds never turn this on.
 */
import type { App } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { isMobile } from "../mobile/kit";
import type { Action } from "../platform";
import { Focus, noteTouch, touchedRecently, type Dir } from "./focus";
import { holdOk, LONG_PRESS_MS } from "./hold";

/** Minimum time between two wheel steps (ms). */
export const WHEEL_STEP_MS = 120;
/** A click and an Enter key this close together are one OK press (ms). */
export const OK_DEDUPE_MS = 400;

/** The direction a wheel event steps in: the dominant axis, by sign (null = no movement). */
export function wheelDir(dx: number, dy: number): Dir | null {
  if (Math.abs(dx) > Math.abs(dy)) return dx > 0 ? "right" : "left";
  if (dy !== 0) return dy > 0 ? "down" : "up";
  return null;
}

/** True when a step may run at [now] after the last one at [last] ([gap] ms apart at least). */
export function throttleOk(last: number, now: number, gap: number = WHEEL_STEP_MS): boolean {
  return now - last >= gap || now < last;
}

/**
 * The Magic Remote's OK button can arrive as a click AND an Enter key: the second of the two
 * within [OK_DEDUPE_MS] (of the other kind) is dropped. [lastOther] = time of the last OK of the
 * other kind (0 = none).
 */
export function isDuplicateOk(lastOther: number, now: number, window: number = OK_DEDUPE_MS): boolean {
  return lastOther > 0 && now >= lastOther && now - lastOther < window;
}

/** The focusable element at [target] and the Focus engine that owns it (null = none). */
export function focusableAt(target: EventTarget | null): { el: HTMLElement; focus: Focus } | null {
  if (!(target instanceof Element)) return null;
  const el = target.closest("[data-row]") as HTMLElement | null;
  if (!el || el.hasAttribute("data-disabled")) return null;
  const focus = Focus.of(el);
  return focus && focus.has(el) ? { el, focus } : null;
}

// ── browser build: web-style pointer ─────────────────────────────────────────────────────

let web = false;

/** Browser build (main.ts): hover highlights only, the wheel scrolls (see the header). Tests turn it on themselves. */
export function setWebPointer(on = true): void { if (BROWSER_OR_TEST) web = on; }

/** Web-style pointer rules are on (never in the TV builds). */
export function webPointer(): boolean { return BROWSER_OR_TEST && web; }

/** Whether hovering [el] focuses it under web rules: only a title card (its hero / ambient colour follow it). */
export function hoverFocuses(el: HTMLElement): boolean { return el.classList.contains("pcard"); }

let hovered: HTMLElement | null = null;
/** Draw [el] as hovered (`.hover`), un-drawing the last one; null = none. */
function setHover(el: HTMLElement | null): void {
  if (hovered === el) return;
  if (hovered) hovered.classList.remove("hover");
  hovered = el;
  if (el) el.classList.add("hover");
}

/** Pixels per wheel "line" / "page" (deltaMode 1 / 2: Firefox with a mouse wheel). */
const LINE_PX = 40;
const PAGE_PX = 800;

/**
 * A wheel event's movement in screen pixels, [dx, dy]: lines / pages converted, and Shift + a
 * plain wheel (vertical only) read as horizontal, as browsers scroll it.
 */
export function wheelDelta(e: { deltaX: number; deltaY: number; deltaMode?: number; shiftKey?: boolean }): [number, number] {
  const k = e.deltaMode === 1 ? LINE_PX : e.deltaMode === 2 ? PAGE_PX : 1;
  let dx = e.deltaX * k, dy = e.deltaY * k;
  if (e.shiftKey && dx === 0) { dx = dy; dy = 0; }
  return [dx, dy];
}

/** A scroll offset moved by [delta], kept within [0, max]. */
export function scrolledBy(pos: number, delta: number, max: number): number {
  return Math.max(0, Math.min(Math.max(0, max), pos + delta));
}

let visible = false;
let lastClickOk = 0;
let lastKeyOk = 0;

/** Whether the pointer is showing (webOS cursor visible, or the mouse moved since the last arrow key). */
export function pointerVisible(): boolean { return visible; }

function setVisible(v: boolean): void {
  if (v === visible) return;
  visible = v;
  document.documentElement.classList.toggle("pointer-on", v);
}

/**
 * A remote key (from main.ts): arrows hide the pointer. False = drop it (an Enter that is the
 * same OK press as a click just handled).
 */
export function pointerKey(a: Action): boolean {
  if (a === "left" || a === "right" || a === "up" || a === "down") { setVisible(false); return true; }
  if (a === "ok" && visible) {
    const now = Date.now();
    if (isDuplicateOk(lastClickOk, now)) return false;
    lastKeyOk = now;
  }
  return true;
}

/** Wire the pointer to [app] (once, at boot). */
export function installPointer(app: App, doc: Document = document): void {
  // browser: a touch hides the focus highlight (and its emulated mouse events don't bring it back)
  if (BROWSER_BUILD) doc.addEventListener("touchstart", () => noteTouch(), { capture: true, passive: true });
  doc.addEventListener("cursorStateChange", (e: Event) => {
    const d = (e as CustomEvent<{ visibility?: boolean }>).detail;
    if (d && typeof d.visibility === "boolean") setVisible(d.visibility);
  });

  // mousemove, not mouseover: Chrome re-fires boundary events when a rail slides under a still
  // pointer — only a real move (new coordinates) may change focus
  let lastX = -1;
  let lastY = -1;
  let lastMoveHook = 0;
  doc.addEventListener("mousemove", (e: MouseEvent) => {
    if (e.clientX === lastX && e.clientY === lastY) return;
    lastX = e.clientX;
    lastY = e.clientY;
    setVisible(true);
    const now = Date.now();
    if (throttleOk(lastMoveHook, now, 100)) { lastMoveHook = now; app.pointerMoved(e.target instanceof Element ? e.target : null, e); }
    const hit = focusableAt(e.target);
    if (BROWSER_OR_TEST && web) {
      // web rules: hover only highlights; a title card still takes focus (hero, ambient colour)
      if (touchedRecently()) return; // a touch's emulated mouse move: no hover look left behind
      const card = !!hit && hoverFocuses(hit.el);
      setHover(hit && !card ? hit.el : null);
      if (!card) return;
    }
    if (hit && hit.focus.element !== hit.el) hit.focus.set(hit.el, true);
  });
  if (BROWSER_OR_TEST) doc.addEventListener("mouseleave", () => setHover(null));

  // long click: mousedown → 450 ms → still down = long press; mouseup sooner = a normal click
  let longTimer: ReturnType<typeof setTimeout> | null = null;
  let longFired = false;
  const stopLong = () => { if (longTimer) clearTimeout(longTimer); longTimer = null; };
  doc.addEventListener("mousedown", (e: MouseEvent) => {
    stopLong();
    longFired = false;
    if (e.button !== 0) return;
    const hit = focusableAt(e.target);
    if (!hit) return;
    longTimer = setTimeout(() => {
      longTimer = null;
      // the OK key may be timing the same press (Magic Remote OK = keydown + mousedown)
      if (holdOk.busy) { longFired = true; return; }
      if (hit.el.isConnected && app.longPress(hit.el)) longFired = true;
    }, LONG_PRESS_MS);
  });
  doc.addEventListener("mouseup", () => {
    stopLong();
    if (longFired) { longFired = false; holdOk.pointerReleased(); }
  });

  doc.addEventListener("click", (e: MouseEvent) => {
    if (e.target instanceof Element && e.target.closest("a")) e.preventDefault(); // never navigate
    if (holdOk.swallowClick()) return; // the end of a long press
    if (e.detail > 1) return; // a double click is one OK, not two (e.g. Sign out's confirm press)
    const now = Date.now();
    if (isDuplicateOk(lastKeyOk, now)) return;
    lastClickOk = now;
    setVisible(true);
    app.click(e.target, e);
  });

  let lastWheel = 0;
  doc.addEventListener("wheel", (e: WheelEvent) => {
    if (BROWSER_BUILD && isMobile()) return; // mobile mode: rails and pages scroll natively
    e.preventDefault();
    if (BROWSER_OR_TEST && web) {
      // web rules: the content under the pointer scrolls by the gesture; focus stays. Screens
      // without their own scrolling (pickers, the player) keep the step-per-notch below.
      const [dx, dy] = wheelDelta(e);
      setHover(null); // the content moves under the pointer: the next real move draws the hover again
      if (app.wheel(dx, dy, e.target instanceof Element ? e.target : null)) return;
    }
    if (doc.activeElement instanceof HTMLInputElement) return;
    const dir = wheelDir(e.deltaX, e.deltaY);
    const now = Date.now();
    if (!dir || !throttleOk(lastWheel, now)) return;
    lastWheel = now;
    app.dispatch(dir, false);
  }, { passive: false });

  // no image / text drag ghosts, no context menu
  doc.addEventListener("dragstart", (e) => e.preventDefault());
  doc.addEventListener("contextmenu", (e) => e.preventDefault());
}
