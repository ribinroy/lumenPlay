/**
 * What songs and covers do wherever they are shown (the music pages, Search): open, play, the ⋯
 * menu, the heart, and the mark on what is playing.
 */
import type { App } from "../app";
import type { Action } from "../platform";
import { h } from "../ui/dom";
import { holdOk } from "../ui/hold";
import { optionSheet, type OptionSheet } from "../ui/optionSheet";
import { canHeart, heartBadge, heartWord, paintHearts, toggleHeart } from "./hearts";
import { refKey, type Album, type MusicItem, type Track } from "./model";
import { albumPage, artistPage, openItem, playItem, tracksOf } from "./open";
import { isTrack, setGlyph, tile, type Entrance } from "./parts";
import { music } from "./store";

export type MenuRow = [string, () => void];
/** What a focusable thing does. */
export interface Act { ok(): void; play?(): void; heart?(): void; menu?(): MenuRow[]; title?: string }

export interface Acts {
  act(el: HTMLElement, a: Act): HTMLElement;
  /** An album, artist or playlist as a cover with its actions. */
  item(m: MusicItem, row: string, o?: Entrance): HTMLElement;
  onTrackRow(el: HTMLElement, t: Track): void;
  menuFor(t: Track): MenuRow[];
  /** "Add to favorites" for a menu; nothing where hearts are off. */
  heartRow(m: MusicItem | Track): MenuRow[];
  heart(m: MusicItem | Track): void;
  /** Mark the playing song / album and the hearts in everything shown. */
  mark(): void;
  note(text: string): void;
  openMenu(f: HTMLElement): boolean;
  readonly menu: { action(a: Action): boolean } | null;
  /** A click on a button inside a row or a cover; false = it wasn't one. */
  click(target: Element, focus: (f: HTMLElement) => void): boolean;
  /** OK on [f] (held: its menu); [still]: it has the focus yet when the key comes up. */
  ok(f: HTMLElement, repeat: boolean, still: () => boolean): void;
  get(f: HTMLElement): Act | undefined;
  destroy(): void;
}

/** [host]: the screen; [root]: where its songs and covers are; [opened]: told before something opens or plays. */
export function makeActs(app: App, host: HTMLElement, root: HTMLElement, opened: () => void = () => undefined): Acts {
  const p = music(app).player;
  const toast = h("div", { class: "mu-toast" });
  host.appendChild(toast);
  const acts = new WeakMap<HTMLElement, Act>();
  const trackRows: Array<[HTMLElement, Track]> = [];
  let alive = true;
  let menu: OptionSheet | null = null;
  let toastTimer: ReturnType<typeof setTimeout> | undefined;

  const note = (text: string): void => {
    if (!alive) return;
    toast.textContent = text;
    toast.classList.add("in");
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(() => toast.classList.remove("in"), 2600);
  };
  const start = (x: MusicItem, shuffle = false): void => {
    opened();
    void playItem(app, x, shuffle).then((ok) => { if (!ok) note(x.type === "playlist" ? "This playlist is empty" : "Couldn't play this. Is the server on?"); });
  };
  const queueAll = (x: MusicItem, next: boolean): void => { void tracksOf(app, x).then((l) => { p.add(l, next); note(next ? "Plays next" : "Added to the queue"); }, () => note("Couldn't read the songs")); };
  const playingIs = (ref: string): boolean => {
    const t = p.track;
    return !!t && [t.albumRef, t.artistRef].some((r) => !!r && (` ${ref} `).indexOf(` ${refKey(r)} `) >= 0);
  };

  const me: Acts = {
    note,
    get menu() { return menu; },
    get: (f) => acts.get(f),
    act(f, a) { acts.set(f, a); return f; },
    heart(m) { void toggleHeart(app, m).then((say) => { if (say) note(say); }); },
    heartRow: (m) => (canHeart(app, m) ? [[heartWord(app, m), () => me.heart(m)]] : []),
    item(x, row, o) {
      const t = tile(x, row, o);
      if (x.type !== "playlist") (t.querySelector(".mu-face") || t.querySelector(".mu-cover") as Element).appendChild(heartBadge(app, x));
      // the cover that is playing pauses and goes on; any other starts
      const play = (): void => { if (x.type === "album" && playingIs(x.refs.map(refKey).join(" "))) p.toggle(); else start(x); };
      acts.set(t, {
        title: x.title, ok: () => { opened(); openItem(app, x); }, play,
        menu: () => [
          ["Play", () => start(x)], ["Shuffle", () => start(x, true)],
          ...(x.type === "artist" ? [] : [["Play next", () => queueAll(x, true)], ["Add to queue", () => queueAll(x, false)]] as MenuRow[]),
          ...me.heartRow(x),
          ...(x.type === "album" && x.artistRef ? [["Go to artist", () => { opened(); artistPage(app, (x as Album).artistRef as never); }]] as MenuRow[] : []),
        ],
      });
      return t;
    },
    onTrackRow(f, t) { trackRows.push([f, t]); },
    menuFor(t) {
      const rows: MenuRow[] = [["Play next", () => { p.add([t], true); note("Plays next"); }], ["Add to queue", () => { p.add([t], false); note("Added to the queue"); }]];
      rows.push(...me.heartRow(t));
      if (t.albumRef) rows.push(["Go to album", () => { opened(); albumPage(app, t.albumRef as never); }]);
      if (t.artistRef) rows.push(["Go to artist", () => { opened(); artistPage(app, t.artistRef as never); }]);
      return rows;
    },
    mark() {
      const t = p.track;
      for (let i = trackRows.length - 1; i >= 0; i--) {
        if (!root.contains(trackRows[i][0])) { trackRows.splice(i, 1); continue; }
        trackRows[i][0].classList.toggle("now", isTrack(t, trackRows[i][1]));
      }
      const all = root.querySelectorAll("[data-ref]");
      for (let i = 0; i < all.length; i++) {
        const now = !all[i].classList.contains("artist") && playingIs(all[i].getAttribute("data-ref") || "");
        all[i].classList.toggle("now", now);
        const b = all[i].querySelector(".mu-play") as HTMLElement | null;
        if (b) setGlyph(b, now && p.on ? "pause" : "play");
      }
      paintHearts(host);
    },
    openMenu(f) {
      const a = acts.get(f);
      const rows = a && a.menu ? a.menu() : null;
      if (!a || !rows || menu) return false;
      menu = optionSheet(host, a.title || "", rows.map((r) => r[0]), 0, (i) => { menu = null; rows[i][1](); }, () => { menu = null; });
      menu.el.classList.add("mu-menu");
      return true;
    },
    click(target, focus) {
      const b = target.closest("[data-play], [data-more], [data-heart]");
      const f = b && b.closest("[data-row]") as HTMLElement | null;
      const a = f && acts.get(f);
      if (!b || !f || !a) return false;
      const isHeart = b.hasAttribute("data-heart");
      if (isHeart && !a.heart) return false; // the badge on a cover is no button
      focus(f);
      if (isHeart) (a.heart as () => void)(); else if (b.hasAttribute("data-more")) me.openMenu(f); else if (a.play) a.play();
      return true;
    },
    ok(f, repeat, still) {
      const a = acts.get(f);
      if (!a) return;
      if (a.menu) holdOk.press(() => { if (still() && !menu) a.ok(); }, () => { me.openMenu(f); }, repeat); else if (!repeat) a.ok();
    },
    destroy() { alive = false; if (toastTimer) clearTimeout(toastTimer); unlisten(); },
  };
  const unlisten = p.listen((e) => { if (alive && host.isConnected && (e === "track" || e === "state")) me.mark(); });
  return me;
}
