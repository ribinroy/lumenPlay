/**
 * A new song's name coming in: the old one leaves upwards, the new one comes from below, runs a little over its
 * place and springs back; the other way round for the song before. Each in its own line, cut off at its edges
 * (music.css .mu-clip). A change on the way takes over from where the line just is; nothing queues up.
 */
import { h } from "../ui/dom";

const GONE_MS = 320;
const ghosts = new WeakMap<HTMLElement, { el: HTMLElement; timer: ReturnType<typeof setTimeout> }>();

/** [el] in the box that cuts it off. */
export const clipped = (el: HTMLElement): HTMLElement => h("div", { class: "mu-clip" }, el);

/** [el] (made with [clipped]) says [text] now. [dir]: 1 = the next song, -1 = the one before, 0 = just put it there. */
export function rollText(el: HTMLElement, text: string, dir: number): void {
  const was = el.textContent || "";
  if (was === text) return;
  const old = ghosts.get(el), box = el.parentElement, host = box && box.parentElement;
  if (old) { clearTimeout(old.timer); if (old.el.parentNode) old.el.parentNode.removeChild(old.el); ghosts.delete(el); }
  if (!dir || !was || !box || !host) { el.classList.remove("mu-rolls"); el.textContent = text; return; }
  const at = getComputedStyle(el), y = /matrix\((?:[^,]+,){5}([^)]+)\)/.exec(at.transform || "");
  const line = el.cloneNode(true) as HTMLElement;
  line.classList.remove("focused", "hover", "mu-rolls");
  ["data-row", "data-to", "role"].forEach((a) => line.removeAttribute(a));
  const ghost = h("div", { class: "mu-clip mu-ghost", "aria-hidden": "true", style: `left:${box.offsetLeft}px;top:${box.offsetTop}px;width:${box.offsetWidth}px;height:${box.offsetHeight}px;--roll:${dir};--y0:${y ? parseFloat(y[1]) || 0 : 0}px;--o0:${at.opacity || 1}` }, line);
  host.appendChild(ghost);
  ghosts.set(el, { el: ghost, timer: setTimeout(() => { if (ghost.parentNode) ghost.parentNode.removeChild(ghost); ghosts.delete(el); }, GONE_MS) });
  el.textContent = text;
  el.style.setProperty("--roll", String(dir));
  el.classList.remove("mu-rolls");
  void el.offsetWidth; // from its start, also when one was running
  el.classList.add("mu-rolls");
}

/** [change] moves [el] sideways: it glides there. */
export function glide(el: HTMLElement, change: () => void): void {
  const from = el.getBoundingClientRect();
  change();
  if (!from.width || !el.offsetWidth) return;
  el.style.transition = "none";
  el.style.transform = "";
  const to = el.getBoundingClientRect(), dx = (from.left - to.left) / (to.width / el.offsetWidth);
  if (Math.abs(dx) < 1) { el.style.transition = ""; return; }
  el.style.transform = `translateX(${dx.toFixed(1)}px)`;
  void el.offsetWidth;
  // towards a shorter name only once the old one is nearly gone
  el.style.transition = dx > 0 ? "transform .3s cubic-bezier(.2, .8, .2, 1) .12s" : "transform .3s cubic-bezier(.2, .8, .2, 1)";
  el.style.transform = "";
}
