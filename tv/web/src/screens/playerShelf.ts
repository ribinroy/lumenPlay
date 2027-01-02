/**
 * The player's episode shelf (Android ui/player/EpisodeShelf.kt at 2× the 960×540 dp canvas;
 * styles/shelf.css). While an episode plays and the OSD shows, Down from the controls row opens
 * it: the control panel rises 192 px and a row of episode cards slides up under it — the show's
 * episodes in order, across seasons (a season label where one starts; ordering in
 * src/episodeShelf.ts, shared with core), opened on the playing one ("PLAYING", focused, at the
 * row's left edge; the earlier ones to its left). ←/→ move, OK plays
 * that episode (the player reports and saves the current one first, as Up Next does), ↑ / Back
 * return to the controls. A hint under the transport says it is there; in mobile mode an
 * "Episodes" chip in the chip row is the handle and a swipe up on the controls opens it.
 *
 * Light on purpose: the episodes load once per player (2.5 s after playback starts, or when the
 * shelf first opens); cards are built once and only those near the focus fetch their art, at
 * the card's zoomed size; moving is one transform on the track.
 */
import { BROWSER_BUILD } from "../buildTarget";
import { artUrl } from "../artUrl";
import { SHELF_MAX_CARDS, shelfOrder, shelfSeasonLabels } from "../episodeShelf";
import { onServersChanged } from "../libraryEvents";
import { isMobile } from "../mobile/kit";
import { episodeCode, progress, type MediaItem } from "../model";
import { navChime } from "../navSound";
import type { Action } from "../platform";
import { cardLook, spoilerArt } from "../prefs";
import { h, icon, revealArt } from "../ui/dom";
import { watchedBadge } from "./cards";
import { runtime } from "./titleText";

/** Card size (72 × 128 dp), the gap between cards (12 dp). */
export const SHELF_CARD_H = 144;
export const SHELF_CARD_W = 256;
const PITCH = SHELF_CARD_W + 24;
/** Cards around the focused one that fetch their art (one screen and a bit). */
const ART_BEHIND = 1;
const ART_AHEAD = 8;
/** After playback starts, the episodes load this much later (startup first). */
export const PREFETCH_MS = 2500;

export const CHEVRON = '<path d="M6 9.5L12 15.5L18 9.5" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>';
export const STACK = '<g fill="none" stroke="currentColor" stroke-width="2.2" stroke-linejoin="round"><rect x="3" y="8" width="14" height="11" rx="2.2"/><path d="M7 5H19.5A1.5 1.5 0 0 1 21 6.5V15"/></g>';

export interface ShelfHost {
  /** The playing episode. */
  item: MediaItem;
  /** The OSD (the shelf sits in it, fading with it) and its bottom group (the hint rides there). */
  osd: HTMLElement;
  /** Every episode of the show (any order; Details' fetch: Plex allLeaves, Jellyfin / Emby Shows/{id}/Episodes). */
  load(): Promise<MediaItem[]>;
  /** Where the playing episode is (its card's progress bar). */
  positionMs(): number;
  durationMs(): number;
  /** Play [e] (the player reports + saves the current one, then opens it at its resume point). */
  play(e: MediaItem): void;
  /** The shelf opened (true) or closed (false): the player keeps / releases the OSD and its focus. */
  changed(open: boolean): void;
}

export interface EpisodeShelf {
  isOpen(): boolean;
  /** Down from the controls / the handle: true when it opened. */
  open(): boolean;
  close(): void;
  /** Load the episodes soon (playback has started). */
  prefetch(): void;
  /** A remote action while open: true = handled. */
  action(a: Action, repeat: boolean): boolean;
  /** Pointer over [t]: true when the shelf took it (a card focused). */
  pointerMove(t: Element | null): boolean;
  /** A click / tap on [t]: true when the shelf took it. */
  pointerClick(t: Element): boolean;
  /** Browser build, the episode grid (playerEpisodeGrid.ts): a wheel / trackpad scroll by [dy] over [target]; true = taken. */
  wheel?(dy: number, target: Element | null): boolean;
  destroy(): void;
}

/** The show's episodes from the last player (Up Next / the shelf open the next one at once). */
let cache: { show: string; eps: MediaItem[] } | null = null;
onServersChanged(() => { cache = null; }); // someone else: their own progress

/**
 * An episode card ([w] × [h]; the playing one tagged "PLAYING"); its art URL waits in `data-art`
 * (at the zoomed size, 1.1×, so the focused card stays sharp) until it comes near. Shared with the
 * browser build's episode grid (playerEpisodeGrid.ts).
 */
export function episodeCard(e: MediaItem, playing: boolean, w = SHELF_CARD_W, ht = SHELF_CARD_H): HTMLElement {
  const art = h("div", { class: "pc-art" });
  const c = h("div", { class: "pcard", style: `width:${w}px;height:${ht}px` },
    art, h("div", { class: "pc-scrim" }),
    h("div", { class: "pc-text" }, h("b", { text: e.title || episodeCode(e) || "" }), h("span", { text: [episodeCode(e), runtime(e.durationMs)].filter(Boolean).join(" · ") })));
  if (playing) c.appendChild(h("div", { class: "pc-new es-playing", text: "PLAYING" }));
  else if (cardLook().watchedBadges) { const b = watchedBadge(e); if (b) c.appendChild(b); }
  const p = progress(e);
  if (p > 0 && !e.played) c.appendChild(h("div", { class: "pc-clip" }, h("div", { class: "pc-bar" }, h("i", { style: `width:${(p * 100).toFixed(2)}%` }))));
  if (spoilerArt(e, true)) c.classList.add("pc-spoiler"); // Display → Blur unwatched episode images
  const src = artUrl(e.still ?? e.thumb ?? e.backdrop, w * 1.1, ht * 1.1);
  if (src) c.setAttribute("data-art", src);
  return c;
}

/** The show's episodes the last player loaded for [show] (Up Next / the shelf open at once), or null. */
export function cachedEpisodes(show: string): MediaItem[] | null { return cache && cache.show === show ? cache.eps : null; }
export function cacheEpisodes(show: string, eps: MediaItem[]): void { cache = { show, eps }; }

/** [c] (an [episodeCard]) came near: its art loads. */
export function revealCard(c: HTMLElement): void {
  const src = c.getAttribute("data-art");
  if (src) { c.removeAttribute("data-art"); revealArt(c.querySelector(".pc-art") as HTMLElement, src); }
}

/** The playing episode as its card shows it: the live position for its progress bar. */
export function livePlaying(host: ShelfHost): MediaItem {
  const d = host.durationMs() || host.item.durationMs || 0;
  return { ...host.item, positionMs: host.positionMs(), durationMs: d > 0 ? d : host.item.durationMs, played: false };
}

/** What opens the shelf, put in the OSD: the hint under the transport (TV / desktop; a click opens) and the mobile chip. */
export function addShelfHandles(osd: HTMLElement): void {
  const hint = h("div", { class: "es-hint", "data-shelf": "open" }, icon(CHEVRON, "es-hint-glyph"), h("span", { text: "EPISODES" }));
  const chip = h("div", { class: "pchip es-chip", "data-shelf": "open" }, icon(STACK, "pc-glyph"), h("span", { class: "pc-label", text: "Episodes" }));
  const bottom = osd.querySelector(".osd-bottom");
  if (bottom) bottom.appendChild(hint);
  const chips = osd.querySelector(".osd-chips");
  if (BROWSER_BUILD && chips) chips.appendChild(chip);
}

/** The index of the episode cell at [t] (`data-shelf`), -1 = none (the handles too). */
export function shelfCellIndex(t: Element | null): number {
  const c = t ? t.closest("[data-shelf]") : null;
  const v = c ? c.getAttribute("data-shelf") : null;
  return v === null || v === "open" ? -1 : Number(v);
}

/** The shelf for [host], or null when the title isn't an episode (movies have none: Down stays as it is). */
export function episodeShelf(host: ShelfHost): EpisodeShelf | null {
  const item = host.item;
  if (item.type !== "episode") return null;
  const showKey = `${item.kind}:${item.serverId}:${item.seriesId ?? ""}`;

  const track = h("div", { class: "es-track" });
  const msg = h("div", { class: "es-msg" });
  const sticky = h("div", { class: "es-label es-sticky" });
  const el = h("div", { class: "eshelf" }, h("div", { class: "es-glass" }), h("div", { class: "es-clip" }, track, sticky), msg);
  host.osd.appendChild(el);
  /** The player screen (`shelf-on` lifts the panel, styles/shelf.css). */
  const screenEl = host.osd.parentElement;
  addShelfHandles(host.osd);

  let open = false;
  let cards: MediaItem[] | null = null;
  let cells: HTMLElement[] = [];
  let labels: Array<string | null> = [];
  /** The playing episode's card. */
  let playing = 0;
  let index = 0;
  let loading: Promise<void> | null = null;
  let failed = false;
  let prefetchTimer: ReturnType<typeof setTimeout> | undefined;
  let gone = false;

  function load(): Promise<void> {
    if (loading) return loading;
    loading = host.load().then((eps) => {
      if (gone) return;
      cacheEpisodes(showKey, eps);
      failed = false;
      build(eps);
    }, () => {
      if (gone) return;
      loading = null; // the next open tries again
      if (!cards) { failed = true; paintMsg(); }
    });
    return loading;
  }

  function build(eps: MediaItem[]): void {
    const keep = cards && cards[index] ? cards[index].key : null;
    const row = shelfOrder(eps, livePlaying(host), SHELF_MAX_CARDS);
    cards = row.cards;
    playing = row.playing;
    labels = shelfSeasonLabels(cards);
    while (track.firstChild) track.removeChild(track.firstChild);
    cells = cards.map((e, i) => {
      const c = episodeCard(e, i === playing);
      const cell = h("div", { class: "es-cell", "data-shelf": String(i) }, h("div", { class: "es-label", text: labels[i] ? (labels[i] as string).toUpperCase() : "" }), c);
      track.appendChild(cell);
      return cell;
    });
    index = playing;
    if (keep) for (let i = 0; i < cards.length; i++) if (cards[i].key === keep) { index = i; break; }
    paintMsg();
    place(true);
  }

  function paintMsg(): void {
    const text = cards ? "" : failed ? "Couldn't load the episodes" : "";
    if (msg.textContent !== text) msg.textContent = text;
    // still loading (first open, nothing cached): skeleton cards hold the row
    if (!cards && !failed && !track.firstChild) {
      for (let i = 0; i < 4; i++) track.appendChild(h("div", { class: "es-cell" }, h("div", { class: "es-label" }), h("div", { class: "es-skel" })));
    } else if (!cards && failed) {
      while (track.firstChild) track.removeChild(track.firstChild);
    }
  }

  /** Focus look, art near the focus, the track's left-anchored position. */
  function place(instant = false): void {
    if (!cards) return;
    cells.forEach((cell, i) => {
      const c = cell.lastChild as HTMLElement;
      c.classList.toggle("focused", open && i === index);
      if (i >= index - ART_BEHIND && i <= index + ART_AHEAD) revealCard(c);
    });
    // mobile mode: the row scrolls natively (a finger), so no transform
    if (BROWSER_BUILD && isMobile()) { track.style.transform = ""; sticky.textContent = ""; return; }
    // the focused card's season start scrolled off to the left: its label stays pinned there
    let s = index;
    while (s > 0 && !labels[s]) s--;
    const pin = s < index && labels[s] ? (labels[s] as string).toUpperCase() : "";
    if (sticky.textContent !== pin) sticky.textContent = pin;
    if (instant) track.classList.add("instant");
    track.style.transform = `translate3d(${-index * PITCH}px,0,0)`;
    if (instant) { void track.offsetWidth; track.classList.remove("instant"); }
  }

  function setIndex(i: number): void {
    if (!cards) return;
    const n = Math.max(0, Math.min(cards.length - 1, i));
    if (n === index) return;
    index = n;
    navChime();
    place();
  }

  /** The playing card again: its progress bar has moved on since it was built. */
  function refreshPlaying(): void {
    if (!cards || !cells[playing]) return;
    cards[playing] = livePlaying(host);
    const old = cells[playing].lastChild as HTMLElement;
    const c = episodeCard(cards[playing], true);
    cells[playing].replaceChild(c, old);
  }

  function doOpen(): boolean {
    if (open || gone) return false;
    open = true;
    if (cards) refreshPlaying();
    else if (cachedEpisodes(showKey)) build(cachedEpisodes(showKey) as MediaItem[]); // the last player's list, refreshed below
    paintMsg();
    void load();
    index = playing;
    // mobile mode: the row scrolls natively; it opens on the playing card too
    if (BROWSER_BUILD && isMobile()) track.scrollLeft = cells[playing] && cells[0] ? cells[playing].offsetLeft - cells[0].offsetLeft : 0;
    place(true);
    host.changed(true);
    // the class after the player's own update (it keeps the OSD up), so CSS lifts the panel
    if (screenEl) screenEl.classList.add("shelf-on");
    navChime();
    return true;
  }

  function doClose(): void {
    if (!open) return;
    open = false;
    if (screenEl) screenEl.classList.remove("shelf-on");
    place();
    host.changed(false);
  }

  function choose(i: number): void {
    if (!cards || !cards[i]) return;
    if (i === playing) { doClose(); return; } // the playing one: back to it
    const e = cards[i];
    doClose();
    host.play(e);
  }

  // ── mobile mode: swipe up on the controls opens, swipe down on the shelf closes ──
  let swipe: { id: number; x: number; y: number; onShelf: boolean } | null = null;
  const down = (e: PointerEvent) => {
    if (!isMobile() || e.pointerType === "mouse" || swipe) return;
    const t = e.target as Element | null;
    if (t && t.closest(".scrub")) return;
    const r = (screenEl as HTMLElement).getBoundingClientRect();
    const onShelf = open && !!t && !!t.closest(".eshelf");
    // the lower part of the screen (the chips, the bar): the panel's area
    if (!onShelf && e.clientY < r.top + r.height * 0.55) return;
    swipe = { id: e.pointerId, x: e.clientX, y: e.clientY, onShelf };
  };
  const up = (e: PointerEvent) => {
    const s = swipe;
    if (!s || e.pointerId !== s.id) return;
    swipe = null;
    const dx = e.clientX - s.x, dy = e.clientY - s.y;
    if (Math.abs(dy) < 40 || Math.abs(dy) < Math.abs(dx) * 1.2) return;
    if (dy < 0 && !open && screenEl && screenEl.classList.contains("osd-on")) doOpen();
    else if (dy > 0 && open) doClose();
  };
  const cancel = (e: PointerEvent) => { if (swipe && e.pointerId === swipe.id) swipe = null; };
  if (BROWSER_BUILD && screenEl) {
    screenEl.addEventListener("pointerdown", down);
    screenEl.addEventListener("pointerup", up);
    screenEl.addEventListener("pointercancel", cancel);
    // the native scroll of the row (mobile) brings art in as it scrolls
    track.addEventListener("scroll", () => {
      if (!cards || !isMobile()) return;
      const first = Math.floor(track.scrollLeft / (track.firstElementChild ? (track.firstElementChild as HTMLElement).offsetWidth + 10 : PITCH));
      for (let i = Math.max(0, first - 1); i <= Math.min(cells.length - 1, first + ART_AHEAD); i++) revealCard(cells[i].lastChild as HTMLElement);
    }, { passive: true });
  }

  return {
    isOpen: () => open,
    open: doOpen,
    close: doClose,
    prefetch() {
      if (prefetchTimer || loading) return;
      prefetchTimer = setTimeout(() => { if (!gone) void load(); }, PREFETCH_MS);
    },
    action(a) {
      if (!open) return false;
      switch (a) {
        case "left": setIndex(index - 1); return true;
        case "right": setIndex(index + 1); return true;
        case "ok": choose(index); return true;
        case "up": case "back": doClose(); return true;
        case "down": return true;
        default: return false; // play / pause and the media keys: the player's
      }
    },
    pointerMove(t) {
      if (!open) return false;
      // over a card: it takes the focus; elsewhere nothing moves while the shelf is open
      const i = shelfCellIndex(t);
      if (i >= 0) setIndex(i);
      return true;
    },
    pointerClick(t) {
      if (t.closest("[data-shelf=open]")) { if (!open) doOpen(); return true; }
      if (!open) return false;
      const i = shelfCellIndex(t);
      if (i >= 0) { index = i; place(); choose(i); return true; }
      if (t.closest(".eshelf")) return true;
      // a click / tap anywhere else (the picture, the controls) closes it first
      doClose();
      return true;
    },
    destroy() {
      gone = true;
      if (prefetchTimer) clearTimeout(prefetchTimer);
      if (BROWSER_BUILD && screenEl) {
        screenEl.removeEventListener("pointerdown", down);
        screenEl.removeEventListener("pointerup", up);
        screenEl.removeEventListener("pointercancel", cancel);
      }
      if (screenEl) screenEl.classList.remove("shelf-on");
    },
  };
}
