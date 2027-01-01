/**
 * The name of a header icon, in a small label under it while the mouse is on it or the focus has it. One label
 * for the whole app, so there is never a second; it takes no click and no focus. Phones have none.
 */
import { h } from "./dom";

const WAIT_MS = 280;
/** Coming from another icon this lately: no wait. */
const WARM_MS = 400;
const EDGE = 8;

const tip = h("div", { class: "nav-tip", "aria-hidden": "true" });
let on: HTMLElement | null = null;
let timer: ReturnType<typeof setTimeout> | undefined;
let lastAt = 0;

/** Which of a header's icons gets the label: the one under the mouse, else the focused one; none whose name is there already. Pure. */
export function labelled(pills: HTMLElement[]): HTMLElement | null {
  const one = pills.filter((p) => p.classList.contains("hover"))[0] || pills.filter((p) => p.classList.contains("focused"))[0];
  return !one || one.classList.contains("nav-tab") && one.classList.contains("active") || one.classList.contains("kids-on") ? null : one;
}

function name(p: HTMLElement): string {
  const full = p.getAttribute("data-tab") === "fullscreen";
  return full ? (document.documentElement.classList.contains("fs-page") ? "Exit full screen" : "Full screen") : p.getAttribute("aria-label") || "";
}
function place(p: HTMLElement, host: HTMLElement): void {
  if (!p.isConnected || on !== p) return;
  tip.textContent = name(p);
  host.appendChild(tip);
  const inside = host === p;
  tip.style.left = `${(inside ? 0 : p.offsetLeft) + p.offsetWidth / 2}px`;
  tip.style.top = `${(inside ? 0 : p.offsetTop) + p.offsetHeight}px`;
  tip.style.marginLeft = "0px";
  const r = tip.getBoundingClientRect(), k = tip.offsetWidth ? r.width / tip.offsetWidth : 1;
  const dx = r.left < EDGE ? EDGE - r.left : r.right > window.innerWidth - EDGE ? window.innerWidth - EDGE - r.right : 0;
  if (dx) tip.style.marginLeft = `${dx / k}px`;
  void tip.offsetWidth; // the fade starts from here
  tip.classList.add("on");
}
/** Label [p] (in [host]; null = none). */
export function showTip(p: HTMLElement | null, host: HTMLElement | null = p): void {
  if (p === on && (!p || p.isConnected)) return;
  if (timer) { clearTimeout(timer); timer = undefined; }
  const warm = tip.isConnected && tip.classList.contains("on") || Date.now() - lastAt < WARM_MS;
  if (tip.isConnected && tip.classList.contains("on")) lastAt = Date.now();
  tip.classList.remove("on");
  on = p;
  if (!p || !host) return;
  if (warm) place(p, host); else timer = setTimeout(() => { timer = undefined; place(p, host); }, WAIT_MS);
}

/** [el]'s icons get the label, by mouse, keys and remote alike; while the mouse has one, the focused one is not white too. */
export function watchTips(el: HTMLElement): void {
  if (typeof MutationObserver === "undefined") return;
  let mine = false;
  new MutationObserver(() => {
    const pills = Array.prototype.slice.call(el.querySelectorAll(".nav-pill")) as HTMLElement[];
    el.classList.toggle("has-hover", pills.some((p) => p.classList.contains("hover")));
    const p = el.isConnected ? labelled(pills) : null;
    if (p) { mine = true; showTip(p, el); } else if (mine) { mine = false; if (!on || el.contains(on)) showTip(null); }
  }).observe(el, { attributes: true, attributeFilter: ["class"], subtree: true });
}
