/**
 * App-wide chrome, as on Android (components/Header.kt, AmbientGlow.kt): the logo top-left,
 * the status cluster top-right (signed-in avatar chips · clock · Wi-Fi), the top nav, and
 * the ambient colour glow behind the pages. Sizes are the Android dp values ×2.
 */
import type { ServerConfig } from "../store";
import { h, logoMark, serverGlyph } from "./dom";

/** LumenColors.DefaultAmbient. */
export const DEFAULT_AMBIENT = "#2f6fb0";

// ── header ─────────────────────────────────────────────────────────────────────────────────

/** Logo top-left (36, 22 dp; 26 dp). */
export function headerLogo(): HTMLElement {
  const wrap = h("div", { class: "hdr-logo" });
  wrap.appendChild(logoMark("hdr-logo-svg"));
  return wrap;
}

/** Wi-Fi glyph (a 78° pie slice, as WifiIcon). */
function wifi(): SVGSVGElement {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 30 30");
  svg.setAttribute("class", "hdr-wifi");
  // apex (15, 24), r 15.6, from 231° to 309°
  const r = 15.6, cx = 15, cy = 24;
  const a0 = (231 * Math.PI) / 180, a1 = (309 * Math.PI) / 180;
  const p0 = [cx + r * Math.cos(a0), cy + r * Math.sin(a0)];
  const p1 = [cx + r * Math.cos(a1), cy + r * Math.sin(a1)];
  svg.innerHTML = `<path d="M${cx},${cy} L${p0[0].toFixed(2)},${p0[1].toFixed(2)} A${r},${r} 0 0 1 ${p1[0].toFixed(2)},${p1[1].toFixed(2)} Z"/>` +
    '<line class="hdr-wifi-x" x1="4.8" y1="4.2" x2="25.2" y2="25.8"/>';
  return svg;
}

/** One avatar chip: the user's initial on a gradient + the server mark at its corner. */
function userChip(s: ServerConfig): HTMLElement {
  const initial = (s.userName || s.serverName || "?").charAt(0).toUpperCase();
  return h("div", { class: `hdr-user hdr-user-${s.kind === "plex" ? "plex" : "jf"}` },
    h("div", { class: "hdr-user-face", text: initial }),
    h("div", { class: "hdr-user-mark" }, serverGlyph(s.kind)));
}

export interface HeaderStatus {
  el: HTMLElement;
  /** Dim while a full-screen overlay (sheet, menu) is up (HeaderModal). */
  dim(on: boolean): void;
  destroy(): void;
}

/** Status cluster top-right (36, 22 dp): avatar chips · separator · clock · Wi-Fi. */
export function headerStatus(users: ServerConfig[]): HeaderStatus {
  const clock = h("div", { class: "hdr-clock" });
  const net = wifi();
  const el = h("div", { class: "hdr-status" });
  if (users.length) {
    el.appendChild(h("div", { class: "hdr-users" }, ...users.map(userChip)));
    el.appendChild(h("div", { class: "hdr-sep" }));
  }
  el.appendChild(clock);
  el.appendChild(net);
  const tick = () => {
    clock.textContent = new Date().toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });
    net.classList.toggle("off", typeof navigator.onLine === "boolean" && !navigator.onLine);
  };
  tick();
  const timer = setInterval(tick, 1000);
  return {
    el,
    dim(on) { el.classList.toggle("dim", on); },
    destroy() { clearInterval(timer); },
  };
}

// ── top nav ────────────────────────────────────────────────────────────────────────────────

export type NavTab = "home" | "movies" | "shows" | "search" | "settings";
const NAV: Array<[NavTab, string | null]> = [["home", "Home"], ["movies", "Movies"], ["shows", "Shows"], ["search", null], ["settings", null]];

const SEARCH_ICON = '<circle cx="10.5" cy="10.5" r="6.5" fill="none" stroke="currentColor" stroke-width="2.3" stroke-linecap="round"/><line x1="15.4" y1="15.4" x2="20" y2="20" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"/>';
function gearIcon(): string {
  let rays = "";
  for (let k = 0; k < 8; k++) {
    const a = (k * 45 * Math.PI) / 180, c = Math.cos(a), s = Math.sin(a);
    rays += `<line x1="${(12 + c * 6.2).toFixed(2)}" y1="${(12 + s * 6.2).toFixed(2)}" x2="${(12 + c * 9.2).toFixed(2)}" y2="${(12 + s * 9.2).toFixed(2)}"/>`;
  }
  return `<circle cx="12" cy="12" r="3.2" fill="none" stroke="currentColor" stroke-width="2.2"/><g stroke="currentColor" stroke-width="2.2" stroke-linecap="round">${rays}</g>`;
}

/** Top nav (Home · Movies · Shows · search · settings), centred at y = 22 dp. Focus row "nav". */
export function topNav(active: NavTab): { el: HTMLElement; pills: Map<HTMLElement, NavTab> } {
  const pills = new Map<HTMLElement, NavTab>();
  const el = h("div", { class: "topnav" });
  for (const [tab, label] of NAV) {
    const p = h("div", { class: `nav-pill${tab === active ? " active" : ""}`, "data-row": "nav", "data-tab": tab });
    if (label) p.appendChild(h("span", { text: label }));
    else {
      const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
      svg.setAttribute("viewBox", "0 0 24 24");
      svg.setAttribute("class", "nav-icon");
      svg.innerHTML = tab === "search" ? SEARCH_ICON : gearIcon();
      p.appendChild(svg);
    }
    if (tab === active) p.appendChild(h("i", { class: "nav-dot" }));
    pills.set(p, tab);
    el.appendChild(p);
  }
  return { el, pills };
}

// ── ambient glow ───────────────────────────────────────────────────────────────────────────

function rgb(hex: string): [number, number, number] {
  const n = parseInt(hex.replace("#", ""), 16);
  return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
}
function mix(a: [number, number, number], b: [number, number, number], t: number): [number, number, number] {
  return [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t];
}
/** The blob falloff of AmbientGlow.Blob (eased tail), as a CSS radial gradient. */
function blobGradient(c: [number, number, number], alpha: number): string {
  const col = (a: number) => `rgba(${Math.round(c[0])},${Math.round(c[1])},${Math.round(c[2])},${(alpha * a).toFixed(3)})`;
  return `radial-gradient(circle closest-side, ${col(1)} 0%, ${col(0.86)} 20%, ${col(0.6)} 40%, ${col(0.32)} 60%, ${col(0.15)} 75%, ${col(0.05)} 88%, ${col(0)} 100%)`;
}

/** Blob geometry (dp, from AmbientGlow): x, y, w, h, alpha, mix colour, mix amount. */
const BLOBS: Array<[number, number, number, number, number, [number, number, number], number, string]> = [
  [-120, -150, 560, 460, 0.55, [0, 0, 0], 0, "b1"],
  [300, 160, 520, 420, 0.22, [0x4f, 0x7f, 0xd0], 0.4, "b2"],
  [620, -120, 480, 420, 0.30, [0, 0, 0], 0.3, "b3"],
];

/**
 * Ambient colour behind a page: three soft radial blobs tinted by [color] + a vignette, drawn
 * in a quarter-resolution layer scaled up 4× (soft gradients look the same; the TV's GPU fills
 * 1/16 of the pixels). A colour change cross-fades two such layers; each blob drifts slowly
 * (transform only).
 */
export class Ambient {
  readonly el = h("div", { class: "amb" });
  private layers: HTMLElement[] = [];
  private front = 0;
  private color = "";
  private wanted = "";
  private timer: ReturnType<typeof setTimeout> | undefined;
  private lastAt = 0;

  constructor(color: string = DEFAULT_AMBIENT) {
    for (let i = 0; i < 2; i++) {
      const layer = h("div", { class: "amb-layer" });
      for (const b of BLOBS) {
        // the box grows by the 60 dp blur on every side; the gradient fades out inside it
        const [x, y, w, hh] = b;
        const blob = h("div", { class: `amb-blob amb-${b[7]}`, style: `left:${(x - 60) / 2}px;top:${(y - 60) / 2}px;width:${(w + 120) / 2}px;height:${(hh + 120) / 2}px` });
        layer.appendChild(blob);
      }
      this.layers.push(layer);
      this.el.appendChild(layer);
    }
    this.el.appendChild(h("div", { class: "amb-vignette" }));
    this.paint(this.layers[0], color);
    this.layers[0].classList.add("on");
    this.color = this.wanted = color;
  }

  private paint(layer: HTMLElement, color: string): void {
    const c = rgb(color);
    const blobs = layer.children;
    BLOBS.forEach((b, i) => {
      const tint = b[6] > 0 ? mix(c, b[5], b[6]) : c;
      (blobs[i] as HTMLElement).style.backgroundImage = blobGradient(tint, b[4]);
    });
  }

  /** Retarget the tint (at most every 250 ms, so gliding along a row doesn't strobe). */
  set(color: string): void {
    this.wanted = color;
    if (this.timer) return;
    const wait = Math.max(0, 250 - (Date.now() - this.lastAt));
    this.timer = setTimeout(() => {
      this.timer = undefined;
      this.lastAt = Date.now();
      if (this.wanted === this.color) return;
      this.color = this.wanted;
      const next = 1 - this.front;
      this.paint(this.layers[next], this.color);
      this.layers[next].classList.add("on");
      this.layers[this.front].classList.remove("on");
      this.front = next;
    }, wait);
  }

  destroy(): void { if (this.timer) clearTimeout(this.timer); }
}
