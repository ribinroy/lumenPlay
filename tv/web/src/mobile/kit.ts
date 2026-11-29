/**
 * Helpers for screens in mobile mode (browser build). Call them ONLY behind
 * `if (BROWSER_BUILD && isMobile())` (or `BROWSER_BUILD && …`): the constant folds to false in
 * the TV builds, so neither the call nor this module ends up in the TV packages.
 *
 *   import { BROWSER_BUILD } from "../buildTarget";
 *   import { isMobile, whenNear } from "../mobile/kit";
 *   if (BROWSER_BUILD && isMobile()) { … }
 */
import { nearestScroll } from "./gestures";

/** Mobile mode is on now (`html.m`, set by src/mobile/index.ts; it follows resizes / rotation). */
export function isMobile(): boolean {
  return document.documentElement.classList.contains("m");
}

function scrolls(el: Element, axis: "x" | "y"): boolean {
  const s = getComputedStyle(el);
  const o = axis === "x" ? s.overflowX : s.overflowY;
  return (o === "auto" || o === "scroll") &&
    (axis === "x" ? el.scrollWidth > el.clientWidth : el.scrollHeight > el.clientHeight);
}

/**
 * Scroll [el]'s scrollable ancestors (horizontal rails, the vertical page) just enough to show
 * it — keyboard focus moves in mobile mode. Unlike `scrollIntoView` it never scrolls
 * `overflow: hidden` boxes (the stage, the screen), so nothing jumps.
 */
export function revealInScrollers(el: HTMLElement, pad = 16, smooth = true): void {
  const behavior: ScrollBehavior = smooth ? "smooth" : "auto";
  for (let p = el.parentElement; p && p !== document.body; p = p.parentElement) {
    const r = el.getBoundingClientRect();
    const box = p.getBoundingClientRect();
    if (scrolls(p, "x")) {
      const left = nearestScroll(p.scrollLeft, p.clientWidth, r.left - box.left + p.scrollLeft, r.width, pad);
      if (left !== p.scrollLeft) p.scrollTo({ left, behavior });
    }
    if (scrolls(p, "y")) {
      // fixed header / tab bar overlap the page: keep clear of them
      const top = nearestScroll(p.scrollTop, p.clientHeight, r.top - box.top + p.scrollTop, r.height, pad + 64);
      if (top !== p.scrollTop) p.scrollTo({ top, behavior });
    }
  }
}

/**
 * Run [cb] once [el] comes within [margin] px of [root]'s visible area (lazy artwork of rows
 * below the fold). Returns a disconnect. Without IntersectionObserver it runs at once.
 */
export function whenNear(el: Element, root: Element | null, cb: () => void, margin = 400): () => void {
  if (typeof IntersectionObserver === "undefined") { cb(); return () => undefined; }
  const io = new IntersectionObserver((entries) => {
    if (!entries.some((e) => e.isIntersecting)) return;
    io.disconnect();
    cb();
  }, { root, rootMargin: `${margin}px` });
  io.observe(el);
  return () => io.disconnect();
}
