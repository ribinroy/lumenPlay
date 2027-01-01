/**
 * The ♡ on screen: the heart glyph (Details button, card menu), the card badge (top right corner,
 * the source marks left of it; kept in step with the favorites book on every card in the DOM)
 * and the toggle with its failure notice.
 */
import type { App } from "../app";
import { isFavorite, onFavorites, onFavoritesActive, toggleFavorite } from "../favoritesStore";
import { syncNavFavorites } from "./chrome";
import type { MediaItem } from "../model";
import { h } from "./dom";

/** Material "favorite" (24-unit box): filled when on, an outline when off. */
export const HEART_PATH = "M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35z";

/** The heart's SVG markup: filled in --c-favorite ([on]) or a 2-unit outline in the text colour. */
export function heartSvg(on: boolean): string {
  return on ? `<path d="${HEART_PATH}" fill="var(--c-favorite)"/>`
    : `<path d="${HEART_PATH}" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/>`;
}

/** A one-line notice over [host] (the player's NoticeToast look), gone after 2.6 s. */
export function favNotice(host: HTMLElement, text: string): void {
  const el = h("div", { class: "p-notice fav-notice" }, h("span", { text }));
  host.appendChild(el);
  void el.offsetWidth;
  el.classList.add("on");
  setTimeout(() => el.classList.remove("on"), 2580);
  setTimeout(() => { if (el.parentNode) el.parentNode.removeChild(el); }, 3000);
}

/** The ♡ toggle from a screen: [item] flips; a server that refused shows a notice over [host]. */
export function toggleFromUi(app: App, item: MediaItem, host: HTMLElement): Promise<void> {
  return toggleFavorite(app, item, !isFavorite(item)).then((msg) => { if (msg) favNotice(host, msg); }, () => favNotice(host, "Couldn't update your favorites. Try again."));
}

onFavoritesActive(syncNavFavorites);

// ── card badge ─────────────────────────────────────────────────────────────────────────────

const cardItems = new WeakMap<HTMLElement, MediaItem>();
let watching = false;

/** card(): remember [c]'s title and badge it; every card on screen follows the book from then on. */
export function favoriteBadge(c: HTMLElement, item: MediaItem): void {
  cardItems.set(c, item);
  paint(c, item);
  if (!watching) { watching = true; onFavorites(() => syncFavoriteBadges(document.body)); }
}

/** Re-badge every card under [root] (the book changed). */
export function syncFavoriteBadges(root: ParentNode): void {
  const cards = root.querySelectorAll(".pcard");
  for (let i = 0; i < cards.length; i++) {
    const c = cards[i] as HTMLElement;
    const item = cardItems.get(c);
    if (item) paint(c, item);
  }
}

/**
 * The ♡ goes in and out of the card's top right corner. On a card already on screen it fades in
 * and the source marks slide to their new place beside (or, on a narrow card, under) it.
 */
function paint(c: HTMLElement, item: MediaItem): void {
  const on = isFavorite(item);
  const has = c.querySelector(".pc-fav");
  const top = c.querySelector(".pc-top");
  if (on === !!has || !top) return;
  const marks = top.querySelector(".pc-badges") as HTMLElement | null;
  const live = document.body.contains(c) && !document.documentElement.classList.contains("lite");
  const from = live && marks ? [marks.offsetLeft, marks.offsetTop] : null;
  if (has) top.removeChild(has);
  else {
    const heart = h("div", { class: `pc-fav${live ? " pc-fav-in" : ""}` });
    heart.innerHTML = `<svg viewBox="0 0 24 24">${heartSvg(true)}</svg>`;
    top.insertBefore(heart, marks); // floats right: the first one takes the corner
  }
  if (from && marks) slideFrom(marks, from[0] - marks.offsetLeft, from[1] - marks.offsetTop);
}

/** [el] glides from ([dx], [dy]) off its place to its place. */
function slideFrom(el: HTMLElement, dx: number, dy: number): void {
  if (!dx && !dy) return;
  el.classList.remove("pc-slide");
  el.style.transform = `translate(${dx}px, ${dy}px)`;
  void el.offsetWidth;
  el.classList.add("pc-slide");
  el.style.transform = "";
}
