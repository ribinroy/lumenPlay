/**
 * The heart on songs, albums and artists: where it is kept, the button, the badge on covers.
 * Jellyfin / Emby: the server's favorites. Plex has none for music, so there it is the rating its own
 * music app shows: a heart = 5 stars (docs in plex.ts). Only servers whose Settings → Servers "Use
 * favorites" is on take part, as with films and shows.
 */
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

/** The copies of [m] whose server takes part. */
function kept(app: App, m: MusicItem | Track): MusicRef[] {
  if (!heartable(m)) return [];
  const on = favoriteServers(app);
  return m.refs.filter((r) => on.indexOf(`${r.kind}:${r.serverId}`) >= 0 && !!music(app).source(r));
}
/** The servers favorites are read from. */
export function heartSources(app: App): MusicSource[] {
  const on = favoriteServers(app);
  return music(app).sources.filter((s) => on.indexOf(`${s.kind}:${s.serverId}`) >= 0);
}
export const canHeart = (app: App, m: MusicItem | Track): boolean => kept(app, m).length > 0;
export const isHearted = (app: App, m: MusicItem | Track): boolean => kept(app, m).some(hearted);
export const heartWord = (app: App, m: MusicItem | Track): string => (isHearted(app, m) ? FAV_REMOVE : FAV_ADD);

let saidPlex = false;
/** Turn [m]'s heart over, on every server that has it. Resolves with what to tell the user, if anything. */
export async function toggleHeart(app: App, m: MusicItem | Track): Promise<string | null> {
  const refs = kept(app, m);
  if (!refs.length) return null;
  const on = !refs.some(hearted);
  // off: only where it is one, so a copy's own star rating is never touched
  const to = on ? refs : refs.filter(hearted);
  const done = await Promise.all(to.map((r) => change(r, on, () => (music(app).source(r) as MusicSource).setFavorite(r, on))));
  const failed = to.filter((_, i) => !done[i]).map((r) => KIND_LABEL[r.kind]);
  if (failed.length) return `Couldn't update your favorites on ${failed.filter((k, i) => failed.indexOf(k) === i).sort().join(" and ")}. Try again.`;
  if (on && !saidPlex && to.some((r) => r.kind === "plex")) { saidPlex = true; return "Saved as 5 stars on Plex"; }
  return null;
}

// ── on screen ──

const marks = new WeakMap<Element, { app: App; of(): MusicItem | Track | null }>();
let watching = false;
function paint(el: Element): void {
  const m = marks.get(el);
  if (!m) return;
  const x = m.of(), can = !!x && canHeart(m.app, x), on = can && isHearted(m.app, x as Track);
  el.classList.toggle("off", !can);
  if (el.getAttribute("data-heart") === (on ? "1" : "0")) return;
  el.setAttribute("data-heart", on ? "1" : "0");
  el.setAttribute("aria-label", on ? FAV_REMOVE : FAV_ADD);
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
  paint(el);
  return el;
}
/** The small badge on a cover, there only while it is a favorite (the film cards' own). */
export const heartBadge = (app: App, m: MusicItem): HTMLElement => heart(app, h("div", { class: "pc-fav mu-fav" }), () => m);
