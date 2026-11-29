/**
 * Phone keyboards in mobile mode (browser build only; imported for its side effects by
 * src/mobile/index.ts, which the TV builds stub out).
 *
 * - Android Chrome resizes the page for the keyboard (viewport meta `interactive-widget=
 *   resizes-content`); iOS Safari only shrinks the visual viewport, so a bottom sheet would sit
 *   under the keyboard. `--m-kb` (the keyboard's height over the layout viewport) and `--m-vvh`
 *   (the visible height) let styles/mobile/forms.css lift the sheet above it; `html.m-kb-open`
 *   while it's up.
 * - A field that gets focus is scrolled into view once the keyboard has opened.
 */
import { isMobile, revealInScrollers } from "./kit";

const html = document.documentElement;

function sync(): void {
  const vv = window.visualViewport;
  if (!vv) return;
  const kb = isMobile() ? Math.max(0, Math.round(window.innerHeight - vv.height - vv.offsetTop)) : 0;
  html.style.setProperty("--m-kb", `${kb}px`);
  html.style.setProperty("--m-vvh", `${Math.round(vv.height)}px`);
  html.classList.toggle("m-kb-open", kb > 80);
}

if (window.visualViewport) {
  window.visualViewport.addEventListener("resize", sync);
  window.visualViewport.addEventListener("scroll", sync);
}

document.addEventListener("focusin", (e) => {
  const t = e.target;
  if (!(t instanceof HTMLInputElement) || !isMobile()) return;
  // after the keyboard animation (the viewport has its final size by then)
  setTimeout(() => {
    if (document.activeElement !== t) return;
    sync();
    revealInScrollers((t.closest("[data-row]") as HTMLElement | null) ?? t);
  }, 350);
});
