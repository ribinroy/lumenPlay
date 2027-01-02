/**
 * The mini player: over the corner of every page while something is queued, except in front of a video and on
 * Now playing itself. It lives beside the screens (App.dock), so changing pages never rebuilds it. Three stops:
 * the cover with the names (opens Now playing, where all the rest is), play / pause, next. By remote: Down from a
 * page's last row, or Back on the menu's own pages (miniBack.ts); Up gives the focus back.
 * Phones: a slim bar over the tab bar, with Stop; a tap, or a pull upwards, opens Now playing.
 */
import { BarGlide } from "../screens/barGlide";
import { calm, movedBy, type Hand, type Spot } from "./arrive";
import { finger } from "./finger";
import { follow, opens } from "./swipes";
import { stoppedNote } from "./stopped";
import { showTip } from "../ui/navTip";
import { clipped, rollText } from "./roll";
import { showPlaying } from "../ui/playPause";
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import type { Action } from "../platform";
import { dominantColor } from "../screens/ambientColor";
import { h } from "../ui/dom";
import { Focus, restFocus, revealHighlight } from "../ui/focus";
import { favNotice } from "../ui/favoriteUi";
import { BAR, rgbOf, tame } from "./contrast";
import { byline, clock } from "./model";
import { glyph, artSrc, cover, setCover, setGlyph, slider, toggleIcon, type Glyph } from "./parts";
import { music, musicBlocked } from "./store";
import { nowPlayingScreen } from "./nowPlaying";
import { miniBack } from "./miniBack";
import type { NowRow } from "./nowRow";
import { miniShows } from "./nowRowRule";

const SEEK_MS = 10_000;
const html = document.documentElement;

/** Shuffle · previous · play · next · repeat, kept in step with the player. */
export function controls(app: App, row: string): { el: HTMLElement; sync(): void; ok(f: HTMLElement): boolean; play: HTMLElement } {
  const p = music(app).player;
  const btn = (name: string, g: Glyph, label: string, cls = ""): HTMLElement => {
    const b = h("div", { class: `mu-btn ${cls}`.trim(), "data-row": row, "data-do": name, role: "button", "aria-label": label });
    if (name === "toggle") b.appendChild(toggleIcon(p.on)); else setGlyph(b, g);
    return b;
  };
  const shuffle = btn("shuffle", "shuffle", "Shuffle", "small"), prev = btn("prev", "prev", "Previous"), play = btn("toggle", "play", "Play", "main"),
    next = btn("next", "next", "Next"), repeat = btn("repeat", "repeat", "Repeat", "small");
  repeat.appendChild(h("em", { text: "1" }));
  const el = h("div", { class: "mu-controls" }, shuffle, prev, play, next, repeat);
  return {
    el, play,
    sync() {
      showPlaying(play.firstChild as HTMLElement, p.on);
      play.setAttribute("aria-label", p.on ? "Pause" : "Play");
      play.classList.toggle("busy", p.state === "loading");
      shuffle.classList.toggle("lit", p.queue.shuffle);
      repeat.classList.toggle("lit", p.queue.repeat !== "off");
      repeat.classList.toggle("one", p.queue.repeat === "one");
    },
    ok(f) {
      const what = f.getAttribute("data-do");
      if (what === "shuffle") p.setShuffle(!p.queue.shuffle);
      else if (what === "prev") p.prev();
      else if (what === "toggle") p.toggle();
      else if (what === "next") p.next();
      else if (what === "repeat") p.cycleRepeat();
      else return false;
      return true;
    },
  };
}

/** How far the song is, as a share of it: the video player's glide (src/seekGlide.ts) to a chosen place quickly, all else at once. */
export function songLine(app: App, draw: (share: number) => void): { to(share: number, exact: boolean): void; sync(): void } {
  const p = music(app).player;
  let dur = 0, song = -1, was = 0;
  const glide = new BarGlide((ms) => draw(dur ? Math.max(0, Math.min(1, ms / dur)) : 0));
  return {
    to(v, exact) { dur = p.durationMs; if (!exact) glide.seeked(); glide.place(v * dur, dur, false, exact); },
    sync() {
      const d = p.durationMs, at = Math.min(p.positionMs, d || Infinity), e = p.queue.entries[p.queue.at], id = e ? e.id : -1;
      // another song, or this one over again: from the start at once
      if (id !== song || !p.sliding && at < 1500 && at < was) glide.reset();
      if (p.sliding) glide.seeked();
      song = id; was = at; dur = d;
      glide.place(at, d);
    },
  };
}

/** The seek line with its two times. */
export function seekLine(app: App, row: string): { el: HTMLElement; sync(): void; step(dir: number): void; slide: HTMLElement } {
  const p = music(app).player;
  const now = h("span", { class: "mu-time" }), all = h("span", { class: "mu-time end" });
  const line = songLine(app, (v) => s.draw(v));
  const to = (v: number, exact: boolean): void => { now.textContent = clock(v * p.durationMs); line.to(v, exact); };
  const s = slider({ row, label: "Seek", cls: "seek", set: (v) => p.seek(v * p.durationMs), press: (v) => to(v, false), moving: (v) => to(v, true) });
  return {
    el: h("div", { class: "mu-seek" }, now, s.el, all), slide: s.el,
    sync() {
      const d = p.durationMs, at = Math.min(p.positionMs, d || Infinity);
      all.textContent = clock(d);
      if (s.dragging) return;
      now.textContent = clock(at);
      s.show(d ? at / d : 0);
      line.sync();
    },
    step(dir) { p.seek(p.positionMs + dir * SEEK_MS); },
  };
}

export interface MusicBar { el: HTMLElement; readonly shown: boolean;
  /** It, or the Music page's row in its stead (nowRow.ts), is there: Now playing comes out of it. */
  readonly there: boolean;
  /** What is on the page changed: it comes or goes. */
  place(): void;
  /** Its small picture, if it is there. */
  picture(): Element | null;
  /** Its cover at rest (src/music/arrive.ts); null = the bar isn't there. */
  spot(): Spot | null;
  /** Its cover is away with Now playing. */
  lend(to: unknown, away: boolean): void;
  /** End the music and empty the queue; "Undo" is offered for a few seconds. */
  stop(): void;
  readonly stopping: boolean }
/** The mouse is told what [b] is. */
export function tip(b: HTMLElement): void {
  b.addEventListener("pointerenter", (e) => { if (e.pointerType === "mouse") showTip(b); });
  b.addEventListener("pointerleave", () => showTip(null));
}

/** Phones: the bar pulled down and let go is gone ([gone]), a short pull springs back; pulled up it brings Now playing ([up]). */
function swipes(el: HTMLElement, gone: () => void, up: { start(dy: number): boolean; move(dy: number): void; end(open: boolean): void }): void {
  let rise = false;
  const touch = finger(el, {
    down: () => html.classList.contains("m"),
    begin(way, _, dy) { rise = dy < 0; return way === "y" && (!rise || up.start(dy)); },
    move(_, dy) {
      if (rise) { up.move(dy); return; }
      el.style.transition = "none";
      el.style.transform = `translateY(${Math.max(0, dy)}px)`;
    },
    end(_, dy, __, speed, off) {
      if (rise) { up.end(!off && opens(dy, speed)); return; }
      el.style.transition = ""; el.style.transform = "";
      if (!off && (dy > 40 || dy > 16 && speed > 0.4)) gone();
    },
  });
  // what moved was no tap
  el.addEventListener("click", (e) => { if (touch.swiped) { e.preventDefault(); e.stopImmediatePropagation(); } }, true);
}

/** The bar's room is about to go: what was scrolled to its end glides into it instead of jumping. */
function steady(page: HTMLElement): () => void {
  const all = page.querySelectorAll("div"), near: Array<[HTMLElement, number]> = [];
  for (let i = 0; i < all.length; i++) { const e = all[i], y = e.scrollTop; if (y > 0 && e.childElementCount === 1 && e.scrollHeight - e.clientHeight - y < 260) near.push([e, y]); }
  return () => {
    if (calm()) return;
    for (const [e, y] of near) {
      const d = y - e.scrollTop, inner = e.firstElementChild as HTMLElement;
      if (d > 0 && typeof inner.animate === "function") inner.animate([{ transform: `translateY(${-d}px)` }, { transform: "none" }], { duration: 380, easing: "cubic-bezier(.2, .8, .2, 1)" });
    }
  };
}

const bars = new WeakMap<App, MusicBar>();
export const musicBar = (app: App): MusicBar | undefined => bars.get(app);

export function installMusicBar(app: App): MusicBar {
  const p = music(app).player;
  const art = cover("mu-bar-art", undefined, 120);
  const title = h("div", { class: "mu-bar-title" }), artist = h("div", { class: "mu-bar-artist" });
  const text = h("div", { class: "mu-bar-text" }, clipped(title), clipped(artist));
  const info = h("div", { class: "mu-bar-info", "data-row": "mbar", "data-do": "open", role: "button", "aria-label": "Now playing" }, art, text, h("div", { class: "mu-bar-muted", "aria-hidden": "true" }, glyph("muted")));
  const btn = (name: string, g: Glyph, label: string, cls = ""): HTMLElement => { const b = h("div", { class: `mu-btn ${cls}`.trim(), "data-row": "mbar", "data-do": name, role: "button", "aria-label": label }); if (name === "toggle") b.appendChild(toggleIcon(p.on)); else setGlyph(b, g); return b; };
  const prev = btn("prev", "prev", "Previous"), play = btn("toggle", "play", "Play", "main"), next = btn("next", "next", "Next"), end = btn("stop", "stop", "Stop", "small");
  [info, prev, play, next, end].forEach(tip);
  const done = h("i"), line = songLine(app, (v) => { done.style.transform = `scaleX(${v.toFixed(4)})`; });
  let tint = h("i", { class: "mu-bar-tint on" });
  const glass = h("div", { class: "mu-bar-glass" }, tint, info, h("i", { class: "mu-bar-thin" }, done), h("div", { class: "mu-bar-keys" }, prev, play, next, end));
  const el = h("div", { class: "mu-bar" }, glass);
  /** Phones keep their bar (styles/mobile/music.css), with more on it; everything else has the mini player. The one place that says so. */
  const phone = (): boolean => html.classList.contains("m");
  const stops = (): HTMLElement[] => (!phone() ? [info, play, next] : html.classList.contains("m-phone") ? [info, play, next, end] : [info, prev, play, next, end]);
  let shown = false, held = false, lately = false;
  let back: (() => void) | null = null;
  // (the Magic Remote's pointer is the focus: it takes it along)
  const focus = new Focus(el, (_, pointer) => { if (pointer && shown && !held) { back = onPage(); held = true; } });
  const note = stoppedNote();
  // the notices over the page live here too: a page that comes or goes takes nothing with it
  app.dock(h("div", { class: "mu-dock" }, el, note.el));
  let keyed = true;
  window.addEventListener("keydown", () => { keyed = true; }, true);
  window.addEventListener("pointerdown", () => { keyed = false; }, true);

  const open = (): void => { leave(); app.push(nowPlayingScreen(app)); };
  function leave(): void {
    held = false;
    if (focus.element) focus.element.classList.remove("focused");
    const b = back;
    back = null;
    if (b) b();
  }
  function ok(f: HTMLElement): void {
    if (f.hasAttribute("data-disabled")) return;
    const what = f.getAttribute("data-do");
    if (what === "open") open();
    else if (what === "stop") stop();
    else if (what === "prev") p.prev();
    else if (what === "toggle") p.toggle();
    else if (what === "next") p.next();
  }
  /** The Music page's row, also from Now playing over it. */
  function row(): NowRow | undefined {
    const all = app.stackView(), top = app.top, page = top && top.ownsMusic ? all[all.length - 2] : top;
    return page && page.nowRow;
  }
  let stopping = false;
  function stop(): void {
    if (p.queue.at < 0) return;
    const queue = p.queue, ms = p.positionMs, top = app.top;
    if (held) leave();
    showTip(null);
    stopping = true; // Now playing leaves as it is, not empty
    p.stop();
    stopping = false;
    if (top && top.ownsMusic && app.depth > 1) app.pop();
    note.show(() => {
      if (p.queue.at >= 0) return;
      p.restore(queue, ms);
      if (!keyed) return;
      const r = row();
      if (r && r.here) r.take(); else hold(onPage(), play);
    });
    // by remote or keys the Undo is at hand; any other key goes on with the page
    if (keyed && document.activeElement?.tagName !== "INPUT" && !(app.top && app.top.el.querySelector(".osheet-layer.in"))) note.hold(onPage());
  }
  /** The page gives its focus away; the answer hands it back, to where it is by then (the page may have loaded anew). */
  function onPage(): () => void {
    if (BROWSER_OR_TEST) revealHighlight(); // keys are in use: the focus is to be seen, also right after a page came
    const page = app.top, of = page ? Focus.of(page.el) : null;
    if (page) restFocus(page.el, () => { back = null; if (note.held) note.hide(); leave(); });
    return () => { restFocus(null); if (of && page === app.top) of.set(of.element); };
  }
  function hold(b: () => void, first = phone() ? play : info): boolean { if (!shown) { b(); return false; } held = true; back = b; focus.set(first); return true; }
  /** The page's focus can come here: it is the page's own, not a menu's over it, and nobody is typing. */
  function free(): HTMLElement | null {
    const page = app.top, of = page ? Focus.of(page.el) : null;
    if (!page || !of || !shown && !note.up || document.activeElement instanceof HTMLInputElement) return null;
    const all = page.el.querySelectorAll(".focused");
    for (let i = 0; i < all.length; i++) if (Focus.of(all[i]) !== of) return null;
    return of.element;
  }
  const take = (): void => { if (shown) hold(onPage()); else note.hold(onPage()); };
  app.dockDown = () => {
    const f = held || note.held ? null : free(), page = app.top;
    // (not from the menu: under it the page may still be loading)
    if (!f || !page || f.closest(".topnav")) return null;
    return () => { if (app.top === page && free() === f && (!page.atFoot || page.atFoot())) take(); };
  };
  app.dockBack = () => {
    const page = app.top;
    if (BROWSER_BUILD || !page) return false;
    const r = page.nowRow, to = miniBack({ tab: !!page.tabPage, shown, held, row: !!r && r.here, inRow: !!r && r.held });
    if (to === "row" && r) r.take(); else if (to === "player") take(); else return false;
    return true;
  };
  /** A finger pulls Now playing up ([page]); the bar stays under it until it is let go. */
  let pulling: { hand: Hand; page: Screen; travel: number } | null = null;
  if (BROWSER_OR_TEST) swipes(el, stop, {
    start(dy) {
      if (!shown || musicBlocked()) return false;
      if (calm()) return true;
      const travel = el.getBoundingClientRect().top, hand: Hand = { at: follow(dy, travel) };
      const page = nowPlayingScreen(app, hand);
      pulling = { hand, page, travel };
      app.push(page);
      return true;
    },
    move(dy) { if (pulling && pulling.hand.move) pulling.hand.move(follow(dy, pulling.travel)); },
    end(go) {
      const was = pulling;
      if (!was) { if (go && calm()) open(); return; }
      if (go) { if (was.hand.open) was.hand.open(); } else if (app.top === was.page) app.pop();
      pulling = null;
      place();
    },
  });
  el.addEventListener("click", (e) => {
    const f = (e.target as Element).closest("[data-row]") as HTMLElement | null;
    if (f) ok(f); else if (phone()) open(); // (phones: the whole bar opens Now playing)
  });

  app.dockKeys = (a: Action, repeat = false): boolean => {
    if (note.held) {
      if (a === "ok") { note.ok(); return true; }
      note.hide();
      return a === "back";
    }
    if (!held || !shown) return false;
    const f = focus.element, page = app.top;
    if (a === "back") {
      if (repeat) return true;
      const to = miniBack({ tab: !BROWSER_BUILD && !!page && !!page.tabPage, shown, held });
      leave();
      if (to === "page") app.pop();
      return true;
    }
    if (a === "up") { leave(); return true; }
    if (a === "down") return true;
    if (a === "left" || a === "right") { const all = stops(), to = f ? all[all.indexOf(f) + (a === "left" ? -1 : 1)] : null; if (to) focus.set(to); return true; }
    if (a === "ok" && f) { if (!repeat) ok(f); return true; }
    return false;
  };

  let named = -1;
  /** The song's cover, name and artist; another song's roll in while the bar is there to see. */
  function names(): void {
    const e = p.queue.entries[p.queue.at];
    if (!e) { named = -1; return; }
    const way = shown && named >= 0 && named !== e.id ? p.way : 0;
    named = e.id;
    setCover(art, e.track.art, 120, false, false, way);
    const by = p.state === "failed" ? "This song can't be played" : byline(e.track);
    if (title.textContent === e.track.title && artist.textContent === by) return;
    rollText(title, e.track.title, way);
    rollText(artist, by, way);
    text.classList.toggle("solo", !by); // the name alone stands in the middle
  }
  let tinted = "";
  function track(): void {
    const t = p.track;
    if (!t) return;
    names();
    if (tinted !== (t.art || "")) {
      const key = tinted = t.art || "";
      void dominantColor(`music:${key}`, artSrc(t.art, 240)).then((hex) => {
        if (tinted !== key) return;
        const was = tint;
        tint = h("i", { class: "mu-bar-tint", style: `--mu-tint:${rgbOf(tame(hex, BAR)).join(", ")}` });
        glass.insertBefore(tint, glass.firstChild);
        void tint.offsetWidth;
        tint.classList.add("on");
        was.classList.remove("on");
        setTimeout(() => { if (was.parentNode) was.parentNode.removeChild(was); }, 700);
      });
    }
  }
  const time = (): void => { if (shown) line.sync(); };
  function place(): void {
    const top = app.top;
    const on = miniShows({ song: p.queue.at >= 0, room: !!top && !top.playsVideo && (!top.ownsMusic || !!pulling && pulling.page === top), row: !!top && !!top.nowRow && top.nowRow.stand() });
    if (on !== shown) {
      // whoever takes its place this moment may still start from it
      if (!on && p.queue.at >= 0) { lately = true; void Promise.resolve().then(() => { lately = false; }); }
      shown = on;
      if (!on && held) leave();
      const free = on || !top ? null : steady(top.el);
      html.classList.toggle("mu-on", on);
      el.classList.toggle("on", on);
      if (free) free();
    }
    // pushed pages have no tab bar on phones: the bar sits at the very bottom there
    if (BROWSER_BUILD && top && on && !pulling) el.classList.toggle("no-tabs", !top.el.querySelector(".topnav"));
    time();
  }
  const sync = (): void => {
    html.classList.toggle("mu-playing", p.state === "playing");
    el.classList.toggle("muted", p.muted);
    el.classList.toggle("failed", p.state === "failed");
    names();
    showPlaying(play.firstChild as HTMLElement, p.on);
    play.setAttribute("aria-label", p.on ? "Pause" : "Play");
    play.classList.toggle("busy", p.state === "loading");
  };
  p.listen((e) => {
    if (e === "time") { time(); return; }
    if (e === "volume") { el.classList.toggle("muted", p.muted); return; }
    if (e === "seek") return;
    if (e === "skipped") { favNotice(el.parentElement || el, `Skipped “${p.skipped}”: it can't be played`); return; }
    if (e === "unreachable") { favNotice(el.parentElement || el, "Can't reach the server. Play tries again."); return; }
    if (e === "track") track();
    if (e === "queue" && p.queue.at >= 0 && note.up) note.hide();
    if (e === "track" || e === "queue") place();
    sync();
  });
  app.watch((e) => { if (e === "stack") { restFocus(null); if (held) { back = null; leave(); } if (note.held) note.hide(); place(); } });
  track(); sync(); place();

  let lentTo: unknown = null;
  const bar: MusicBar = {
    el,
    get shown() { return shown; },
    get there() { const r = row(); return shown || !!r && r.here; },
    place,
    picture() { const r = row(); return r && r.here ? r.picture() : shown ? art.querySelector(".mu-art.in") : null; },
    spot() {
      const from = row();
      if (from && from.here) return from.spot();
      const r = art.getBoundingClientRect(), y = movedBy(el)[2];
      return shown || lentTo || lately ? r.width ? { x: r.left + r.width / 2, y: r.top + r.height / 2 - y * (r.width / art.offsetWidth), w: r.width } : null : null;
    },
    lend(to, away) { if (!away && lentTo !== to) return; lentTo = away ? to : null; const r = row(), its = !!r && r.here; el.classList.toggle("lent", away && !its); if (r) r.lend(away && its); },
    stop,
    get stopping() { return stopping; },
  };
  bars.set(app, bar);
  return bar;
}
