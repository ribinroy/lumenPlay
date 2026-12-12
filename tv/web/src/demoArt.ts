/**
 * `?demo` artwork, ported from the Android app's data/demo/DemoArt.kt so web and Android demo
 * screenshots show the same pictures: posters, backdrops and episode stills drawn from the
 * title's slug (abstract gradients, shapes and type). Same seeds, same PRNG (Kotlin's XorWow),
 * same palettes and motifs; drawn on a canvas once per slug + size and cached as a data URL.
 */

/** Kotlin's `Random(seed: Int)` (XorWowRandom), bit for bit. */
export class KRandom {
  private x: number; private y: number; private z: number; private w: number; private v: number; private addend: number;
  constructor(seed: number) {
    const s1 = seed | 0, s2 = seed >> 31;
    this.x = s1; this.y = s2; this.z = 0; this.w = 0; this.v = ~s1;
    this.addend = (s1 << 10) ^ (s2 >>> 4);
    for (let i = 0; i < 64; i++) this.nextInt();
  }
  nextInt(): number {
    let t = this.x;
    t = t ^ (t >>> 2);
    this.x = this.y; this.y = this.z; this.z = this.w;
    const v0 = this.v;
    this.w = v0;
    t = (t ^ (t << 1)) ^ v0 ^ (v0 << 4);
    this.v = t | 0;
    this.addend = (this.addend + 362437) | 0;
    return (t + this.addend) | 0;
  }
  private bits(n: number): number { return (this.nextInt() >>> (32 - n)) & ((-n) >> 31); }
  nextFloat(): number { return this.bits(24) / 16777216; }
  nextBoolean(): boolean { return this.bits(1) !== 0; }
  /** nextInt(until), until > 0. */
  nextIntUntil(n: number): number {
    if ((n & -n) === n) return this.bits(31 - Math.clz32(n));
    let bits: number, v: number;
    do { bits = this.nextInt() >>> 1; v = bits % n; } while (((bits - v + (n - 1)) | 0) < 0);
    return v;
  }
}

/** DemoArt.hash (Kotlin Int arithmetic). */
export function khash(s: string): number {
  let h = 1125899907;
  for (let i = 0; i < s.length; i++) h = (Math.imul(31, h) + s.charCodeAt(i)) | 0;
  return h & 0x7fffffff;
}

type Pal = { deep: string; mid: string; accent: string; light: string };
const P = (deep: string, mid: string, accent: string, light: string): Pal => ({ deep, mid, accent, light });
const PALETTES: Pal[] = [
  P("#0b1f2a", "#13505b", "#e07a3f", "#f6c28b"), P("#140f2d", "#3b1e54", "#d9527a", "#f7b267"),
  P("#0e1a14", "#24453a", "#8fb996", "#ead7a4"), P("#06141f", "#0e3b5c", "#3fa7d6", "#cdedf6"),
  P("#120709", "#4a0f17", "#c0392b", "#f5d0c5"), P("#1a1208", "#5c3a12", "#d98e32", "#f9e0ae"),
  P("#0a1320", "#2a4466", "#9cc3e6", "#f2f6fa"), P("#0a0716", "#2b0f4c", "#ff3cac", "#2bd2ff"),
  P("#120c0a", "#3d2418", "#b8673c", "#f0c9a0"), P("#06171a", "#0f4c4c", "#2ec4b6", "#e0fbfc"),
];
type Motif = "HORIZON" | "ORBS" | "ARCS" | "MONOLITH" | "WAVES" | "PLANET";
const MOTIFS: Motif[] = ["HORIZON", "ORBS", "ARCS", "MONOLITH", "WAVES", "PLANET"];

function rgbOf(hex: string): [number, number, number] { const n = parseInt(hex.slice(1), 16); return [(n >> 16) & 255, (n >> 8) & 255, n & 255]; }
function withAlpha(hex: string, a: number): string { const c = rgbOf(hex); return `rgba(${c[0]},${c[1]},${c[2]},${Math.max(0, Math.min(1, Math.floor(a * 255) / 255)).toFixed(3)})`; }
function blend(a: string, b: string, t: number): string {
  const u = Math.max(0, Math.min(1, t)), x = rgbOf(a), y = rgbOf(b);
  const c = [0, 1, 2].map((i) => Math.floor(x[i] * (1 - u) + y[i] * u));
  return "#" + c.map((v) => (v < 16 ? "0" : "") + v.toString(16)).join("");
}

/** Title + year shown on a poster, by slug (filled in by demo.ts). */
export const demoTitles: Record<string, [string, number | undefined]> = {};

const cache: Record<string, string> = {};

/** A data URL for `/demo/<kind>/<slug>` at the requested box (the art keeps its own aspect). */
export function demoArt(kind: "poster" | "backdrop" | "still" | "person" | "logo", slug: string, reqW: number, reqH: number): string {
  const key = `${kind}/${slug}/${reqW}x${reqH}`;
  if (cache[key]) return cache[key];
  if (kind === "logo") return (cache[key] = demoLogo(slug, reqW, reqH));
  const [aw, ah] = kind === "poster" ? [2, 3] : kind === "person" ? [1, 1] : [16, 9];
  const box = Math.min(reqW / aw, reqH / ah);
  const w = Math.max(32, Math.min(1920, Math.floor(aw * box)));
  const h = Math.max(32, Math.min(1920, Math.floor(ah * box)));
  const base = kind === "still" ? slug.slice(0, slug.lastIndexOf("-")).slice(0, slug.slice(0, slug.lastIndexOf("-")).lastIndexOf("-")) : slug;
  const seed = khash(base);
  const rnd = new KRandom(khash(slug));
  const pal = PALETTES[seed % PALETTES.length];
  const motif = MOTIFS[Math.floor(seed / PALETTES.length) % MOTIFS.length];
  const canvas = document.createElement("canvas");
  canvas.width = w; canvas.height = h;
  const c = canvas.getContext("2d");
  if (!c) return "";
  if (kind === "person") portrait(c, w, h, pal, rnd);
  else {
    scene(c, w, h, pal, kind === "still" ? MOTIFS[((seed ^ khash(slug)) & 0x7fffffff) % MOTIFS.length] : motif, rnd, kind === "poster");
    vignette(c, w, h, kind === "poster" ? 0.55 : 0.35);
    if (kind === "poster") typeset(c, w, h, pal, slug, seed);
  }
  return (cache[key] = canvas.toDataURL("image/png"));
}

function linear(c: CanvasRenderingContext2D, x0: number, y0: number, x1: number, y1: number, cols: string[], pos?: number[]): CanvasGradient {
  const g = c.createLinearGradient(x0, y0, x1, y1);
  cols.forEach((col, i) => g.addColorStop(pos ? pos[i] : cols.length === 1 ? 0 : i / (cols.length - 1), col));
  return g;
}
function circle(c: CanvasRenderingContext2D, x: number, y: number, r: number): void { c.beginPath(); c.arc(x, y, Math.max(0, r), 0, Math.PI * 2); }

function glow(c: CanvasRenderingContext2D, x: number, y: number, r: number, color: string, alpha: number): void {
  const g = c.createRadialGradient(x, y, 0, x, y, Math.max(1, r));
  g.addColorStop(0, withAlpha(color, alpha)); g.addColorStop(0.45, withAlpha(color, alpha * 0.35)); g.addColorStop(1, "rgba(0,0,0,0)");
  c.fillStyle = g; circle(c, x, y, r); c.fill();
}

function vignette(c: CanvasRenderingContext2D, w: number, h: number, strength: number): void {
  const r = Math.max(w, h) * 0.85;
  const g = c.createRadialGradient(w / 2, h * 0.45, 0, w / 2, h * 0.45, r);
  g.addColorStop(0, "rgba(0,0,0,0)"); g.addColorStop(0.55, "rgba(0,0,0,0)"); g.addColorStop(1, withAlpha("#000000", strength));
  c.fillStyle = g; c.fillRect(0, 0, w, h);
}

function ridge(c: CanvasRenderingContext2D, w: number, h: number, baseY: number, amp: number, color: string, rnd: KRandom): void {
  const n = 9;
  const ys: number[] = [];
  for (let i = 0; i <= n; i++) ys.push(baseY - amp * rnd.nextFloat());
  c.beginPath(); c.moveTo(0, h); c.lineTo(0, ys[0]);
  for (let i = 1; i <= n; i++) {
    const x0 = (w * (i - 1)) / n, x1 = (w * i) / n;
    c.quadraticCurveTo((x0 + x1) / 2, ys[i] - amp * 0.6 * rnd.nextFloat(), x1, ys[i]);
  }
  c.lineTo(w, h); c.closePath();
  c.fillStyle = color; c.fill();
}

function scene(c: CanvasRenderingContext2D, w: number, h: number, p: Pal, motif: Motif, rnd: KRandom, poster: boolean): void {
  const horizonY = poster ? h * 0.74 : h * (0.55 + rnd.nextFloat() * 0.12);
  if (motif === "HORIZON") {
    c.fillStyle = linear(c, 0, 0, 0, horizonY, [p.deep, p.mid, blend(p.accent, p.mid, 0.4)], [0, 0.6, 1]); c.fillRect(0, 0, w, h);
    const sx = w * (0.3 + rnd.nextFloat() * 0.4);
    const r = Math.min(w, h) * (poster ? 0.16 : 0.12);
    glow(c, sx, horizonY - r * 0.6, r * 3.2, p.light, 0.45);
    c.fillStyle = p.light; circle(c, sx, horizonY - r * 0.6, r); c.fill();
    for (let layer = 0; layer < 4; layer++) {
      const t = layer / 3;
      const col = blend(blend(p.mid, p.deep, 0.35 + 0.65 * t), "#000000", t * 0.5);
      ridge(c, w, h, horizonY - h * 0.06 + layer * h * 0.07, h * (0.10 - layer * 0.015), col, rnd);
    }
  } else if (motif === "ORBS") {
    c.fillStyle = p.deep; c.fillRect(0, 0, w, h);
    const cols = [p.accent, p.mid, p.light, p.accent, p.mid];
    for (let i = 0; i < 5; i++) {
      const x = w * rnd.nextFloat(), y = h * (0.1 + rnd.nextFloat() * 0.6), r = Math.max(w, h) * (0.25 + rnd.nextFloat() * 0.3);
      glow(c, x, y, r, cols[i], 0.55 - i * 0.06);
    }
    c.lineWidth = Math.max(1, w * 0.004);
    const cx = w * 0.5, cy = poster ? h * 0.7 : h * 0.38;
    for (let k = 1; k <= 6; k++) { c.strokeStyle = withAlpha(p.light, 0.18 - k * 0.02); circle(c, cx, cy, Math.min(w, h) * 0.08 * k); c.stroke(); }
  } else if (motif === "ARCS") {
    c.fillStyle = linear(c, 0, 0, w, h, [p.mid, p.deep]); c.fillRect(0, 0, w, h);
    const cx = rnd.nextBoolean() ? w * 1.05 : -w * 0.05, cy = h * 0.15;
    for (let k = 1; k <= 14; k++) {
      c.lineWidth = Math.max(w, h) * (0.008 + (k % 3) * 0.006);
      c.strokeStyle = withAlpha(k % 2 === 0 ? p.accent : p.light, 0.55 - k * 0.03);
      circle(c, cx, cy, Math.max(w, h) * 0.07 * k); c.stroke();
    }
    c.fillStyle = p.light; circle(c, w * (0.25 + rnd.nextFloat() * 0.5), h * (poster ? 0.7 : 0.42), Math.min(w, h) * 0.035); c.fill();
  } else if (motif === "MONOLITH") {
    c.fillStyle = linear(c, 0, 0, 0, h, [p.deep, p.mid, p.deep]); c.fillRect(0, 0, w, h);
    glow(c, w * 0.5, horizonY, w * 0.9, p.accent, 0.4);
    const bw = w * (poster ? 0.16 : 0.07), bh = h * (poster ? 0.24 : 0.55);
    const x0 = w * (0.42 + rnd.nextFloat() * 0.1);
    c.fillStyle = linear(c, x0, horizonY - bh, x0 + bw, horizonY, [p.light, p.accent]); c.fillRect(x0, horizonY - bh, bw, bh);
    c.fillStyle = linear(c, 0, horizonY, 0, h, [withAlpha(p.accent, 0.35), "rgba(0,0,0,0)"]);
    c.beginPath(); c.moveTo(x0, horizonY); c.lineTo(x0 + bw, horizonY); c.lineTo(x0 + bw * 4, h); c.lineTo(x0 - bw * 1.5, h); c.closePath(); c.fill();
    c.strokeStyle = withAlpha(p.light, 0.5); c.lineWidth = Math.max(1, h * 0.003);
    c.beginPath(); c.moveTo(0, horizonY); c.lineTo(w, horizonY); c.stroke();
  } else if (motif === "WAVES") {
    c.fillStyle = linear(c, 0, 0, 0, h, [p.mid, p.deep]); c.fillRect(0, 0, w, h);
    glow(c, w * 0.7, h * 0.2, w * 0.6, p.light, 0.35);
    for (let k = 0; k < 7; k++) {
      const y = horizonY - h * 0.08 + k * h * 0.06;
      const amp = h * (0.02 + rnd.nextFloat() * 0.025);
      const ph = rnd.nextFloat() * 6;
      c.beginPath(); c.moveTo(0, h); c.lineTo(0, y);
      for (let x = 0; x <= w; x += w / 48) c.lineTo(x, y + amp * Math.sin((x / w) * 2 * Math.PI * 1.6 + ph));
      c.lineTo(w, h); c.closePath();
      c.fillStyle = linear(c, 0, y - amp, 0, h, [blend(p.accent, p.mid, k / 7), p.deep]); c.fill();
    }
  } else {
    c.fillStyle = p.deep; c.fillRect(0, 0, w, h);
    const n = Math.min(500, Math.floor((w * h) / 9000));
    for (let i = 0; i < n; i++) {
      const a = 40 + rnd.nextIntUntil(170);
      const x = w * rnd.nextFloat(), y = h * rnd.nextFloat(), r = Math.max(0.6, w * 0.0018 * rnd.nextFloat() * 2);
      c.fillStyle = withAlpha(p.light, a / 255); circle(c, x, y, r); c.fill();
    }
    const r = Math.min(w, h) * (poster ? 0.24 : 0.34);
    const cx = w * (poster ? 0.5 : 0.66), cy = poster ? h * 0.7 : h * 0.55;
    glow(c, cx, cy, r * 1.8, p.accent, 0.35);
    const g = c.createRadialGradient(cx - r * 0.45, cy - r * 0.45, 0, cx - r * 0.45, cy - r * 0.45, r * 1.6);
    g.addColorStop(0, p.light); g.addColorStop(0.25, p.accent); g.addColorStop(0.6, p.mid); g.addColorStop(1, p.deep);
    c.fillStyle = g; circle(c, cx, cy, r); c.fill();
    c.lineWidth = Math.max(1, r * 0.03); c.strokeStyle = withAlpha(p.light, 0.45);
    c.save(); c.translate(cx, cy); c.rotate((-18 * Math.PI) / 180); c.scale(1, 0.28 / 1.7);
    c.beginPath(); c.arc(0, 0, r * 1.7, 0, Math.PI * 2); c.restore(); c.stroke();
  }
}

/** Draws [text] centred at x with extra tracking (canvas letterSpacing needs Chrome 99). */
function trackedWidth(c: CanvasRenderingContext2D, text: string, track: number): number {
  return c.measureText(text).width + Math.max(0, text.length - 1) * track;
}
function drawTracked(c: CanvasRenderingContext2D, text: string, cx: number, y: number, track: number): void {
  let x = cx - trackedWidth(c, text, track) / 2;
  for (const ch of text.split("")) { c.fillText(ch, x, y); x += c.measureText(ch).width + track; }
}

function typeset(c: CanvasRenderingContext2D, w: number, h: number, p: Pal, slug: string, seed: number): void {
  const t = demoTitles[slug];
  const title = t ? t[0] : slug.replace(/-/g, " ");
  const year = t ? t[1] : undefined;
  c.fillStyle = linear(c, 0, h * 0.08, 0, h * 0.58, ["rgba(0,0,0,0)", withAlpha(p.deep, 0.7), "rgba(0,0,0,0)"]);
  c.fillRect(0, h * 0.08, w, h * 0.5);
  const serif = seed % 2 === 0;
  const text = serif ? title : title.toUpperCase();
  const maxW = Math.floor(w * 0.8);
  let size = w * (serif ? 0.13 : 0.105);
  let lines: string[] = [];
  const font = (s: number) => (serif ? `bold ${s}px "Noto Serif", Georgia, "Times New Roman", serif` : `800 ${s}px Manrope, sans-serif`);
  const trackOf = (s: number) => s * (serif ? 0.02 : 0.12);
  for (;;) {
    c.font = font(size);
    const tr = trackOf(size);
    lines = [];
    let cur = "";
    for (const word of text.split(" ")) {
      const next = cur ? cur + " " + word : word;
      if (cur && trackedWidth(c, next, tr) > maxW) { lines.push(cur); cur = word; } else cur = next;
    }
    if (cur) lines.push(cur);
    const widest = Math.max(...lines.map((l) => trackedWidth(c, l, tr)));
    const height = lines.length * size * 1.17 * 0.92;
    if ((lines.length <= 3 && widest <= maxW && height <= h * 0.24) || size < w * 0.05) break;
    size *= 0.92;
  }
  const lh = size * 1.17 * 0.92;
  const top = h * 0.2;
  c.save();
  c.shadowColor = "rgba(0,0,0,.6)"; c.shadowBlur = w * 0.03; c.shadowOffsetY = w * 0.006;
  c.fillStyle = p.light; c.textBaseline = "alphabetic";
  lines.forEach((l, i) => drawTracked(c, l, w / 2, top + i * lh + size * 0.92, trackOf(size)));
  c.restore();
  const bottom = top + lines.length * lh;
  c.strokeStyle = withAlpha(p.accent, 0.9); c.lineWidth = Math.max(1, w * 0.006);
  c.beginPath(); c.moveTo(w * 0.42, bottom + h * 0.025); c.lineTo(w * 0.58, bottom + h * 0.025); c.stroke();
  if (year != null) {
    c.font = `600 ${w * 0.045}px Manrope, sans-serif`;
    c.fillStyle = withAlpha(p.light, 0.8);
    drawTracked(c, String(year), w / 2, bottom + h * 0.075, w * 0.045 * 0.35);
  }
}

/** Demo titles whose logo is dark (deep palette colour) instead of light (Android DemoArt.DARK_LOGOS). */
const DARK_LOGOS = ["cobalt-summer"];

/**
 * A clear logo (Android DemoArt.logo): the title on a TRANSPARENT canvas cropped to the type, so
 * its aspect is the logo's own, fitted inside reqW × reqH. Serif titles in the palette's light
 * colour; sans titles upper case, tracked, with an accent rule under them.
 */
function demoLogo(slug: string, reqW: number, reqH: number): string {
  const seed = khash(slug);
  const pal = PALETTES[seed % PALETTES.length];
  const t = demoTitles[slug];
  const title = t ? t[0] : slug.replace(/-/g, " ");
  const serif = seed % 2 === 0;
  const text = serif ? title : title.toUpperCase();
  const boxW = Math.max(32, Math.min(1920, reqW)), boxH = Math.max(16, Math.min(1080, reqH));
  const canvas = document.createElement("canvas");
  const c = canvas.getContext("2d");
  if (!c) return "";
  const font = (s: number) => (serif ? `bold ${s}px "Noto Serif", Georgia, "Times New Roman", serif` : `800 ${s}px Manrope, sans-serif`);
  const lineK = serif ? 1.25 : 1.45;
  let size = boxH / lineK;
  const track = (s: number) => (serif ? 0 : s * 0.12);
  c.font = font(size);
  const natural = trackedWidth(c, text, track(size)) + track(size);
  if (natural > boxW) size *= boxW / natural;
  c.font = font(size);
  const w = Math.max(8, Math.floor(trackedWidth(c, text, track(size)) + track(size)));
  const h = Math.max(8, Math.floor(size * lineK));
  canvas.width = w; canvas.height = h;
  c.font = font(size); c.textBaseline = "alphabetic";
  c.fillStyle = DARK_LOGOS.indexOf(slug) >= 0 ? pal.deep : pal.light;
  drawTracked(c, text, (w - track(size)) / 2, size, track(size));
  if (!serif) {
    c.strokeStyle = pal.accent; c.lineWidth = Math.max(1, size * 0.08);
    c.beginPath(); c.moveTo(w * 0.02, size * 1.25); c.lineTo(w * 0.34, size * 1.25); c.stroke();
  }
  return canvas.toDataURL("image/png");
}

function portrait(c: CanvasRenderingContext2D, w: number, h: number, p: Pal, rnd: KRandom): void {
  c.fillStyle = linear(c, 0, 0, w, h, [p.mid, p.deep]); c.fillRect(0, 0, w, h);
  glow(c, w * (0.2 + rnd.nextFloat() * 0.6), h * 0.25, w * 0.8, p.accent, 0.5);
  c.fillStyle = linear(c, 0, h * 0.2, 0, h, [blend(p.light, p.mid, 0.55), blend(p.mid, p.deep, 0.4)]);
  circle(c, w * 0.5, h * 0.4, w * 0.17); c.fill();
  c.save(); c.translate(w * 0.5, h * 0.945); c.scale(1, 0.61 / 0.64); c.beginPath(); c.arc(0, 0, w * 0.32, 0, Math.PI * 2); c.restore(); c.fill();
}
