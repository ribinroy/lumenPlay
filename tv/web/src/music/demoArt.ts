/** `?demo` record covers: drawn from the album's name, a handful of sleeve designs in muted two- and three-colour schemes. */
import { khash, KRandom } from "../demoArt";

/** ground, second, mark, light */
const INKS: string[][] = [
  ["#16213a", "#2f5d8a", "#f2a65a", "#f7ead7"], ["#2a1430", "#7c2f5b", "#f2777a", "#ffe3d0"], ["#10282a", "#1f6f68", "#e9c46a", "#f4f1de"],
  ["#f0e6d6", "#d9663d", "#1f2a44", "#1f2a44"], ["#0f1020", "#4a3fa8", "#7fe0d0", "#eceaff"], ["#31201a", "#a4532e", "#f0b56a", "#fbead2"],
  ["#dfe7e4", "#5b8a8c", "#20363f", "#20363f"], ["#1c1c22", "#58606e", "#e4572e", "#f4f4f6"], ["#f3d9c4", "#b5485d", "#3a2340", "#3a2340"],
  ["#0c2233", "#2b7fa3", "#cfe8f0", "#ffffff"],
];
const cache: Record<string, string> = {};

/** "<slug>|<title>|<artist>" → a data URL, [px] square. */
export function demoCover(spec: string, px: number): string {
  const size = Math.min(px, 720), key = `${spec}/${size}`;
  if (cache[key]) return cache[key];
  const canvas = document.createElement("canvas");
  canvas.width = canvas.height = size;
  const c = canvas.getContext("2d");
  if (!c) return "";
  const [slug, title, artist] = spec.split("|");
  const seed = khash(slug), rnd = new KRandom(seed);
  const [ground, second, mark, light] = INKS[seed % INKS.length];
  const s = size, r = (): number => rnd.nextFloat();
  c.fillStyle = ground; c.fillRect(0, 0, s, s);
  const disc = (x: number, y: number, rad: number, fill: string): void => { c.fillStyle = fill; c.beginPath(); c.arc(x, y, rad, 0, Math.PI * 2); c.fill(); };
  const design = Math.floor(seed / INKS.length) % 7;
  if (design === 0) { // a low sun over bars of water
    const g = c.createLinearGradient(0, 0, 0, s * 0.62); g.addColorStop(0, ground); g.addColorStop(1, second); c.fillStyle = g; c.fillRect(0, 0, s, s * 0.62);
    disc(s * (0.35 + r() * 0.3), s * 0.5, s * 0.24, mark);
    c.fillStyle = ground; c.fillRect(0, s * 0.62, s, s);
    for (let i = 0; i < 7; i++) { c.fillStyle = i % 2 ? second : mark; c.globalAlpha = 0.85 - i * 0.1; const w = s * (0.5 - i * 0.05); c.fillRect((s - w) / 2 + (r() - 0.5) * s * 0.1, s * (0.665 + i * 0.045), w, s * 0.014); }
    c.globalAlpha = 1;
  } else if (design === 1) { // rings off centre
    const x = s * (0.3 + r() * 0.5), y = s * (0.35 + r() * 0.3);
    for (let i = 9; i > 0; i--) disc(x, y, s * 0.085 * i, i % 3 === 0 ? mark : i % 2 ? second : ground);
  } else if (design === 2) { // quarter-circle tiles
    const n = 4, t = s / n;
    for (let i = 0; i < n * n; i++) {
      const x = (i % n) * t, y = Math.floor(i / n) * t, k = rnd.nextIntUntil(4);
      c.fillStyle = [ground, second, ground, mark][rnd.nextIntUntil(4)]; c.fillRect(x, y, t + 1, t + 1);
      c.fillStyle = [mark, light, second][rnd.nextIntUntil(3)];
      c.beginPath(); c.moveTo(x + (k % 2) * t, y + (k > 1 ? 1 : 0) * t); c.arc(x + (k % 2) * t, y + (k > 1 ? 1 : 0) * t, t, [0, 0.5, 1.5, 1][k] * Math.PI, [0.5, 1, 2, 1.5][k] * Math.PI); c.fill();
    }
  } else if (design === 3) { // nested arches, from the bottom corner
    const left = r() < 0.5, x = left ? 0 : s;
    for (let i = 7; i > 0; i--) disc(x, s, s * 0.145 * i, [ground, mark, second, light][i % 4]);
    disc(left ? s * 0.76 : s * 0.24, s * 0.24, s * 0.1, mark);
  } else if (design === 4) { // one big slab, leaning
    c.save(); c.translate(s / 2, s / 2); c.rotate((r() - 0.5) * 1.1);
    c.fillStyle = second; c.fillRect(-s * 0.26, -s, s * 0.52, s * 2); c.fillStyle = mark; c.fillRect(s * 0.06, -s, s * 0.12, s * 2); c.restore();
    disc(s * (0.25 + r() * 0.5), s * 0.34, s * 0.13, light);
  } else if (design === 5) { // a dot field that swells
    const fx = 0.2 + r() * 0.6, fy = 0.2 + r() * 0.5;
    for (let y = 0; y < 15; y++) for (let x = 0; x < 15; x++) {
      const px1 = (x + 0.5) / 15, py = (y + 0.5) / 15, d = Math.sqrt(Math.pow(px1 - fx, 2) + Math.pow(py - fy, 2));
      disc(px1 * s, py * s, s * 0.031 * Math.max(0.12, 1.15 - d * 1.5), d < 0.24 ? mark : d < 0.5 ? light : second);
    }
  } else { // two overlapping bodies
    disc(s * 0.38, s * 0.42, s * 0.28, second); c.globalAlpha = 0.82; disc(s * 0.62, s * 0.55, s * 0.28, mark); c.globalAlpha = 1;
    c.strokeStyle = light; c.lineWidth = s * 0.006; c.beginPath(); c.moveTo(s * 0.08, s * 0.5); c.lineTo(s * 0.92, s * 0.5); c.stroke();
  }
  if (title && size >= 400) { // small type, as a sleeve carries it
    const shade = c.createLinearGradient(0, s * 0.8, 0, s); shade.addColorStop(0, "rgba(0,0,0,0)"); shade.addColorStop(1, ground); c.fillStyle = shade; c.fillRect(0, s * 0.8, s, s * 0.2);
    c.fillStyle = light; c.textBaseline = "alphabetic"; c.font = `800 ${s * 0.052}px Manrope, sans-serif`; c.fillText(title, s * 0.065, s * 0.915, s * 0.87);
    c.font = `500 ${s * 0.036}px Manrope, sans-serif`; c.globalAlpha = 0.8; c.fillText(artist || "", s * 0.065, s * 0.958, s * 0.87); c.globalAlpha = 1;
  }
  return (cache[key] = canvas.toDataURL("image/jpeg", 0.9));
}
