/**
 * The ambient screensaver, as on Android (ui/screensaver/Screensaver.kt, core
 * library/Screensaver.kt): after Settings → Display → Screensaver of no input on Home (a screen
 * that sets `screensaver: true`; never during playback) it fades in over 1.2 s — backdrops from
 * the signed-in servers' Home rows (demo art in `?demo`), one at a time, cross-fading every
 * 12 s, muted a little; the title alone (or its logo, once loaded — see [Slide]) bottom-left; the clock and the weather top-right.
 * Any key (swallowed: it only wakes), wheel or real pointer move dismisses it (fade out 260 ms).
 *
 * Light on the TV: Android's Lightweight look — no Ken Burns pan, only a slow zoom of each
 * backdrop ([gentleZoom]: one GPU-composited scale), opacity cross-fades of two image layers and
 * the caption's small fade / rise; the clock text changes once a minute.
 */
import { onServersChanged } from "../libraryEvents";
import type { App } from "../app";
import { BROWSER_BUILD } from "../buildTarget";
import { isMobile } from "../mobile/kit";
import { artUrl, demoRows } from "../demo";
import { idleMs, IdleTimer } from "../idle";
import { homeRows } from "../homeLoad";
import type { Row } from "../library";
import type { MediaItem } from "../model";
import { nameKey } from "../titleIdentity";
import { actionOf } from "../platform";
import { formatTime, getBool, getStr, P } from "../prefs";
import { h } from "../ui/dom";
import { STALE_MS } from "../ui/hold";
import { loadLogo, type LoadedLogo } from "../ui/titleLogo";
import { fitLogo, pickLogo } from "../titleLogo";
import { currentWeather, placeLabel, type Reading, type Sky } from "../weather";

export const SLIDE_MS = 12_000;
export const CROSSFADE_MS = 1_800;
/** A slide's title / logo rises in this long after the slide starts: its backdrop fully faded in and zooming (core ScreensaverTiming.CAPTION_IN_MS). */
export const CAPTION_IN_MS = CROSSFADE_MS + 200;
export const MAX_SLIDES = 30;
const TOP_UP_BELOW = 8;
/** [gentleZoom]'s largest scale (core KenBurns.GENTLE_MAX). */
export const GENTLE_MAX = 1.06;

/**
 * Slide [index]'s slow zoom (core KenBurns.gentle): in on even slides, out on odd ones, no pan —
 * the backdrop drifts behind the steady title, a little depth between them.
 */
export function gentleZoom(index: number): { from: number; to: number } {
  return index % 2 === 0 ? { from: 1, to: GENTLE_MAX } : { from: GENTLE_MAX, to: 1 };
}
/** The box a slide's title logo is fitted into (px; Android Screensaver.kt LOGO_MAX_W / _H × 2). */
export const SS_LOGO_W = 900;
export const SS_LOGO_H = 176;

/**
 * One slide (core ScreensaverSlide); its caption is only the title (a show's name for an episode),
 * no line under it. [logo] = the copy whose title logo replaces [title] (`pickLogo` over the
 * versions; null = the name shows). The caption of a slide with a logo waits until the logo has
 * loaded and decoded; a logo that fails falls back to the name.
 */
export interface Slide { key: string; item: MediaItem; art: string; title: string; logo: MediaItem | null }

/**
 * What the screensaver shows (ScreensaverPlaylist.build): backdrops of Continue Watching and
 * Recently Added, interleaved, topped up from the other rows when short; one slide per show;
 * titles without a backdrop are skipped. Pure: unit-tested.
 */
export function buildPlaylist(rows: Row[], max = MAX_SLIDES): Slide[] {
  const out: Slide[] = [];
  const seen: string[] = [];
  const add = (it: MediaItem) => {
    if (out.length >= max) return;
    const s = slideOf(it);
    if (!s) return;
    const id = identity(it);
    if (seen.indexOf(id) >= 0) return;
    seen.push(id);
    out.push(s);
  };
  const primary = ["continue_watching", "recently_added"].map((k) => ([] as MediaItem[]).concat(...rows.filter((r) => r.id === k).map((r) => r.items)));
  const longest = Math.max(0, ...primary.map((l) => l.length));
  for (let i = 0; i < longest; i++) primary.forEach((l) => { if (l[i]) add(l[i]); });
  if (out.length < TOP_UP_BELOW) rows.filter((r) => r.id !== "continue_watching" && r.id !== "recently_added").forEach((r) => r.items.forEach(add));
  return out;
}

function slideOf(it: MediaItem): Slide | null {
  const versions = it.versions ?? [it];
  const v = versions.filter((x) => !!x.backdrop)[0];
  if (!v || !v.backdrop) return null;
  const title = v.type === "episode" ? v.seriesTitle ?? v.title : v.title;
  return { key: v.key, item: v, art: v.backdrop, title, logo: pickLogo(versions) };
}

function identity(i: MediaItem): string {
  if (i.type === "episode" && i.seriesId) return `${i.kind}:${i.serverId}:s:${i.seriesId}`;
  if (i.type === "episode") { const n = nameKey(i.seriesTitle); if (n !== null) return `t:${n}`; }
  return i.key;
}

// ── the overlay ─────────────────────────────────────────────────────────────────────────────

const WEATHER: Record<string, string> = {
  clear: '<g fill="none" stroke="#ffd27a" stroke-width="3" stroke-linecap="round"><circle cx="24" cy="24" r="8"/><path d="M37 24h5M6 24h5M24 37v5M24 6v5M33.2 33.2l3.5 3.5M11.3 11.3l3.5 3.5M33.2 14.8l3.5-3.5M11.3 36.7l3.5-3.5"/></g>',
  moon: '<path d="M30 8C12 8 6 34 22 40c8 3 15-2 18-10-12 4-20-12-10-22z" fill="none" stroke="#c9d3e6" stroke-width="3" stroke-linejoin="round"/>',
  clouds: '<path d="M14 34h22c12 0 12-18 0-18-3-10-22-10-25 3-9 1-8 15 3 15z" fill="none" stroke="#dde3ee" stroke-width="3" stroke-linejoin="round"/>',
  rain: '<path d="M14 34h22c12 0 12-18 0-18-3-10-22-10-25 3-9 1-8 15 3 15z" fill="none" stroke="#dde3ee" stroke-width="3" stroke-linejoin="round"/><g stroke="#8fb9ff" stroke-width="3" stroke-linecap="round"><path d="M17 39l-2 5M25 39l-2 5M33 39l-2 5"/></g>',
  snow: '<path d="M14 34h22c12 0 12-18 0-18-3-10-22-10-25 3-9 1-8 15 3 15z" fill="none" stroke="#dde3ee" stroke-width="3" stroke-linejoin="round"/><g fill="#eaf1ff"><circle cx="17" cy="42" r="2"/><circle cx="25" cy="42" r="2"/><circle cx="33" cy="42" r="2"/></g>',
};

function weatherGlyph(sky: Sky, isDay: boolean): SVGSVGElement {
  const s = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  s.setAttribute("viewBox", "0 0 48 48");
  s.setAttribute("class", "ss-wx-glyph");
  s.innerHTML = WEATHER[sky === "clear" && !isDay ? "moon" : sky];
  return s;
}

interface Layer { el: HTMLElement; caption: HTMLElement }

/** Builds the overlay and runs the slideshow; [stop] fades it out and removes it. */
function showScreensaver(app: App, host: HTMLElement, rowsCache: () => Promise<Row[]>): { stop(): void } {
  const s = app.store.settings();
  const slides = h("div", { class: "ss-slides" });
  const time = h("div", { class: "ss-time" });
  const wx = h("div", { class: "ss-wx" });
  const place = h("div", { class: "ss-place" });
  const clock = h("div", { class: "ss-clock" }, time, wx, place);
  const el = h("div", { class: "screensaver" }, slides, clock);
  if (!getBool(s, P.SHOW_CLOCK)) clock.style.display = "none";
  host.appendChild(el);
  void el.offsetWidth;
  el.classList.add("in");

  let alive = true;
  const timers: Array<ReturnType<typeof setTimeout>> = [];
  // a fired timer leaves the list (the screensaver can run all night: several per slide)
  const later = (fn: () => void, ms: number) => {
    const t = setTimeout(() => {
      const i = timers.indexOf(t);
      if (i >= 0) timers.splice(i, 1);
      if (alive) fn();
    }, ms);
    timers.push(t);
  };
  const layers: Layer[] = [];

  // clock: once a minute, on the minute (no per-second repaint)
  const fmt = getStr(s, P.CLOCK);
  const tick = () => { time.textContent = formatTime(new Date(), fmt); later(tick, 60_000 - (Date.now() % 60_000) + 50); };
  tick();

  const paintWeather = (r: Reading | null) => {
    while (wx.firstChild) wx.removeChild(wx.firstChild);
    if (!r) { wx.style.display = "none"; place.textContent = ""; return; }
    wx.style.display = "";
    wx.append(weatherGlyph(r.now.sky, r.now.isDay), h("span", { text: `${r.now.temp}°${r.now.fahrenheit ? "F" : "C"}  ${r.now.condition}` }));
    place.textContent = placeLabel(r.place) ?? "";
  };
  const weatherLoop = () => {
    if (app.demo) paintWeather({ now: { sky: "clouds", temp: -1, isDay: false, condition: "Partly cloudy", fahrenheit: false }, place: { lat: 0, lon: 0 } });
    else void currentWeather().then((r) => { if (alive) paintWeather(r); });
    later(weatherLoop, 10 * 60_000);
  };
  wx.style.display = "none";
  weatherLoop();

  function load(src: string): Promise<HTMLImageElement | null> {
    return new Promise((resolve) => {
      const img = new Image();
      img.className = "ss-img";
      img.onload = () => resolve(img);
      img.onerror = () => resolve(null);
      img.src = src;
    });
  }

  let presented = 0;
  function present(slide: Slide, img: HTMLImageElement, logo: Promise<LoadedLogo | null> | null): void {
    // the outgoing caption leaves first; the new one rises in after it (never two titles at once)
    layers.forEach((l) => l.caption.classList.add("out"));
    const caption = h("div", { class: "ss-caption" });
    const zoom = gentleZoom(presented++);
    img.style.transform = `scale(${zoom.from})`;
    const layer = h("div", { class: "ss-layer" }, img, h("div", { class: "ss-shade" }), caption);
    slides.appendChild(layer);
    void layer.offsetWidth;
    layer.classList.add("in");
    // the zoom runs for the slide's whole time on screen, cross-fades included
    img.style.transition = `transform ${SLIDE_MS + 2 * CROSSFADE_MS}ms linear`;
    img.style.transform = `scale(${zoom.to})`;
    // the logo loads alongside the backdrop; nothing of the caption shows until it has loaded and
    // decoded (a failed logo shows the name) AND the backdrop has fully faded in and is zooming
    let fill: Promise<void> = Promise.resolve();
    const fillWith = (l: LoadedLogo | null): void => {
      let title: HTMLElement;
      if (l) {
        l.img.className = "ss-logo" + (l.dark ? " dark" : "");
        l.img.alt = slide.title;
        l.img.setAttribute("draggable", "false");
        const [w, hh] = fitLogo(l.img.naturalWidth, l.img.naturalHeight, SS_LOGO_W, SS_LOGO_H);
        if (w) { l.img.style.width = `${w}px`; l.img.style.height = `${hh}px`; }
        title = l.img;
        caption.classList.add("with-logo");
      } else title = h("div", { class: "ss-title", text: slide.title });
      caption.appendChild(title);
    };
    if (logo) fill = logo.then(fillWith, () => fillWith(null));
    else fillWith(null);
    const shownAt = Date.now();
    void fill.then(() => {
      if (!alive) return;
      void caption.offsetWidth;
      later(() => caption.classList.add("in"), Math.max(0, CAPTION_IN_MS - (Date.now() - shownAt)));
    });
    layers.push({ el: layer, caption });
    // the previous slide is covered once the cross-fade ends: drop it (and its image)
    later(() => { while (layers.length > 1) { const old = layers.shift(); if (old && old.el.parentNode) old.el.parentNode.removeChild(old.el); } }, CROSSFADE_MS + 50);
  }

  void rowsCache().then(async (rows) => {
    const list = buildPlaylist(rows);
    if (!alive || !list.length) return;
    let i = Math.floor(Date.now() / 1000) % list.length; // start somewhere different each time
    // a slide's logo loads alongside its backdrop (one slide ahead), and the one after that is
    // prefetched too (kept decoded by the browser), so a caption rarely waits for its logo
    const logoOf = (sl: Slide): Promise<LoadedLogo | null> | null => {
      const url = sl.logo ? artUrl(sl.logo.logo, SS_LOGO_W, SS_LOGO_H) : undefined;
      return url ? loadLogo(url) : null;
    };
    type Ready = [Slide, HTMLImageElement, Promise<LoadedLogo | null> | null];
    const next = async (): Promise<Ready | null> => {
      for (let tries = 0; tries < list.length; tries++) {
        const sl = list[i % list.length];
        i++;
        const logo = logoOf(sl); // in parallel with the backdrop
        const src = artUrl(sl.art, 1920, 1080);
        const img = src ? await load(src) : null;
        if (img) {
          if (list.length > 2) { const after = list[i % list.length]; if (after.logo) void logoOf(after); } // prefetch
          return [sl, img, logo];
        }
      }
      return null;
    };
    let upcoming = await next();
    const step = async () => {
      if (!alive || !upcoming) return;
      present(upcoming[0], upcoming[1], upcoming[2]);
      const started = Date.now();
      const again = (u: Ready): Ready => [u[0], u[1].cloneNode() as HTMLImageElement, logoOf(u[0])];
      upcoming = list.length > 1 ? await next() : upcoming && again(upcoming);
      later(() => void step(), Math.max(0, SLIDE_MS - (Date.now() - started)));
    };
    void step();
  });

  return {
    stop() {
      alive = false;
      timers.forEach((t) => clearTimeout(t));
      el.classList.remove("in");
      el.classList.add("leaving");
      setTimeout(() => { if (el.parentNode) el.parentNode.removeChild(el); }, 300);
    },
  };
}

/**
 * The key that woke the screensaver: only that press is swallowed — its auto-repeats while it is
 * held and its key-up — never a later press. Per key code, the time of its last keydown; an entry
 * with no keydown for [STALE_MS] is a lost key-up (as in ui/keyRepeat.ts) and is dropped, so a key
 * whose key-up never comes is not swallowed for good. webOS sends no key-up for Back at all: a Back
 * that wakes is swallowed on its first keydown (and the TV-flagged repeats of that press) only, so
 * the next Back always goes through. Time is injectable (unit tests).
 */
export class WakeKeys {
  private downAt = new Map<number, number>();

  constructor(private now: () => number = () => Date.now()) {}

  /** A keydown of [code] woke the screensaver (that keydown is swallowed by the caller). */
  woke(code: number): void { this.downAt.set(code, this.now()); }

  /** A raw keydown ([repeat] = `e.repeat`): true when it is still the waking press (swallow it). */
  keyDown(code: number, repeat: boolean): boolean {
    const last = this.downAt.get(code);
    if (last === undefined) return false;
    const t = this.now();
    // Back: no key-up on webOS, so a keydown without the TV's repeat flag is a new press
    const fresh = t - last <= STALE_MS && (repeat || actionOf(code) !== "back");
    if (!fresh) { this.downAt.delete(code); return false; }
    this.downAt.set(code, t);
    return true;
  }

  /** A raw key-up: true when it ends the waking press (swallow it). */
  keyUp(code: number): boolean { return this.downAt.delete(code); }

  /** The app lost the keyboard (blurred, hidden): its key-ups go elsewhere. */
  clear(): void { this.downAt.clear(); }
}

/**
 * Wire the idle clock to the app (once, at boot). Input is watched in the capture phase on
 * window, so a key that wakes the screensaver is swallowed before main.ts / the screens see it
 * (its repeats too, until it is released — [WakeKeys]).
 */
export function installScreensaver(app: App, host: HTMLElement): void {
  const idle = new IdleTimer();
  let shown: { stop(): void } | null = null;
  const swallowing = new WakeKeys();
  let cache: { at: number; rows: Promise<Row[]> } | null = null;
  onServersChanged(() => { cache = null; }); // other servers, Kids on / off: other titles
  const params = new URLSearchParams(location.search);
  const debugSeconds = app.demo ? parseInt(params.get("ss") ?? "0", 10) || 0 : 0;

  const rows = (): Promise<Row[]> => {
    if (!cache || Date.now() - cache.at > 15 * 60_000) {
      cache = { at: Date.now(), rows: (app.demo ? Promise.resolve(demoRows()) : homeRows(app.apis())).catch(() => [] as Row[]) };
    }
    return cache.rows;
  };

  const wake = (): boolean => {
    idle.input();
    if (!shown) return false;
    shown.stop();
    shown = null;
    return true;
  };

  window.addEventListener("keydown", (e) => {
    if (swallowing.keyDown(e.keyCode, e.repeat)) { e.preventDefault(); e.stopImmediatePropagation(); return; }
    if (wake()) { swallowing.woke(e.keyCode); e.preventDefault(); e.stopImmediatePropagation(); }
  }, true);
  window.addEventListener("keyup", (e) => {
    if (swallowing.keyUp(e.keyCode)) { e.preventDefault(); e.stopImmediatePropagation(); }
  }, true);
  window.addEventListener("blur", () => swallowing.clear());
  window.addEventListener("wheel", (e) => { if (wake()) { e.preventDefault(); e.stopImmediatePropagation(); } }, { capture: true, passive: false });
  // a real move only: Chrome re-fires mousemove when the page changes under a still pointer
  let lx = -1, ly = -1;
  window.addEventListener("mousemove", (e) => {
    if (e.clientX === lx && e.clientY === ly) return;
    lx = e.clientX; ly = e.clientY;
    wake();
  }, true);
  window.addEventListener("click", (e) => { if (wake()) { e.preventDefault(); e.stopImmediatePropagation(); } }, true);
  document.addEventListener("visibilitychange", () => { swallowing.clear(); if (!document.hidden) wake(); });

  // one cheap check a second (no per-frame work)
  setInterval(() => {
    const top = app.top;
    const delay = idleMs(getStr(app.store.settings(), P.SCREENSAVER), debugSeconds);
    // mobile mode (phones / tablets): no screensaver — the device dims and locks itself
    if (!top || !top.screensaver || delay === null || document.hidden || (BROWSER_BUILD && isMobile())) { if (shown) wake(); else if (!top || !top.screensaver) idle.input(); return; }
    if (!shown && idle.due(delay)) shown = showScreensaver(app, host, rows);
  }, 1000);
}
