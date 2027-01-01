/**
 * A sheet of option chips in groups (browse/FilterBar.kt ChipSheet), in the picker sheet's glass
 * style: the Filter sheet (many choices, taken over on Done / Back) and the letters of "jump to"
 * (one press closes it). Phones get it as a bottom sheet. Focus is trapped inside; the chips are
 * `data-row` elements, so the pointer works too.
 */
import type { Action } from "../platform";
import type { ChipSection } from "../libraryFilters";
import { clear, h } from "./dom";
import { Focus } from "./focus";
import type { OptionSheet } from "./optionSheet";

export interface ChipSheetOptions {
  title: string;
  /** Read again after every press. */
  sections(): ChipSection[];
  note?(): string | null;
  /** An option was pressed; true = that was it, close. */
  pick(id: string): boolean;
  /** Shows "Clear" while there is something to clear. */
  clear?: { on(): boolean; run(): void };
  closed(): void;
}

export function chipSheet(host: HTMLElement, o: ChipSheetOptions): OptionSheet {
  const body = h("div", { class: "csheet-body" });
  const foot = h("div", { class: "csheet-foot" });
  const panel = h("div", { class: "osheet csheet" }, h("div", { class: "osheet-title", text: o.title }), body, o.clear ? foot : null);
  const el = h("div", { class: "sheet-layer osheet-layer" }, h("div", { class: "osheet-scrim" }), panel);
  let ids = new Map<HTMLElement, string>();
  const focus = new Focus(panel, (f) => {
    // phones with a keyboard, small windows: the list scrolls with the focus
    if (!body.contains(f) || body.scrollHeight <= body.clientHeight + 1) return;
    const r = f.getBoundingClientRect(), b = body.getBoundingClientRect();
    if (r.top < b.top) body.scrollTop -= b.top - r.top + 8;
    else if (r.bottom > b.bottom) body.scrollTop += r.bottom - b.bottom + 8;
  });
  let closed = false;

  function chip(id: string, label: string, on = false): HTMLElement {
    const c = h("div", { class: `fchip${on ? " selected" : ""}`, "data-row": "chips", role: "button", "aria-pressed": String(on) }, h("span", { text: label }));
    ids.set(c, id);
    return c;
  }
  function render(focusId?: string): void {
    ids = new Map();
    clear(body);
    for (const s of o.sections()) {
      body.appendChild(h("div", { class: "csheet-group" }, s.title ? h("div", { class: "csheet-label", text: s.title }) : null,
        h("div", { class: "csheet-chips" }, ...s.options.map((x) => chip(x.id, x.label, x.on)))));
    }
    const note = o.note ? o.note() : null;
    if (note) body.appendChild(h("div", { class: "csheet-note", text: note }));
    clear(foot);
    if (o.clear) { if (o.clear.on()) foot.appendChild(chip("#clear", "Clear")); foot.appendChild(chip("#done", "Done", true)); }
    let to: HTMLElement | undefined, on: HTMLElement | undefined, first: HTMLElement | undefined;
    ids.forEach((id, c) => { first = first ?? c; if (id === focusId) to = c; if (!on && c.classList.contains("selected")) on = c; });
    focus.set(to ?? on ?? first ?? null);
  }
  function close(): void {
    if (closed) return;
    closed = true;
    el.classList.remove("in");
    setTimeout(() => el.parentNode && el.parentNode.removeChild(el), 200);
  }
  /** The nearest chip that way: the next line's closest one, or the neighbour on this line. */
  function move(a: "up" | "down" | "left" | "right"): void {
    const cur = focus.element;
    if (!cur) return;
    const all: HTMLElement[] = [];
    ids.forEach((_, c) => all.push(c));
    const mid = (e: HTMLElement) => { const r = e.getBoundingClientRect(); return { x: r.left + r.width / 2, y: r.top + r.height / 2, h: r.height }; };
    const at = mid(cur);
    let best: HTMLElement | null = null, score = Infinity;
    for (const c of all) {
      if (c === cur) continue;
      const m = mid(c), dx = m.x - at.x, dy = m.y - at.y, sameLine = Math.abs(dy) < at.h / 2;
      const s = a === "left" || a === "right"
        ? (sameLine && (a === "left" ? dx < 0 : dx > 0) ? Math.abs(dx) : Infinity)
        : (!sameLine && (a === "up" ? dy < 0 : dy > 0) ? Math.abs(dy) * 100 + Math.abs(dx) : Infinity);
      if (s < score) { score = s; best = c; }
    }
    if (best) focus.set(best);
  }

  host.appendChild(el);
  render();
  void el.offsetWidth;
  el.classList.add("in");
  return {
    el,
    action(a: Action) {
      if (closed) return false;
      if (a === "back") { close(); o.closed(); return true; }
      if (a === "up" || a === "down" || a === "left" || a === "right") { move(a); return true; }
      const id = a === "ok" && focus.element ? ids.get(focus.element) : undefined;
      if (id === undefined) return true;
      if (id === "#done" || (id !== "#clear" && o.pick(id))) { close(); o.closed(); return true; }
      if (id === "#clear") o.clear?.run();
      render(id === "#clear" ? "#done" : id);
      return true;
    },
    close,
  };
}
