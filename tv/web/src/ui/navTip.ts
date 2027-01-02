/**
 * The name of an icon button (the mini player's, the hearts), in a small label under it while the mouse is on it.
 * One label for the whole app, so there is never a second; it takes no click and no focus. Phones have none. The
 * header's menu has no labels: it is icons only.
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

function place(p: HTMLElement, host: HTMLElement): void {
  if (!p.isConnected || on !== p) return;
  tip.textContent = p.getAttribute("aria-label") || "";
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
