/**
 * Home's backdrop, as on Android (home/HomeBackdrop.kt): the focused title's landscape fanart in
 * the top right of Home, behind the details block, at 30 % and faded to nothing towards the text
 * (left) and the rows (bottom) by two CSS gradient masks (styles.css `.home-bd`; no blur — the
 * LG's Chrome 79 GPU pays for every filter).
 *
 *  - A focus move waits DEBOUNCE_MS for focus to settle; a newer move restarts the wait, and a
 *    load that finishes for an older move is ignored (sequence number), so only the latest
 *    focused title's image ever shows.
 *  - The image is shown only once fully loaded AND decoded (`img.decode()`, else `onload`), then
 *    cross-faded in (360 ms); the previous one fades out (300 ms). No backdrop / a failed load →
 *    the previous one fades out. A load slower than STALE_MS fades the old one out meanwhile.
 *  - A server-scaled 1280×720 image (Plex photo transcoder / Jellyfin maxWidth+maxHeight), not
 *    the 1920×1080 the item carries for Details: the box is 1280×720 px.
 */
import { artUrl } from "../demo";
import type { MediaItem } from "../model";
import { h } from "../ui/dom";

export const BD_W = 1280;
export const BD_H = 720;
export const DEBOUNCE_MS = 200;
export const STALE_MS = 600;
const FADE_OUT_MS = 300;

/** The landscape backdrop [item] shows (its own, else another version's); no poster fallback. */
export function backdropOf(item: MediaItem | null | undefined): string | undefined {
  if (!item) return undefined;
  if (item.backdrop) return item.backdrop;
  const v = (item.versions || []).filter((x) => !!x.backdrop)[0];
  return v ? v.backdrop : undefined;
}

/**
 * [url] re-sized by its server to fit w × h: the Plex photo transcoder's width / height, a
 * Jellyfin / Emby image's maxWidth / maxHeight; demo art drawn at that size; anything else as is.
 */
export function sizedArt(url: string | undefined, w: number, hh: number): string | undefined {
  if (!url) return undefined;
  if (url.indexOf("demo:") === 0) return artUrl(url, w, hh);
  const q = url.indexOf("?");
  if (q < 0) return url;
  const path = url.slice(0, q);
  // the query's own parameters only (the Plex `url=` value is percent-encoded: no raw & or =)
  const params = url.slice(q + 1).split("&");
  const set = (k: string, v: number) => {
    const i = params.map((p) => p.split("=")[0].toLowerCase()).indexOf(k.toLowerCase());
    if (i >= 0) params[i] = `${k}=${v}`; else params.unshift(`${k}=${v}`);
  };
  if (/\/photo\/:\/transcode$/.test(path)) { set("width", w); set("height", hh); }
  else if (/\/Images\/[^/]+(\/\d+)?$/i.test(path)) { set("maxWidth", w); set("maxHeight", hh); }
  else return url;
  return `${path}?${params.join("&")}`;
}

export class HomeBackdrop {
  readonly el = h("div", { class: "home-bd" });
  /** The image wanted (after the debounce) and the one on screen ("" = none). */
  private wanted = "";
  private shown = "";
  private seq = 0;
  private timer: ReturnType<typeof setTimeout> | undefined;
  private staleTimer: ReturnType<typeof setTimeout> | undefined;
  private alive = true;

  /** The focused title changed (call on every focus move: it debounces itself). */
  set(item: MediaItem | null): void {
    const src = sizedArt(backdropOf(item), BD_W, BD_H) || "";
    if (src === this.wanted) return;
    this.wanted = src;
    const seq = ++this.seq;
    if (this.timer) clearTimeout(this.timer);
    if (this.staleTimer) clearTimeout(this.staleTimer);
    if (src && src === this.shown) return; // back on the title already showing
    this.timer = setTimeout(() => this.load(seq, src), DEBOUNCE_MS);
  }

  private load(seq: number, src: string): void {
    if (!src) { this.fadeOut(); return; }
    this.staleTimer = setTimeout(() => { if (seq === this.seq) this.fadeOut(); }, STALE_MS);
    const img = new Image();
    img.alt = "";
    img.draggable = false;
    img.className = "home-bd-img";
    let done = false;
    const ready = () => {
      if (done) return;
      done = true;
      if (!this.alive || seq !== this.seq) return; // a newer move wanted another image
      if (this.staleTimer) clearTimeout(this.staleTimer);
      this.show(img, src);
    };
    const failed = () => {
      if (done) return;
      done = true;
      if (this.alive && seq === this.seq) { if (this.staleTimer) clearTimeout(this.staleTimer); this.fadeOut(); }
    };
    // decode() resolves once the pixels are decoded (Chrome 64+); onload alone is the fallback
    img.onload = () => { if (typeof img.decode === "function") img.decode().then(ready, ready); else ready(); };
    img.onerror = failed;
    img.src = src;
  }

  private show(img: HTMLImageElement, src: string): void {
    this.fadeOut();
    this.shown = src;
    const layer = h("div", { class: "home-bd-layer" }, img);
    this.el.appendChild(layer);
    // at most two fading out under the new one (very fast moves)
    while (this.el.children.length > 3) this.el.removeChild(this.el.firstChild as Node);
    // two frames: laid out at opacity 0 before the fade starts
    requestAnimationFrame(() => requestAnimationFrame(() => layer.classList.add("in")));
  }

  /** Every layer on screen fades out and leaves. */
  private fadeOut(): void {
    this.shown = "";
    const layers = Array.prototype.slice.call(this.el.children) as HTMLElement[];
    layers.forEach((l) => {
      if (l.classList.contains("out")) return;
      l.classList.remove("in");
      l.classList.add("out");
      setTimeout(() => { if (l.parentNode) l.parentNode.removeChild(l); }, FADE_OUT_MS + 40);
    });
  }

  destroy(): void {
    this.alive = false;
    if (this.timer) clearTimeout(this.timer);
    if (this.staleTimer) clearTimeout(this.staleTimer);
  }
}
