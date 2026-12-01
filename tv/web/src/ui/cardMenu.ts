/**
 * The card long-press menu (components/CardMenu.kt, LumenTV's CardMenu) at 2× the dp canvas: a
 * dim scrim over the whole screen (the header too) and a 600 px dark-glass sheet in the middle
 * — the card's source badge, title and long subtitle, then one row per option. Disabled options
 * are greyed and skipped by focus ("Mark as watched · Plex is read-only"). Appears with a
 * 180 ms fade + 0.96 → 1 zoom; Back closes it at once, as on Android.
 *
 * Rows are `data-row` elements on the menu's own Focus engine (focus trapped, Up / Down only),
 * so the remote and the Magic Remote both work. [menuOptions] — which entries a card gets — is
 * pure and unit-tested.
 */
import type { App } from "../app";
import { onAServer } from "../library";
import { asWatched, type MediaItem } from "../model";
import type { Action } from "../platform";
import { cardTitle, sub } from "../screens/home";
import { canWrite, setWatched } from "../watched";
import { h, serverGlyph } from "./dom";
import { Focus, showFocused } from "./focus";

/** One option of the menu (MenuOption). Disabled options are shown greyed and skipped by focus. */
export interface MenuOption { id: MenuId; label: string; hint?: string; enabled: boolean }

export type MenuId = "resume" | "play" | "start" | "details" | "open" | "watched" | "unwatched" | "readonly";

/**
 * Where the card is: "home" (Home rails: everything plays, a show its next episode), "grid"
 * (Movies / Shows grids, Search results: only movies and episodes play), "episodes" (the episode
 * cards on Details: no "Details" entry — that is the page you are on).
 */
export type MenuPlace = "home" | "grid" | "episodes";

/**
 * The menu's entries (HomeScreen.kt / BrowseScreen.kt `menuFor`):
 * - Resume (in progress, not watched) or Play; Play from start when resumable;
 * - Details;
 * - Plex: "Mark as watched · Plex is read-only", disabled;
 * - Jellyfin / Emby: Mark as watched / Mark as unwatched (POST / DELETE PlayedItems).
 * On Home, collections and Watchlist titles that aren't on a server have nothing to play or
 * mark: they get "Open" only.
 */
export function menuOptions(item: MediaItem, place: MenuPlace): MenuOption[] {
  if (place === "home" && !onAServer(item)) return [{ id: "open", label: "Open", enabled: true }];
  const resumable = (item.positionMs ?? 0) > 0 && !item.played;
  const playable = place === "home" || item.type === "movie" || item.type === "episode";
  const out: MenuOption[] = [];
  if (playable) {
    out.push(resumable ? { id: "resume", label: "Resume", enabled: true } : { id: "play", label: "Play", enabled: true });
    if (resumable) out.push({ id: "start", label: "Play from start", enabled: true });
  }
  if (place !== "episodes") out.push({ id: "details", label: "Details", enabled: true });
  if (!canWrite(item.kind)) out.push({ id: "readonly", label: "Mark as watched", hint: "Plex is read-only", enabled: false });
  else if (item.type === "movie" || item.type === "episode" || item.type === "show") {
    out.push(isWatched(item) ? { id: "unwatched", label: "Mark as unwatched", enabled: true } : { id: "watched", label: "Mark as watched", enabled: true });
  }
  return out;
}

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
    h("span", { class: "cmenu-badge" }, serverGlyph(item.kind, "cmenu-glyph")),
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
  /** The server took the new watched state: refresh the rows / card showing [updated]. */
  changed(updated: MediaItem): void;
  /** The menu is gone (picked or dismissed). */
  closed(): void;
  /** A short notice (a write that failed). */
  say?(text: string): void;
}

/** Open the card menu with its entries and actions wired (Home, grids, Search, Details episodes). */
export function openCardMenu(o: CardMenuOpts): CardMenu {
  const item = o.item;
  if (o.card) o.card.classList.remove("focused");
  const restore = () => { if (o.card && o.card.isConnected) showFocused(o.card); o.closed(); };
  return cardMenu(o.host, item, menuOptions(item, o.place), (id) => {
    restore();
    if (id === "resume") o.play(item, item.positionMs ?? 0);
    else if (id === "play" || id === "start") o.play({ ...item, positionMs: 0 }, 0);
    else if (id === "details" || id === "open") { if (o.details) o.details(); }
    else if (id === "watched" || id === "unwatched") {
      const played = id === "watched";
      void setWatched(o.app, item, played).then((ok) => {
        if (ok) o.changed(asWatched(item, played));
        else if (o.say) o.say("Couldn't update the server. Try again.");
      });
    }
  }, restore);
}
