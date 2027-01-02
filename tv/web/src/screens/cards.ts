/**
 * The poster / landscape card every grid and row uses (Android components/PosterCard.kt):
 * artwork (shimmer while loading, gradient without), NEW tag or watched badge, source marks, ♡,
 * title + second line, progress bar. Home, Browse, Search, Collection, Person, Details and the
 * player's shelf build their cards here.
 */
import type { App } from "../app";
import { artUrl } from "../artUrl";
import { progress, type MediaItem, type ServerKind } from "../model";
import { cardLook, spoilerArt } from "../prefs";
import { serverMarks } from "../serverMarks";
import { revealArt, h, serverGlyph } from "../ui/dom";
import { favoriteBadge } from "../ui/favoriteUi";
import { fromRequests } from "../requests/rules";
import { channelInitials } from "../live/guide";
import { cardTitle, sub } from "./titleText";

// Card heights (px = dp × 2) and Display → Card size factors
export const LAND_H = 228;         // CARD_HEIGHT 114 dp
export const PORT_H = 250;         // POSTER_CARD_HEIGHT 125 dp
export const CARD_SCALE: Record<string, number> = { s: 0.82, m: 0.91, l: 1, xl: 1.1, xxl: 1.2 };

const NEW_WINDOW_MS = 10 * 24 * 3_600_000;

/** A card's art: landscape rows prefer the episode still / backdrop, portrait ones the poster. */
export function cardArt(item: MediaItem, land: boolean): string | undefined {
  if (item.type === "channel") return item.thumb;
  if (land) return item.type === "episode" ? item.still ?? item.thumb ?? item.backdrop ?? item.poster : item.backdrop ?? item.thumb ?? item.poster;
  return item.poster ?? item.thumb ?? item.backdrop;
}

export function card(item: MediaItem, row: string, land: boolean, w: number, hh: number, enterDelay: number, deferArt = false): HTMLElement {
  const art = h("div", { class: "pc-art" });
  const c = h("div", { class: `pcard${land ? " pc-land" : ""}${enterDelay >= 0 ? " pc-enter" : ""}`, "data-row": row, style: `width:${w}px;height:${hh}px${enterDelay >= 0 ? `;animation-delay:${enterDelay}ms` : ""}` },
    art, h("div", { class: "pc-scrim" }));
  // ask for the zoomed on-screen size, so the 1.1× card stays sharp
  const src = artUrl(cardArt(item, land), w * 1.1, hh * 1.1);
  if (item.type === "channel") { c.classList.add("pc-channel"); c.setAttribute("data-channel", item.seriesTitle || item.title); } // a logo: shown whole (styles/live.css)
  if (spoilerArt(item, land)) c.classList.add("pc-spoiler"); // Display → Blur unwatched episode images (styles.css)
  // loading: a shimmer on the card's base; no art / failed: a gradient (Android PosterCard
  // SkeletonBlock / FallbackArt); a row card adopts its art's real shape (see adoptAspect)
  if (src) c.classList.add("pc-loading");
  else noArt(c);
  if (src && deferArt) c.setAttribute("data-art", src);
  else if (src) revealArt(art, src, (img) => artSettled(c, img, land));
  // the top line (styles/browse.css): NEW / watched left; the source marks, then ♡ in the right corner
  const top = h("div", { class: "pc-top" });
  if (isNew(item)) top.appendChild(h("div", { class: "pc-new", text: "NEW" }));
  else if (cardLook().watchedBadges) { const b = watchedBadge(item); if (b) top.appendChild(b); }
  if (!fromRequests(item)) { const b = sourceBadges(item.kind, item.alsoOn ?? []); if (b) top.appendChild(b); }
  c.appendChild(top);
  c.appendChild(h("div", { class: "pc-text" }, h("b", { text: cardTitle(item) }), sub(item, land) ? h("span", { text: sub(item, land) }) : null));
  favoriteBadge(c, item);
  const p = progress(item);
  if (p > 0) c.appendChild(h("div", { class: "pc-clip" }, h("div", { class: "pc-bar" }, h("i", { style: `width:${(p * 100).toFixed(2)}%` }))));
  return c;
}

/**
 * Watched tick / unwatched count, top-left (Marks.WatchedBadge, 13 dp; styles/browse.css). Every
 * card() gets it unless Display → Watched badges is off. Null when there is nothing to badge.
 */
export function watchedBadge(item: MediaItem, on?: ServerKind[]): HTMLElement | null {
  if (!item.played && (item.unwatched ?? 0) > 0) {
    const n = item.unwatched as number;
    return h("div", { class: "pc-count", text: n > 99 ? "99+" : String(n) });
  }
  if (!item.played) return null;
  const b = h("div", { class: "pc-watched" });
  b.innerHTML = '<svg viewBox="0 0 26 26"><path d="M7 13.5L11.4 17.7L19.2 8.8"/></svg>';
  // under the tick: the marks of the servers it was watched on (Android WatchedBadge; one server: none)
  const kinds = serverMarks() ? (on && on.length ? on : watchedKinds(item)) : [];
  if (kinds.length) {
    b.classList.add("marks");
    if (kinds.length > 1) b.style.width = `${Math.max(26, 13 * kinds.length + 3 * (kinds.length - 1) + 10.4)}px`;
    b.appendChild(h("i", { class: "pc-wline" }));
    const row = h("span", { class: "pc-wmarks" });
    kinds.forEach((k) => row.appendChild(serverGlyph(k, "pc-wmark")));
    b.appendChild(row);
  }
  return b;
}

/** Where [item] is watched: its played copies' servers (alphabetical; Android WatchedAnywhere.watchedOn). */
export function watchedKinds(item: MediaItem): ServerKind[] {
  const copies = item.versions && item.versions.length ? item.versions : [item];
  const kinds = copies.filter((v) => v.played).map((v) => v.kind);
  if (item.played && kinds.indexOf(item.kind) < 0) kinds.push(item.kind);
  return kinds.filter((k, i) => kinds.indexOf(k) === i).sort();
}

/**
 * [c] shows what [fresh] (the same title, made with deferred artwork) shows: its tags, texts and
 * progress are replaced; its artwork, size, focus and place in the page stay.
 */
export function redrawCard(c: HTMLElement, fresh: HTMLElement): void {
  const art = c.querySelector(".pc-art");
  Array.prototype.slice.call(c.childNodes).forEach((n: Node) => { if (n !== art) c.removeChild(n); });
  Array.prototype.slice.call(fresh.childNodes).forEach((n: Node) => { if (!(n as HTMLElement).classList.contains("pc-art")) c.appendChild(n); });
}

/** [els] as [parent]'s children in this order; an element already in place isn't touched. */
export function placeInOrder(parent: HTMLElement, els: HTMLElement[]): void {
  els.forEach((e, i) => { if (parent.children[i] !== e) parent.insertBefore(e, parent.children[i] ?? null); });
}

/** No picture, or one that failed: the gradient; a channel's initials on it. */
function noArt(c: HTMLElement): void {
  c.classList.add("pc-fallback");
  const art = c.querySelector(".pc-art"), name = c.getAttribute("data-channel");
  if (art && name) art.appendChild(h("span", { class: "pc-initials", text: channelInitials(name) }));
}

/** The picture of a card made without [card] (episodes, extras, trailers): none or failed = the same gradient. */
export function cellArt(c: HTMLElement, src: string | undefined): void {
  if (src) revealArt(c.querySelector(".pc-art") as HTMLElement, src, (img) => { if (!img) noArt(c); });
  else noArt(c);
}

/** A card made with deferred artwork starts loading it. */
export function hydrateArt(c: HTMLElement): void {
  const src = c.getAttribute("data-art");
  if (!src) return;
  c.removeAttribute("data-art");
  const art = c.querySelector(".pc-art") as HTMLElement | null;
  if (art) revealArt(art, src, (img) => artSettled(c, img, c.classList.contains("pc-land")));
}

/**
 * A card's art arrived ([img]) or failed (null): the shimmer stops (failed: the gradient). A row
 * card (`data-adopt`) whose art is clearly another shape than the row's (> 15 % off) takes the
 * art's ratio (0.6 – 1.85), as Android PosterCard's onAspect: its width settles with the size
 * spring and the row hears a `pc-aspect` event (its scroll maths use the new width).
 */
function artSettled(c: HTMLElement, img: HTMLImageElement | null, land: boolean): void {
  c.classList.remove("pc-loading");
  if (!img) { noArt(c); return; }
  if (!c.hasAttribute("data-adopt") || c.classList.contains("pc-channel") || c.classList.contains("pc-spoiler") || !img.naturalWidth || !img.naturalHeight) return;
  const base = land ? 16 / 9 : 2 / 3;
  const a = img.naturalWidth / img.naturalHeight;
  if (Math.abs(a - base) / base <= 0.15) return;
  const hh = parseFloat(c.style.height) || 0;
  if (!hh) return;
  const w = Math.round(hh * Math.max(0.6, Math.min(1.85, a)) * 10) / 10;
  c.style.width = `${w}px`;
  const ev = document.createEvent("CustomEvent"); // (old TV browsers: initCustomEvent, not `new CustomEvent`)
  ev.initCustomEvent("pc-aspect", true, false, w);
  c.dispatchEvent(ev);
}

/** Source marks, alphabetical (Emby, Jellyfin, Plex), fanned like a stack when there are several. */
function sourceBadges(primary: ServerKind, others: ServerKind[]): HTMLElement | null {
  if (!serverMarks()) return null; // one server: no mark
  const kinds = others.concat(primary).filter((k, i, a) => a.indexOf(k) === i).sort();
  if (kinds.length === 1) return h("div", { class: "pc-badges" }, h("span", { class: "pc-badge single" }, serverGlyph(primary)));
  const wrap = h("div", { class: "pc-badges", style: `width:${(26 + 18.72 * (kinds.length - 1)).toFixed(1)}px` });
  kinds.forEach((k, i) => wrap.appendChild(h("span", { class: "pc-badge stacked", style: `left:${(18.72 * i).toFixed(1)}px` }, serverGlyph(k))));
  return wrap;
}

export function isNew(item: MediaItem, now = Date.now()): boolean {
  if (!item.addedAt || item.played || (item.positionMs ?? 0) > 0) return false;
  const age = now - item.addedAt;
  return age >= 0 && age <= NEW_WINDOW_MS;
}

/** Display → Card size (`?cards=` previews one: a size name or a factor). */
export function cardScale(app: App): number {
  const q = /[?&]cards=([a-z]+|[0-9.]+)/.exec(location.search);
  if (q && /^[0-9.]+$/.test(q[1])) return Number(q[1]) || 1;
  const size = q ? q[1] : app.store.settings().cardSize ?? "l";
  return CARD_SCALE[size] ?? 1;
}
