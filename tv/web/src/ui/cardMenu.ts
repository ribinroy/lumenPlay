/**
 * The card long-press menu (components/CardMenu.kt, LumenTV's CardMenu) at 2× the dp canvas: a
 * dim scrim over the whole screen (the header too) and a 600 px dark-glass sheet in the middle
 * — the card's source badge, title and long subtitle, then one row per option. Disabled options
 * are greyed and skipped by focus. Appears with a
 * 180 ms fade + 0.96 → 1 zoom; Back closes it at once, as on Android.
 *
 * Rows are `data-row` elements on the menu's own Focus engine (focus trapped, Up / Down only),
 * so the remote and the Magic Remote both work. [menuOptions] — which entries a card gets — is
 * pure and unit-tested.
 */
import { serverMarks } from "../serverMarks";
import type { App } from "../app";
import { onAServer } from "../library";
import { isInProgress } from "../policies";
import { asWatched, type MediaItem } from "../model";
import type { Action } from "../platform";
import { cardTitle, sub } from "../screens/titleText";
import { setWatched } from "../watched";
import type { MatchAction } from "../api/match";
import { matchTargets } from "../matchPlan";
import { canMatchTitle, primeMatchCaps } from "../identify";
import { matchSheet } from "./identifySheet";
import { deletable } from "../deletePlan";
import { canDeleteTitle, primeDeleteCaps } from "../mediaDelete";
import { deleteSheet } from "./deleteSheet";
import type { Sheet } from "./sheet";
import { fromRequests } from "../requests/rules";
import { h, serverGlyph } from "./dom";
import { canFavorite, isFavorite } from "../favoritesStore";
import { FAV_ADD, FAV_REMOVE, favoritable } from "../favorites";
import { toggleFromUi } from "./favoriteUi";
import { Focus, showFocused } from "./focus";

/** One option of the menu (MenuOption). Disabled options are shown greyed and skipped by focus. */
export interface MenuOption { id: MenuId; label: string; hint?: string; enabled: boolean }

export type MenuId = "resume" | "play" | "start" | "version" | "details" | "open" | "watched" | "unwatched" | "fav-add" | "fav-remove" | MatchAction | "delete" | "delete-season";

/**
 * Where the card is: "home" (Home rails: everything plays, a show its next episode), "grid"
 * (Movies / Shows grids, Search results: only movies and episodes play), "episodes" (the episode
 * cards on Details: no "Details" entry — that is the page you are on).
 */
export type MenuPlace = "home" | "grid" | "episodes";

/**
 * The menu's entries (HomeScreen.kt / BrowseScreen.kt `menuFor`):
 * - Resume (in progress, not watched) or Play; Play from start when resumable;
 * - Choose version… on Details' episode cards, when the episode has several files;
 * - Details;
 * - Mark as watched / Mark as unwatched (Plex scrobble / unscrobble, Jellyfin / Emby PlayedItems),
 *   written to every server that has the title (watched.ts).
 * - [fav] (movies and shows on a server while favorites are on; true = already a favorite): Add to
 *   favorites / Remove from favorites, right after Mark as watched (favoritesStore.ts);
 * - [match] (movies and shows the user may change on a server — Jellyfin / Emby admin, Plex
 *   owner; an episode card acts on its show): Identify…, Refresh metadata, Unmatch (every server
 *   that has the title; not on Details' episode cards).
 * - [del] (admins only: a server with a copy lets the user delete there): Delete… last — movies,
 *   shows, seasons and episodes, Details' episode cards included (that episode).
 * On Home, collections and Watchlist titles that aren't on a server have nothing to play or
 * mark: they get "Open" only.
 */
export function menuOptions(item: MediaItem, place: MenuPlace, match = false, del = false, fav: boolean | null = null, versions = false): MenuOption[] {
  if ((place === "home" && !onAServer(item)) || fromRequests(item)) return [{ id: "open", label: "Open", enabled: true }];
  const resumable = isInProgress(item);
  const playable = place === "home" || item.type === "movie" || item.type === "episode";
  const out: MenuOption[] = [];
  if (playable) {
    out.push(resumable ? { id: "resume", label: "Resume", enabled: true } : { id: "play", label: "Play", enabled: true });
    if (resumable) out.push({ id: "start", label: "Play from start", enabled: true });
  }
  if (place === "episodes" && versions) out.push({ id: "version", label: "Choose version…", enabled: true });
  if (place !== "episodes") out.push({ id: "details", label: "Details", enabled: true });
  if (item.type === "movie" || item.type === "episode" || item.type === "show") {
    out.push(isWatched(item) ? { id: "unwatched", label: "Mark as unwatched", enabled: true } : { id: "watched", label: "Mark as watched", enabled: true });
  }
  if (fav !== null && place !== "episodes" && favoritable(item.type)) out.push(fav ? { id: "fav-remove", label: FAV_REMOVE, enabled: true } : { id: "fav-add", label: FAV_ADD, enabled: true });
  if (match && place !== "episodes" && matchTargets([item]).length > 0) out.push(...MATCH_OPTIONS);
  if (del && deletable(item.type)) out.push(DELETE_OPTION);
  return out;
}

/** The More menu on Details / the end of the card menu: Identify…, Refresh metadata, Unmatch. */
export const MATCH_OPTIONS: MenuOption[] = [
  { id: "identify", label: "Identify…", enabled: true },
  { id: "refresh", label: "Refresh metadata", enabled: true },
  { id: "unmatch", label: "Unmatch", enabled: true },
];

/** Delete… (the pick-servers sheet; nothing goes without the held confirm). */
export const DELETE_OPTION: MenuOption = { id: "delete", label: "Delete…", enabled: true };

const isMatchId = (id: MenuId): id is MatchAction => id === "identify" || id === "refresh" || id === "unmatch";

/** Watched, for the menu: played, or a show with no episodes left. */
export function isWatched(item: MediaItem): boolean {
  return !!item.played || (item.type === "show" && item.unwatched === 0);
}

export interface CardMenu {
  el: HTMLElement;
  /** Remote action while the menu is up (always handled: focus is trapped). */
  action(a: Action, repeat: boolean): boolean;
  close(): void;
}

/** Open the menu over [host] (the screen's element). [onPick] runs after it closes. */
export function cardMenu(host: HTMLElement, item: MediaItem, options: MenuOption[], onPick: (id: MenuId) => void, onDismiss: () => void): CardMenu {
  const rows: HTMLElement[] = [];
  const ids = new Map<HTMLElement, MenuId>();
  const head = h("div", { class: "cmenu-head" },
    serverMarks() && !fromRequests(item) ? h("span", { class: "cmenu-badge" }, serverGlyph(item.kind, "cmenu-glyph")) : null,
    h("div", { class: "cmenu-titles" },
      h("b", { text: cardTitle(item) }),
      sub(item, true) ? h("span", { text: sub(item, true) }) : null));
  const panel = h("div", { class: "cmenu" }, head);
  options.forEach((o, i) => {
    const r = h("div", { class: `cmenu-row${o.enabled ? "" : " off"}`, "data-row": `m${i}` },
      h("span", { class: "cmenu-label", text: o.label }),
      o.hint ? h("span", { class: "cmenu-hint", text: `  ·  ${o.hint}` }) : null);
    if (!o.enabled) r.setAttribute("data-disabled", "");
    ids.set(r, o.id);
    rows.push(r);
    panel.appendChild(r);
  });
  const el = h("div", { class: "sheet-layer cmenu-layer" }, h("div", { class: "cmenu-scrim" }), panel);
  const focus = new Focus(panel);
  let closed = false;
  const close = () => {
    if (closed) return;
    closed = true;
    if (el.parentNode) el.parentNode.removeChild(el);
  };
  host.appendChild(el);
  const first = rows.filter((r) => !r.hasAttribute("data-disabled"))[0];
  if (first) focus.set(first);
  void el.offsetWidth;
  el.classList.add("in");
  return {
    el,
    action(a, repeat) {
      if (closed) return false;
      if (a === "back") { if (!repeat) { close(); onDismiss(); } return true; }
      if (a === "up" || a === "down") { focus.move(a); return true; }
      if (a === "ok" && !repeat) {
        const f = focus.element;
        const id = f ? ids.get(f) : undefined;
        if (id && f && !f.hasAttribute("data-disabled")) { close(); onPick(id); }
      }
      return true;
    },
    close,
  };
}

export interface CardMenuOpts {
  app: App;
  /** The screen's element (the menu covers it; pointer clicks inside it reach the screen). */
  host: HTMLElement;
  item: MediaItem;
  place: MenuPlace;
  /** The card it was opened from: unfocused while the menu is up (its zoom settles), as on Android. */
  card: HTMLElement | null;
  /** Play [target] from [startMs] (a show: the screen picks the episode). */
  play(target: MediaItem, startMs: number): void;
  details?(): void;
  /** The episode has several files: choose one (after the menu closed). */
  versions?(): void;
  /** What Delete… deletes when it isn't [item] itself (an episode's chosen file). */
  deletes?: MediaItem;
  /** The server took the new watched state: refresh the rows / card showing [updated]. */
  changed(updated: MediaItem): void;
  /** The menu is gone (picked or dismissed). */
  closed(): void;
  /** A short notice (a write that failed). */
  say?(text: string): void;
  /** Identify / Refresh metadata / Unmatch changed the title on a server: reload (default: [changed] with the item). */
  matched?(): void;
  /** Delete removed [gone] from the servers: drop them (default: [matched], else [changed]). */
  deleted?(gone: MediaItem[]): void;
}

/** Open the card menu with its entries and actions wired (Home, grids, Search, Details episodes). */
export function openCardMenu(o: CardMenuOpts): CardMenu {
  const item = o.item;
  if (o.card) o.card.classList.remove("focused");
  void primeMatchCaps(o.app); // first use: the entries appear from the next menu on
  void primeDeleteCaps(o.app);
  const restore = () => { if (o.card && o.card.isConnected) showFocused(o.card); o.closed(); };
  let sheet: Sheet | null = null;
  const fav = o.place !== "episodes" && canFavorite(o.app, item) ? isFavorite(item) : null;
  const menu = cardMenu(o.host, item, menuOptions(item, o.place, canMatchTitle(o.app, item), canDeleteTitle(item), fav, !!o.versions), (id) => {
    if (id === "delete") {
      sheet = deleteSheet(o.app, o.host, o.deletes ?? item, (gone) => {
        sheet = null;
        restore();
        if (gone.length) { if (o.deleted) o.deleted(gone); else if (o.matched) o.matched(); else o.changed(item); }
      });
      return;
    }
    if (isMatchId(id)) {
      // the menu stays "open" for the screen until the sheet closes: keys go to the sheet
      sheet = matchSheet(o.app, o.host, item, id, (changed) => {
        sheet = null;
        restore();
        if (changed) { if (o.matched) o.matched(); else o.changed(item); }
      });
      return;
    }
    restore();
    if (id === "resume") o.play(item, item.positionMs ?? 0);
    else if (id === "play" || id === "start") o.play({ ...item, positionMs: 0 }, 0);
    else if (id === "version") { if (o.versions) o.versions(); }
    else if (id === "details" || id === "open") { if (o.details) o.details(); }
    else if (id === "fav-add" || id === "fav-remove") void toggleFromUi(o.app, item, o.host); // the badges follow the book
    else if (id === "watched" || id === "unwatched") {
      const played = id === "watched";
      void setWatched(o.app, item, played).then((ok) => {
        if (ok) o.changed(asWatched(item, played));
        else if (o.say) o.say("Couldn't update the server. Try again.");
      });
    }
  }, restore);
  return layered(menu, () => sheet);
}

/** The menu, then (once an entry opened it) the sheet: keys go to whichever is up. */
function layered(menu: CardMenu, sheet: () => Sheet | null): CardMenu {
  return {
    el: menu.el,
    // the held OK that picked the entry keeps repeating: swallowed, never a press in the sheet
    action: (a, repeat) => { const s = sheet(); return s ? (repeat && a === "ok" ? true : s.action(a)) : menu.action(a, repeat); },
    close: () => { menu.close(); const s = sheet(); if (s) s.close(); },
  };
}

export interface MatchMenuOpts {
  app: App;
  host: HTMLElement;
  /** The merged title (every copy in `versions`). */
  item: MediaItem;
  /** Everything closed (menu and sheet). */
  closed(): void;
  /** A server took the action: reload the title. */
  matched(): void;
  /** Offer Identify / Refresh / Unmatch (default true). */
  match?: boolean;
  /** Delete entries: "Delete show…" ([id] "delete") / "Delete Season 2…" ("delete-season") and what each deletes. */
  deletes?: Array<{ id: "delete" | "delete-season"; label: string; item: MediaItem }>;
  /** Delete removed [gone] from the servers. */
  deleted?(gone: MediaItem[]): void;
}

/** Details' "⋯ More": the match entries (+ Delete…) in the card menu's look, then their sheet. */
export function openMatchMenu(o: MatchMenuOpts): CardMenu {
  let sheet: Sheet | null = null;
  const dels = o.deletes ?? [];
  const options = (o.match === false ? [] : MATCH_OPTIONS).concat(dels.map((d): MenuOption => ({ id: d.id, label: d.label, enabled: true })));
  const menu = cardMenu(o.host, o.item, options, (id) => {
    const d = dels.filter((x) => x.id === id)[0];
    if (d) {
      sheet = deleteSheet(o.app, o.host, d.item, (gone) => { sheet = null; o.closed(); if (gone.length && o.deleted) o.deleted(gone); });
      return;
    }
    if (!isMatchId(id)) { o.closed(); return; }
    sheet = matchSheet(o.app, o.host, o.item, id, (changed) => { sheet = null; o.closed(); if (changed) o.matched(); });
  }, () => o.closed());
  return layered(menu, () => sheet);
}
