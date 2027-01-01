/**
 * The player's Skip button and Up Next card as DOM pieces (styles/skip.css; Android
 * PlayerOverlays.kt SkipButton + UpNextCard at 2× the 960×540 dp canvas). The player decides
 * when they show and which one OK acts on (screens/player.ts); here only the look.
 */
import { artUrl } from "../artUrl";
import type { MediaItem } from "../model";
import { h } from "../ui/dom";

// PlayerGlyph.NEXT (24-unit path): play triangle + bar
const NEXT = '<path d="M5 5V19L16 12Z" fill="currentColor"/><rect x="16.5" y="5" width="2.8" height="14" rx="1" fill="currentColor"/>';

/** "Skip intro" pill: rises above the control panel with the OSD; [armed] = the one OK acts on. */
export function skipButton(): { el: HTMLElement; set(label: string | null): void; arm(on: boolean): void } {
  const label = h("span", { class: "skip-label" });
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("class", "skip-glyph");
  svg.innerHTML = NEXT;
  const el = h("div", { class: "skip-pos", "data-slot": "skip" }, h("div", { class: "skip-btn" }, label, svg));
  return {
    el,
    // the label stays while the pill fades out (Android keeps the last one)
    set(l) { if (l) label.textContent = l; el.classList.toggle("on", !!l); },
    arm(on) { el.classList.toggle("armed", on); },
  };
}

/** Up Next card (mock `.next`): still, "UP NEXT", episode title, countdown line + thin progress line. */
export function upNextCard(): {
  el: HTMLElement;
  show(next: MediaItem): void;
  hide(): void;
  paint(line: string, fraction: number, counting: boolean): void;
  focus(on: boolean): void;
} {
  const img = h("div", { class: "un-img" });
  const title = h("div", { class: "un-title" });
  const line = h("div", { class: "un-line" });
  const fill = h("i");
  const prog = h("div", { class: "un-prog" }, fill);
  const el = h("div", { class: "un-pos", "data-slot": "upnext" },
    h("div", { class: "un-card" },
      h("div", { class: "un-row" }, img, h("div", { class: "un-text" }, h("div", { class: "un-eyebrow", text: "UP NEXT" }), title, line)),
      prog));
  let lastLine = "";
  let lastFrac = -1;
  return {
    el,
    show(next) {
      const art = artUrl(next.still ?? next.thumb ?? next.backdrop ?? next.poster, 328, 184);
      img.style.backgroundImage = art ? `url("${art}")` : "";
      title.textContent = next.title;
      lastFrac = -1;
      el.classList.add("on");
    },
    hide() { el.classList.remove("on"); },
    paint(text, fraction, counting) {
      if (text !== lastLine) { lastLine = text; line.textContent = text; }
      prog.classList.toggle("off", !counting);
      const f = Math.round(fraction * 1000) / 1000;
      if (f !== lastFrac) { lastFrac = f; fill.style.transform = `scaleX(${f})`; }
    },
    focus(on) { el.classList.toggle("focused", on); },
  };
}
