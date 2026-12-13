/**
 * A title's meta line that never ends in a dangling "·" (Android ui/components/MetaFit.kt).
 *
 * - Home hero (one line, `.hero-meta .parts`): [metaFit] is MetaFit.fit — a soft part (genre,
 *   episode name) shrinks first (ellipsis) and is dropped with its dot below the minimum; if the
 *   line still doesn't fit it is cut at its end: the part that crosses the edge is ellipsized (or
 *   dropped, with its dot, below the minimum), the rest dropped. CSS alone could only clip the
 *   line, leaving a half part or a lone "·" at the edge on narrow phones.
 * - Details on phones (`.det-meta`, wrapping): a dot that ends a line is hidden (it keeps its
 *   room, so hiding it never changes where the lines break).
 *
 * Both re-run when the line's box changes size (ResizeObserver; once after layout without it).
 */
import { BROWSER_BUILD } from "../buildTarget";

/**
 * Widths for [natural] (each part's own width, its dot excluded); 0 = the part and its dot are
 * not shown. [dot] = one separator with its padding, [budget] = the room for the parts.
 */
export function metaFit(natural: number[], soft: boolean[], dot: number, budget: number, minPart: number): number[] {
  const out = natural.slice();
  const total = (): number => {
    let sum = 0, first = true;
    for (const w of out) if (w > 0) { sum += w + (first ? 0 : dot); first = false; }
    return sum;
  };
  if (total() <= budget) return out;
  for (let i = 0; i < out.length; i++) {
    if (!soft[i] || out[i] <= 0) continue;
    const over = total() - budget;
    if (over <= 0) break;
    const w = out[i] - over;
    out[i] = w >= minPart ? w : 0;
  }
  if (total() <= budget) return out;
  let used = 0, first = true;
  for (let i = 0; i < out.length; i++) {
    if (out[i] <= 0) continue;
    const sep = first ? 0 : dot;
    const room = budget - used - sep;
    if (out[i] > room) out[i] = room >= minPart ? room : 0;
    if (out[i] > 0) { used += out[i] + sep; first = false; }
  }
  return out;
}

/** Android's minimum part (24 dp): the TV stage is 2 px per dp, phones 1. */
function minPart(): number {
  return BROWSER_BUILD && document.documentElement.classList.contains("m") ? 24 : 48;
}

/**
 * Fit the hero's `.parts` (each `.part` = optional `.dot` + `.t` text) into the room the bar
 * and time left leave it. Only touches the line when it overflows or the flexbox squeezed a part
 * (it would squeeze a soft part to a sliver, its dot left standing).
 */
export function fitHeroParts(parts: HTMLElement): void {
  const items = Array.prototype.slice.call(parts.children) as HTMLElement[];
  // back to the natural line first (a resize may give it room again)
  for (const p of items) {
    p.style.display = "";
    const t = p.querySelector(".t") as HTMLElement | null;
    if (t) t.style.maxWidth = "";
    const d = p.querySelector(".dot") as HTMLElement | null;
    if (d) d.style.display = "";
  }
  if (!parts.isConnected) return;
  const texts = items.map((p) => p.querySelector(".t") as HTMLElement | null);
  // nothing cut and no part squeezed (by the flexbox, else its own cap): leave it as it is
  const squeezed = texts.some((t) => !!t && t.scrollWidth > t.clientWidth + 0.5);
  if (!squeezed && parts.scrollWidth <= parts.clientWidth + 0.5) return;
  const budget = parts.clientWidth;
  // natural widths: the soft parts unshrunk for one measure
  parts.classList.add("measure");
  const natural = texts.map((t) => (t ? Math.ceil(t.getBoundingClientRect().width) : 0));
  const dotEl = parts.querySelector(".dot") as HTMLElement | null;
  const dot = dotEl ? Math.ceil(dotEl.getBoundingClientRect().width) : 0;
  parts.classList.remove("measure");
  const widths = metaFit(natural, items.map((p) => p.classList.contains("soft")), dot, Math.floor(budget), minPart());
  let first = true;
  items.forEach((p, i) => {
    const t = texts[i];
    if (widths[i] <= 0 || !t) { p.style.display = "none"; return; }
    if (widths[i] < natural[i]) t.style.maxWidth = `${widths[i]}px`;
    const d = p.querySelector(".dot") as HTMLElement | null;
    if (d && first) d.style.display = "none"; // the first part shown has no dot before it
    first = false;
  });
}

/**
 * A wrapping meta row (`.det-meta` on phones): each `.mp` unit = text + its trailing `.dot`
 * (white-space: nowrap). A dot whose next unit starts a new line is hidden.
 */
export function hideLineEndDots(row: HTMLElement): void {
  const units = Array.prototype.slice.call(row.children) as HTMLElement[];
  units.forEach((u, i) => {
    const d = u.querySelector(":scope > .dot") as HTMLElement | null;
    if (!d) return;
    const next = units[i + 1];
    d.style.visibility = next && next.offsetTop > u.offsetTop + 1 ? "hidden" : "";
  });
}

let observer: ResizeObserver | null = null;
/** The lines watched now (taken off the page → dropped). */
const live = new Map<Element, () => void>();

function refitAll(): void {
  live.forEach((fit, el) => { if (el.isConnected) fit(); else forget(el); });
}

function forget(el: Element): void {
  live.delete(el);
  if (observer) observer.unobserve(el);
}

/**
 * Run [fit] on [el] once laid out, again whenever its box changes size, and once the web fonts
 * have loaded (text widths change, the box doesn't).
 */
export function keepFitted(el: HTMLElement, fit: () => void): void {
  if (typeof ResizeObserver === "undefined") {
    if (typeof requestAnimationFrame === "function") requestAnimationFrame(() => { if (el.isConnected) fit(); });
    return;
  }
  if (!observer) {
    observer = new ResizeObserver((entries) => {
      for (const e of entries) {
        // a box taken off the page reports 0 × 0 once: stop watching it
        if (!e.target.isConnected) { forget(e.target); continue; }
        const f = live.get(e.target);
        if (f) f();
      }
    });
    const fonts = (document as Document & { fonts?: FontFaceSet }).fonts;
    if (fonts && typeof fonts.addEventListener === "function") fonts.addEventListener("loadingdone", refitAll);
  }
  live.set(el, fit);
  observer.observe(el);
}
