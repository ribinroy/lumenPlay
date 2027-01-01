/**
 * The now-playing bar: under every page while something is queued, except in front of a video and on
 * Now playing itself. It lives beside the screens (App.dock), so changing pages never rebuilds it.
 * Phones: a slim bar over the tab bar; a tap opens Now playing.
 */
import { clipped, glide, rollText } from "./roll";
import { showPlaying } from "../ui/playPause";
import type { App } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import type { Action } from "../platform";
import { dominantColor } from "../screens/ambientColor";
import { h } from "../ui/dom";
import { Focus } from "../ui/focus";
import { favNotice } from "../ui/favoriteUi";
import { heart, paintHearts, toggleHeart } from "./hearts";
import { artistPage, albumPage } from "./open";
import { BAR, rgbOf, tame } from "./contrast";
import { clock } from "./model";
import { artSrc, cover, equaliser, setCover, setGlyph, slider, toggleIcon, type Glyph } from "./parts";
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
  const s = slider({ row, label: "Seek", cls: "seek", set: (v) => p.seek(v * p.durationMs), moving: (v) => { now.textContent = clock(v * p.durationMs); } });
  return {
    el: h("div", { class: "mu-seek" }, now, s.el, all), slide: s.el,
    sync() {
      const d = p.durationMs, at = Math.min(p.positionMs, d || Infinity);
      if (!s.dragging) now.textContent = clock(at);
      all.textContent = clock(d);
      s.show(d ? at / d : 0);
    },
    step(dir) { p.seek(p.positionMs + dir * SEEK_MS); },
  };
}

export interface MusicBar { el: HTMLElement; readonly shown: boolean; focus(back: () => void): boolean }
const bars = new WeakMap<App, MusicBar>();
export const musicBar = (app: App): MusicBar | undefined => bars.get(app);

export function installMusicBar(app: App): MusicBar {
  const p = music(app).player;
  const art = cover("mu-bar-art", undefined, 120);
  const title = h("div", { class: "mu-bar-title", "data-to": "album" }), artist = h("div", { class: "mu-bar-artist", "data-to": "artist" });
  const eq = equaliser();
  const info = h("div", { class: "mu-bar-info", "data-row": "mbar", "data-do": "open", role: "button", "aria-label": "Now playing" }, art, h("div", { class: "mu-bar-text" }, clipped(title), clipped(artist)), eq);
  const c = controls(app, "mbar"), seek = seekLine(app, "mseek");
  const vol = BROWSER_OR_TEST ? volumeButton(app, "mbar", "up") : null;
  const small = (name: string, g: Glyph, label: string): HTMLElement => { const b = h("div", { class: "mu-btn small", "data-row": "mbar", "data-do": name, role: "button", "aria-label": label }); setGlyph(b, g); return b; };
  const love = heart(app, h("div", { class: "mu-btn small", "data-row": "mbar", "data-do": "heart", role: "button" }), () => p.track);
  const queue = small("queue", "queue", "Queue"), expand = small("open", "expand", "Now playing");
  const thin = h("i", { class: "mu-bar-thin" });
  const el = h("div", { class: "mu-bar" }, h("div", { class: "mu-bar-glass" }, thin, info, h("div", { class: "mu-bar-mid" }, c.el, seek.el), h("div", { class: "mu-bar-end" }, love, queue, vol ? vol.el : null, expand)));
  let shown = false, held = false;
  let back: (() => void) | null = null;
  const focus = new Focus(el);
  app.dock(el);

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
    else if (what === "volume" && vol) vol.toggle();
    else c.ok(f);
  }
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
  /** The song's name and artist; another song's roll in while the bar is there to see. */
  function names(): void {
    const e = p.queue.entries[p.queue.at];
    if (!e) { named = -1; return; }
    const way = shown && named >= 0 && named !== e.id ? p.way : 0;
    named = e.id;
    const by = p.state === "failed" ? "This song can't be played" : e.track.artist;
    if (title.textContent === e.track.title && artist.textContent === by) return;
    const put = (): void => { rollText(title, e.track.title, way); rollText(artist, by, way); };
    if (way) glide(eq, put); else put();
  }
  let tinted = "";
  function track(): void {
    const t = p.track;
    if (!t) return;
    setCover(art, t.art, 120);
    paintHearts(el);
    if (held && focus.element === love && love.classList.contains("off")) focus.set(queue, true);
    names();
    if (tinted !== (t.art || "")) {
      const key = tinted = t.art || "";
      void dominantColor(`music:${key}`, artSrc(t.art, 240)).then((hex) => {
        if (tinted !== key) return;
        el.style.setProperty("--mu-tint", rgbOf(tame(hex, BAR)).join(", "));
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
      shown = on;
      if (!on && held) leave(); else if (!on && vol) vol.close();
      html.classList.toggle("mu-on", on);
      el.classList.toggle("on", on);
    }
    // pushed pages have no tab bar on phones: the bar sits at the very bottom there
    if (BROWSER_BUILD && top) el.classList.toggle("no-tabs", !top.el.querySelector(".topnav"));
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
    if (e === "track") track();
    if (e === "track" || e === "queue") place();
    sync();
  });
  app.watch((e) => { if (e === "stack") { if (held) { back = null; leave(); } place(); } });
  track(); sync(); if (vol) vol.sync(); place();

  const bar: MusicBar = {
    el,
    get shown() { return shown; },
    focus(b) { if (!shown) return false; held = true; back = b; focus.set(c.play); return true; },
  };
  bars.set(app, bar);
  return bar;
}
