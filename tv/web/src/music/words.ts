/**
 * The lyrics beside the cover on Now playing. Timed ones follow the song: the line being sung is lit and
 * in the middle; clicking one, or OK on it, goes there; scrolling by hand lets it rest for a while. Work
 * is only done when the line changes (a timer set for the next one), never per frame.
 */
import type { App } from "../app";
import { h } from "../ui/dom";
import { lineAt, untilNext, type Lyrics } from "./lyrics";
import { refKey, type Track } from "./model";
import { music } from "./store";

const KEEP = 20;
/** Scrolled by hand: followed again after this. */
const REST_MS = 4000;
let cache: Array<[string, Lyrics | null]> = [];

/** On their way: the Music page's row and Now playing may want the same ones at once. */
const coming: Record<string, Promise<Lyrics | null>> = {};
/** [t]'s lyrics from its servers, timed ones before plain; null = none. Only kept when every server answered. */
export function lyricsOf(app: App, t: Track): Promise<Lyrics | null> {
  const k = t.refs.map(refKey).join(" ");
  if (!coming[k]) { const done = (): void => { delete coming[k]; }; (coming[k] = read(app, t)).then(done, done); }
  return coming[k];
}
async function read(app: App, t: Track): Promise<Lyrics | null> {
  const k = t.refs.map(refKey).join(" ");
  const known = cache.filter((x) => x[0] === k)[0];
  if (known && t.refs.some((r) => music(app).source(r))) return known[1];
  let failed = false, asked = false, found: Lyrics | null = null;
  for (const r of t.refs) {
    const s = music(app).source(r);
    if (!s) { failed = true; continue; }
    if (found && found.timed) break;
    asked = true;
    try { const l = await s.lyrics(t); if (l && (!found || l.timed)) found = l; } catch { failed = true; }
  }
  if (asked && !failed) cache = cache.filter((x) => x[0] !== k).concat([[k, found]]).slice(-KEEP);
  return found;
}

export interface Words {
  /** The scrolling box. */
  el: HTMLElement;
  show(l: Lyrics | null): void;
  /** The song moved on, was sought, paused or goes on. */
  sync(): void;
  /** The focus came to [f] by the arrows: it is read, so the song isn't followed for now. */
  reveal(f: HTMLElement): void;
  /** What takes the focus: the line being sung, or the whole text. */
  entry(): HTMLElement | null;
  /** Plain lyrics have no lines to go through: the text scrolls; false = it is at its end. */
  scroll(dir: number): boolean;
  stop(): void;
}

/** [line]: each timed line as it is made, to make it do something. */
export function words(app: App, line: (el: HTMLElement, at: number) => void): Words {
  const p = music(app).player;
  const text = h("div", { class: "np-text" });
  const el = h("div", { class: "np-words" }, text);
  let now: Lyrics | null = null, lines: HTMLElement[] = [], on = -2, restUntil = 0;
  let timer: ReturnType<typeof setTimeout> | undefined;

  const rest = (): void => { restUntil = Date.now() + REST_MS; };
  for (const e of ["wheel", "touchmove"]) el.addEventListener(e, () => { rest(); schedule(); }, { passive: true });

  /** [f] to the middle: the box jumps and the text glides after it, so only the compositor moves. */
  function centre(f: HTMLElement, glide: boolean): void {
    const was = el.scrollTop, room = el.scrollHeight - el.clientHeight;
    const to = Math.max(0, Math.min(room, f.offsetTop + f.offsetHeight / 2 - el.clientHeight * 0.42));
    if (Math.abs(to - was) < 1) return;
    const m = glide ? /matrix\(.*,\s*([-\d.]+)\)/.exec(getComputedStyle(text).transform || "") : null;
    const y = to - was + (m ? Number(m[1]) : 0);
    text.style.transition = "none";
    text.style.transform = glide ? `translateY(${y.toFixed(1)}px)` : "";
    el.scrollTop = to;
    if (!glide) return;
    void text.offsetWidth;
    text.style.transition = "";
    text.style.transform = "";
  }
  function schedule(): void {
    if (timer) clearTimeout(timer);
    timer = undefined;
    if (!now || !now.timed || !el.isConnected) return;
    const next = p.state === "playing" ? untilNext(now, p.positionMs) : null, resting = restUntil - Date.now();
    const wait = resting > 0 ? Math.min(resting, next ?? Infinity) : next;
    if (wait !== null && isFinite(wait)) timer = setTimeout(me.sync, wait + 15);
  }

  const me: Words = {
    el,
    show(l) {
      if (timer) clearTimeout(timer);
      now = l; lines = []; on = -2; restUntil = 0;
      while (text.firstChild) text.removeChild(text.firstChild);
      text.style.transition = "none"; text.style.transform = "";
      el.scrollTop = 0;
      el.classList.toggle("plain", !!l && !l.timed);
      if (l && !l.timed) el.setAttribute("data-row", "words"); else el.removeAttribute("data-row");
      if (!l) return;
      l.lines.forEach((x, i) => {
        const d = h("div", { class: `np-line${x.text ? "" : " gap"}`, text: x.text || (l.timed ? "♪" : "\u00a0") });
        if (l.timed) { d.setAttribute("data-row", `w${i}`); line(d, x.at); }
        lines.push(d);
        text.appendChild(d);
      });
      me.sync();
    },
    sync() {
      if (!now || !now.timed || !el.isConnected) return;
      const i = lineAt(now, p.positionMs), resting = Date.now() < restUntil;
      if (i !== on) {
        const a = Math.min(on, i), b = Math.max(on, i);
        // a step touches two lines; a jump those in between
        for (let k = Math.max(0, a); k <= b && k < lines.length; k++) { lines[k].classList.toggle("on", k === i); lines[k].classList.toggle("sung", k < i); }
      }
      if (!resting && (i !== on || restUntil)) { centre(lines[Math.max(0, i)], on !== -2); restUntil = 0; }
      on = i;
      schedule();
    },
    reveal(f) { rest(); centre(f, true); schedule(); },
    entry: () => (now ? (now.timed ? lines[Math.max(0, lineAt(now, p.positionMs))] : el) : null),
    scroll(d) {
      const was = el.scrollTop;
      const to = Math.max(0, Math.min(el.scrollHeight - el.clientHeight, was + d * el.clientHeight * 0.4));
      if (Math.abs(to - was) < 1) return false;
      text.style.transition = "none";
      text.style.transform = `translateY(${(to - was).toFixed(1)}px)`;
      el.scrollTop = to;
      void text.offsetWidth;
      text.style.transition = ""; text.style.transform = "";
      return true;
    },
    stop() { if (timer) clearTimeout(timer); timer = undefined; restUntil = 0; },
  };
  return me;
}
