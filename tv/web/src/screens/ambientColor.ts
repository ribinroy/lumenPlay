/**
 * The ambient glow's colour for a title (LumenTV's pick: vibrant → light vibrant → muted →
 * dominant): its art's pixels, else the server's metadata colours, else the default glow.
 */
import { blurHashPixels, colorsPixels } from "../ambientHints";
import { PlexApi } from "../api/plex";
import type { App } from "../app";
import type { MediaItem } from "../model";
import { coverTone, rgbOf } from "../music/contrast";
import { DEFAULT_AMBIENT } from "../ui/chrome";

const colorCache: Record<string, string> = {};

/**
 * The ambient colour of [item]'s art: the art's own pixels (Palette pick), else — when the server
 * doesn't let the page read them (CORS) or there is no art — the colours the server sends in its
 * metadata (ambientHints.ts), else the default glow.
 */
export function dominantColor(key: string, url: string | undefined, item?: MediaItem, app?: App): Promise<string> {
  if (colorCache[key]) return Promise.resolve(colorCache[key]);
  const fallback = (): Promise<string> => metadataColor(item, app)
    .then((c) => (c ? (colorCache[key] = c) : DEFAULT_AMBIENT), () => DEFAULT_AMBIENT);
  if (!url) return fallback();
  return pixelColor(url).then((c) => (c ? (colorCache[key] = c) : fallback()));
}

/** The colour for a whole card of the cover at [url] (music/contrast.ts): from its points as they are, as on Android. */
export function cardTone(url: string | undefined): Promise<string> {
  const key = `card:${url}`, none = coverTone(rgbOf(DEFAULT_AMBIENT), 1, 1);
  if (colorCache[key]) return Promise.resolve(colorCache[key]);
  if (!url) return Promise.resolve(none);
  return pixelColor(url, coverTone, 480 * 480).then((c) => (c ? (colorCache[key] = c) : none));
}

/** Palette pick of the image's pixels; null when they can't be read. */
function pixelColor(url: string, pick: (px: Uint8ClampedArray, w: number, h: number) => string = (px) => pickColor(px), area = 48 * 48): Promise<string | null> {
  return new Promise((resolve) => {
    const img = new Image();
    if (url.indexOf("data:") !== 0) img.crossOrigin = "anonymous";
    img.onload = () => {
      try {
        // (48 × 48: Palette.resizeBitmapArea) keeping the art's aspect
        const k = Math.sqrt(area / Math.max(1, img.width * img.height));
        const w = Math.max(1, Math.round(img.width * Math.min(1, k))), hh = Math.max(1, Math.round(img.height * Math.min(1, k)));
        const cv = document.createElement("canvas");
        cv.width = w; cv.height = hh;
        const g = cv.getContext("2d");
        if (!g) throw new Error("no canvas");
        g.drawImage(img, 0, 0, w, hh);
        resolve(pick(g.getImageData(0, 0, w, hh).data, w, hh));
      } catch { resolve(null); } // tainted canvas: the server doesn't allow reading the pixels
    };
    img.onerror = () => resolve(null);
    img.src = url;
  });
}

/** The colour from the server's metadata: Jellyfin BlurHash, Plex UltraBlur (from the item, else
 *  asked from the server once). undefined = none. */
async function metadataColor(item: MediaItem | undefined, app: App | undefined): Promise<string | undefined> {
  if (!item) return undefined;
  const bh = blurHashPixels(item.blurHash);
  if (bh) return pickColor(bh);
  let ub = item.ultraBlur;
  if (!ub && item.kind === "plex" && item.artPath && app && !app.demo) {
    const api = app.apis().find((a): a is PlexApi => a instanceof PlexApi && a.cfg.machineId === item.serverId);
    ub = api ? await api.ultraBlur(item.artPath).catch(() => undefined) : undefined;
    item.ultraBlur = ub ?? [];
  }
  return ub && ub.length ? pickColor(colorsPixels(ub)) : undefined;
}

const hexOf = (c: number[]): string => "#" + c.map((n) => (n < 16 ? "0" : "") + n.toString(16)).join("");

interface Swatch { n: number; rgb: number[]; s: number; l: number }
/** androidx Palette, condensed: RGB555 histogram → median cut into ≤ 12 boxes (ColorCutQuantizer) → swatches. */
function swatches(px: Uint8ClampedArray | number[], maxColors = 12): Swatch[] {
  const hist: Record<number, number> = {};
  for (let i = 0; i < px.length; i += 4) {
    const k = ((px[i] >> 3) << 10) | ((px[i + 1] >> 3) << 5) | (px[i + 2] >> 3);
    hist[k] = (hist[k] || 0) + 1;
  }
  const colors = Object.keys(hist).map(Number);
  if (!colors.length) return [];
  const ch = (c: number, d: number) => (d === 0 ? c >> 10 : d === 1 ? (c >> 5) & 31 : c & 31);
  type Box = { cs: number[]; vol: number };
  const box = (cs: number[]): Box => {
    let vol = 1;
    for (let d = 0; d < 3; d++) { let lo = 31, hi = 0; for (const c of cs) { const v = ch(c, d); if (v < lo) lo = v; if (v > hi) hi = v; } vol *= hi - lo + 1; }
    return { cs, vol };
  };
  let boxes: Box[] = [box(colors)];
  while (boxes.length < maxColors) {
    boxes.sort((x, y) => y.vol - x.vol);
    const bx = boxes[0];
    if (bx.cs.length < 2) break;
    // split along the longest dimension at the population median
    let dim = 0, len = -1;
    for (let d = 0; d < 3; d++) { let lo = 31, hi = 0; for (const c of bx.cs) { const v = ch(c, d); if (v < lo) lo = v; if (v > hi) hi = v; } if (hi - lo > len) { len = hi - lo; dim = d; } }
    const sorted = bx.cs.slice().sort((x, y) => ch(x, dim) - ch(y, dim));
    const total = sorted.reduce((a, c) => a + hist[c], 0);
    let acc = 0, cut = 1;
    for (let i = 0; i < sorted.length - 1; i++) { acc += hist[sorted[i]]; if (acc >= total / 2) { cut = i + 1; break; } }
    boxes = boxes.slice(1).concat([box(sorted.slice(0, cut)), box(sorted.slice(cut))]);
  }
  return boxes.map((bx) => {
    let n = 0, r = 0, g = 0, b = 0;
    for (const c of bx.cs) { const k = hist[c]; n += k; r += ch(c, 0) * k; g += ch(c, 1) * k; b += ch(c, 2) * k; }
    const rgb = [r / n, g / n, b / n].map((v) => Math.round((v * 255) / 31));
    const rr = rgb[0] / 255, gg = rgb[1] / 255, bb = rgb[2] / 255;
    const max = Math.max(rr, gg, bb), min = Math.min(rr, gg, bb), l = (max + min) / 2;
    const s = max === min ? 0 : (max - min) / (1 - Math.abs(2 * l - 1));
    return { n, rgb, s, l };
  });
}

/**
 * Of the swatches the Vibrant target (lightness 0.3–0.7 → 0.5, saturation ≥ 0.35 → 1), falling
 * back to Light Vibrant, Muted and the dominant swatch, scored with Palette's weights
 * (saturation 0.24, lightness 0.52, population 0.24).
 */
export function pickColor(px: Uint8ClampedArray | number[], maxColors = 12): string {
  const sw = swatches(px, maxColors);
  if (!sw.length) return DEFAULT_AMBIENT;
  const maxN = Math.max(...sw.map((x) => x.n));
  const pick = (lMin: number, lMax: number, lT: number, sMin: number, sMax: number, sT: number) => {
    let best: (typeof sw)[0] | null = null, bestScore = -1;
    for (const x of sw) {
      if (x.l < lMin || x.l > lMax || x.s < sMin || x.s > sMax) continue;
      const score = (1 - Math.abs(x.s - sT)) * 0.24 + (1 - Math.abs(x.l - lT)) * 0.52 + (x.n / maxN) * 0.24;
      if (score > bestScore) { bestScore = score; best = x; }
    }
    return best;
  };
  const c = pick(0.3, 0.7, 0.5, 0.35, 1, 1) ?? pick(0.55, 1, 0.74, 0.35, 1, 1) ?? pick(0.3, 0.7, 0.5, 0, 0.4, 0.3)
    ?? sw.reduce((a, b) => (b.n > a.n ? b : a), sw[0]);
  return hexOf(c.rgb);
}
