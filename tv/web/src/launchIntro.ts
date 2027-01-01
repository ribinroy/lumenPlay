/**
 * Cold-start intro (Android: ui/components/LaunchIntro.kt; mock: mock/icons/animated). The
 * Spectrum mark animates itself into place: the white card zooms in alone, swings to −20° on its
 * bottom-left corner, then swings quickly back and leaves the amber, violet and cyan cards behind
 * as it passes their angles, settling on the static logo (1.35 s). The app loads underneath; the
 * overlay holds the final logo until the first screen has content (at most 4 s), then fades out
 * (0.3 s). Any remote key or pointer click skips it (0.15 s fade) and is swallowed.
 *
 * Rendering: four absolutely positioned divs (three coloured cards + the white front card with
 * its play glyph), each its own compositor layer, moved by CSS transform / opacity only. The pose
 * functions below are sampled every 10 ms into Web Animations keyframes, so the motion runs on
 * the compositor thread: no per-frame JS, no repaint, and Home building its rows underneath
 * can't make it stutter. Without `Element.animate` (tests) a requestAnimationFrame loop writes
 * the same transforms per frame.
 */

import { DEMO_BUILD } from "./buildTarget";

// ── pose engine (IntroMotion), in the logo's 100-unit space (viewBox 12..88) ─────────────────

export const DURATION = 1.35;
export const MAX_HOLD_S = 4;
export const FADE_S = 0.3;
export const SKIP_FADE_S = 0.15;

/** A card pose: bottom-left corner (x, y) and angle in degrees. */
export interface Pose { x: number; y: number; angle: number }

function rotAbout(x: number, y: number, deg: number, cx = 50, cy = 56): [number, number] {
  const r = (deg * Math.PI) / 180;
  const c = Math.cos(r), s = Math.sin(r), dx = x - cx, dy = y - cy;
  return [cx + dx * c - dy * s, cy + dx * s + dy * c];
}

const START: Pose = { x: 22, y: 69, angle: -20 };
const FINAL: Pose = (() => { const p = rotAbout(26, 74, 8); return { x: p[0], y: p[1], angle: 8 }; })();

export interface Card { color: string; angle: number; home: Pose }

function card0(color: string, angle: number, dx: number, dy: number): Card {
  const p = rotAbout(26 - dx, 74 - dy, angle);
  return { color, angle, home: { x: p[0], y: p[1], angle } };
}

/** Amber, violet, cyan: offset + fan angle (the static logo's cards). */
export const CARDS: Card[] = [
  card0("#ffb35c", -18, 6, 8),
  card0("#9b7bff", -9, 4, 6),
  card0("#38d0e6", 0, 2, 4),
];

const clamp = (v: number) => Math.min(1, Math.max(0, v));
const lerp = (a: number, b: number, u: number) => a + (b - a) * u;
export const easeInOut = (u: number) => (u < 0.5 ? 4 * u * u * u : 1 - Math.pow(-2 * u + 2, 3) / 2);
const easeOut = (u: number) => 1 - Math.pow(1 - u, 3);
const backOut = (u: number) => { const k = 2.2; return 1 + (k + 1) * Math.pow(u - 1, 3) + k * Math.pow(u - 1, 2); };
const seg = (t: number, t0: number, t1: number) => clamp((t - t0) / (t1 - t0));

export function zoom(t: number): number { return t < 0.35 ? backOut(seg(t, 0, 0.35)) : 1; }

export function front(t: number): Pose {
  let a: number;
  if (t < 0.78) a = lerp(0, -20, easeInOut(seg(t, 0.42, 0.78)));          // swing out, corner pinned
  else if (t < 1.1) a = lerp(-20, 11, easeOut(seg(t, 0.78, 1.1)));        // fast swing back (overshoot)
  else a = lerp(11, 8, easeInOut(seg(t, 1.1, DURATION)));                 // settle on the logo
  const u = t < 0.78 ? 0 : (a + 20) / 28;
  return { x: lerp(START.x, FINAL.x, u), y: lerp(START.y, FINAL.y, u), angle: a };
}

/** null = not visible yet. Rides under the front card until the front reaches its angle. */
export function card(t: number, c: Card, f: Pose): { pose: Pose; alpha: number } | null {
  if (t < 0.78) return null;
  const ride = clamp((f.angle + 20) / (c.angle + 24));
  const e = easeInOut(ride);
  return {
    pose: { x: lerp(f.x, c.home.x, e), y: lerp(f.y, c.home.y, e), angle: Math.min(f.angle, c.angle) },
    alpha: clamp(ride / 0.12),
  };
}

// ── when to show it ────────────────────────────────────────────────────────────────────────

/**
 * Not for demo deep previews (`?demo&screen=…`, `?demo&keys=…`), screenshots (`?still`), tests
 * (`?nointro`), or with reduced motion requested (Android: system animations off).
 */
export function introWanted(search: string, reducedMotion: boolean): boolean {
  const p = new URLSearchParams(search);
  if (p.has("nointro") || p.has("still") || reducedMotion) return false;
  if (DEMO_BUILD && p.has("demo") && (p.has("screen") || p.has("keys"))) return false;
  return true;
}

/**
 * The first screen has shown its first content: Welcome (built at once), Home with cards, or
 * Home settled on its empty / unreachable greeting. Any other screen on top counts as ready.
 */
export function firstContentShown(root: HTMLElement): boolean {
  const scr = root.lastElementChild;
  if (!scr) return false;
  if (!scr.classList.contains("home")) return true;
  if (scr.querySelector(".track > *")) return true;
  const greet = scr.querySelector(".details-content.empty .hero-title");
  return !!greet && !!greet.textContent;
}

// ── rendering ──────────────────────────────────────────────────────────────────────────────

/** The mark's box: Android's 150 dp at 2×; the logo's 76 units across it. */
const BOX = 300;
const K = BOX / 76;
const CW = 56 * K, CH = 38 * K;
/** Transparent padding round each card so its straight edges are anti-aliased inside the layer. */
const PAD = 2;
const PLAY = "M48.6,49.3 Q48.6,47.5 50.2,48.4 L61,54.3 Q62.1,55 61,55.7 L50.2,61.6 Q48.6,62.5 48.6,60.7 Z";

const f3 = (v: number) => v.toFixed(3);
/** translate(P) rotate(angle) about the card's bottom-left corner (its transform-origin). */
function poseCss(p: Pose): string {
  return `translate(${f3((p.x - 12) * K)}px,${f3((p.y - 12) * K - CH)}px) rotate(${f3(p.angle)}deg)`;
}
/** …and the front card's zoom about the logo point (54, 55). */
function frontCss(p: Pose, z: number): string {
  const px = 28 * K, py = -19 * K;
  return `${poseCss(p)} translate(${f3(px)}px,${f3(py)}px) scale(${z.toFixed(4)}) translate(${f3(-px)}px,${f3(-py)}px)`;
}

interface Frame { front: string; cards: Array<{ transform: string; opacity: number }> }

export function frameAt(t: number): Frame {
  const f = front(t);
  return {
    front: frontCss(f, zoom(t)),
    cards: CARDS.map((c) => {
      const r = card(t, c, f);
      // hidden: parked under the front card (same transform list, so keyframes interpolate)
      return r ? { transform: poseCss(r.pose), opacity: r.alpha } : { transform: poseCss(f), opacity: 0 };
    }),
  };
}

function div(cls: string, style = ""): HTMLDivElement {
  const d = document.createElement("div");
  d.className = cls;
  if (style) d.setAttribute("style", style);
  return d;
}

export interface IntroOptions {
  /** #stage: the overlay is placed over #app (not inside it, which App.reset clears). */
  stage: HTMLElement;
  /** #app: its scale is copied, and its screens are watched for the first content. */
  root: HTMLElement;
  search?: string;
}

/**
 * Show the intro over the app. `?introt=0.8` freezes it at that second (frame comparisons with
 * the mock's `?solo&t=`); it then stays until a key is pressed.
 */
export function launchIntro(o: IntroOptions): void {
  const params = new URLSearchParams(o.search ?? location.search);
  const frozen = params.has("introt") ? Math.min(DURATION, Math.max(0, parseFloat(params.get("introt") ?? "0") || 0)) : -1;

  const cardStyle = `left:${-PAD}px;top:${-PAD}px;width:${f3(CW + 2 * PAD)}px;height:${f3(CH + 2 * PAD)}px;` +
    `padding:${PAD}px;border-radius:${f3(8 * K + PAD)}px;transform-origin:${PAD}px ${f3(CH + PAD)}px`;
  const cards = CARDS.map((c) => div("intro-card", `${cardStyle};background-color:${c.color};opacity:0`));
  const frontEl = div("intro-card intro-front", cardStyle);
  frontEl.innerHTML = `<svg viewBox="26 36 56 38" width="100%" height="100%"><path d="${PLAY}" fill="#141b31"/></svg>`;
  const mark = div("intro-mark");
  cards.forEach((c) => mark.appendChild(c));
  mark.appendChild(frontEl);
  const overlay = div("intro");
  overlay.appendChild(mark);

  const fit = () => { overlay.style.transform = o.root.style.transform; };
  fit();
  window.addEventListener("resize", fit);
  o.stage.appendChild(overlay);

  const apply = (fr: Frame) => {
    frontEl.style.transform = fr.front;
    fr.cards.forEach((c, i) => { cards[i].style.transform = c.transform; cards[i].style.opacity = String(c.opacity); });
  };

  // ── input: any key / click skips, and nothing reaches the screen underneath ──
  let skip = false;
  let fadeAnim: Animation | null = null;
  const held: number[] = []; // keys pressed during the intro: their key-up is swallowed too
  let clickUntil = 0;
  const swallow = (e: Event) => { e.preventDefault(); e.stopImmediatePropagation(); };
  const onKeyDown = (e: KeyboardEvent) => {
    if (!overlay.parentNode) return;
    swallow(e);
    if (held.indexOf(e.keyCode) < 0) held.push(e.keyCode);
    doSkip();
  };
  const onKeyUp = (e: KeyboardEvent) => {
    const i = held.indexOf(e.keyCode);
    if (i >= 0) { held.splice(i, 1); swallow(e); }
    if (!overlay.parentNode && !held.length) window.removeEventListener("keyup", onKeyUp, true);
  };
  const onPointer = (e: Event) => {
    if (overlay.parentNode) { clickUntil = Date.now() + 1500; swallow(e); if (e.type === "mousedown" || e.type === "click") doSkip(); return; }
    // the mouseup / click that ends a press begun on the intro
    if (Date.now() < clickUntil) { swallow(e); if (e.type === "click") clickUntil = 0; }
  };
  const onWheel = (e: Event) => { if (overlay.parentNode) swallow(e); };
  window.addEventListener("keydown", onKeyDown, true);
  window.addEventListener("keyup", onKeyUp, true);
  for (const t of ["mousedown", "mouseup", "click"]) window.addEventListener(t, onPointer, true);
  window.addEventListener("wheel", onWheel, { capture: true, passive: false });

  function finish(): void {
    if (!overlay.parentNode) return;
    overlay.parentNode.removeChild(overlay);
    window.removeEventListener("resize", fit);
    window.removeEventListener("keydown", onKeyDown, true);
    if (!held.length) window.removeEventListener("keyup", onKeyUp, true);
    window.removeEventListener("wheel", onWheel, true);
    setTimeout(() => { for (const t of ["mousedown", "mouseup", "click"]) window.removeEventListener(t, onPointer, true); }, 1500);
  }

  if (frozen >= 0) {
    apply(frameAt(frozen));
    return;
  }

  const animated = typeof (frontEl as Element & { animate?: unknown }).animate === "function";
  if (animated) {
    // the whole motion as compositor keyframes, sampled every 10 ms from the pose functions
    const steps = Math.round(DURATION * 100);
    const frames: Frame[] = [];
    for (let i = 0; i <= steps; i++) frames.push(frameAt((i / steps) * DURATION));
    const opts: KeyframeAnimationOptions = { duration: DURATION * 1000, easing: "linear", fill: "both" };
    frontEl.animate(frames.map((f) => ({ transform: f.front })), opts);
    cards.forEach((el, k) => el.animate(frames.map((f) => ({ transform: f.cards[k].transform, opacity: f.cards[k].opacity })), opts));
  }

  // fade: overlay alpha 1 → 0, the mark grows to 1.06× (Android: scale = 1 + (1 − fade) · 0.06)
  let fadeFrom = -1;
  function doSkip(): void {
    if (skip) return;
    skip = true;
    if (fadeAnim && fadeAnim.currentTime !== null) {
      // already fading: the rest runs at the skip speed (as Android's u = elapsed / SKIP_FADE_S)
      fadeAnim.currentTime = Math.min(FADE_S * 1000, Number(fadeAnim.currentTime) * (FADE_S / SKIP_FADE_S));
      fadeAnim.playbackRate = FADE_S / SKIP_FADE_S;
      markAnim?.(fadeAnim.currentTime as number);
    }
  }
  let markAnim: ((ms: number) => void) | null = null;
  function startFade(s: number): void {
    fadeFrom = s;
    if (!animated) return;
    const ms = (skip ? SKIP_FADE_S : FADE_S) * 1000;
    fadeAnim = overlay.animate([{ opacity: 1 }, { opacity: 0 }], { duration: ms, easing: "linear", fill: "forwards" });
    const grow = mark.animate([{ transform: "scale(1)" }, { transform: "scale(1.06)" }], { duration: ms, easing: "linear", fill: "forwards" });
    markAnim = (cur) => { grow.currentTime = cur; grow.playbackRate = FADE_S / SKIP_FADE_S; };
    fadeAnim.onfinish = finish;
  }

  let start = -1;
  const tick = (now: number) => {
    if (!overlay.parentNode) return;
    if (start < 0) start = now;
    const s = (now - start) / 1000;
    if (!animated) apply(frameAt(Math.min(s, DURATION)));
    const canLeave = (s >= DURATION && firstContentShown(o.root)) || s >= MAX_HOLD_S || skip;
    if (canLeave && fadeFrom < 0) startFade(s);
    if (fadeFrom >= 0 && !animated) {
      const u = clamp((s - fadeFrom) / (skip ? SKIP_FADE_S : FADE_S));
      overlay.style.opacity = String(1 - u);
      mark.style.transform = `scale(${(1 + u * 0.06).toFixed(4)})`;
      if (u >= 1) { finish(); return; }
    }
    // safety net: a fade animation that never reports its end
    if (fadeFrom >= 0 && s - fadeFrom > FADE_S + 0.5) { finish(); return; }
    requestAnimationFrame(tick);
  };
  requestAnimationFrame(tick);
}
