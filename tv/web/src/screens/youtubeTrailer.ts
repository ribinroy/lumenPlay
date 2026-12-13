/**
 * Browser build only (Details opens it behind BROWSER_BUILD, so the TV packages drop it; YouTube
 * embeds often fail inside packaged webOS / Tizen apps): a title's YouTube trailers, full screen
 * over Details, when its server has no local trailer (src/youtubeTrailer.ts picks and orders
 * them from Jellyfin / Emby RemoteTrailers). Styles: styles/youtube-trailer.css.
 *
 * A pushed screen without a route of its own (the URL stays on the title's Details): Back, the
 * browser's Back and the "‹ Back" pill close it. Black, the title in the header, the privacy-
 * enhanced YouTube embed below. Focus stays on the page (the iframe is never focused by us), so
 * Escape / Back keep working until the user clicks into YouTube's own controls.
 *
 * With more than one trailer, a shelf like the player's episode shelf (playerShelf.ts look:
 * Home's cards on a glass strip at the bottom): Down, the "⌄ N TRAILERS" hint (click / tap) or
 * the pointer at the bottom edge opens it, sliding over the bottom of the video; ←/→ move, OK /
 * click plays that trailer in place of the current one ("PLAYING"); ↑ / Back / a click elsewhere
 * close it, and it hides by itself after [SHELF_IDLE_MS] without input. No progress reports, no
 * resume, no theme music (playsVideo).
 */
import type { App, PointerAt, Screen } from "../app";
import type { MediaItem } from "../model";
import { navChime } from "../navSound";
import type { Action } from "../platform";
import { isMobile } from "../mobile/kit";
import { h, icon, revealArt } from "../ui/dom";
import { youTubeEmbedUrl, youTubeThumb, type YouTubeTrailer } from "../youtubeTrailer";

/** The open shelf hides after this long without a key / the pointer over it. */
export const SHELF_IDLE_MS = 8000;
const CARD_W = 256;
const CARD_H = 144;
const PITCH = CARD_W + 24;
/** Cards the 1824 px strip shows at once (its 48 px padding each side). */
const VISIBLE = Math.floor((1824 - 96 + 24) / PITCH);

const CHEVRON = '<path d="M6 9.5L12 15.5L18 9.5" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>';
const STACK = '<g fill="none" stroke="currentColor" stroke-width="2.2" stroke-linejoin="round"><rect x="3" y="8" width="14" height="11" rx="2.2"/><path d="M7 5H19.5A1.5 1.5 0 0 1 21 6.5V15"/></g>';

export function youtubeTrailerScreen(app: App, title: MediaItem, trailers: YouTubeTrailer[]): Screen {
  const list = trailers.length ? trailers : [];
  let playing = 0;
  let index = 0;
  let first = 0;
  let open = false;
  let idle: ReturnType<typeof setTimeout> | null = null;
  let gone = false;

  const frame = document.createElement("iframe");
  frame.className = "yt-iframe";
  frame.setAttribute("allow", "autoplay; encrypted-media; fullscreen; picture-in-picture");
  frame.setAttribute("allowfullscreen", "");
  frame.setAttribute("referrerpolicy", "strict-origin-when-cross-origin");
  frame.setAttribute("tabindex", "-1"); // never in the page's tab order: keys stay ours until a click goes in

  const name = title.type === "episode" && title.seriesTitle ? title.seriesTitle : title.title;
  const kicker = h("span", { class: "yt-kicker" });
  const head = h("div", { class: "yt-head" }, kicker, h("b", { class: "yt-title", text: name }));

  const many = list.length > 1;
  const track = h("div", { class: "yt-track" });
  const cells: HTMLElement[] = [];
  const shelf = many ? h("div", { class: "ytshelf" }, h("div", { class: "yt-shelf-glass" }),
    h("div", { class: "es-label yt-shelf-label", text: `TRAILERS · ${list.length}` }), h("div", { class: "yt-clip" }, track)) : null;
  // the handle: a hint under the video (TV / desktop layout; a click opens) or a chip (mobile mode)
  const hint = many ? h("div", { class: "yt-hint", "data-yt": "open", role: "button" },
    icon(CHEVRON, "yt-hint-glyph"), h("span", { text: `${list.length} TRAILERS` })) : null;
  const chip = many ? h("div", { class: "pchip yt-chip", "data-yt": "open", role: "button" },
    icon(STACK, "pc-glyph"), h("span", { class: "pc-label", text: "Trailers" })) : null;

  if (shelf) {
    list.forEach((t, i) => {
      const art = h("div", { class: "pc-art" });
      const c = h("div", { class: "pcard", style: `width:${CARD_W}px;height:${CARD_H}px` }, art, h("div", { class: "pc-scrim" }),
        h("div", { class: "pc-text" }, h("b", { text: t.name || "Trailer" }), h("span", { text: "YouTube" })));
      const cell = h("div", { class: "yt-cell", "data-yt": String(i), title: t.name || "Trailer" }, c);
      track.appendChild(cell);
      cells.push(cell);
      revealArt(art, youTubeThumb(t.id));
    });
  }

  const el = h("div", { class: "screen yt-screen" + (many ? " yt-many" : "") },
    h("div", { class: "yt-stage" }, frame), head, hint, chip, shelf);

  function show(i: number): void {
    playing = i;
    frame.setAttribute("src", list[i] ? youTubeEmbedUrl(list[i].id) : "about:blank");
    const t = list[i] && list[i].name;
    kicker.textContent = t && many ? `Trailer · ${t}` : "Trailer · YouTube";
    frame.setAttribute("title", `${name}: ${t || "Trailer"}`);
    cells.forEach((cell, k) => {
      const c = cell.firstChild as HTMLElement;
      const tag = c.querySelector(".yt-playing");
      if (k === i && !tag) c.appendChild(h("div", { class: "pc-new yt-playing", text: "PLAYING" }));
      if (k !== i && tag) c.removeChild(tag);
    });
  }

  /** Focus look, the strip scrolled just enough to show the focused card. */
  function place(): void {
    cells.forEach((cell, k) => (cell.firstChild as HTMLElement).classList.toggle("focused", open && k === index));
    if (isMobile()) { track.style.transform = ""; return; } // a finger scrolls the strip natively
    if (index < first) first = index;
    if (index > first + VISIBLE - 1) first = index - VISIBLE + 1;
    track.style.transform = `translate3d(${-first * PITCH}px,0,0)`;
  }

  function arm(): void {
    if (idle) clearTimeout(idle);
    idle = setTimeout(() => {
      idle = null;
      if (gone || !open) return;
      // the pointer resting on the strip keeps it up
      if (shelf && safeHover(shelf)) { arm(); return; }
      close();
    }, SHELF_IDLE_MS);
  }

  function openShelf(): boolean {
    if (!shelf || open || gone) return false;
    open = true;
    index = playing;
    if (isMobile()) track.scrollLeft = cells[playing] && cells[0] ? cells[playing].offsetLeft - cells[0].offsetLeft : 0;
    place();
    el.classList.add("shelf-on");
    navChime();
    arm();
    return true;
  }

  function close(): void {
    if (!open) return;
    open = false;
    if (idle) { clearTimeout(idle); idle = null; }
    el.classList.remove("shelf-on");
    place();
  }

  function setIndex(i: number): void {
    const n = Math.max(0, Math.min(list.length - 1, i));
    arm();
    if (n === index) return;
    index = n;
    navChime();
    place();
  }

  function choose(i: number): void {
    if (!list[i]) return;
    close();
    if (i !== playing) show(i);
  }

  const cellIndex = (t: Element | null): number => {
    const c = t ? t.closest("[data-yt]") : null;
    const v = c ? c.getAttribute("data-yt") : null;
    return v === null || v === "open" ? -1 : Number(v);
  };

  show(0);

  const screen: Screen = {
    el,
    playsVideo: true, // no theme music over the trailer (src/themeMusic.ts)
    tabName: name,
    action(a: Action) {
      if (open) {
        switch (a) {
          case "left": setIndex(index - 1); return true;
          case "right": setIndex(index + 1); return true;
          case "ok": choose(index); return true;
          case "up": case "back": close(); return true;
          default: arm(); return true;
        }
      }
      if (a === "back") return false; // the app pops this screen
      if (a === "down" || a === "ok") { openShelf(); return true; }
      return true;
    },
    // the browser's Back / the "‹ Back" pill: leave, even with the shelf open
    pageBack() {
      if (!gone && app.top === screen) app.pop();
      return true;
    },
    pointerMove(t: Element | null, at?: PointerAt) {
      if (!shelf) return;
      const i = cellIndex(t);
      if (open && i >= 0) { setIndex(i); return; }
      if (open && t && t.closest(".ytshelf")) { arm(); return; }
      // the bottom edge (under the video: the hint's strip) brings the shelf up
      if (!open && !isMobile() && at && nearBottom(at)) openShelf();
    },
    pointerClick(t: Element) {
      if (t.closest("[data-yt=open]")) { if (!open) openShelf(); else close(); return true; }
      if (!open) return true;
      const i = cellIndex(t);
      if (i >= 0) { index = i; place(); choose(i); return true; }
      if (t.closest(".ytshelf")) { arm(); return true; }
      close(); // a click / tap anywhere else closes it first
      return true;
    },
    destroy() {
      gone = true;
      if (idle) clearTimeout(idle);
      frame.setAttribute("src", "about:blank"); // stop the sound at once
    },
  };

  function nearBottom(at: PointerAt): boolean {
    const r = el.getBoundingClientRect();
    return r.height > 0 && at.clientY >= r.bottom - r.height * 0.09;
  }

  return screen;
}

function safeHover(e: Element): boolean {
  try { return e.matches(":hover"); } catch { return false; }
}
