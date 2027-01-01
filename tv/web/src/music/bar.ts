/**
 * The now-playing bar: under every page while something is queued, except in front of a video and on
 * Now playing itself. It lives beside the screens (App.dock), so changing pages never rebuilds it.
 * Phones: a slim bar over the tab bar; a tap opens Now playing.
 */
import { BarGlide } from "../screens/barGlide";
import { calm, movedBy, type Spot } from "./arrive";
import { stoppedNote } from "./stopped";
import { showTip } from "../ui/navTip";
import { clipped, rollText } from "./roll";
import { showPlaying } from "../ui/playPause";
import type { App } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import type { Action } from "../platform";
import { dominantColor } from "../screens/ambientColor";
import { h } from "../ui/dom";
import { Focus, revealHighlight } from "../ui/focus";
import { favNotice } from "../ui/favoriteUi";
import { heart, paintHearts, toggleHeart } from "./hearts";
import { artistPage, albumPage } from "./open";
import { BAR, rgbOf, tame } from "./contrast";
import { clock } from "./model";
import { artSrc, cover, setCover, setGlyph, slider, toggleIcon, type Glyph } from "./parts";
import { music } from "./store";
import { nowPlayingScreen } from "./nowPlaying";
import { volumeButton } from "./volume";

const SEEK_MS = 10_000;
const html = document.documentElement;

/** Shuffle · previous · play · next · repeat, kept in step with the player (the bar's and Now playing's). */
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

/** The seek line with its two times. */
export function seekLine(app: App, row: string): { el: HTMLElement; sync(): void; step(dir: number): void; slide: HTMLElement } {
  const p = music(app).player;
  const now = h("span", { class: "mu-time" }), all = h("span", { class: "mu-time end" });
  let dur = 0, song = -1, was = 0;
  // the video player's glide (src/seekGlide.ts): to a chosen place quickly, all else at once
  const glide = new BarGlide((ms) => s.draw(dur ? Math.max(0, Math.min(1, ms / dur)) : 0));
  const to = (v: number, exact: boolean): void => { dur = p.durationMs; now.textContent = clock(v * dur); if (!exact) glide.seeked(); glide.place(v * dur, dur, false, exact); };
  const s = slider({ row, label: "Seek", cls: "seek", set: (v) => p.seek(v * p.durationMs), press: (v) => to(v, false), moving: (v) => to(v, true) });
  return {
    el: h("div", { class: "mu-seek" }, now, s.el, all), slide: s.el,
    sync() {
      const d = p.durationMs, at = Math.min(p.positionMs, d || Infinity), e = p.queue.entries[p.queue.at], id = e ? e.id : -1;
      all.textContent = clock(d);
      if (s.dragging) return;
      now.textContent = clock(at);
      // another song, or this one over again: from the start at once
      if (id !== song || !p.sliding && at < 1500 && at < was) glide.reset();
      if (p.sliding) glide.seeked();
      song = id; was = at; dur = d;
      s.show(d ? at / d : 0);
      glide.place(at, d);
    },
    step(dir) { p.seek(p.positionMs + dir * SEEK_MS); },
  };
}

export interface MusicBar { el: HTMLElement; readonly shown: boolean; focus(back: () => void): boolean;
  /** Its cover at rest (src/music/arrive.ts); null = the bar isn't there. */
  spot(): Spot | null;
  /** Its cover is away with Now playing. */
  lend(to: unknown, away: boolean): void;
  /** End the music and empty the queue; "Undo" is offered for a few seconds. */
  stop(): void;
  readonly stopping: boolean }
/** The mouse is told what [b] is. */
function tip(b: HTMLElement): void {
  b.addEventListener("pointerenter", (e) => { if (e.pointerType === "mouse") showTip(b); });
  b.addEventListener("pointerleave", () => showTip(null));
}

/** Phones: the bar pulled down and let go is gone ([gone]); a short pull springs back. */
function swipeDown(el: HTMLElement, gone: () => void): void {
  let id = -1, y = 0, at = 0, dy = 0, drag = false;
  const end = (): void => { id = -1; el.style.transition = ""; el.style.transform = ""; };
  el.addEventListener("pointerdown", (e) => { drag = false; if (!html.classList.contains("m") || e.pointerType === "mouse") return; id = e.pointerId; y = e.clientY; at = Date.now(); dy = 0; });
  window.addEventListener("pointermove", (e) => {
    if (e.pointerId !== id) return;
    dy = e.clientY - y;
    if (!drag && dy < 8) return;
    drag = true;
    el.style.transition = "none";
    el.style.transform = `translateY(${Math.max(0, dy)}px)`;
  });
  window.addEventListener("pointerup", (e) => {
    if (e.pointerId !== id) return;
    end();
    setTimeout(() => { drag = false; }, 60); // after the click it may end in
    if (drag && (dy > 40 || dy > 16 && dy / (Date.now() - at + 1) > 0.4)) gone();
  });
  window.addEventListener("pointercancel", (e) => { if (e.pointerId === id) end(); });
  el.addEventListener("click", (e) => { if (drag) { drag = false; e.preventDefault(); e.stopImmediatePropagation(); } }, true);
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
  const title = h("div", { class: "mu-bar-title", "data-to": "album" }), artist = h("div", { class: "mu-bar-artist", "data-to": "artist" });
  const info = h("div", { class: "mu-bar-info", "data-row": "mbar", "data-do": "open", role: "button", "aria-label": "Now playing" }, art, h("div", { class: "mu-bar-text" }, clipped(title), clipped(artist)));
  const c = controls(app, "mbar"), seek = seekLine(app, "mseek");
  const vol = BROWSER_OR_TEST ? volumeButton(app, "mbar", "up") : null;
  const small = (name: string, g: Glyph, label: string): HTMLElement => { const b = h("div", { class: "mu-btn small", "data-row": "mbar", "data-do": name, role: "button", "aria-label": label }); setGlyph(b, g); return b; };
  const love = heart(app, h("div", { class: "mu-btn small", "data-row": "mbar", "data-do": "heart", role: "button" }), () => p.track);
  const queue = small("queue", "queue", "Queue"), expand = small("open", "expand", "Now playing"), end = small("stop", "stop", "Stop");
  tip(end);
  const thin = h("i", { class: "mu-bar-thin" });
  let tint = h("i", { class: "mu-bar-tint on" });
  const glass = h("div", { class: "mu-bar-glass" }, tint, thin, info, h("div", { class: "mu-bar-mid" }, c.el, seek.el), h("div", { class: "mu-bar-end" }, love, queue, vol ? vol.el : null, expand, end));
  const el = h("div", { class: "mu-bar" }, glass);
  let shown = false, held = false, lately = false;
  let back: (() => void) | null = null;
  const focus = new Focus(el);
  const note = stoppedNote();
  // the notices over the page live here too: a page that comes or goes takes nothing with it
  app.dock(h("div", { class: "mu-dock" }, el, note.el));
  let keyed = true;
  window.addEventListener("keydown", () => { keyed = true; }, true);
  window.addEventListener("pointerdown", () => { keyed = false; }, true);

  const open = (queueFirst = false): void => { leave(); app.push(nowPlayingScreen(app, queueFirst)); };
  function leave(): void {
    held = false;
    if (vol) vol.close();
    if (focus.element) focus.element.classList.remove("focused");
    const b = back;
    back = null;
    if (b) b();
  }
  function ok(f: HTMLElement): void {
    if (f.hasAttribute("data-disabled")) return;
    const what = f.getAttribute("data-do");
    if (what === "open") open();
    else if (what === "queue") open(true);
    else if (what === "heart") { if (p.track) void toggleHeart(app, p.track).then((say) => { if (say) favNotice(el.parentElement || el, say); }); }
    else if (what === "stop") stop();
    else if (what === "volume" && vol) vol.toggle();
    else c.ok(f);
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
      if (keyed) hold(onPage());
    });
    // by remote or keys the Undo is at hand; any other key goes on with the page
    if (keyed && document.activeElement?.tagName !== "INPUT" && !(app.top && app.top.el.querySelector(".osheet-layer.in"))) note.hold(onPage());
  }
  /** The page gives its focus away; the answer hands it back. */
  function onPage(): () => void {
    if (BROWSER_OR_TEST) revealHighlight(); // keys are in use: the focus is to be seen, also right after a page came
    const page = app.top, f = page ? page.el.querySelector(".focused") as HTMLElement | null : null, of = f && Focus.of(f);
    if (f) f.classList.remove("focused");
    return () => { if (f && of && f.isConnected && page === app.top) of.set(f); };
  }
  function hold(b: () => void): boolean { if (!shown) { b(); return false; } held = true; back = b; focus.set(c.play); return true; }
  if (BROWSER_OR_TEST) swipeDown(el, stop);
  el.addEventListener("click", (e) => {
    const t = e.target as Element;
    const f = t.closest("[data-row]") as HTMLElement | null;
    const to = t.closest("[data-to]");
    // the song's name leads to its album, the artist's to the artist (phones: the whole bar opens Now playing)
    if (to && p.track && !html.classList.contains("m")) {
      const ref = to === title ? p.track.albumRef : p.track.artistRef;
      if (ref) { leave(); if (to === title) albumPage(app, ref); else artistPage(app, ref); return; }
    }
    if (f) ok(f); else if (html.classList.contains("m")) open();
  });

  app.dockKeys = (a: Action): boolean => {
    if (note.held) {
      if (a === "ok") { note.ok(); return true; }
      note.hide();
      return a === "back";
    }
    if (!held || !shown) return false;
    const f = focus.element;
    if (a === "back" || a === "up" && f !== seek.slide) { leave(); return true; }
    if (f === seek.slide && (a === "left" || a === "right")) { seek.step(a === "left" ? -1 : 1); return true; }
    if (a === "up" || a === "down") { if (f === seek.slide && a === "up") { focus.set(c.play); return true; } if (a === "down") focus.set(seek.slide); return true; }
    if (a === "left" || a === "right") { focus.move(a); return true; }
    if (a === "ok" && f) { ok(f); return true; }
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
    const by = p.state === "failed" ? "This song can't be played" : e.track.artist;
    if (title.textContent === e.track.title && artist.textContent === by) return;
    rollText(title, e.track.title, way);
    rollText(artist, by, way);
  }
  let tinted = "";
  function track(): void {
    const t = p.track;
    if (!t) return;
    paintHearts(el);
    if (held && focus.element === love && love.classList.contains("off")) focus.set(queue, true);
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
  function time(): void {
    if (!shown) return;
    seek.sync();
    thin.style.transform = `scaleX(${p.durationMs ? Math.min(1, p.positionMs / p.durationMs).toFixed(4) : 0})`;
  }
  function place(): void {
    const top = app.top;
    const on = p.queue.at >= 0 && !!top && !top.playsVideo && !top.ownsMusic;
    if (on !== shown) {
      // whoever takes its place this moment may still start from it
      if (!on && p.queue.at >= 0) { lately = true; void Promise.resolve().then(() => { lately = false; }); }
      shown = on;
      if (!on && held) leave(); else if (!on && vol) vol.close();
      const free = on || !top ? null : steady(top.el);
      html.classList.toggle("mu-on", on);
      el.classList.toggle("on", on);
      if (free) free();
    }
    // pushed pages have no tab bar on phones: the bar sits at the very bottom there
    if (BROWSER_BUILD && top && on) el.classList.toggle("no-tabs", !top.el.querySelector(".topnav"));
    time();
  }
  const sync = (): void => {
    html.classList.toggle("mu-playing", p.state === "playing");
    el.classList.toggle("failed", p.state === "failed");
    names();
    c.sync();
  };
  p.listen((e) => {
    if (e === "time") { time(); return; }
    if (e === "volume") { if (vol) vol.sync(); return; }
    if (e === "seek") return;
    if (e === "skipped") { favNotice(el.parentElement || el, `Skipped “${p.skipped}”: it can't be played`); return; }
    if (e === "unreachable") { favNotice(el.parentElement || el, "Can't reach the server. Play tries again."); return; }
    if (e === "track") track();
    if (e === "queue" && p.queue.at >= 0 && note.up) note.hide();
    if (e === "track" || e === "queue") place();
    sync();
  });
  app.watch((e) => { if (e === "stack") { if (held) { back = null; leave(); } if (note.held) note.hide(); place(); } });
  track(); sync(); if (vol) vol.sync(); place();

  let lentTo: unknown = null;
  const bar: MusicBar = {
    el,
    get shown() { return shown; },
    focus(b) { if (note.up && !shown) { note.hold(b); return true; } return shown && hold(b); },
    spot() {
      const r = art.getBoundingClientRect(), y = movedBy(el)[2];
      return shown || lentTo || lately ? r.width ? { x: r.left + r.width / 2, y: r.top + r.height / 2 - y * (r.width / art.offsetWidth), w: r.width } : null : null;
    },
    lend(to, away) { if (!away && lentTo !== to) return; lentTo = away ? to : null; el.classList.toggle("lent", away); },
    stop,
    get stopping() { return stopping; },
  };
  bars.set(app, bar);
  return bar;
}
