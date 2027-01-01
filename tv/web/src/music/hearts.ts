/**
 * The heart on songs, albums and artists: where it is kept, the button, the badge on covers.
 * Jellyfin / Emby: the server's favorites. Plex has none for music: what is only there gets no heart, and
 * what is on both keeps it on the other server alone. Only servers whose Settings → Servers "Use
 * favorites" is on take part, as with films and shows.
 */
import { showTip } from "../ui/navTip";
import type { App } from "../app";
import { FAV_ADD, FAV_REMOVE } from "../favorites";
import { favoriteServers } from "../favoritesStore";
import { KIND_LABEL } from "../model";
import { h } from "../ui/dom";
import { heartSvg } from "../ui/favoriteUi";
import { change, hearted, onHearts } from "./heartBook";
import type { Album, Artist, MusicItem, MusicRef, Track } from "./model";
import type { MusicSource } from "./source";
import { music } from "./store";

export type Heartable = Track | Album | Artist;
export const heartable = (m: MusicItem | Track): m is Heartable => m.type !== "playlist";

type Keeps = MusicSource & Required<Pick<MusicSource, "favorites" | "setFavorite">>;
const keeps = (s: MusicSource | null | undefined): s is Keeps => !!s && !!s.favorites && !!s.setFavorite;
/** The copies of [m] whose server takes part. */
function kept(app: App, m: MusicItem | Track): MusicRef[] {
  if (!heartable(m)) return [];
  const on = favoriteServers(app);
  return m.refs.filter((r) => on.indexOf(`${r.kind}:${r.serverId}`) >= 0 && keeps(music(app).source(r)));
}
/** The servers favorites are read from. */
export function heartSources(app: App): Keeps[] {
  const on = favoriteServers(app);
  return music(app).sources.filter(keeps).filter((s) => on.indexOf(`${s.kind}:${s.serverId}`) >= 0);
}
export const canHeart = (app: App, m: MusicItem | Track): boolean => kept(app, m).length > 0;
export const isHearted = (app: App, m: MusicItem | Track): boolean => kept(app, m).some(hearted);
export const heartWord = (app: App, m: MusicItem | Track): string => (isHearted(app, m) ? FAV_REMOVE : FAV_ADD);

/** Turn [m]'s heart over, on every server that has it. Resolves with what to tell the user, if anything. */
export async function toggleHeart(app: App, m: MusicItem | Track): Promise<string | null> {
  const refs = kept(app, m);
  if (!refs.length) return null;
  const on = !refs.some(hearted);
  const to = on ? refs : refs.filter(hearted);
  // (the sources now: a change waiting for the one before it is still this user's)
  const done = await Promise.all(to.map((r) => { const s = music(app).source(r) as Keeps; return change(r, on, () => s.setFavorite(r, on)); }));
  const failed = to.filter((_, i) => !done[i]).map((r) => KIND_LABEL[r.kind]);
  if (failed.length) return `Couldn't update your favorites on ${failed.filter((k, i) => failed.indexOf(k) === i).sort().join(" and ")}. Try again.`;
  return null;
}

// ── on screen ──

export const NO_PLEX = "Plex has no favorites for music";
export const HEARTS_OFF = "Favorites are turned off in Settings";
const marks = new WeakMap<Element, { app: App; of(): MusicItem | Track | null }>();
let watching = false;
function paint(el: Element): void {
  const m = marks.get(el);
  if (!m) return;
  const x = m.of(), can = !!x && canHeart(m.app, x), on = can && isHearted(m.app, x as Track);
  el.classList.toggle("off", !can);
  const stays = el.classList.contains("mu-btn") || el.classList.contains("mu-love") && !!x && heartable(x);
  el.classList.toggle("why", stays && !can);
  if (stays) { // a button keeps its place: faint, and it says why
    if (can) el.removeAttribute("aria-disabled"); else el.setAttribute("aria-disabled", "true");
    el.setAttribute("aria-label", !x || can ? (on ? FAV_REMOVE : FAV_ADD) : x.refs.every((r) => r.kind === "plex") ? NO_PLEX : HEARTS_OFF);
  }
  if (el.hasAttribute("data-row")) { if (can) el.removeAttribute("data-disabled"); else el.setAttribute("data-disabled", ""); } // the arrows pass it by
  if (el.getAttribute("data-heart") === (on ? "1" : "0")) return;
  el.setAttribute("data-heart", on ? "1" : "0");
  if (can || !stays) el.setAttribute("aria-label", on ? FAV_REMOVE : FAV_ADD);
  const svg = el.querySelector("svg");
  if (svg) svg.innerHTML = heartSvg(on);
  const word = el.querySelector("span");
  if (word) word.textContent = on ? "Favorited" : "Favorite";
}
/** Every heart under [root] as the book has it. */
export function paintHearts(root: ParentNode): void {
  const all = root.querySelectorAll("[data-heart]");
  for (let i = 0; i < all.length; i++) paint(all[i]);
}
/** [el] becomes the heart of what [of] gives now; [word]: with "Favorite" beside it. */
export function heart(app: App, el: HTMLElement, of: () => MusicItem | Track | null, word = false): HTMLElement {
  if (!watching) { watching = true; onHearts(() => paintHearts(document)); }
  el.innerHTML = `<svg class="mu-i" viewBox="0 0 24 24"></svg>${word ? "<span></span>" : ""}`;
  el.setAttribute("data-heart", "");
  marks.set(el, { app, of });
  if (el.classList.contains("mu-btn") || el.classList.contains("mu-love")) { // the mouse is told why it is faint
    el.addEventListener("pointerenter", (e) => { if (e.pointerType === "mouse" && el.classList.contains("why")) showTip(el); });
    el.addEventListener("pointerleave", () => showTip(null));
  }
  paint(el);
  return el;
}
/** The small badge on a cover, there only while it is a favorite (the film cards' own). */
export const heartBadge = (app: App, m: MusicItem): HTMLElement => heart(app, h("div", { class: "pc-fav mu-fav" }), () => m);
