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
 */
import type { App } from "../app";
import { BROWSER_BUILD } from "../buildTarget";
import { isMobile } from "../mobile/kit";
import type { Action } from "../platform";
import { Focus, noteTouch, type Dir } from "./focus";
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
    if (hit && hit.focus.element !== hit.el) hit.focus.set(hit.el, true);
  });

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
