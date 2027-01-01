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
export const behind = (hex: string, g: Ground): Rgb => over(WHITE, g.haze, over(rgbOf(hex), g.alpha, g.under));

/** [hex], darkened in its own hue as far as FAINT needs it on [g]; as it is when it is dark enough. */
export function tame(hex: string, g: Ground): string {
  const ok = (k: number): boolean => contrast(FAINT, behind(hexOf(rgbOf(hex).map((v) => v * k) as Rgb), g)) >= NEEDED;
  if (ok(1)) return hex;
  let lo = 0, hi = 1;
  for (let i = 0; i < 12; i++) { const k = (lo + hi) / 2; if (ok(k)) lo = k; else hi = k; }
  return hexOf(rgbOf(hex).map((v) => v * lo) as Rgb);
}
