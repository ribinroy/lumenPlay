/** The pieces the music pages, the bar and Now playing share: glyphs, covers, tiles, sliders, the little equaliser. */
import { DEMO_BUILD } from "../buildTarget";
import { calm, movedBy } from "./arrive";
import { playPause } from "../ui/playPause";
import { demoArt } from "../demoArt";
import { clear, h, icon, revealArt } from "../ui/dom";
import { demoCover } from "./demoArt";
import { artAt, byline, refKey, songs, type MusicItem, type Track } from "./model";

const line = (d: string, w = 2): string => `<path d="${d}" fill="none" stroke="currentColor" stroke-width="${w}" stroke-linecap="round" stroke-linejoin="round"/>`;
const fill = (d: string): string => `<path d="${d}" fill="currentColor"/>`;
export const GLYPH = {
  play: fill("M8 5.3v13.4c0 .9 1 1.5 1.8 1l10.4-6.7c.7-.5.7-1.5 0-2L9.8 4.3C9 3.8 8 4.4 8 5.3Z"),
  pause: '<rect x="6.2" y="4.6" width="4.2" height="14.8" rx="1.3" fill="currentColor"/><rect x="13.6" y="4.6" width="4.2" height="14.8" rx="1.3" fill="currentColor"/>',
  next: fill("M5 6.1v11.8c0 .8.9 1.3 1.6.8l8.4-5.9v5.1a1.2 1.2 0 0 0 1.2 1.2h.6a1.2 1.2 0 0 0 1.2-1.2V6.1a1.2 1.2 0 0 0-1.2-1.2h-.6A1.2 1.2 0 0 0 15 6.1v5.1L6.6 5.3C5.9 4.8 5 5.3 5 6.1Z"),
  prev: fill("M19 6.1v11.8c0 .8-.9 1.3-1.6.8L9 12.8v5.1a1.2 1.2 0 0 1-1.2 1.2h-.6A1.2 1.2 0 0 1 6 17.9V6.1a1.2 1.2 0 0 1 1.2-1.2h.6A1.2 1.2 0 0 1 9 6.1v5.1l8.4-5.9c.7-.5 1.6 0 1.6.8Z"),
  shuffle: line("M3 7h3.2c1.7 0 3.2.9 4.1 2.3l3.4 5.4c.9 1.4 2.4 2.3 4.1 2.3H21M18.2 4.2 21 7l-2.8 2.8M21 7h-3.2c-1.3 0-2.5.5-3.4 1.4M3 17h3.2c1.3 0 2.5-.5 3.4-1.4M18.2 14.2 21 17l-2.8 2.8"),
  repeat: line("M4 11V9.5A3.5 3.5 0 0 1 7.5 6H20M17.2 3.2 20 6l-2.8 2.8M20 13v1.5a3.5 3.5 0 0 1-3.5 3.5H4M6.8 20.8 4 18l2.8-2.8"),
  queue: line("M4 6h16M4 11h9M4 16h6") + fill("M15 12.5v7l5.5-3.5Z"),
  low: fill("M4 9.3v5.4c0 .5.4.9.9.9h3l4.3 3.7c.6.5 1.5.1 1.5-.7V5.4c0-.8-.9-1.2-1.5-.7L7.9 8.4h-3c-.5 0-.9.4-.9.9Z") + line("M16.8 9a4.2 4.2 0 0 1 0 6"),
  volume: fill("M4 9.3v5.4c0 .5.4.9.9.9h3l4.3 3.7c.6.5 1.5.1 1.5-.7V5.4c0-.8-.9-1.2-1.5-.7L7.9 8.4h-3c-.5 0-.9.4-.9.9Z") + line("M16.8 9a4.2 4.2 0 0 1 0 6M19.3 6.5a7.8 7.8 0 0 1 0 11"),
  muted: fill("M4 9.3v5.4c0 .5.4.9.9.9h3l4.3 3.7c.6.5 1.5.1 1.5-.7V5.4c0-.8-.9-1.2-1.5-.7L7.9 8.4h-3c-.5 0-.9.4-.9.9Z") + line("M17 9.5l4.5 5M21.5 9.5l-4.5 5"),
  expand: line("M5.5 15 12 8.5 18.5 15", 2.3),
  more: '<circle cx="5.5" cy="12" r="1.8" fill="currentColor"/><circle cx="12" cy="12" r="1.8" fill="currentColor"/><circle cx="18.5" cy="12" r="1.8" fill="currentColor"/>',
  note: line("M9.5 17.5V5.8l9-2v11.7", 1.7) + '<circle cx="7" cy="17.5" r="2.5" fill="none" stroke="currentColor" stroke-width="1.7"/><circle cx="16" cy="15.5" r="2.5" fill="none" stroke="currentColor" stroke-width="1.7"/>',
  person: '<circle cx="12" cy="8.5" r="3.8" fill="none" stroke="currentColor" stroke-width="1.7"/>' + line("M4.8 19.5c1-3.4 3.8-5.2 7.2-5.2s6.2 1.8 7.2 5.2", 1.7),
  words: line("M5 7h14M5 12h9M5 17h11"),
  down: line("M5.5 9 12 15.5 18.5 9", 2.3),
  grip: [7, 12, 17].map((y) => `<circle cx="9" cy="${y}" r="1.55" fill="currentColor"/><circle cx="15" cy="${y}" r="1.55" fill="currentColor"/>`).join(""),
  stop: '<rect x="6" y="6" width="12" height="12" rx="2.6" fill="currentColor"/>',
  folder: line("M3.4 7.4c0-1.1.8-1.9 1.9-1.9h3.9l2.2 2.4h7.3c1.1 0 1.9.8 1.9 1.9v7c0 1.1-.8 1.9-1.9 1.9H5.3c-1.1 0-1.9-.8-1.9-1.9Z", 1.7),
  into: line("M9.5 5.5 16 12l-6.5 6.5", 2.2),
  close: line("M6.5 6.5l11 11M17.5 6.5l-11 11", 2.2),
};
export type Glyph = keyof typeof GLYPH;
export const glyph = (g: Glyph, cls = ""): SVGSVGElement => icon(GLYPH[g], `mu-i ${cls}`.trim());
/** Swap the glyph of [el] (only when it changed: no flicker while the song runs). */
export function setGlyph(el: HTMLElement, g: Glyph): void {
  if (el.getAttribute("data-g") === g) return;
  el.setAttribute("data-g", g);
  clear(el);
  el.appendChild(glyph(g));
}

/** Where the picture really is: the demo draws its own. */
export function artSrc(art: string | undefined, px: number): string | undefined {
  const url = artAt(art, px);
  if (!url) return undefined;
  if (DEMO_BUILD && url.indexOf("cover:") === 0) return demoCover(url.slice(6, url.lastIndexOf("|")), px);
  if (DEMO_BUILD && url.indexOf("face:") === 0) return demoArt("person", url.slice(5, url.lastIndexOf("|")), px, px);
  return url;
}

/** Pictures that failed to load when last asked for, and who wants to know (the system's media controls: keys.ts). */
const lost: Record<string, boolean> = {};
const lostHeard: Array<(art: string) => void> = [];
export const artLost = (art: string | undefined): boolean => !!art && !!lost[art];
export function onArtLost(f: (art: string) => void): void { lostHeard.push(f); }

let blank: string | undefined;
/** The note on its gradient as a picture of its own (`.pc-fallback` with `.mu-none`), for where no page is: drawn once, when first needed. */
export function noCoverSrc(): string {
  if (blank !== undefined) return blank;
  const s = 480, cv = document.createElement("canvas"), c = cv.getContext("2d");
  if (!c) return (blank = "");
  cv.width = cv.height = s;
  const g = c.createLinearGradient(0, 0, s, s);
  g.addColorStop(0, "#26324a"); g.addColorStop(0.5, "#1d2433"); g.addColorStop(1, "#151a24");
  c.fillStyle = g;
  c.fillRect(0, 0, s, s);
  c.translate(s * 0.3, s * 0.3);
  c.scale(s * 0.4 / 24, s * 0.4 / 24);
  c.strokeStyle = "rgba(255, 255, 255, .28)";
  c.lineWidth = 1.7; c.lineCap = c.lineJoin = "round";
  for (const d of ["M9.5 17.5V5.8l9-2v11.7", "M4.5 17.5a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0", "M13.5 15.5a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0"]) c.stroke(new Path2D(d));
  return (blank = cv.toDataURL("image/png"));
}

/** Covers made but not asked for yet: they come near the view first ([loadNear]). */
const later = new WeakMap<Element, () => void>();

/**
 * [box] shows [art], the way the film cards show theirs (revealArt, `.pc-loading`, `.pc-fallback`):
 * a shimmer while it is on its way, revealed once decoded; none or failed: the gradient, with a note (a
 * person for artists). A picture already there stays until the next one covers it. [wait]: see [loadNear].
 * [dir]: another song's: once decoded it slides over the old one, 1 = from below, -1 = from above.
 */
export function setCover(box: HTMLElement, art: string | undefined, px: number, round = false, wait = false, dir = 0): void {
  const key = `${art || "-"}@${px}`;
  if (box.getAttribute("data-art") === key) return;
  box.setAttribute("data-art", key);
  later.delete(box);
  box.removeAttribute("data-later");
  const old: Element[] = [];
  const was = box.querySelectorAll(".mu-art, .mu-none");
  for (let i = 0; i < was.length; i++) { if (was[i].classList.contains("in") || was[i].hasAttribute("data-on")) old.push(was[i]); else box.removeChild(was[i]); }
  const last = old[old.length - 1] as HTMLElement | undefined;
  if (last && last.getAttribute("data-k") === key) return; // back to what is still there
  const gone = (): void => { for (const o of old) if (o.parentNode) o.parentNode.removeChild(o); };
  const pic = h("div", { class: "pc-art mu-art", "data-k": key });
  box.classList.remove("pc-fallback", "pc-loading");
  box.insertBefore(pic, old.length ? old[old.length - 1].nextSibling : box.firstChild);
  const none = (): void => { gone(); box.classList.remove("pc-loading"); box.classList.add("pc-fallback"); box.insertBefore(glyph(round ? "person" : "note", "mu-none"), pic.nextSibling); };
  if (!art) { none(); return; }
  if (!old.length) box.classList.add("pc-loading");
  const go = (): void => {
    const src = artSrc(art, px);
    if (!src) { none(); return; }
    revealArt(pic, src, (img) => {
      if (pic.parentNode !== box) return; // another one was asked for meanwhile
      if (!img === !lost[art]) { lost[art] = !img; lostHeard.forEach((f) => f(art)); }
      if (!img) { none(); return; }
      box.classList.remove("pc-loading");
      pic.setAttribute("data-on", ""); // it counts from here, not from its "in" two frames on: the old ones are leaving
      if (old.length) setTimeout(() => { gone(); if (swaps.get(box) === pic) box.classList.remove("mu-swap"); }, dir ? SLIDE_MS : REVEAL_MS);
      if (dir && last && !calm()) slide(box, old as HTMLElement[], pic, dir);
    });
  };
  if (!wait) { go(); return; }
  later.set(box, go);
  box.setAttribute("data-later", "");
}
const REVEAL_MS = 500; // --d-reveal and a little

const SLIDE_MS = 740; // music.css mu-swap and a little
const swaps = new WeakMap<HTMLElement, HTMLElement>();
/** [pic] comes in over [old], which makes way; one still on its way itself stays where it is, under it. */
function slide(box: HTMLElement, old: HTMLElement[], pic: HTMLElement, dir: number): void {
  const at = old.map((o) => movedBy(o)[2]), still = at.every((y) => Math.abs(y) < 2);
  old.forEach((o, i) => {
    o.classList.remove("mu-pic-in", "mu-pic-out");
    o.style.setProperty("--roll", String(dir));
    if (still) o.classList.add("mu-pic-out"); else { o.style.transition = "none"; o.style.transform = `translateY(${at[i].toFixed(1)}px)`; }
  });
  pic.style.setProperty("--roll", String(dir));
  pic.classList.add("mu-pic-in");
  box.style.setProperty("--from", String(movedBy(box)[0]));
  box.classList.remove("mu-swap");
  void box.offsetWidth; // from its start, also when one was running
  box.classList.add("mu-swap");
  swaps.set(box, pic);
}

/** Ask for the waiting covers under [root] that are in or near the window. */
export function loadNear(root: HTMLElement): void {
  const all = root.querySelectorAll("[data-later]");
  if (!all.length) return;
  const w = window.innerWidth, hh = window.innerHeight;
  for (let i = 0; i < all.length; i++) {
    const r = all[i].getBoundingClientRect();
    if (r.bottom < -hh * 0.6 || r.top > hh * 1.6 || r.right < -w * 0.5 || r.left > w * 1.5) continue;
    const go = later.get(all[i]);
    later.delete(all[i]);
    all[i].removeAttribute("data-later");
    if (go) go();
  }
}
export function cover(cls: string, art: string | undefined, px: number, round = false, wait = false): HTMLElement {
  const box = h("div", { class: `mu-cover ${cls}${round ? " round" : ""}` });
  setCover(box, art, px, round, wait);
  return box;
}

export const equaliser = (): HTMLElement => h("i", { class: "mu-eq" }, h("b"), h("b"), h("b"), h("b"));

export function subtitle(m: MusicItem): string {
  if (m.type === "artist") return "Artist";
  if (m.type === "playlist") return m.tracks ? songs(m.tracks) : "Playlist";
  return byline(m);
}

/** Play, or pause while [playing] (ui/playPause.ts). */
export const toggleIcon = (playing: boolean): HTMLElement => playPause(GLYPH.play, GLYPH.pause, playing);

/** How a tile comes in: [delay] ms after the page (the film cards' staggered entrance), its cover once near the view. */
export interface Entrance { px?: number; delay?: number; wait?: boolean }
/** The [i]-th card's delay, as in the film rows. */
export const entry = (i: number): number => Math.min(i, 6) * 30;

/** A cover with its name; the round button on it plays at once. [row] = its focus row. */
export function tile(m: MusicItem, row: string, o: Entrance = {}, playing = false): HTMLElement {
  const round = m.type === "artist";
  const c = cover("", m.art, o.px || 240, round, o.wait);
  const play = h("span", { class: "mu-play", "data-play": "", role: "button", "aria-label": `Play ${m.title}` });
  play.appendChild(toggleIcon(playing));
  const face = round ? h("div", { class: "mu-face" }, c, play) : c;
  if (!round) c.appendChild(play);
  return h("div", { class: `mu-tile${round ? " artist" : ""}${o.delay === undefined ? "" : " pc-enter"}`, style: o.delay ? `animation-delay:${o.delay}ms` : "", "data-row": row, "data-ref": m.refs.map(refKey).join(" "), "aria-label": m.title }, face,
    h("div", { class: "mu-name", text: m.title }), round ? null : h("div", { class: "mu-sub", text: subtitle(m) }));
}

export interface Slider { el: HTMLElement; /** It stands for [at] now (drawn too, unless [draw] is someone else's: [press]). */ show(at: number): void; /** Only the picture: on its way to where it stands. */ draw(at: number): void; step(by: number): void; readonly dragging: boolean }
/**
 * A track with a knob: drag or click it, or ← / → while it has the focus. [live]: told while it is
 * dragged (volume); else only where it is let go (seeking).
 */
export function slider(o: { /** Its focus row; none = not for the arrows. */ row?: string; /** Full at the top. */ upright?: boolean; label: string; cls?: string; live?: boolean; set(at: number): void; moving?(at: number): void; /** Pressed there, not dragged yet: the owner draws it ([Slider.draw]). */ press?(at: number): void }): Slider {
  const bar = h("i", { class: "mu-fill" }), run = h("div", { class: "mu-run" }, h("i", { class: "mu-knob" }));
  const el = h("div", { class: `mu-slide ${o.cls || ""}${o.upright ? " upright" : ""}`, role: "slider", "aria-label": o.label, "aria-valuemin": 0, "aria-valuemax": 100 }, h("div", { class: "mu-rule" }, bar), run);
  if (o.row) el.setAttribute("data-row", o.row);
  let at = 0, drag = false, from: number[] | null = null;
  const draw = (v: number): void => {
    bar.style.transform = `scale${o.upright ? "Y" : "X"}(${v.toFixed(4)})`;
    run.style.transform = o.upright ? `translateY(${(-v * 100).toFixed(2)}%)` : `translateX(${(v * 100).toFixed(2)}%)`;
  };
  const stand = (v: number): void => { at = Math.max(0, Math.min(1, v || 0)); el.setAttribute("aria-valuenow", String(Math.round(at * 100))); };
  const paint = (v: number): void => { stand(v); draw(at); };
  const where = (e: PointerEvent): number => { const r = el.getBoundingClientRect(); return o.upright ? (r.height ? (r.bottom - e.clientY) / r.height : 0) : r.width ? (e.clientX - r.left) / r.width : 0; };
  el.addEventListener("pointerdown", (e) => {
    if (e.button) return;
    drag = true;
    el.classList.add("drag");
    try { el.setPointerCapture(e.pointerId); } catch { /* */ }
    from = null;
    if (o.press) { from = [e.clientX, e.clientY]; stand(where(e)); o.press(at); return; }
    paint(where(e));
    if (o.live) o.set(at); else if (o.moving) o.moving(at);
  });
  el.addEventListener("pointermove", (e) => {
    if (!drag) return;
    // a click's little shake isn't a drag yet; a drag stays under the finger
    if (from) { if (Math.abs(e.clientX - from[0]) < 4 && Math.abs(e.clientY - from[1]) < 4) return; from = null; }
    paint(where(e)); if (o.live) o.set(at); else if (o.moving) o.moving(at);
  });
  const up = (ok: boolean) => (): void => { if (!drag) return; drag = false; el.classList.remove("drag"); if (ok) o.set(at); };
  el.addEventListener("pointerup", up(true));
  el.addEventListener("pointercancel", up(false));
  return { el, show(v) { if (drag) return; if (o.press) stand(v); else paint(v); }, draw, step(by) { paint(at + by); o.set(at); }, get dragging() { return drag; } };
}

/** The song, for marking it in a list. */
export const isTrack = (a: Track | null, b: Track): boolean => !!a && a.refs.some((x) => b.refs.some((y) => refKey(x) === refKey(y)));
