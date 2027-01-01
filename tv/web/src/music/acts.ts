/**
 * What songs and covers do wherever they are shown (the music pages, Search): open, play, the ⋯
 * menu, the heart, and the mark on what is playing.
 */
import { showPlaying } from "../ui/playPause";
import type { App } from "../app";
import type { Action } from "../platform";
import { h } from "../ui/dom";
import { holdOk } from "../ui/hold";
import { LETTERS } from "../libraryFilters";
import { chipSheet } from "../ui/chipSheet";
import { optionSheet, type OptionSheet } from "../ui/optionSheet";
import { canHeart, heartBadge, heartWord, paintHearts, toggleHeart } from "./hearts";
import { type Album, type MusicItem, type Track } from "./model";
import { albumPage, artistPage, openItem, playItem, tracksOf } from "./open";
import { isTrack, tile, toggleIcon, type Entrance } from "./parts";
import { music } from "./store";

export type MenuRow = [string, () => void];
/** What a focusable thing does. */
export interface Act { ok(): void; play?(): void; heart?(): void; menu?(): MenuRow[]; title?: string }

export interface Acts {
  act(el: HTMLElement, a: Act): HTMLElement;
  /** An album, artist or playlist as a cover with its actions. */
  item(m: MusicItem, row: string, o?: Entrance): HTMLElement;
  /** The big Play button: pause while what it starts ([now]) plays, and on with it from there. */
  start(row: string, now: () => boolean, play: () => void): HTMLElement;
  /** [rest]: don't look for its copies on other servers yet (a list that rushes by). */
  onTrackRow(el: HTMLElement, t: Track, rest?: boolean): void;
  /** A sheet to choose from, over the page. */
  ask(title: string, options: string[], selected: number, pick: (i: number) => void): void;
  /** The letters to jump to, as on the library pages; "" = the start. */
  askLetter(now: string, pick: (letter: string) => void): void;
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

/** "Play" and "Pause" lie on each other, so the button keeps its width. */
function goButton(row: string, playing: boolean): HTMLElement {
  const b = h("div", { class: "lumen-btn mu-go", "data-row": row, role: "button" }, toggleIcon(playing), h("span", { class: "mu-word", "aria-hidden": "true" }, h("b", { text: "Play" }), h("b", { text: "Pause" })));
  goShows(b, playing);
  return b;
}
function goShows(b: HTMLElement, playing: boolean): void {
  showPlaying(b.firstChild as HTMLElement, playing);
  b.classList.toggle("on", playing);
  b.setAttribute("aria-label", playing ? "Pause" : "Play");
}

/** [host]: the screen; [root]: where its songs and covers are; [opened]: told before something opens or plays. */
export function makeActs(app: App, host: HTMLElement, root: HTMLElement, opened: () => void = () => undefined): Acts {
  const p = music(app).player;
  const toast = h("div", { class: "mu-toast" });
  host.appendChild(toast);
  const acts = new WeakMap<HTMLElement, Act>();
  const trackRows: Array<[HTMLElement, Track]> = [];
  const covers: Array<[HTMLElement, MusicItem]> = [];
  const starts: Array<[HTMLElement, () => boolean]> = [];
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

  const me: Acts = {
    note,
    get menu() { return menu; },
    get: (f) => acts.get(f),
    act(f, a) { acts.set(f, a); return f; },
    heart(m) { void toggleHeart(app, m).then((say) => { if (say) note(say); }); },
    heartRow: (m) => (canHeart(app, m) ? [[heartWord(app, m), () => me.heart(m)]] : []),
    item(x, row, o) {
      const t = tile(x, row, o, p.on && p.isFrom(x.refs));
      covers.push([t, x]);
      if (x.type !== "playlist") {
        // in the corner line of the film cards; on a round picture on its edge
        const face = t.querySelector(".mu-face"), b = heartBadge(app, x);
        if (face) face.appendChild(b); else t.appendChild(h("div", { class: "pc-top mu-top" }, b));
      }
      // the cover that is playing pauses and goes on; any other starts
      const play = (): void => { if (p.isFrom(x.refs)) p.toggle(); else start(x); };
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
    start(row, now, play) {
      const b = goButton(row, now() && p.on);
      starts.push([b, now]);
      return me.act(b, { ok: () => (now() ? p.toggle() : play()) });
    },
    onTrackRow(f, t, rest) { trackRows.push([f, t]); if (!rest) music(app).twins.want(t); },
    ask(title, options, selected, pick) {
      if (menu) return;
      menu = optionSheet(host, title, options, selected, (i) => { menu = null; pick(i); }, () => { menu = null; });
      menu.el.classList.add("mu-menu");
    },
    askLetter(now, pick) {
      if (menu) return;
      let to = now, chose = false;
      menu = chipSheet(host, {
        title: "Jump to", sections: () => [{ title: "", options: [{ id: "", label: "Start", on: !now }].concat(LETTERS.map((l) => ({ id: l, label: l, on: l === now }))) }],
        pick: (id) => { to = id; chose = true; return true; }, closed: () => { menu = null; if (chose) pick(to); },
      });
    },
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
        const now = isTrack(t, trackRows[i][1]), pp = trackRows[i][0].querySelector(".mu-n > .pp") as HTMLElement | null;
        trackRows[i][0].classList.toggle("now", now);
        if (pp) showPlaying(pp, now && p.on);
      }
      for (let i = covers.length - 1; i >= 0; i--) {
        const [el, x] = covers[i], now = p.isFrom(x.refs);
        if (!root.contains(el)) { covers.splice(i, 1); continue; }
        el.classList.toggle("now", now);
        showPlaying(el.querySelector(".mu-play > .pp") as HTMLElement, now && p.on);
      }
      for (const [b, now] of starts) goShows(b, now() && p.on);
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
