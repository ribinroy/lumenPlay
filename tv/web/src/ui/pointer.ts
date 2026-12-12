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
 * colour; a click selects; the wheel / trackpad scrolls the content under the pointer and never
 * moves focus: a natively scrollable box (a sheet's list) scrolls by itself (no preventDefault),
 * the screens' translated pages and rails through [Screen.wheel]; where nothing scrolls (a card
 * menu, the player) the wheel does nothing. Right after a wheel gesture a hover doesn't focus a
 * title card (the content moved under the pointer; the focus would drag the view back). The TV
 * builds never turn this on.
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

/** After a wheel event, this long without a hover focusing a title card (ms). */
export const WHEEL_HOVER_QUIET_MS = 350;

function scrollsOn(el: Element, axis: "x" | "y"): boolean {
  const s = getComputedStyle(el);
  const o = axis === "x" ? s.overflowX : s.overflowY;
  return (o === "auto" || o === "scroll") &&
    (axis === "x" ? el.scrollWidth > el.clientWidth : el.scrollHeight > el.clientHeight);
}

/**
 * Web rules: the natively scrollable box (overflow auto / scroll, with something to scroll) at
 * or above [target] along the wheel's dominant axis, up to [stop] (exclusive); null = none — the
 * browser would scroll nothing there.
 */
export function nativeScroller(target: Element | null, dx: number, dy: number, stop: Element | null = null): Element | null {
  const axis = Math.abs(dx) > Math.abs(dy) ? "x" : "y";
  for (let el = target; el && el !== stop && el !== document.documentElement; el = el.parentElement) {
    if (scrollsOn(el, axis)) return el;
  }
  return null;
}

/** A scroll offset moved by [delta], kept within [0, max]. */
export function scrolledBy(pos: number, delta: number, max: number): number {
  return Math.max(0, Math.min(Math.max(0, max), pos + delta));
}

let visible = false;
let lastWheelAt = 0;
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
      if (now - lastWheelAt < WHEEL_HOVER_QUIET_MS && now >= lastWheelAt) return; // scrolling: nothing under the pointer takes focus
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
    if (BROWSER_OR_TEST && web) {
      // web rules: the content under the pointer scrolls by the gesture; focus never moves
      const [dx, dy] = wheelDelta(e);
      const t = e.target instanceof Element ? e.target : null;
      lastWheelAt = Date.now();
      setHover(null); // the content moves under the pointer: the next real move draws the hover again
      if (nativeScroller(t, dx, dy)) return; // a sheet's list: the browser scrolls it
      // the screens' translated pages / rails; elsewhere (a menu, the player) nothing scrolls —
      // still no default either (no pinch zoom of the scaled stage, no swipe-back navigation)
      app.wheel(dx, dy, t);
      e.preventDefault();
      return;
    }
    e.preventDefault();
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
