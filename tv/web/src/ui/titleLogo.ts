/**
 * A title's name that turns into its logo once the logo has loaded AND decoded — never a
 * half-loaded image (Android ui/components/TitleLogo.kt TitleOrLogo). Until then (and when there
 * is none) the name shows; the swap is a 250 ms cross-fade. The name's element alone sets the
 * size, so nothing around it moves: the logo is laid over that box — left-aligned, vertically
 * centred on it, as wide as the text column and 1.6 × the name's box tall at most (or [maxHeight]
 * px), fitted keeping its aspect (`object-fit: contain`, the `fitLogo` rule) — with a soft drop
 * shadow (styles.css `.title-logo`; none in lite mode). A logo decoded before shows at once.
 * The name stays in the DOM; the image carries it as `alt`.
 */
import { artUrl } from "../demo";
import type { MediaItem } from "../model";
import { LOGO_MAX_H, LOGO_MAX_W, pickLogo } from "../titleLogo";
import { h } from "./dom";

/** Logo URLs decoded this session (a title seen again shows its logo without the fade). */
const decoded: string[] = [];
const DECODED_MAX = 48;

function remember(url: string): void {
  const i = decoded.indexOf(url);
  if (i >= 0) decoded.splice(i, 1);
  decoded.push(url);
  if (decoded.length > DECODED_MAX) decoded.shift();
}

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
    img.className = fade ? "title-logo pre" : "title-logo";
    img.alt = name;
    img.setAttribute("draggable", "false");
    if (maxHeight) img.style.maxHeight = `${Math.round(maxHeight)}px`;
    wrap.appendChild(img);
    if (badge) wrap.appendChild(badge);
    text.setAttribute("aria-hidden", "true");
    if (!fade) { wrap.classList.add("tl-on", "tl-now"); return; }
    void img.offsetWidth;
    img.className = "title-logo";
    wrap.classList.add("tl-on");
  };
  if (decoded.indexOf(url) >= 0) { show(h("img", { src: url }), false); return wrap; }
  // the image shown is the one decoded here: it can't appear half-loaded
  const probe = new Image();
  const ready = (): void => {
    if (!probe.naturalWidth) return;
    remember(url);
    // stale: this title has left (or is leaving) the screen — keep it decoded for later only
    if (!document.body.contains(wrap) || wrap.closest(".out")) return;
    show(probe, true);
  };
  probe.onload = () => {
    if (typeof probe.decode === "function") probe.decode().then(ready, () => undefined);
    else ready();
  };
  probe.src = url;
  return wrap;
}
