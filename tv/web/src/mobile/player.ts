/**
 * The player in mobile mode (browser build only: screens/player.ts calls this behind
 * `BROWSER_BUILD`, so neither the call nor this module reaches the TV packages; the look is
 * styles/mobile/player.css).
 *
 * - its own Back button (top left, inside the OSD: it fades with the controls; Back exits the
 *   player) and a fullscreen button (top right) where the page can go fullscreen — or, on
 *   iPhone Safari, the <video> element's own fullscreen;
 * - outside mobile mode (a desktop / a TV's browser) the same fullscreen toggle serves the
 *   controls row's Fullscreen button (playerOsd.ts) and the F key; entered there, it is left
 *   with the player too;
 * - fullscreen on start (the tap that opened the player is the user gesture) and, on phones,
 *   `screen.orientation.lock("landscape")` where the browser allows it; both undone on exit;
 * - the scrubber dragged by touch (pointer events, captured): the player shows the trick-play
 *   preview and the chapter under the finger, one real seek on release;
 * - taps: a touch's emulated mouse hover is told apart from a real mouse ([touchRecent]).
 *
 * The behaviour only runs while `html.m` is set (the mode follows resizes); the elements exist
 * in every browser-build player but are hidden outside mobile mode. Pure parts are unit-tested.
 */
import { isMobile } from "./kit";
import { CUE_BASE_PX } from "../prefs";

/** A touch's emulated mouse events arrive this soon after it (ms). */
const TOUCH_MOUSE_MS = 1000;

/** A player put the page in fullscreen (Up Next's next player inherits it; the last one leaves). */
let ownFs = false;

/** Fraction (0…1) of the scrubber at [clientX], for a track at [left] that is [width] wide. Pure. */
export function scrubFraction(clientX: number, left: number, width: number): number {
  if (!(width > 0)) return 0;
  return Math.max(0, Math.min(1, (clientX - left) / width));
}

/** The time (ms) at [clientX] on the scrubber: never past the last second (as a key seek). Pure. */
export function scrubTime(clientX: number, left: number, width: number, durationMs: number): number {
  if (!(durationMs > 0)) return 0;
  return Math.min(Math.max(0, durationMs - 1000), scrubFraction(clientX, left, width) * durationMs);
}

/**
 * Left edge (px, in the player's box) of the [boxW] wide preview centred over [fraction] of a
 * track at [trackLeft] / [trackW]; the [visibleW] wide picture inside it stays [margin] px clear
 * of the [viewW] wide screen's edges. Pure.
 */
export function previewLeft(fraction: number, trackLeft: number, trackW: number, boxW: number, visibleW: number, viewW: number, margin: number): number {
  const centre = trackLeft + trackW * Math.max(0, Math.min(1, fraction));
  const lo = margin + visibleW / 2, hi = viewW - margin - visibleW / 2;
  const c = hi < lo ? viewW / 2 : Math.max(lo, Math.min(hi, centre));
  return c - boxW / 2;
}

/**
 * Subtitle CSS (prefs.ts cueCss: px sized for the 1080-line TV canvas) for mobile mode: scoped to
 * `html.m`, each font size the same share of the picture's height (letterboxed 16:9 in portrait),
 * never under 14 px at the normal size. Pure.
 */
export function mobileCueCss(css: string): string {
  return css.replace(/font-size:([\d.]+)px/g, (_m, px: string) => {
    const k = Number(px) / CUE_BASE_PX; // the size setting (CUE_BASE_PX = normal)
    const r = (n: number) => +(n * k).toFixed(2);
    return `font-size:max(${r(14)}px,min(${r(4.26)}vh,${r(2.4)}vw))`;
  }).replace(/(^|\})\s*([^{}]+)\{/g, (_m, end: string, sel: string) => `${end}html.m ${sel.trim()}{`);
}

export interface PlayerTouchHost {
  /** The player screen (`.screen.player`) and its pieces. */
  el: HTMLElement;
  osd: HTMLElement;
  scrub: HTMLElement;
  /** The <video> (null: Samsung AVPlay). */
  video: HTMLVideoElement | null;
  durationMs(): number;
  /** A drag on the scrubber started / moved to [ms] (the player holds it as its pending seek). */
  scrubTo(ms: number, first: boolean): void;
  /** The finger lifted (true: seek there) or the drag was cancelled (false). */
  scrubEnd(commit: boolean): void;
  /** The page went in / out of fullscreen (any layout: the desktop / TV Fullscreen button repaints). */
  fsChanged?(on: boolean): void;
}

export interface PlayerTouch {
  /** The last touch was this recent: a mouse event now is its emulation, not a real mouse. */
  touchRecent(): boolean;
  /** A click the player should handle itself: "exit" (Back), "fullscreen", null = not ours. */
  hit(t: Element): "exit" | "fullscreen" | null;
  toggleFullscreen(): void;
  /** The page itself can go fullscreen (requestFullscreen; not iPhone Safari). */
  readonly pageFullscreen: boolean;
  /** The page is fullscreen now. */
  fullscreen(): boolean;
  /** Place the trick-play preview over [fraction] of the scrubber (mobile geometry). */
  placePreview(preview: HTMLElement, fraction: number): void;
  destroy(): void;
}

const BACK = '<svg viewBox="0 0 24 24"><path d="M14.5 5.5L8 12l6.5 6.5"/></svg>';
const FS = '<svg viewBox="0 0 24 24" class="mp-fs-in"><path d="M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5"/></svg>' +
  '<svg viewBox="0 0 24 24" class="mp-fs-out"><path d="M9 4v5H4M20 9h-5V4M15 20v-5h5M4 15h5v5"/></svg>';

interface FsDoc { webkitFullscreenElement?: Element | null; webkitExitFullscreen?: () => void }
interface FsEl { webkitRequestFullscreen?: () => void }
interface IosVideo { webkitEnterFullscreen?: () => void; webkitSupportsFullscreen?: boolean }
interface LockableOrientation { lock?: (o: string) => Promise<void>; unlock?: () => void }

function fsElement(): Element | null {
  return document.fullscreenElement ?? (document as unknown as FsDoc).webkitFullscreenElement ?? null;
}

/** Wire the mobile player onto [host] (every browser-build player; behaviour only in `html.m`). */
export function playerTouch(host: PlayerTouchHost): PlayerTouch {
  const html = document.documentElement;
  const root = html as HTMLElement & FsEl;
  const pageFs = typeof root.requestFullscreen === "function" || typeof root.webkitRequestFullscreen === "function";
  const videoFs = !!host.video && typeof (host.video as unknown as IosVideo).webkitEnterFullscreen === "function";
  html.classList.add("m-player");
  if (host.video) {
    // iPhone Safari: play in the page (our OSD), not in its own fullscreen player
    host.video.setAttribute("playsinline", "");
    host.video.setAttribute("webkit-playsinline", "");
  }

  const back = document.createElement("div");
  back.className = "mp-exit";
  back.setAttribute("role", "button");
  back.setAttribute("aria-label", "Back");
  back.innerHTML = BACK;
  const fs = document.createElement("div");
  fs.className = "mp-fs";
  fs.setAttribute("role", "button");
  fs.setAttribute("aria-label", "Fullscreen");
  fs.innerHTML = FS;
  if (!pageFs && !videoFs) fs.style.display = "none";
  host.osd.appendChild(back);
  host.osd.appendChild(fs);

  let touchAt = -Infinity;
  const onTouch = () => { touchAt = Date.now(); };
  host.el.addEventListener("touchstart", onTouch, { passive: true });
  const onFsChange = () => {
    const on = !!fsElement();
    if (!on) ownFs = false;
    html.classList.toggle("m-fs", on);
  };
  onFsChange();
  const onFsEvent = () => { onFsChange(); if (host.fsChanged) host.fsChanged(!!fsElement()); };
  document.addEventListener("fullscreenchange", onFsEvent);
  document.addEventListener("webkitfullscreenchange", onFsEvent);
  function lockLandscape(): void {
    if (!html.classList.contains("m-phone")) return; // tablets: room enough either way
    const o = (typeof screen !== "undefined" ? screen.orientation : undefined) as LockableOrientation | undefined;
    if (o && typeof o.lock === "function") {
      try { o.lock("landscape").catch(() => undefined); } catch { /* not allowed here */ }
    }
  }

  function enterPage(): boolean {
    try {
      const p = typeof root.requestFullscreen === "function"
        ? root.requestFullscreen({ navigationUI: "hide" })
        : (root.webkitRequestFullscreen && root.webkitRequestFullscreen(), undefined);
      ownFs = true;
      if (p && typeof p.then === "function") p.then(lockLandscape, () => { ownFs = false; });
      else lockLandscape();
      return true;
    } catch { return false; }
  }

  function exitPage(): void {
    try {
      if (document.fullscreenElement && typeof document.exitFullscreen === "function") void document.exitFullscreen().catch(() => undefined);
      else if ((document as unknown as FsDoc).webkitFullscreenElement) (document as unknown as FsDoc).webkitExitFullscreen?.();
    } catch { /* already left */ }
  }

  function toggleFullscreen(): void {
    if (fsElement()) { exitPage(); return; }
    if (pageFs && enterPage()) return;
    // iPhone Safari: no page fullscreen — the video's own (native controls; Done comes back here)
    if (videoFs) { try { (host.video as unknown as IosVideo).webkitEnterFullscreen!(); } catch { /* not ready yet */ } }
  }

  // fullscreen as the player opens (the tap on Play is the gesture; without one it's refused)
  if (isMobile() && pageFs && !fsElement()) enterPage();

  // ── scrubber: drag by touch (pointer events; the TV / desktop click path stays for mice) ──
  let dragId: number | null = null;
  const at = (x: number) => {
    const r = host.scrub.getBoundingClientRect();
    return scrubTime(x, r.left, r.width, host.durationMs());
  };
  const down = (e: PointerEvent) => {
    if (!isMobile() || dragId !== null || (e.pointerType === "mouse" && e.button !== 0)) return;
    dragId = e.pointerId;
    try { host.scrub.setPointerCapture(e.pointerId); } catch { /* old engine */ }
    host.el.classList.add("mp-scrubbing");
    host.scrubTo(at(e.clientX), true);
    e.preventDefault();
  };
  const move = (e: PointerEvent) => {
    if (e.pointerId !== dragId) return;
    host.scrubTo(at(e.clientX), false);
  };
  const up = (e: PointerEvent) => {
    if (e.pointerId !== dragId) return;
    dragId = null;
    host.el.classList.remove("mp-scrubbing");
    host.scrubEnd(e.type === "pointerup");
  };
  host.scrub.addEventListener("pointerdown", down);
  host.scrub.addEventListener("pointermove", move);
  host.scrub.addEventListener("pointerup", up);
  host.scrub.addEventListener("pointercancel", up);

  return {
    touchRecent: () => Date.now() - touchAt < TOUCH_MOUSE_MS,
    hit(t) {
      if (!isMobile()) return null;
      if (back.contains(t)) return "exit";
      if (fs.contains(t)) return "fullscreen";
      return null;
    },
    toggleFullscreen,
    pageFullscreen: pageFs,
    fullscreen: () => !!fsElement(),
    placePreview(preview, fraction) {
      const box = host.el.getBoundingClientRect();
      const r = host.scrub.getBoundingClientRect();
      const w = preview.offsetWidth || 300;
      const pic = preview.querySelector(".sp-box");
      // the picture is scaled down in CSS: its on-screen width keeps it inside the screen
      const visible = pic && !preview.classList.contains("no-thumbs") ? pic.getBoundingClientRect().width || 160 : 96;
      const x = previewLeft(fraction, r.left - box.left, r.width, w, visible, box.width, 8);
      preview.style.transform = `translate3d(${x.toFixed(1)}px,0,0)`;
    },
    destroy() {
      html.classList.remove("m-player", "m-fs");
      host.el.removeEventListener("touchstart", onTouch);
      document.removeEventListener("fullscreenchange", onFsEvent);
      document.removeEventListener("webkitfullscreenchange", onFsEvent);
      // Up Next swaps players right after this: the page stays fullscreen unless none follows
      setTimeout(() => {
        if (!ownFs || html.classList.contains("m-player")) return;
        ownFs = false;
        if (fsElement()) exitPage();
        const o = (typeof screen !== "undefined" ? screen.orientation : undefined) as LockableOrientation | undefined;
        if (o && typeof o.unlock === "function") { try { o.unlock(); } catch { /* never locked */ } }
      }, 0);
    },
  };
}
