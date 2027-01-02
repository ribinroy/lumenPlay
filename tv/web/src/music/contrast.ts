/**
 * Text stays readable whatever the cover: a cover's colour is only used as dark as the small grey text
 * over it needs (WCAG: 4.5 to 1; large text, from 24 px or 18.7 px bold, 3 to 1). Pure.
 */
export type Rgb = [number, number, number];

export const rgbOf = (hex: string): Rgb => { const n = parseInt(hex.slice(1), 16) || 0; return [(n >> 16) & 255, (n >> 8) & 255, n & 255]; };
const hexOf = (c: Rgb): string => `#${c.map((v) => `0${Math.round(v).toString(16)}`.slice(-2)).join("")}`;
/** [top] at [alpha] over [under]. */
export const over = (top: Rgb, alpha: number, under: Rgb): Rgb => [0, 1, 2].map((i) => top[i] * alpha + under[i] * (1 - alpha)) as Rgb;
export function luminance(c: Rgb): number {
  const l = c.map((v) => { const x = v / 255; return x <= 0.03928 ? x / 12.92 : Math.pow((x + 0.055) / 1.055, 2.4); });
  return 0.2126 * l[0] + 0.7152 * l[1] + 0.0722 * l[2];
}
export function contrast(a: Rgb, b: Rgb): number {
  const x = luminance(a), y = luminance(b);
  return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
}

/** --c-muted: the faintest small text on these. */
export const FAINT: Rgb = [174, 182, 196];
const WHITE: Rgb = [255, 255, 255];
const NEEDED = 4.6;
/** Where a cover's colour lies: how strong at most, on what, and the white haze a panel adds above it. */
export interface Ground { alpha: number; under: Rgb; haze: number }
/** The page's glow (chrome.ts BLOBS: 0.55 at its heart), under the queue's panel. */
export const GLOW: Ground = { alpha: 0.55, under: [5, 7, 13], haze: 0.05 };
/** The now-playing bar's left end (music.css .mu-bar-glass at its most see-through), a white cover under it. */
export const BAR: Ground = { alpha: 0.4, under: [32, 36, 44], haze: 0 };
/** A card that is the cover's colour all over. */
export const CARD: Ground = { alpha: 1, under: [0, 0, 0], haze: 0 };
export const behind = (hex: string, g: Ground): Rgb => over(WHITE, g.haze, over(rgbOf(hex), g.alpha, g.under));

/** [hex], darkened in its own hue as far as FAINT needs it on [g]; as it is when it is dark enough. */
export function tame(hex: string, g: Ground): string {
  const ok = (k: number): boolean => contrast(FAINT, behind(hexOf(rgbOf(hex).map((v) => v * k) as Rgb), g)) >= NEEDED;
  if (ok(1)) return hex;
  let lo = 0, hi = 1;
  for (let i = 0; i < 12; i++) { const k = (lo + hi) / 2; if (ok(k)) lo = k; else hi = k; }
  return hexOf(rgbOf(hex).map((v) => v * lo) as Rgb);
}

/** From here on a card's colour is a loud one (of 255 between its strongest and its weakest part); that much of the rest stays. */
const LOUD = 72, KEPT = 0.2;
/** A loud [c] calmer: nearer to the grey that is as light, so text on it reads as well as before. Others stay as they are. */
function calm(c: Rgb): Rgb {
  const spread = Math.max(...c) - Math.min(...c);
  if (spread <= LOUD) return c;
  const y = luminance(c), grey = 255 * (y <= 0.0031308 ? 12.92 * y : 1.055 * Math.pow(y, 1 / 2.4) - 0.055);
  const k = (LOUD + (spread - LOUD) * KEPT) / spread;
  return c.map((v) => Math.max(0, Math.min(255, grey + (v - grey) * k))) as Rgb;
}

/** Cells a side: 120, 240 and 480 px pictures divide evenly, so each size of a cover gives the same. */
const CELLS = 40;
/** How far apart two colours count as one (of 255 a part). */
const NEAR = 60;
/** Still a colour, if a quiet one (of 255 between its strongest and its weakest part). */
const COLORED = 4;
/**
 * The colour for a whole card of the cover [px] (RGBA, [w] x [h]; its middle square): the one that is still a colour
 * once it is dark enough for text, and much of the cover, above all of where the cover melts into the card. (Gold only
 * darkens to brown: the teal beside it is it.) A loud one is calmed: it fills the card. No boxes of colours: the same picture from another decoder gives the same.
 */
export function coverTone(px: ArrayLike<number>, w: number, h: number): string {
  const side = Math.min(w, h), dx = (w - side) >> 1, dy = (h - side) >> 1, cut = (i: number): number => Math.floor(i * side / CELLS);
  const cells: number[][] = []; // r, g, b, weight
  for (let y = 0; y < CELLS; y++) for (let x = 0; x < CELLS; x++) {
    const x0 = cut(x), x1 = Math.max(x0 + 1, cut(x + 1)), y0 = cut(y), y1 = Math.max(y0 + 1, cut(y + 1));
    let r = 0, g = 0, b = 0;
    for (let j = y0; j < y1; j++) for (let i = x0; i < x1; i++) { const k = ((j + dy) * w + i + dx) * 4; r += px[k]; g += px[k + 1]; b += px[k + 2]; }
    const n = (x1 - x0) * (y1 - y0);
    // (the card shows the middle of the cover's height; it melts from 40 % of its width on)
    cells.push([r / n, g / n, b / n, (0.1 + 0.9 * Math.max(0, Math.min(1, (x - 15) / 12))) * (y < 8 || y > 31 ? 0.4 : 1)]);
  }
  const all = cells.reduce((a, c) => a + c[3], 0);
  let best = "", most = COLORED, main = "", mass = 0;
  for (let i = 0; i < cells.length; i += 2) {
    if ((i / CELLS | 0) % 2) continue; // (a quarter of them is enough to find it)
    const c = cells[i];
    let n = 0, r = 0, g = 0, b = 0;
    for (const o of cells) {
      const k = o[3] * (1 - ((o[0] - c[0]) * (o[0] - c[0]) + (o[1] - c[1]) * (o[1] - c[1]) + (o[2] - c[2]) * (o[2] - c[2])) / (NEAR * NEAR));
      if (k > 0) { n += k; r += k * o[0]; g += k * o[1]; b += k * o[2]; }
    }
    const mean: Rgb = [r / n, g / n, b / n], hex = hexOf(mean);
    if (n > mass + 1e-6) { mass = n; main = hex; }
    if (n < all * 0.02) continue;
    const dark = tame(hex, CARD), d = rgbOf(dark), top = Math.max(...d);
    const score = (top - Math.min(...d)) * Math.sqrt(n / all) * (0.4 + 0.6 * top / Math.max(1, ...mean));
    if (score > most + 1e-6) { most = score; best = dark; }
  }
  const c = rgbOf(best || tame(main, CARD)), top = Math.max(...c);
  return top < 16 ? "#242830" : top < 64 ? hexOf(c.map((v) => v * 64 / top) as Rgb) : hexOf(calm(c));
}
