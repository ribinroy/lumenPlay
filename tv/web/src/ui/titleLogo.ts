/**
 * A title's name that turns into its logo once the logo has loaded AND decoded — never a
 * half-loaded image (Android ui/components/TitleLogo.kt TitleOrLogo). Until then (and when there
 * is none) the name shows (after a 200 ms grace: a logo that's ready by then shows at once); a late
 * logo swaps in sequentially — the name fades out, then the logo fades in rising into place. The name's element alone sets the
 * size, so nothing around it moves: the logo is laid over that box — left-aligned, vertically
 * centred on it, as wide as the text column and 1.6 × the name's box tall at most (or [maxHeight]
 * px), fitted keeping its aspect (`object-fit: contain`, the `fitLogo` rule) — with a soft drop
 * shadow (styles.css `.title-logo`; none in lite mode). A logo decoded before shows at once.
 * The name stays in the DOM; the image carries it as `alt`.
 */
import { artUrl } from "../demo";
import type { MediaItem } from "../model";
import { LOGO_MAX_H, LOGO_MAX_W, isDarkLogo, meanLuma, pickLogo } from "../titleLogo";
import { h } from "./dom";

/** How long the name waits for its logo before showing (Android TitleLogo LOGO_GRACE_MS). */
export const LOGO_GRACE_MS = 200;

/** Logo URLs measured dark this session (they get a light glow: `.title-logo.dark`). */
const darkUrls: string[] = [];

/**
 * Is [img] (decoded) a dark logo? Read through a 48 × 48 canvas; a server without CORS headers
 * taints the canvas → unknown → not dark (the default drop shadow).
 */
function measureDark(img: HTMLImageElement): boolean {
  try {
    const c = document.createElement("canvas");
    c.width = 48; c.height = 48;
    const g = c.getContext("2d");
    if (!g) return false;
    g.drawImage(img, 0, 0, 48, 48);
    return isDarkLogo(meanLuma(g.getImageData(0, 0, 48, 48).data));
  } catch (_) { return false; }
}

/** Logo URLs decoded this session (a title seen again shows its logo without the fade). */
const decoded: string[] = [];
const DECODED_MAX = 48;

function remember(url: string): void {
  const i = decoded.indexOf(url);
  if (i >= 0) decoded.splice(i, 1);
  decoded.push(url);
  if (decoded.length > DECODED_MAX) decoded.shift();
}

/** Origins whose logos failed with CORS this session: asked plainly from then on (one request, not two). */
const noCors: string[] = [];

function originOf(url: string): string {
  const m = /^(https?:\/\/[^/]+)/i.exec(url);
  return m ? m[1].toLowerCase() : "";
}

/** A logo loaded and decoded (never half-loaded), and whether it measured dark. */
export interface LoadedLogo { img: HTMLImageElement; dark: boolean }

/**
 * Loads and decodes the logo at [url]; null when it fails. Asked with CORS so its pixels can be
 * read (dark-logo check); a server that refuses gets one plain retry (shown, not measured), and
 * its origin is remembered, so later logos from it are asked plainly at once (one request each,
 * not two). Remembers the URL as decoded (a title seen again shows its logo without the fade).
 * The screensaver waits for it too, and prefetches upcoming slides' logos through it.
 */
export function loadLogo(url: string): Promise<LoadedLogo | null> {
  return new Promise((resolve) => {
    const origin = originOf(url);
    const tryLoad = (cors: boolean, corsRefused: boolean): void => {
      const img = new Image();
      if (cors) img.crossOrigin = "anonymous";
      const ready = (): void => {
        if (!img.naturalWidth) { resolve(null); return; }
        if (cors && darkUrls.indexOf(url) < 0 && measureDark(img)) darkUrls.push(url);
        // the plain retry worked where CORS failed: this origin refuses CORS (a 404 is not remembered)
        if (corsRefused && origin && noCors.indexOf(origin) < 0) noCors.push(origin);
        remember(url);
        resolve({ img, dark: darkUrls.indexOf(url) >= 0 });
      };
      img.onload = () => {
        if (typeof img.decode === "function") img.decode().then(ready, () => resolve(null));
        else ready();
      };
      img.onerror = () => {
        if (!cors) { resolve(null); return; }
        tryLoad(false, true);
      };
      img.src = url;
    };
    tryLoad(noCors.indexOf(origin) < 0, false);
  });
}

/** Test hook: forget the origins remembered as refusing CORS. */
export function resetLogoCorsMemory(): void { noCors.length = 0; }

/**
 * Wraps [text] (the name's element, unchanged) with its logo. [versions] = the title's copies,
 * primary first: the logo comes from the first that has one. [maxHeight] (px) caps a name set on
 * several lines (Details); Home's one-line name needs none.
 */
export function titleOrLogo(versions: MediaItem[], name: string, text: HTMLElement, maxHeight?: number, badge?: HTMLElement): HTMLElement {
  const wrap = h("div", { class: "tl-wrap" }, text);
  const owner = pickLogo(versions);
  const url = owner ? artUrl(owner.logo, LOGO_MAX_W, LOGO_MAX_H) : undefined;
  if (!url) return wrap;
  const show = (img: HTMLImageElement, fade: boolean): void => {
    const dark = darkUrls.indexOf(url) >= 0 ? " dark" : "";
    img.className = (fade ? "title-logo pre" : "title-logo") + dark;
    img.alt = name;
    img.setAttribute("draggable", "false");
    if (maxHeight) img.style.maxHeight = `${Math.round(maxHeight)}px`;
    wrap.appendChild(img);
    if (badge) wrap.appendChild(badge);
    text.setAttribute("aria-hidden", "true");
    if (!fade) { wrap.classList.add("tl-on", "tl-now"); return; }
    void img.offsetWidth;
    img.className = "title-logo" + dark;
    wrap.classList.add("tl-on");
  };
  if (decoded.indexOf(url) >= 0) { show(h("img", { src: url }), false); return wrap; }
  // A short grace first: the name waits [LOGO_GRACE_MS] for the logo, so a logo that's there
  // in time shows at once (no name flash, no fade); only a late one swaps in, animated.
  wrap.classList.add("tl-wait");
  let waiting = true;
  const timer = setTimeout(() => { waiting = false; wrap.classList.remove("tl-wait"); }, LOGO_GRACE_MS);
  // the image shown is the one decoded here: it can't appear half-loaded
  void loadLogo(url).then((logo) => {
    if (!logo) { if (waiting) { clearTimeout(timer); waiting = false; wrap.classList.remove("tl-wait"); } return; }
    // stale: this title has left (or is leaving) the screen — keep it decoded for later only
    if (!document.body.contains(wrap) || wrap.closest(".out")) return;
    if (waiting) { clearTimeout(timer); waiting = false; wrap.classList.remove("tl-wait"); show(logo.img, false); return; }
    show(logo.img, true);
  });
  return wrap;
}
