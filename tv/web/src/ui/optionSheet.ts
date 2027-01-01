/**
 * Picker sheet (browse/FilterBar.kt OptionSheet: Sort / Genre) in the long-press menu's glass
 * style, ×2: a dim scrim, a 560 px panel in the middle, the current option checked and focused
 * on open. Long lists scroll by translation so the focused row stays in view (8 rows visible);
 * in the browser build the list box scrolls natively instead (styles/browser.css), so a mouse
 * wheel / trackpad scrolls it, and the focus scrolls it the same way.
 * Focus is trapped inside; Back closes. Rows are `data-row` elements: the pointer works too.
 */
import type { Action } from "../platform";
import { BROWSER_BUILD } from "../buildTarget";
import { h } from "./dom";
import { Focus } from "./focus";

const ROW_H = 68;
const MAX_VISIBLE = 8;

export interface OptionSheet { el: HTMLElement; action(a: Action): boolean; close(): void }

const CHECK = '<svg viewBox="0 0 24 24" class="osheet-check-glyph"><path d="M5 12.5L10 17.5L19 7" fill="none" stroke="currentColor" stroke-width="3.4" stroke-linecap="round" stroke-linejoin="round"/></svg>';

export function optionSheet(host: HTMLElement, title: string, options: Array<string | { text: string; detail: string }>, selected: number, onPick: (i: number) => void, onDismiss: () => void): OptionSheet {
  const visible = Math.min(options.length, MAX_VISIBLE);
  const list = h("div", { class: "osheet-list" });
  const rows: HTMLElement[] = options.map((o, i) => {
    const text = typeof o === "string" ? o : o.text;
    const r = h("div", { class: `osheet-row${i === selected ? " checked" : ""}`, "data-row": `o${i}` }, h("span", { text }), typeof o === "string" ? null : h("small", { text: o.detail }));
    if (i === selected) { const c = h("i", { class: "osheet-check" }); c.innerHTML = CHECK; r.appendChild(c); }
    list.appendChild(r);
    return r;
  });
  const clip = h("div", { class: "osheet-clip", style: `height:${ROW_H * visible}px` }, list);
  const panel = h("div", { class: "osheet" }, h("div", { class: "osheet-title", text: title }), clip);
  const el = h("div", { class: "sheet-layer osheet-layer" }, h("div", { class: "osheet-scrim" }), panel);
  const scrollFor = (i: number) => Math.max(0, Math.min(i - Math.floor(visible / 2), options.length - visible)) * ROW_H;
  let opened = false;
  const focus = new Focus(panel, (f) => {
    const i = rows.indexOf(f);
    if (i < 0) return;
    if (BROWSER_BUILD) {
      // natively scrolled box (any row height: mobile's are smaller): centre the row as the TV does
      const top = Math.max(0, f.offsetTop - Math.round((clip.clientHeight - f.offsetHeight) / 2));
      if (typeof clip.scrollTo === "function") clip.scrollTo({ top, behavior: opened ? "smooth" : "auto" });
      else clip.scrollTop = top;
      return;
    }
    list.style.transform = `translate3d(0, ${-scrollFor(i)}px, 0)`;
  });
  let closed = false;
  const close = () => {
    if (closed) return;
    closed = true;
    el.classList.remove("in");
    setTimeout(() => el.parentNode && el.parentNode.removeChild(el), 200);
  };
  host.appendChild(el);
  const start = Math.max(0, Math.min(selected, options.length - 1));
  list.style.transition = "none";
  focus.set(rows[start]);
  opened = true;
  void el.offsetWidth;
  list.style.transition = "";
  el.classList.add("in");
  return {
    el,
    action(a) {
      if (closed) return false;
      if (a === "back") { close(); onDismiss(); return true; }
      const i = focus.element ? rows.indexOf(focus.element) : -1;
      if (a === "up") { if (i > 0) focus.set(rows[i - 1]); return true; }
      if (a === "down") { if (i < rows.length - 1) focus.set(rows[i + 1]); return true; }
      if (a === "ok" && i >= 0) { close(); onPick(i); return true; }
      return true;
    },
    close,
  };
}
