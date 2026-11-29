/**
 * Ambient colour without reading the poster's pixels. A canvas can only read an image whose server
 * allows it (CORS); some don't — Plex answers every cross-site request with
 * `Access-Control-Allow-Origin: https://app.plex.tv`, so on the browser build (GitHub Pages) its
 * posters show but their colours can't be read. These turn the colours the servers already send
 * in their metadata into pixels for the same Palette pick (pickColor):
 *  - Jellyfin: the image's BlurHash (`ImageBlurHashes`), decoded to a few pixels;
 *  - Plex: the "UltraBlur" corner colours (`UltraBlurColors`, also `/services/ultrablur/colors`).
 */

const B83 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#$%*+,-.:;=?@[]^_{|}~";

function d83(s: string): number {
  let v = 0;
  for (let i = 0; i < s.length; i++) {
    const k = B83.indexOf(s[i]);
    if (k < 0) return NaN;
    v = v * 83 + k;
  }
  return v;
}

const toLinear = (c: number) => { const v = c / 255; return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); };
const toSrgb = (v: number) => {
  const x = Math.max(0, Math.min(1, v));
  return Math.round(x <= 0.0031308 ? x * 12.92 * 255 : (1.055 * Math.pow(x, 1 / 2.4) - 0.055) * 255);
};
const signPow = (v: number, e: number) => (v < 0 ? -1 : 1) * Math.pow(Math.abs(v), e);

/** RGBA pixels (w × h) of a BlurHash, or null if it isn't one. */
export function blurHashPixels(hash: string | undefined, w = 8, h = 6): Uint8ClampedArray | null {
  if (!hash || hash.length < 6) return null;
  const size = d83(hash[0]);
  const nx = (size % 9) + 1, ny = Math.floor(size / 9) + 1;
  if (isNaN(size) || hash.length !== 4 + 2 * nx * ny) return null;
  const maxAc = (d83(hash[1]) + 1) / 166;
  const comps: number[][] = [];
  for (let i = 0; i < nx * ny; i++) {
    if (i === 0) {
      const v = d83(hash.slice(2, 6));
      comps.push([toLinear(v >> 16), toLinear((v >> 8) & 255), toLinear(v & 255)]);
    } else {
      const v = d83(hash.slice(4 + i * 2, 6 + i * 2));
      comps.push([Math.floor(v / 361), Math.floor(v / 19) % 19, v % 19].map((q) => signPow((q - 9) / 9, 2) * maxAc));
    }
    if (comps[i].some((x) => isNaN(x))) return null;
  }
  const px = new Uint8ClampedArray(w * h * 4);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    let r = 0, g = 0, b = 0;
    for (let j = 0; j < ny; j++) for (let i = 0; i < nx; i++) {
      const basis = Math.cos((Math.PI * x * i) / w) * Math.cos((Math.PI * y * j) / h);
      const c = comps[i + j * nx];
      r += c[0] * basis; g += c[1] * basis; b += c[2] * basis;
    }
    const o = (y * w + x) * 4;
    px[o] = toSrgb(r); px[o + 1] = toSrgb(g); px[o + 2] = toSrgb(b); px[o + 3] = 255;
  }
  return px;
}

/** Plex's UltraBlurColors (an object or a one-element array) → its four corner colours ("rrggbb"). */
export function ultraBlurList(v: unknown): string[] | undefined {
  const o = (Array.isArray(v) ? v[0] : v) as Record<string, unknown> | undefined;
  if (!o || typeof o !== "object") return undefined;
  const list = ["topLeft", "topRight", "bottomLeft", "bottomRight"]
    .map((k) => String(o[k] ?? "").replace(/^#/, ""))
    .filter((s) => /^[0-9a-f]{6}$/i.test(s));
  return list.length ? list : undefined;
}

/** Corner colours → pixels (each repeated, so the Palette pick weighs them equally). */
export function colorsPixels(hex: string[]): Uint8ClampedArray {
  const px = new Uint8ClampedArray(hex.length * 16 * 4);
  hex.forEach((c, n) => {
    const v = parseInt(c, 16);
    for (let k = 0; k < 16; k++) {
      const o = (n * 16 + k) * 4;
      px[o] = v >> 16; px[o + 1] = (v >> 8) & 255; px[o + 2] = v & 255; px[o + 3] = 255;
    }
  });
  return px;
}
