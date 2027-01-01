/**
 * What every music page is made of: the chrome, one scroller, the focus engine, and lists that only
 * keep the rows near the view in the page (a library of thousands of albums stays light).
 */
import type { App, Screen } from "../app";
import { demoUsers } from "../demoHome";
import { favoritesActive } from "../favoritesStore";
import { liveActive } from "../live/store";
import type { Action } from "../platform";
import { dominantColor } from "../screens/ambientColor";
import { openTab } from "../screens/tabs";
import { Ambient, DEFAULT_AMBIENT, headerLogo, headerStatus, headerTabs, topNav } from "../ui/chrome";
import { h } from "../ui/dom";
import { Focus } from "../ui/focus";
import { holdOk } from "../ui/hold";
import { optionSheet, type OptionSheet } from "../ui/optionSheet";
import { musicBar } from "./bar";
import { refKey, type Album, type MusicItem, type Track } from "./model";
import { openItem, albumPage, artistPage, playItem, tracksOf } from "./open";
import { artSrc, isTrack, setGlyph, tile } from "./parts";
import { music, musicActive } from "./store";

/** What a focusable thing does. */
export interface Act { ok(): void; play?(): void; menu?(): Array<[string, () => void]>; title?: string }

export interface Shell {
  el: HTMLElement;
  /** The one scrolling box. */
  scroller: HTMLElement;
  focus: Focus;
  ambient: Ambient;
  act(el: HTMLElement, a: Act): HTMLElement;
  /** An album, artist or playlist as a cover with its actions. */
  item(m: MusicItem, row: string, px?: number): HTMLElement;
  /** Take the page's colour from [art]. */
  glow(art: string | undefined): void;
  /** Mark the playing song / album in everything shown (call it on newly made rows too). */
  mark(): void;
  onTrackRow(el: HTMLElement, t: Track): void;
  menuFor(t: Track): Array<[string, () => void]>;
  note(text: string): void;
  lists: Windowed[];
  screen: Screen;
  alive(): boolean;
}

export function makeShell(app: App, cls: string, tab: boolean, hooks: { enter?(first: boolean): void; destroy?(): void; down?(): void; start(): HTMLElement | null } ): Shell {
  const m = music(app), p = m.player;
  const ambient = new Ambient(DEFAULT_AMBIENT);
  const nav = tab ? topNav("music", favoritesActive(app), liveActive(app), musicActive(app)) : null;
  const tabs = tab ? null : headerTabs();
  const status = headerStatus(app.demo ? demoUsers() : app.store.servers(), tabs || undefined);
  const scroller = h("div", { class: "mu-scroll" });
  const toast = h("div", { class: "mu-toast" });
  const el = h("div", { class: `screen mu ${cls}` }, ambient.el, headerLogo(), nav ? nav.el : null, status.el, scroller, toast);
  const acts = new WeakMap<HTMLElement, Act>();
  const trackRows: Array<[HTMLElement, Track]> = [];
  const lists: Windowed[] = [];
  let alive = true, entered = false, top = 0, smooth = false;
  let menu: OptionSheet | null = null;
  let toastTimer: ReturnType<typeof setTimeout> | undefined;
  let lastBody: HTMLElement | null = null;

  const focus = new Focus(el, (f, pointer) => {
    if (tabs) tabs.note(f);
    if (!scroller.contains(f)) return;
    lastBody = f;
    if (pointer) return;
    reveal(f);
  });
  /** Scroll [f] into view: a rail sideways, the page up and down. */
  function reveal(f: HTMLElement): void {
    const go = (box: HTMLElement, o: ScrollToOptions): void => { if (typeof box.scrollTo === "function") box.scrollTo({ ...o, behavior: smooth ? "smooth" : "auto" }); };
    const rail = f.closest(".mu-rail") as HTMLElement | null;
    if (rail) {
      const x = f.offsetLeft, pad = 100;
      if (x - pad < rail.scrollLeft) go(rail, { left: Math.max(0, x - pad) });
      else if (x + f.offsetWidth + pad > rail.scrollLeft + rail.clientWidth) go(rail, { left: x + f.offsetWidth + pad - rail.clientWidth });
    }
    let y = 0;
    for (let n: HTMLElement | null = f; n && n !== scroller; n = n.offsetParent as HTMLElement | null) y += n.offsetTop;
    const above = scroller.clientHeight * 0.2, below = scroller.clientHeight * 0.3;
    if (y - above < scroller.scrollTop) go(scroller, { top: Math.max(0, y - above) });
    else if (y + f.offsetHeight + below > scroller.scrollTop + scroller.clientHeight) go(scroller, { top: y + f.offsetHeight + below - scroller.clientHeight });
  }
  scroller.addEventListener("scroll", () => { if (!el.isConnected) return; top = scroller.scrollTop; for (const l of lists) l.draw(); }, { passive: true });

  const note = (text: string): void => {
    toast.textContent = text;
    toast.classList.add("in");
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(() => toast.classList.remove("in"), 2600);
  };
  function openMenu(f: HTMLElement): boolean {
    const a = acts.get(f);
    const rows = a && a.menu ? a.menu() : null;
    if (!a || !rows || menu) return false;
    menu = optionSheet(el, a.title || "", rows.map((r) => r[0]), 0, (i) => { menu = null; rows[i][1](); }, () => { menu = null; });
    menu.el.classList.add("mu-menu");
    return true;
  }
  const start = (x: MusicItem, shuffle = false): void => {
    void playItem(app, x, shuffle).then((ok) => { if (!ok && alive) note(x.type === "playlist" ? "This playlist is empty" : "Couldn't play this. Is the server on?"); });
  };
  const queueAll = (x: MusicItem, next: boolean): void => { void tracksOf(app, x).then((l) => { p.add(l, next); if (alive) note(next ? "Plays next" : "Added to the queue"); }, () => note("Couldn't read the songs")); };
  const playingIs = (ref: string): boolean => {
    const t = p.track;
    return !!t && [t.albumRef, t.artistRef].some((r) => !!r && (` ${ref} `).indexOf(` ${refKey(r)} `) >= 0);
  };

  const shell: Shell = {
    el, scroller, focus, ambient, lists, note,
    alive: () => alive,
    act(f, a) { acts.set(f, a); return f; },
    item(x, row, px) {
      const t = tile(x, row, px);
      // the cover that is playing pauses and goes on; any other starts
      const play = (): void => { if (x.type === "album" && playingIs(x.refs.map(refKey).join(" "))) p.toggle(); else start(x); };
      acts.set(t, {
        title: x.title, ok: () => openItem(app, x), play,
        menu: () => [
          ["Play", () => start(x)], ["Shuffle", () => start(x, true)],
          ...(x.type === "artist" ? [] : [["Play next", () => queueAll(x, true)], ["Add to queue", () => queueAll(x, false)]] as Array<[string, () => void]>),
          ...(x.type === "album" && x.artistRef ? [["Go to artist", () => artistPage(app, (x as Album).artistRef as never)]] as Array<[string, () => void]> : []),
        ],
      });
      return t;
    },
    glow(art) { void dominantColor(`music:${art || ""}`, artSrc(art, 240)).then((c) => { if (alive) ambient.set(c); }); },
    onTrackRow(f, t) { trackRows.push([f, t]); },
    menuFor(t) {
      const rows: Array<[string, () => void]> = [["Play next", () => { p.add([t], true); note("Plays next"); }], ["Add to queue", () => { p.add([t], false); note("Added to the queue"); }]];
      if (t.albumRef) rows.push(["Go to album", () => albumPage(app, t.albumRef as never)]);
      if (t.artistRef) rows.push(["Go to artist", () => artistPage(app, t.artistRef as never)]);
      return rows;
    },
    mark() {
      const t = p.track;
      for (let i = trackRows.length - 1; i >= 0; i--) {
        if (!scroller.contains(trackRows[i][0])) { trackRows.splice(i, 1); continue; }
        trackRows[i][0].classList.toggle("now", isTrack(t, trackRows[i][1]));
      }
      const all = scroller.querySelectorAll("[data-ref]");
      for (let i = 0; i < all.length; i++) {
        const now = !all[i].classList.contains("artist") && playingIs(all[i].getAttribute("data-ref") || "");
        all[i].classList.toggle("now", now);
        const b = all[i].querySelector(".mu-play") as HTMLElement | null;
        if (b) setGlyph(b, now && p.on ? "pause" : "play");
      }
    },
    screen: null as unknown as Screen,
  };
  const unlisten = p.listen((e) => { if (alive && el.isConnected && (e === "track" || e === "state")) shell.mark(); });
  const onResize = (): void => { if (el.isConnected) for (const l of lists) l.layout(); };
  window.addEventListener("resize", onResize);

  const toNav = (): void => { if (nav) nav.pills.forEach((t, f) => { if (t === "music") focus.set(f); }); else if (tabs) focus.set(tabs.entry()); };
  const body = (): void => { const f = lastBody && scroller.contains(lastBody) ? lastBody : hooks.start(); if (f) focus.set(f); };
  function toBar(): void {
    const bar = musicBar(app), from = focus.element;
    if (!bar || !from) return;
    if (bar.focus(() => { if (alive) focus.set(from); })) from.classList.remove("focused");
  }

  shell.screen = {
    el,
    enter() {
      const first = !entered;
      entered = true;
      if (!first) { scroller.scrollTop = top; for (const l of lists) l.layout(); }
      hooks.enter?.(first);
      shell.mark();
      if (!first && focus.element) focus.set(focus.element);
      smooth = true;
    },
    longPress: (f) => openMenu(f),
    pointerClick(target) {
      if (menu) return false;
      const play = target.closest("[data-play]"), more = target.closest("[data-more]");
      const f = (play || more) && ((play || more) as Element).closest("[data-row]") as HTMLElement | null;
      if (!f) return false;
      const a = acts.get(f);
      focus.set(f, true);
      if (more) openMenu(f); else if (a && a.play) a.play();
      return true;
    },
    action(a: Action, repeat: boolean) {
      if (menu) return menu.action(a);
      const f = focus.element;
      if (!f) { if (a === "back") return false; body(); return true; }
      const pills = nav ? nav.pills : tabs ? tabs.pills : null;
      if (pills && pills.has(f)) {
        if (a === "left" || a === "right") { focus.move(a); return true; }
        if (a === "down") { body(); return true; }
        if (a === "ok") { const t = pills.get(f); if (t === "music") body(); else if (t) openTab(app, t); return true; }
        return a !== "back";
      }
      if (a === "up" || a === "down") {
        // in a grid the next row's cover straight above / below, not the one it had last
        const grid = /^(.*~)(\d+)$/.exec(f.getAttribute("data-row") || "");
        if (grid) focus.forget(grid[1] + (Number(grid[2]) + (a === "down" ? 1 : -1)));
        const before = focus.element;
        const moved = focus.move(a);
        if (a === "up" && (!moved || focus.element && !scroller.contains(focus.element))) { if (before) lastBody = before; toNav(); }
        else if (!moved && a === "down") { if (hooks.down) hooks.down(); if (!repeat) toBar(); }
        return true;
      }
      if (a === "left" || a === "right") { focus.move(a); return true; }
      const act = acts.get(f);
      if (a === "ok") {
        if (!act) return true;
        if (act.menu) holdOk.press(() => { if (focus.element === f && !menu) act.ok(); }, () => { openMenu(f); }, repeat); else if (!repeat) act.ok();
        return true;
      }
      if (a === "play" || a === "playpause") { if (act) (act.play || act.ok)(); return true; }
      return false;
    },
    destroy() {
      alive = false;
      holdOk.cancel();
      unlisten();
      window.removeEventListener("resize", onResize);
      if (toastTimer) clearTimeout(toastTimer);
      status.destroy();
      ambient.destroy();
      hooks.destroy?.();
    },
  };
  return shell;
}

export interface Box { cols: number; w: number; h: number; gapX: number; gapY: number }

/** A long list or grid: only the rows in and around the view exist. */
export class Windowed {
  readonly el: HTMLElement;
  private made: Record<number, HTMLElement> = {};
  private box: Box = { cols: 1, w: 0, h: 1, gapX: 0, gapY: 0 };
  private count = 0;
  /** The view came near the end of what there is. */
  onEnd?: () => void;
  constructor(private shell: Shell, cls: string, private measure: (width: number) => Box, private make: (i: number, row: string) => HTMLElement, private row: string) {
    this.el = h("div", { class: `mu-window ${cls}` });
    shell.lists.push(this);
  }
  setCount(n: number): void { this.count = n; this.layout(); }
  /** What is shown changed: every row is made again. */
  reset(): void { for (const k of Object.keys(this.made)) this.drop(Number(k)); this.layout(); }
  /** The [i]-th, made now if need be. */
  at(i: number): HTMLElement | null { if (i < 0 || i >= this.count) return null; return this.made[i] || this.put(i); }

  layout(): void {
    const width = this.el.clientWidth;
    if (!width) return;
    this.box = this.measure(width);
    const rows = Math.ceil(this.count / this.box.cols);
    this.el.style.height = `${Math.max(0, rows * (this.box.h + this.box.gapY) - this.box.gapY)}px`;
    for (const k of Object.keys(this.made)) { const i = Number(k); if (i >= this.count) this.drop(i); else this.place(i); }
    this.draw();
  }
  draw(): void {
    if (!this.el.clientWidth) return;
    const s = this.shell.scroller;
    let y = 0;
    for (let n: HTMLElement | null = this.el; n && n !== s; n = n.offsetParent as HTMLElement | null) y += n.offsetTop;
    const view = s.clientHeight || 1080, pitch = this.box.h + this.box.gapY;
    const a = Math.max(0, Math.floor((s.scrollTop - y - view * 0.8) / pitch)) * this.box.cols;
    const b = Math.min(this.count, (Math.ceil((s.scrollTop - y + view * 1.8) / pitch) + 1) * this.box.cols);
    let fresh = false;
    for (let i = a; i < b; i++) if (!this.made[i]) { this.put(i); fresh = true; }
    const held = this.shell.focus.element;
    for (const k of Object.keys(this.made)) { const i = Number(k); if ((i < a || i >= b) && this.made[i] !== held) this.drop(i); }
    if (fresh) this.shell.mark();
    if (this.onEnd && b >= this.count - this.box.cols * 2) this.onEnd();
  }
  private put(i: number): HTMLElement {
    const r = `${this.row}~${Math.floor(i / this.box.cols)}`;
    const e = this.make(i, r);
    this.made[i] = e;
    this.place(i);
    // document order is the focus order: in front of the next one there is
    let after: HTMLElement | null = null, best = Infinity;
    for (const k of Object.keys(this.made)) { const j = Number(k); if (j > i && j < best) { best = j; after = this.made[j]; } }
    this.el.insertBefore(e, after);
    return e;
  }
  private place(i: number): void {
    const { cols, w, h: hh, gapX, gapY } = this.box, e = this.made[i];
    const r = Math.floor(i / cols);
    if (e.hasAttribute("data-row")) e.setAttribute("data-row", `${this.row}~${r}`);
    e.style.width = `${w}px`;
    e.style.height = `${hh}px`;
    e.style.left = `${(i % cols) * (w + gapX)}px`;
    e.style.top = `${r * (hh + gapY)}px`;
  }
  private drop(i: number): void { const e = this.made[i]; delete this.made[i]; if (e && e.parentNode) e.parentNode.removeChild(e); }
}
