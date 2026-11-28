/**
 * Remote-control focus. Every focusable element carries `data-row="<name>"`; rows are ordered
 * by their first element's position in the document. Left / right move within a row, up / down
 * move to the neighbouring row — to the element that row last had focused (focus memory, as
 * on Android TV), else the one nearest horizontally. The focused element gets `.focused`.
 * Pure navigation ([next]) is unit-tested on plain rectangles.
 */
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

export class Focus {
  private current: HTMLElement | null = null;
  private memory: Record<string, number> = {};

  constructor(private root: HTMLElement, private onChange?: (el: HTMLElement) => void) {}

  get element(): HTMLElement | null { return this.current && this.root.contains(this.current) ? this.current : null; }

  private elements(): HTMLElement[] {
    // a sheet / overlay inside the page traps its own focus: the page's engine skips it
    const inLayer = this.root.closest(".sheet-layer") !== null;
    return Array.prototype.slice.call(this.root.querySelectorAll("[data-row]")).filter((e: HTMLElement) =>
      !e.hasAttribute("data-disabled") && (inLayer || e.closest(".sheet-layer") === null));
  }

  private nodeOf(el: HTMLElement, all: HTMLElement[]): Node {
    const row = el.getAttribute("data-row") ?? "";
    const r = el.getBoundingClientRect();
    return { row, index: all.filter((e) => e.getAttribute("data-row") === row).indexOf(el), x: r.left, w: r.width };
  }

  set(el: HTMLElement | null): void {
    if (!el) return;
    if (this.current && this.current !== el) this.current.classList.remove("focused");
    this.current = el;
    el.classList.add("focused");
    const all = this.elements();
    const n = this.nodeOf(el, all);
    this.memory[n.row] = n.index;
    this.onChange?.(el);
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
    const nodes = all.map((e) => this.nodeOf(e, all));
    const target = next(nodes, this.nodeOf(cur, all), dir, this.memory);
    if (!target) return false;
    const el = all.filter((e) => e.getAttribute("data-row") === target.row)[target.index];
    this.set(el ?? null);
    return true;
  }

  /** Forget a row's memory (its items changed). */
  forget(row: string): void { delete this.memory[row]; }
}
