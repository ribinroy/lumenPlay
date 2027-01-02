/**
 * Remote-control focus. Every focusable element carries `data-row="<name>"`; rows are ordered
 * by their first element's position in the document. Left / right move within a row, up / down
 * move to the neighbouring row — to the element that row last had focused (focus memory, as
 * on Android TV), else the one nearest horizontally. The focused element gets `.focused`.
 * Pure navigation ([next]) is unit-tested on plain rectangles.
 */
import { BROWSER_OR_TEST } from "../buildTarget";
import { navChime } from "../navSound";

export type Dir = "left" | "right" | "up" | "down";

export interface Node { row: string; index: number; x: number; w: number }

/** The node to move to from [from] in [dir] (null = edge). [memory] = last index per row. */
export function next(nodes: Node[], from: Node, dir: Dir, memory: Record<string, number> = {}): Node | null {
  const rows: string[] = [];
  for (const n of nodes) if (rows.indexOf(n.row) < 0) rows.push(n.row);
  if (dir === "left" || dir === "right") {
    const inRow = nodes.filter((n) => n.row === from.row);
    const i = inRow.findIndex((n) => n.index === from.index);
    return inRow[i + (dir === "left" ? -1 : 1)] ?? null;
  }
  const r = rows.indexOf(from.row) + (dir === "up" ? -1 : 1);
  const target = rows[r];
  if (target === undefined) return null;
  const cands = nodes.filter((n) => n.row === target);
  const remembered = memory[target];
  if (remembered !== undefined) {
    const m = cands.find((n) => n.index === remembered);
    if (m) return m;
  }
  const cx = from.x + from.w / 2;
  let best: Node | null = null;
  let bestD = Infinity;
  for (const c of cands) {
    const d = Math.abs(c.x + c.w / 2 - cx);
    if (d < bestD) { bestD = d; best = c; }
  }
  return best;
}

// ── highlight gate (browser build only) ─────────────────────────────────────────────────────
// On the TV the remote needs a visible focus from the start. In a browser (mouse, touch,
// keyboard) a card that lights up by itself on every screen looks selected for no reason: there,
// the engines still track focus (Details / the ambient colour follow it, the first key acts on
// it), but `.focused` is only drawn once the user navigates with the keyboard, or hovers with a
// mouse. Every screen change hides it again (App.show); a touch hides it, and touch never shows
// it. main.ts turns the gate on in the browser build; unit tests turn it on themselves.

let gate = false;
let hidden = false;
let touchAt = -Infinity;
/** Elements that are focused but not drawn as such while hidden. */
const pending = new Set<HTMLElement>();
/** A pointer "hover" this soon after a touch is the touch's emulated mouse event (ms). */
export const TOUCH_MOUSE_MS = 1000;

/** Turn the gate on (browser build, at boot): nothing is highlighted until the first key. */
export function enableHighlightGate(on = true): void {
  if (!BROWSER_OR_TEST) return;
  gate = on;
  hidden = on;
  touchAt = -Infinity;
  pending.clear();
}

/** The focus highlight is hidden now (the next arrow / OK key only reveals it). */
export function highlightHidden(): boolean { return BROWSER_OR_TEST && gate && hidden; }

/** Hide the highlight (a screen change, a touch): the focused elements keep their focus, undrawn. */
export function hideHighlight(): void {
  if (!BROWSER_OR_TEST || !gate) return;
  hidden = true;
  pending.forEach((el) => { if (!el.isConnected) pending.delete(el); });
  const shown = document.querySelectorAll(".focused");
  for (let i = 0; i < shown.length; i++) {
    const el = shown[i] as HTMLElement;
    const f = Focus.of(el);
    if (f && f.element === el) { el.classList.remove("focused"); pending.add(el); }
  }
}

/** Draw the highlight again (a key press, a mouse hover). True = some element got it. */
export function revealHighlight(): boolean {
  if (!BROWSER_OR_TEST || !gate) return false;
  hidden = false;
  let any = false;
  pending.forEach((el) => {
    const f = el.isConnected ? Focus.of(el) : null;
    if (f && f.element === el) { el.classList.add("focused"); any = true; }
  });
  pending.clear();
  return any;
}

/** A finger touched the screen: hide the highlight; the mouse events it emulates don't show it. */
export function noteTouch(now: number = Date.now()): void {
  if (!BROWSER_OR_TEST || !gate) return;
  touchAt = now;
  hideHighlight();
}

/** A finger touched the screen within [TOUCH_MOUSE_MS]: a mouse event now is its emulation. */
export function touchedRecently(now: number = Date.now()): boolean {
  return BROWSER_OR_TEST && gate && now - touchAt <= TOUCH_MOUSE_MS;
}

// ── a page whose focus is elsewhere for a while (the mini player has it) ──────────────────────
let resting: { root: HTMLElement; woke: () => void } | null = null;
/**
 * [root]'s page keeps its focus, and may move it while it loads, but doesn't draw it, until [root] is another
 * or null. [woke]: the pointer focused something in it, so it has the focus again.
 */
export function restFocus(root: HTMLElement | null, woke: () => void = () => undefined): void {
  resting = root ? { root, woke } : null;
  if (!root) return;
  const shown = root.querySelectorAll(".focused");
  for (let i = 0; i < shown.length; i++) shown[i].classList.remove("focused");
  if (BROWSER_OR_TEST) pending.forEach((el) => { if (root.contains(el)) pending.delete(el); });
}

/** Draw [el] as focused — or, while the highlight is hidden, remember it for the reveal. */
export function showFocused(el: HTMLElement): void {
  if (resting && resting.root.contains(el)) return;
  if (BROWSER_OR_TEST && gate && hidden) pending.add(el);
  else el.classList.add("focused");
}

/** Each root's (latest) Focus engine, for the pointer (ui/pointer.ts). */
const engines = new WeakMap<Element, Focus>();

export class Focus {
  private current: HTMLElement | null = null;
  private memory: Record<string, number> = {};

  /** [onChange]'s fromPointer = the pointer hovered / clicked it (not an arrow key). */
  constructor(private root: HTMLElement, private onChange?: (el: HTMLElement, fromPointer: boolean) => void) {
    engines.set(root, this);
  }

  /** The Focus engine nearest above [el] (a sheet's own engine inside it), null = none. */
  static of(el: Element): Focus | null {
    for (let n: Element | null = el; n; n = n.parentElement) {
      const f = engines.get(n);
      if (f) return f;
    }
    return null;
  }

  /**
   * Whether [el] is one of this engine's focusable elements now: the same test as [elements],
   * for one element (the pointer asks on every mouse move; no whole-screen query).
   */
  has(el: HTMLElement): boolean {
    return el !== this.root && this.root.contains(el) && el.hasAttribute("data-row") && this.focusable(el);
  }

  get element(): HTMLElement | null { return this.current && this.root.contains(this.current) ? this.current : null; }

  private elements(): HTMLElement[] {
    // a sheet / overlay inside the page traps its own focus: the page's engine skips it
    return Array.prototype.slice.call(this.root.querySelectorAll("[data-row]")).filter((e: HTMLElement) => this.focusable(e));
  }

  /** Not disabled, and not inside a sheet / overlay unless this engine is that layer's own. */
  private focusable(e: HTMLElement): boolean {
    return !e.hasAttribute("data-disabled") && (e.closest(".sheet-layer") === null || this.root.closest(".sheet-layer") !== null);
  }

  private nodeOf(el: HTMLElement, all: HTMLElement[]): Node {
    const row = el.getAttribute("data-row") ?? "";
    const r = el.getBoundingClientRect();
    return { row, index: all.filter((e) => e.getAttribute("data-row") === row).indexOf(el), x: r.left, w: r.width };
  }

  set(el: HTMLElement | null, fromPointer = false): void { this.focusAt(el, fromPointer); }

  /**
   * [el] focused; [index] = its place in its row when the caller knows it (an arrow move),
   * else counted. No layout is read here: right after the class change that would force one.
   */
  private focusAt(el: HTMLElement | null, fromPointer: boolean, index?: number): void {
    if (!el) return;
    if (fromPointer && resting && resting.root.contains(el)) { const r = resting; resting = null; r.woke(); }
    if (this.current && this.current !== el) {
      this.current.classList.remove("focused");
      if (BROWSER_OR_TEST) pending.delete(this.current);
      if (!fromPointer) navChime();
    }
    this.current = el;
    // browser: a real mouse hover shows the highlight (as before); a touch's emulated one doesn't
    if (BROWSER_OR_TEST && gate && hidden && fromPointer && Date.now() - touchAt > TOUCH_MOUSE_MS) revealHighlight();
    showFocused(el);
    const row = el.getAttribute("data-row") ?? "";
    this.memory[row] = index ?? this.elements().filter((e) => e.getAttribute("data-row") === row).indexOf(el);
    this.onChange?.(el, fromPointer);
  }

  /** Focus the first element of [row] (or the first focusable at all). */
  first(row?: string): void {
    const all = this.elements();
    this.set((row ? all.find((e) => e.getAttribute("data-row") === row) : undefined) ?? all[0] ?? null);
  }

  move(dir: Dir): boolean {
    const all = this.elements();
    const cur = this.element;
    if (!cur) { this.first(); return true; }
    // one pass: each element's place in its row (nodeOf per element would be O(n²) per key)
    const counts: Record<string, number> = Object.create(null);
    const nodes = all.map((e): Node => {
      const row = e.getAttribute("data-row") ?? "";
      const index = counts[row] ?? 0;
      counts[row] = index + 1;
      // measured only when [next] asks (up / down into a row without a memory): a move along a row,
      // or back to a row's remembered element, forces no layout however many cards the page has
      let r: DOMRect | null = null;
      const box = (): DOMRect => r ?? (r = e.getBoundingClientRect());
      return { row, index, get x() { return box().left; }, get w() { return box().width; } };
    });
    const at = all.indexOf(cur);
    const target = next(nodes, at >= 0 ? nodes[at] : this.nodeOf(cur, all), dir, this.memory);
    if (!target) return false;
    const el = all.filter((e) => e.getAttribute("data-row") === target.row)[target.index];
    this.focusAt(el ?? null, false, target.index);
    return true;
  }

  /** Forget a row's memory (its items changed). */
  forget(row: string): void { delete this.memory[row]; }

  /** Up / down into [row] lands on its [index]-th element (e.g. the shown season tab). */
  remember(row: string, index: number): void { if (index >= 0) this.memory[row] = index; else delete this.memory[row]; }
}
