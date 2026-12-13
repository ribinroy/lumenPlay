/**
 * Browser build only: the player's episode shelf as a vertically scrolling grid (styles/episode-grid.css).
 * The TV builds keep the remote-driven carousel (playerShelf.ts); a mouse can't reach the later
 * episodes of a sideways row, so here every season gets its own heading ("Season 1") with its
 * episodes below in rows of at most 5 cards (fewer in narrow mobile windows), all seasons in one
 * list. Same cards, focus look and loading as the carousel (episodeCard, the same episode list:
 * src/episodeShelf.ts shelfOrder, without its window).
 *
 * Open it: Down from the controls row, the "EPISODES" hint / mobile chip, or scroll down (wheel /
 * trackpad) while the controls show; on a phone, swipe up on the controls. Close it: Up from the
 * first row, Back, a click outside, scrolling up past its top (a fresh wheel gesture, or a long
 * pull while flinging), or on a phone a swipe down from its top. Hover focuses a card, a click
 * plays it (the playing one: back to it). Art loads lazily as cards scroll into view.
 */
import { BROWSER_BUILD } from "../buildTarget";
import { seasonName, shelfOrder } from "../episodeShelf";
import { isMobile } from "../mobile/kit";
import type { MediaItem } from "../model";
import { navChime } from "../navSound";
import { h, icon, revealArt } from "../ui/dom";
import { cacheEpisodes, cachedEpisodes, episodeCard, type EpisodeShelf, type ShelfHost } from "./playerShelf";

/** At most this many cards in a row (the 1920 stage: always this many). */
export const GRID_MAX_COLS = 5;
/** A card is at least this wide (mobile mode's real pixels) — fewer columns in narrow windows. */
export const GRID_MIN_CARD_W = 150;
/** The gap between cards, mobile mode (px; the stage: 24). */
const GAP_MOBILE = 12;
/** Art is requested at about this size (the stage's card, zoomed). */
const ART_W = 330;
const ART_H = 186;
/** Every episode (the carousel keeps a window of 50; here they're all one scroll away). */
const ALL = 100000;
/** A wheel event this long after the previous one starts a new gesture (ms). */
const GESTURE_GAP_MS = 220;
/** A wheel gesture down this far (stage px) on the controls opens the grid. */
const OPEN_PULL = 40;
/** Flinging up into the grid's top, the inertia must go on this far past it to close it (stage px). */
const CLOSE_OVERPULL = 480;
/** A finger swipe this long (px, mostly vertical) opens / closes. */
const SWIPE_PX = 50;

const CHEVRON = '<path d="M6 9.5L12 15.5L18 9.5" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>';
const STACK = '<g fill="none" stroke="currentColor" stroke-width="2.2" stroke-linejoin="round"><rect x="3" y="8" width="14" height="11" rx="2.2"/><path d="M7 5H19.5A1.5 1.5 0 0 1 21 6.5V15"/></g>';

/** Browser build: the grid replaces the carousel. Tests switch it on / off ([setEpisodeGrid]). */
let gridOn = BROWSER_BUILD;
export function episodeGridWanted(): boolean { return gridOn; }
export function setEpisodeGrid(on: boolean): void { gridOn = on; }

/** One season's block: its heading and its cards (indexes into the whole list). */
export interface GridSection { label: string; start: number; count: number }

/**
 * [cards] (series order, shelfOrder) → one section per season, in that order. Episodes without a
 * season number share an "Episodes" section; a season's cards are contiguous in series order.
 */
export function gridSections(cards: MediaItem[]): GridSection[] {
  const out: GridSection[] = [];
  cards.forEach((e, i) => {
    const prev = i > 0 ? cards[i - 1] : null;
    if (prev && prev.season === e.season) { out[out.length - 1].count++; return; }
    out.push({ label: seasonName(e.season) ?? "Episodes", start: i, count: 1 });
  });
  return out;
}

/**
 * Arrow-key moves in the grid: [i]'s neighbour in direction [a] with [cols] cards per row, rows
 * never spanning two seasons. -1 = past the top (Up from the first row: back to the controls);
 * the same [i] = nothing that way.
 */
export function gridMove(sections: GridSection[], i: number, a: "left" | "right" | "up" | "down", cols: number): number {
  const n = sections.length ? sections[sections.length - 1].start + sections[sections.length - 1].count : 0;
  if (a === "left") return Math.max(0, i - 1);
  if (a === "right") return Math.min(n - 1, i + 1);
  let s = 0;
  while (s < sections.length - 1 && i >= sections[s].start + sections[s].count) s++;
  const sec = sections[s];
  const p = i - sec.start, col = p % cols, row = Math.floor(p / cols), rows = Math.ceil(sec.count / cols);
  if (a === "down") {
    if (row < rows - 1) return sec.start + Math.min(sec.count - 1, p + cols);
    const next = sections[s + 1];
    return next ? next.start + Math.min(next.count - 1, col) : i;
  }
  if (row > 0) return i - cols;
  const prev = sections[s - 1];
  if (!prev) return -1;
  const lastRow = Math.floor((prev.count - 1) / cols);
  return prev.start + Math.min(prev.count - 1, lastRow * cols + col);
}

/** Cards per row for a grid [width] px wide (mobile mode), 1…GRID_MAX_COLS. */
export function gridCols(width: number): number {
  if (!(width > 0)) return GRID_MAX_COLS;
  return Math.max(1, Math.min(GRID_MAX_COLS, Math.floor((width + GAP_MOBILE) / (GRID_MIN_CARD_W + GAP_MOBILE))));
}

/** The grid for [host], or null when the title isn't an episode. */
export function episodeGrid(host: ShelfHost): EpisodeShelf | null {
  const item = host.item;
  if (item.type !== "episode") return null;
  const showKey = `${item.kind}:${item.serverId}:${item.seriesId ?? ""}`;

  const list = h("div", { class: "eg-list" });
  const msg = h("div", { class: "eg-msg" });
  const scroller = h("div", { class: "eg-scroll" }, list, msg);
  const el = h("div", { class: "egrid" }, h("div", { class: "eg-glass" }), h("div", { class: "eg-grip" }), scroller);
  const hint = h("div", { class: "es-hint", "data-shelf": "open" }, icon(CHEVRON, "es-hint-glyph"), h("span", { text: "EPISODES" }));
  const chip = h("div", { class: "pchip es-chip", "data-shelf": "open" }, icon(STACK, "pc-glyph"), h("span", { class: "pc-label", text: "Episodes" }));
  host.osd.appendChild(el);
  const screenEl = host.osd.parentElement;
  if (screenEl) screenEl.classList.add("eg");
  const bottom = host.osd.querySelector(".osd-bottom");
  if (bottom) bottom.appendChild(hint);
  const chips = host.osd.querySelector(".osd-chips");
  if (BROWSER_BUILD && chips) chips.appendChild(chip);

  let open = false;
  let cards: MediaItem[] | null = null;
  let sections: GridSection[] = [];
  let cells: HTMLElement[] = [];
  let playing = 0;
  let index = 0;
  let cols = GRID_MAX_COLS;
  let loading: Promise<void> | null = null;
  let failed = false;
  let prefetchTimer: ReturnType<typeof setTimeout> | undefined;
  let gone = false;
  const io = typeof IntersectionObserver !== "undefined"
    ? new IntersectionObserver((entries) => {
      for (const en of entries) if (en.isIntersecting) { reveal(en.target as HTMLElement); io!.unobserve(en.target); }
    }, { root: scroller, rootMargin: "300px 0px" })
    : null;

  const live = (): MediaItem => {
    const d = host.durationMs() || item.durationMs || 0;
    return { ...item, positionMs: host.positionMs(), durationMs: d > 0 ? d : item.durationMs, played: false };
  };

  function reveal(c: HTMLElement): void {
    const src = c.getAttribute("data-art");
    if (src) { c.removeAttribute("data-art"); revealArt(c.querySelector(".pc-art") as HTMLElement, src); }
  }

  function load(): Promise<void> {
    if (loading) return loading;
    loading = host.load().then((eps) => {
      if (gone) return;
      cacheEpisodes(showKey, eps);
      failed = false;
      build(eps);
    }, () => {
      if (gone) return;
      loading = null;
      if (!cards) { failed = true; paintMsg(); }
    });
    return loading;
  }

  function build(eps: MediaItem[]): void {
    const keep = cards && cards[index] ? cards[index].key : null;
    const all = shelfOrder(eps, live(), ALL);
    cards = all.cards;
    playing = all.playing;
    sections = gridSections(cards);
    if (io) io.disconnect();
    while (list.firstChild) list.removeChild(list.firstChild);
    cells = [];
    for (const s of sections) {
      const grid = h("div", { class: "eg-grid" });
      for (let i = s.start; i < s.start + s.count; i++) {
        const cell = h("div", { class: i === playing ? "eg-cell eg-now" : "eg-cell", "data-shelf": String(i) }, episodeCard(cards[i], i === playing, ART_W, ART_H));
        grid.appendChild(cell);
        cells.push(cell);
      }
      list.appendChild(h("section", { class: "eg-season" }, h("h3", { class: "eg-head", text: s.label }), grid));
    }
    index = playing;
    if (keep) for (let i = 0; i < cards.length; i++) if (cards[i].key === keep) { index = i; break; }
    if (io) cells.forEach((c) => io.observe(c.lastChild as HTMLElement));
    else cells.forEach((c) => reveal(c.lastChild as HTMLElement)); // (no IntersectionObserver: all at once)
    paintMsg();
    measure();
    paint();
    if (open) scrollTo(index, false);
  }

  function paintMsg(): void {
    const text = cards ? "" : failed ? "Couldn't load the episodes" : "";
    if (msg.textContent !== text) msg.textContent = text;
    if (!cards && !failed && !list.firstChild) {
      const grid = h("div", { class: "eg-grid" });
      for (let i = 0; i < 5; i++) grid.appendChild(h("div", { class: "eg-cell" }, h("div", { class: "eg-skel" })));
      list.appendChild(h("section", { class: "eg-season" }, h("h3", { class: "eg-head" }), grid));
    } else if (!cards && failed) {
      while (list.firstChild) list.removeChild(list.firstChild);
    }
  }

  /** Mobile mode: as many columns as fit (≤ 5); the stage: 5. CSS reads --eg-cols. */
  function measure(): void {
    const c = BROWSER_BUILD && isMobile() ? gridCols(scroller.clientWidth - 2 * GAP_MOBILE) : GRID_MAX_COLS;
    if (c !== cols || !el.style.getPropertyValue("--eg-cols")) { cols = c; el.style.setProperty("--eg-cols", String(c)); }
  }

  /** The focused card (its rim + zoom) and its season's heading. */
  function paint(): void {
    cells.forEach((cell, i) => (cell.lastChild as HTMLElement).classList.toggle("focused", open && i === index));
    const secs = list.children;
    for (let s = 0; s < sections.length && s < secs.length; s++) {
      secs[s].classList.toggle("active", open && index >= sections[s].start && index < sections[s].start + sections[s].count);
    }
  }

  /**
   * Scroll so card [i] shows: its season's heading too when the heading down to the card fits,
   * else its row near the top with a peek of the row above.
   */
  function scrollTo(i: number, smooth: boolean): void {
    const cell = cells[i];
    const sec = cell && cell.parentElement ? cell.parentElement.parentElement : null;
    if (!cell || !sec) return;
    const view = scroller.clientHeight;
    const top = cell.offsetTop, bottom = top + cell.offsetHeight + 24;
    let to = scroller.scrollTop;
    if (top - 16 >= to && bottom <= to + view) return; // already in view
    to = bottom - sec.offsetTop <= view ? sec.offsetTop : Math.max(0, top - Math.round(cell.offsetHeight * 0.4));
    if (to === scroller.scrollTop) return;
    if (smooth && typeof scroller.scrollTo === "function") scroller.scrollTo({ top: to, behavior: "smooth" });
    else scroller.scrollTop = to;
  }

  function setIndex(i: number, byPointer = false): void {
    if (!cards) return;
    const n = Math.max(0, Math.min(cards.length - 1, i));
    if (n === index) return;
    index = n;
    if (!byPointer) navChime();
    paint();
    if (!byPointer) scrollTo(index, true);
  }

  function refreshPlaying(): void {
    if (!cards || !cells[playing]) return;
    cards[playing] = live();
    const c = episodeCard(cards[playing], true, ART_W, ART_H);
    cells[playing].replaceChild(c, cells[playing].lastChild as HTMLElement);
    reveal(c);
  }

  function doOpen(): boolean {
    if (open || gone) return false;
    open = true;
    if (cards) refreshPlaying();
    else { const c = cachedEpisodes(showKey); if (c) build(c); }
    paintMsg();
    void load();
    index = playing;
    host.changed(true);
    if (screenEl) screenEl.classList.add("shelf-on");
    measure();
    paint();
    // opened on the playing episode's row (its season's heading above it)
    scroller.scrollTop = 0;
    scrollTo(index, false);
    navChime();
    return true;
  }

  function doClose(): void {
    if (!open) return;
    open = false;
    if (screenEl) screenEl.classList.remove("shelf-on");
    paint();
    host.changed(false);
  }

  function choose(i: number): void {
    if (!cards || !cards[i]) return;
    if (i === playing) { doClose(); return; }
    const e = cards[i];
    doClose();
    host.play(e);
  }

  // ── wheel / trackpad: down on the controls opens; up past the grid's top closes ──
  let lastWheel = 0;
  /** The gesture that opened / closed the grid is still going (its inertia): it moves nothing more. */
  let spent = false;
  let pull = 0;
  let overpull = 0;
  /** A wheel event (stage px): true = it was the grid's (default prevented by the caller / here). */
  function wheel(dy: number, overGrid: boolean, now: number): boolean {
    const fresh = now - lastWheel > GESTURE_GAP_MS;
    lastWheel = now;
    if (fresh) { spent = false; pull = 0; overpull = 0; }
    if (spent) return true;
    if (!open) {
      if (!osdUp() || dy <= 0) { pull = 0; return false; }
      pull += dy;
      if (pull >= OPEN_PULL) { spent = true; doOpen(); }
      return true;
    }
    if (dy < 0 && scroller.scrollTop <= 0) {
      // at the top: a new gesture upward closes; a fling arriving here must pull on a while
      overpull -= dy;
      if (fresh || overpull >= CLOSE_OVERPULL) { spent = true; doClose(); }
      return true;
    }
    overpull = 0;
    if (!overGrid) { scroller.scrollTop += dy; return true; } // over the raised controls: the grid scrolls
    return false; // over the grid: it scrolls natively
  }
  const osdUp = (): boolean => !!screenEl && screenEl.classList.contains("osd-on");
  const onWheel = (e: WheelEvent) => {
    const k = e.deltaMode === 1 ? 40 : e.deltaMode === 2 ? 800 : 1;
    if (wheel(e.deltaY * k, true, Date.now())) e.preventDefault();
    e.stopPropagation(); // handled here (ui/pointer.ts would hand it to the screen again)
  };
  scroller.addEventListener("wheel", onWheel, { passive: false });

  // ── touch (mobile mode): swipe up on the controls opens; a swipe down from the grid's top closes ──
  let swipe: { id: number; x: number; y: number } | null = null;
  const down = (e: PointerEvent) => {
    if (!isMobile() || e.pointerType === "mouse" || swipe || open) return;
    const t = e.target as Element | null;
    if (t && t.closest(".scrub")) return;
    const r = (screenEl as HTMLElement).getBoundingClientRect();
    if (e.clientY < r.top + r.height * 0.55) return;
    swipe = { id: e.pointerId, x: e.clientX, y: e.clientY };
  };
  const up = (e: PointerEvent) => {
    const s = swipe;
    if (!s || e.pointerId !== s.id) return;
    swipe = null;
    const dx = e.clientX - s.x, dy = e.clientY - s.y;
    if (dy < -SWIPE_PX && Math.abs(dy) > Math.abs(dx) * 1.2 && !open && osdUp()) doOpen();
  };
  const cancel = (e: PointerEvent) => { if (swipe && e.pointerId === swipe.id) swipe = null; };
  // the grid scrolls natively under a finger, so its pull-down-to-close uses touch events (they
  // aren't cancelled when the browser takes the gesture over)
  let pullStart: { x: number; y: number } | null = null;
  const touchStart = (e: TouchEvent) => {
    pullStart = open && scroller.scrollTop <= 0 && e.touches.length === 1 ? { x: e.touches[0].clientX, y: e.touches[0].clientY } : null;
  };
  const touchEnd = (e: TouchEvent) => {
    const s = pullStart;
    pullStart = null;
    const t = e.changedTouches[0];
    if (!s || !t || !open || scroller.scrollTop > 0) return;
    const dx = t.clientX - s.x, dy = t.clientY - s.y;
    if (dy > SWIPE_PX && dy > Math.abs(dx) * 1.2) doClose();
  };
  const resized = () => { if (!gone) measure(); };
  if (BROWSER_BUILD && screenEl) {
    screenEl.addEventListener("pointerdown", down);
    screenEl.addEventListener("pointerup", up);
    screenEl.addEventListener("pointercancel", cancel);
    el.addEventListener("touchstart", touchStart, { passive: true });
    el.addEventListener("touchend", touchEnd, { passive: true });
    window.addEventListener("resize", resized);
  }

  const cellIndex = (t: Element | null): number => {
    const c = t ? t.closest("[data-shelf]") : null;
    const v = c ? c.getAttribute("data-shelf") : null;
    return v === null || v === "open" ? -1 : Number(v);
  };

  return {
    isOpen: () => open,
    open: doOpen,
    close: doClose,
    prefetch() {
      if (prefetchTimer || loading) return;
      prefetchTimer = setTimeout(() => { if (!gone) void load(); }, 2500);
    },
    action(a) {
      if (!open) return false;
      switch (a) {
        case "left": case "right": case "up": case "down": {
          if (!cards) { if (a === "up") doClose(); return true; }
          const n = gridMove(sections, index, a, cols);
          if (n < 0) doClose(); else setIndex(n);
          return true;
        }
        case "ok": choose(index); return true;
        case "back": doClose(); return true;
        default: return false;
      }
    },
    pointerMove(t) {
      if (!open) return false;
      const i = cellIndex(t);
      if (i >= 0) setIndex(i, true);
      return true;
    },
    pointerClick(t) {
      if (t.closest("[data-shelf=open]")) { if (!open) doOpen(); return true; }
      if (!open) return false;
      const i = cellIndex(t);
      if (i >= 0) { index = i; paint(); choose(i); return true; }
      if (t.closest(".egrid")) return true;
      doClose();
      return true;
    },
    wheel(dy, target) {
      // over the grid its own listener had it (it stops the event); elsewhere: the screen's
      if (target && el.contains(target)) return true;
      return wheel(dy, false, Date.now());
    },
    destroy() {
      gone = true;
      if (prefetchTimer) clearTimeout(prefetchTimer);
      if (io) io.disconnect();
      scroller.removeEventListener("wheel", onWheel);
      if (BROWSER_BUILD && screenEl) {
        screenEl.removeEventListener("pointerdown", down);
        screenEl.removeEventListener("pointerup", up);
        screenEl.removeEventListener("pointercancel", cancel);
        window.removeEventListener("resize", resized);
      }
      if (screenEl) screenEl.classList.remove("shelf-on", "eg");
    },
  };
}
