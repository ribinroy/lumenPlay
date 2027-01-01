/**
 * App-wide chrome, as on Android (components/Header.kt, AmbientGlow.kt): the logo top-left,
 * the status cluster top-right (signed-in avatar chips · clock · Wi-Fi), the top nav, and
 * the ambient colour glow behind the pages. Sizes are the Android dp values ×2.
 */
import { HEART_PATH } from "./favoriteUi";
import { KIDS_COPY } from "../kids";
import { kidsActive, kidsConfig } from "../kidsState";
import { BROWSER_BUILD } from "../buildTarget";
import { withToken } from "../api/jellyfin";
import { json } from "../http";
import { pageFullscreenSupported } from "../pageFullscreen";
import { clockNow } from "../prefs";
import { isUnreachable } from "../serverOffline";
import { isKindSignedOut } from "../serverAuth";
import type { Action } from "../platform";
import type { ServerConfig } from "../store";
import type { Focus } from "./focus";
import { h, icon, logoMark, serverGlyph } from "./dom";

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

/**
 * The signed-in user's picture (Android UserChip): Plex — the account's plex.tv avatar, read from
 * the server's `/myplex/account`; Jellyfin / Emby — the user's own image (`/Users/{id}/Images/
 * Primary`). Asked once per sign-in this session (failures too: no picture = the initial stays).
 */
const avatars: Record<string, Promise<string | null>> = {};

export function avatarUrl(s: ServerConfig): Promise<string | null> {
  if (!s.baseUrl || !s.token) return Promise.resolve(null);
  const key = `${s.kind}:${s.baseUrl}:${s.kind === "plex" ? s.token : s.userId}`;
  const known = avatars[key];
  if (known) return known;
  const base = s.baseUrl.replace(/\/+$/, "");
  let p: Promise<string | null>;
  if (s.kind === "plex") {
    p = typeof fetch !== "function" ? Promise.resolve(null)
      // through http.json (timeout + body cap): the token header never follows a redirect (http.redirectMode)
      : json(`${base}/myplex/account`, { headers: { "X-Plex-Token": s.token }, timeoutMs: 8000 })
        .then((j: unknown) => {
          const o = (j && typeof j === "object" ? ((j as Record<string, unknown>).MyPlex ?? j) : null) as Record<string, unknown> | null;
          const t = o ? o.thumb : null;
          return typeof t === "string" && t.indexOf("https://") === 0 ? t : null; // plex.tv's public avatar
        }, () => null);
  } else {
    p = Promise.resolve(withToken(`${base}/Users/${encodeURIComponent(s.userId)}/Images/Primary?maxHeight=96&quality=90`, s.kind, s.token));
  }
  avatars[key] = p;
  return p;
}

/** One avatar chip: the user's picture (once loaded; else the initial on a gradient) + the server mark at its corner. */
function userChip(s: ServerConfig): HTMLElement {
  const initial = (s.userName || s.serverName || "?").charAt(0).toUpperCase();
  const face = h("div", { class: "hdr-user-face", text: initial });
  void avatarUrl(s).then((url) => {
    if (!url) return;
    const img = new Image();
    img.className = "hdr-user-img";
    img.alt = "";
    img.onload = () => { if (img.naturalWidth) face.appendChild(img); }; // none (404) = the initial stays
    img.src = url;
  });
  return h("div", { class: `hdr-user hdr-user-${s.kind === "plex" ? "plex" : "jf"}` },
    face,
    h("div", { class: "hdr-user-mark" }, serverGlyph(s.kind)),
    h("div", { class: "hdr-user-signout", text: "!" })); // shown while signed out (.signed-out)
}

export interface HeaderStatus {
  el: HTMLElement;
  /** Dim while a full-screen overlay (sheet, menu) is up (HeaderModal). */
  dim(on: boolean): void;
  destroy(): void;
}

/** Status cluster top-right (36, 22 dp): [tabs] (pushed pages) · avatar chips · separator · clock · Wi-Fi. */
export function headerStatus(users: ServerConfig[], tabs?: HeaderTabs): HeaderStatus {
  const clock = h("div", { class: "hdr-clock" });
  const net = wifi();
  const el = h("div", { class: "hdr-status" });
  if (tabs) el.appendChild(tabs.el); // pushed pages: search · settings first, left of the avatars
  const chips = users.map(userChip);
  if (users.length) {
    el.appendChild(h("div", { class: "hdr-users" }, ...chips));
    el.appendChild(h("div", { class: "hdr-sep" }));
  }
  el.appendChild(clock);
  el.appendChild(net);
  const tick = () => {
    clock.textContent = clockNow(); // Settings → Display → Clock format
    net.classList.toggle("off", typeof navigator.onLine === "boolean" && !navigator.onLine);
    // a server found unreachable: its avatar dims, crossed (its titles left the listings);
    // signed out (serverAuth.ts): dimmed with an amber "!" instead
    chips.forEach((c, i) => {
      const out = isKindSignedOut(users[i].kind);
      c.classList.toggle("offline", !out && isUnreachable(users[i].kind));
      c.classList.toggle("signed-out", out);
      if (out) c.setAttribute("aria-label", "signed out"); else c.removeAttribute("aria-label");
    });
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

export type NavTab = "home" | "movies" | "shows" | "live" | "music" | "favorites" | "search" | "settings" | "profiles" | "fullscreen";
/** "fullscreen": browser build only (the whole page fullscreen, src/pageFullscreen.ts). */
const NAV: Array<[NavTab, string | null]> = [["home", "Home"], ["movies", "Movies"], ["shows", "Shows"], ["live", "Live TV"], ["music", "Music"], ["favorites", "Favorites"], ["search", null], ["settings", null], ["profiles", null],
  ...(BROWSER_BUILD ? [["fullscreen", null] as [NavTab, null]] : [])];
const FS_ICON = !BROWSER_BUILD ? "" : '<g class="nfs-in" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5"/></g>' +
  '<g class="nfs-out" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M9 4v5H4M20 9h-5V4M15 20v-5h5M4 15h5v5"/></g>';

const KIDS_ICON = '<g fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round"><circle cx="12" cy="12" r="9.2"/><path d="M7.8 14a4.6 4.6 0 0 0 8.4 0"/></g><circle cx="8.8" cy="9.8" r="1.35" fill="currentColor"/><circle cx="15.2" cy="9.8" r="1.35" fill="currentColor"/>';
const SEARCH_ICON = '<circle cx="10.5" cy="10.5" r="6.5" fill="none" stroke="currentColor" stroke-width="2.3" stroke-linecap="round"/><line x1="15.4" y1="15.4" x2="20" y2="20" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"/>';
const line = (d: string): string => `<path d="${d}" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round"/>`;
/** Each one path where lines meet: two see-through strokes would show a brighter joint.
 *  A house · a strip of film · a pile of episodes with a play mark · a TV set with its aerial. */
const HOME_ICON = line("M3.2 11.2 12 3.8l8.8 7.4M5.6 9.4v8.8a2 2 0 0 0 2 2h8.8a2 2 0 0 0 2-2V9.4M9.8 20v-5.4h4.4V20");
const MOVIES_ICON = line("M5.6 4h12.8a2.6 2.6 0 0 1 2.6 2.6v10.8a2.6 2.6 0 0 1-2.6 2.6h-12.8a2.6 2.6 0 0 1-2.6-2.6v-10.8a2.6 2.6 0 0 1 2.6-2.6ZM7.6 4v16M16.4 4v16M3 9.3h4.6M3 14.7h4.6M16.4 9.3H21M16.4 14.7H21");
const SHOWS_ICON = '<rect x="3" y="8.6" width="14.4" height="11.4" rx="2.6" fill="none" stroke="currentColor" stroke-width="2.1"/><path d="M8.6 11.7v5.2l4.3-2.6Z" fill="currentColor" stroke="currentColor" stroke-width="1" stroke-linejoin="round"/>' + line("M7.4 4.2h10.8a2.8 2.8 0 0 1 2.8 2.8v8.6");
const heartIcon = () => `<path d="${HEART_PATH}" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linejoin="round"/>`;
const NOTE_ICON = line("M9.2 17.6V6.2L19 4v11.4M4 17.6a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0-5.2 0M13.8 15.4a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0-5.2 0");
const TV_ICON = line("M5.6 7h12.8a2.6 2.6 0 0 1 2.6 2.6v7.3a2.6 2.6 0 0 1-2.6 2.6h-12.8a2.6 2.6 0 0 1-2.6-2.6v-7.3a2.6 2.6 0 0 1 2.6-2.6ZM8 3l4 4 4-4");
const TAB_ICONS: Partial<Record<NavTab, string>> = { home: HOME_ICON, movies: MOVIES_ICON, shows: SHOWS_ICON, live: TV_ICON, music: NOTE_ICON, favorites: heartIcon() };
function gearIcon(): string {
  // the settings cog: an 8-toothed outline around a centre hole (the old circle with rays read
  // as a brightness / sun icon); the same shape as Android's drawGear (ui/components/Header.kt)
  const pts: string[] = [];
  for (let k = 0; k < 8; k++) {
    const mid = k * 45;
    for (const [r, deg] of [[8.2, mid - 19], [11.6, mid - 10], [11.6, mid + 10], [8.2, mid + 19]]) {
      const a = (deg * Math.PI) / 180;
      pts.push(`${(12 + Math.cos(a) * r * 0.86).toFixed(2)},${(12 + Math.sin(a) * r * 0.86).toFixed(2)}`);
    }
  }
  return `<polygon points="${pts.join(" ")}" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linejoin="round"/>` +
    '<circle cx="12" cy="12" r="3.1" fill="none" stroke="currentColor" stroke-width="2.1"/>';
}

/**
 * Top nav (Home · Movies · Shows · Favorites · search · settings, as icons), centred at y = 22 dp. Focus row
 * "nav". Music shows while a server has a music library for this user ([music]; [syncNavMusic]). Live TV shows while a server offers it ([live]; [syncNavLive]). Favorites shows while any signed-in, shown server has "Use favorites" on ([favorites];
 * [syncNavFavorites] follows a change on every nav in the DOM).
 */
export function topNav(active: NavTab, favorites = false, live = false, music = false): { el: HTMLElement; pills: Map<HTMLElement, NavTab> } {
  const pills = new Map<HTMLElement, NavTab>();
  // a tab switch builds a new nav: its pills take their focus / active look without
  // animating, so the nav doesn't blink; normal transitions return after the first frames
  const el = h("div", { class: "topnav instant" });
  const raf = typeof requestAnimationFrame === "function" ? requestAnimationFrame : (f: () => void) => setTimeout(f, 16);
  raf(() => raf(() => el.classList.remove("instant")));
  for (const [tab, label] of NAV) {
    const p = h("div", { class: `nav-pill${tab === active ? " active" : ""}`, "data-row": "nav", "data-tab": tab });
    if (label) {
      // the icon, and its name beside it on the current tab and on the one in hand (styles.css .nav-name)
      p.classList.add("nav-tab");
      p.setAttribute("aria-label", label);
      p.appendChild(icon(TAB_ICONS[tab] as string, "nav-icon"));
      p.appendChild(h("span", { class: "nav-name", text: label }));
    }
    if (!label) iconPill(p, tab);
    if (tab === active) p.appendChild(h("i", { class: "nav-dot" }));
    if ((tab === "favorites" && !favorites || tab === "live" && !live || tab === "music" && !music) && tab !== active) offPill(p, true);
    pills.set(p, tab);
    el.appendChild(p);
  }
  syncNavKids(el);
  navRoom(el);
  keepNames();
  drawKept(el);
  return { el, pills };
}

/** "Who's watching?" in the navs under [root]: once Kids is set up; named while Kids is watching. */
export function syncNavKids(root: Element): void {
  const p = root.querySelector('.nav-pill[data-tab="profiles"]') as HTMLElement | null;
  if (!p) return;
  offPill(p, !kidsConfig());
  if (p.parentElement) p.parentElement.classList.toggle("with-kids", !!kidsConfig());
  p.classList.toggle("kids-on", kidsActive());
  navRoom(p.parentElement);
}

/** Names left open behind the mouse, to its right: folding one would pull the tabs left of it along. */
let kept: NavTab[] = [];
let foldTimer: ReturnType<typeof setTimeout> | undefined;
let watching = false;
/** The mouse is over [tab], in a nav whose current tab is [active]. Pure. */
export function keptFor(tab: NavTab, before: NavTab[], last: NavTab | null, active: NavTab | null): NavTab[] {
  const order = NAV.map((n) => n[0]), at = order.indexOf(tab);
  return order.filter((t, i) => i > at && (before.indexOf(t) >= 0 || t === last || t === active));
}
let lastOver: NavTab | null = null;
function keepNames(): void {
  if (watching) return;
  watching = true;
  document.addEventListener("mouseover", (e) => {
    const p = e.target instanceof Element ? e.target.closest(".topnav .nav-pill") : null;
    if (!p) { if (lastOver && !foldTimer) foldTimer = setTimeout(() => { foldTimer = undefined; lastOver = null; kept = []; drawKept(document); }, 300); return; }
    if (foldTimer) { clearTimeout(foldTimer); foldTimer = undefined; }
    const tab = p.getAttribute("data-tab") as NavTab, now = (p.parentElement as Element).querySelector(".active");
    if (tab === lastOver) return;
    kept = keptFor(tab, kept, lastOver, now ? (now.getAttribute("data-tab") as NavTab) : null);
    lastOver = tab;
    drawKept(document);
  });
}
function drawKept(root: ParentNode): void {
  const tabs = root.querySelectorAll(".nav-tab");
  for (let i = 0; i < tabs.length; i++) tabs[i].classList.toggle("kept", kept.indexOf(tabs[i].getAttribute("data-tab") as NavTab) >= 0);
}

const PILL_W = 68, PILL_GAP = 8;
/**
 * The nav hangs on its right end, so a name sliding out moves only what is left of it: whatever the mouse
 * goes to stays under it ([keepNames] for the way back). [el]'s right end for a row in the middle of the stage, a name's width counted in.
 */
function navRoom(el: HTMLElement | null): void {
  if (!el) return;
  const pills = el.querySelectorAll(".nav-pill");
  let w = 100;
  for (let i = 0; i < pills.length; i++) if (!pills[i].hasAttribute("data-disabled")) w += PILL_W + PILL_GAP;
  el.style.setProperty("--nav-half", `${Math.round(w / 2)}px`);
}

/** An icon-only nav pill's glyph (search · settings cog · fullscreen) + its accessible name. */
function iconPill(p: HTMLElement, tab: NavTab): void {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("class", "nav-icon");
  svg.innerHTML = tab === "search" ? SEARCH_ICON : tab === "fullscreen" ? FS_ICON : tab === "profiles" ? KIDS_ICON : gearIcon();
  p.setAttribute("role", "button");
  p.setAttribute("aria-label", tab === "search" ? "Search" : tab === "settings" ? "Settings" : tab === "profiles" ? "Who's watching?" : "Fullscreen");
  if (BROWSER_BUILD && tab === "fullscreen" && !pageFullscreenSupported()) p.setAttribute("data-disabled", ""); // hidden (browser.css): focus skips it
  p.appendChild(svg);
  if (tab === "profiles") p.appendChild(h("span", { class: "nav-kids", text: KIDS_COPY.NAME }));
}

/** The header icons on pushed pages: search · settings (· fullscreen, browser build only). */
const HEADER_TABS: NavTab[] = ["search", "settings", ...(BROWSER_BUILD ? ["fullscreen" as NavTab] : [])];

export interface HeaderTabs {
  el: HTMLElement;
  /** Each icon → the nav tab it opens (screens/tabs.ts openTab). */
  pills: Map<HTMLElement, NavTab>;
  /** The icon focused last (Up from the page returns to it), else the first. */
  entry(): HTMLElement;
  /** Call on every focus change: remembers the icon for [entry]. */
  note(el: HTMLElement): void;
  /**
   * [a] on the focused icon (Person, Collection): Left / Right between the icons, Down → [down],
   * OK → [open] its tab; the screen's action result (arrows and OK handled, the rest not).
   */
  keys(a: Action, focus: Focus, tab: NavTab, down: () => void, open: (tab: NavTab) => void): boolean;
}

/**
 * Search · settings (· fullscreen in the browser build) at the top of the pages pushed over the
 * tabs (Details, Person, Collection; Android HeaderTabs): the top nav's icon pills, in the
 * header row just left of the avatars / clock ([headerStatus]'s first item). Focus row "hdr":
 * the page's top row, so Up from its first row reaches them; OK opens the tab like the nav.
 */
export function headerTabs(): HeaderTabs {
  const pills = new Map<HTMLElement, NavTab>();
  const el = h("div", { class: "hdr-tabs" });
  for (const tab of HEADER_TABS) {
    const p = h("div", { class: "nav-pill hdr-tab", "data-row": "hdr", "data-tab": tab });
    iconPill(p, tab);
    pills.set(p, tab);
    el.appendChild(p);
  }
  const first = el.firstChild as HTMLElement;
  let last: HTMLElement = first;
  return {
    el, pills,
    entry: () => (last.hasAttribute("data-disabled") ? first : last),
    note(f) { if (pills.has(f)) last = f; },
    keys(a, focus, tab, down, open) {
      if (a === "left" || a === "right") focus.move(a);
      else if (a === "down") down();
      else if (a === "ok") open(tab);
      return a === "left" || a === "right" || a === "up" || a === "down" || a === "ok";
    },
  };
}

function offPill(p: HTMLElement, off: boolean): void {
  p.classList.toggle("nav-off", off);
  if (off) p.setAttribute("data-disabled", ""); else p.removeAttribute("data-disabled");
}

/** Favorites turned on / off: every nav's Favorites tab shows / hides. */
export function syncNavFavorites(on: boolean): void { syncNav("favorites", on); }

/** A server offers Live TV / no longer does: every nav's Live TV tab shows / hides. */
export function syncNavLive(on: boolean): void { syncNav("live", on); }

/** A server offers music / no longer does: every nav's Music tab shows / hides. */
export function syncNavMusic(on: boolean): void { syncNav("music", on); }

function syncNav(tab: NavTab, on: boolean): void {
  const pills = document.querySelectorAll(`.nav-pill[data-tab="${tab}"]`);
  for (let i = 0; i < pills.length; i++) { offPill(pills[i] as HTMLElement, !on && !pills[i].classList.contains("active")); navRoom(pills[i].parentElement); }
}

// ── ambient glow ───────────────────────────────────────────────────────────────────────────

function rgb(hex: string): [number, number, number] {
  const n = parseInt(hex.replace("#", ""), 16);
  return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
}
function mix(a: [number, number, number], b: [number, number, number], t: number): [number, number, number] {
  return [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t];
}
/** Blob geometry (dp, from AmbientGlow): x, y, w, h, alpha, mix colour, mix amount. */
const BLOBS: Array<[number, number, number, number, number, [number, number, number], number, string]> = [
  [-120, -150, 560, 460, 0.55, [0, 0, 0], 0, "b1"],
  [300, 160, 520, 420, 0.22, [0x4f, 0x7f, 0xd0], 0.4, "b2"],
  [620, -120, 480, 420, 0.30, [0, 0, 0], 0.3, "b3"],
];

/** Blob falloff stops of AmbientGlow.Blob (eased tail). */
const FALLOFF: Array<[number, number]> = [[0, 1], [0.2, 0.86], [0.4, 0.6], [0.6, 0.32], [0.75, 0.15], [0.88, 0.05], [1, 0]];
/** Each blob parked mid-drift (Lightweight mode): translate (fraction of its box) + scale. */
const PARKED: Array<[number, number, number]> = [[0.055, 0.04, 1.05], [-0.05, -0.035, 1.0], [-0.045, 0.05, 1.02]];

/**
 * Ambient colour behind a page: three soft radial blobs tinted by [color] + a vignette. The
 * blobs are drawn into a quarter-resolution canvas (480×270) shown scaled 4× — soft gradients
 * look the same, and a colour change re-draws a tiny bitmap instead of re-rastering a
 * full-screen layer (that cost the TV ~20 ms per focus move). A colour change cross-fades two
 * such canvases over 5.5 s. The blobs rest mid-drift, as in Android's Lightweight mode.
 */
/**
 * The glow's tint as last painted, by any screen. A new screen's glow starts from it and glides
 * to its own colour (one continuous glow across tabs, as on Android), instead of jumping.
 */
let lastTint: [number, number, number] | null = null;

export class Ambient {
  readonly el = h("div", { class: "amb" });
  private canvas = h("canvas", { class: "amb-layer", width: 480, height: 270 }) as HTMLCanvasElement;
  /** The tint now, the move's start and target (LumenTV's tween(5500) colour lerp). */
  private now: [number, number, number];
  private from: [number, number, number];
  private to: [number, number, number];
  private startAt = 0;
  private wanted = "";
  private shown = "";
  private timer: ReturnType<typeof setTimeout> | undefined;
  private tick: ReturnType<typeof setInterval> | undefined;
  private lastAt = 0;

  /** [tame]: keeps the colour dark enough for the text over it (music: covers of any colour). */
  constructor(color: string = DEFAULT_AMBIENT, private tame: (hex: string) => string = (c) => c) {
    color = tame(color);
    this.el.appendChild(this.canvas);
    this.el.appendChild(h("div", { class: "amb-vignette" }));
    this.now = this.from = this.to = rgb(color);
    this.wanted = this.shown = color;
    const carried = lastTint && rgb(tame(`#${lastTint.map((v) => `0${Math.round(v).toString(16)}`.slice(-2)).join("")}`));
    if (carried && (carried[0] !== this.now[0] || carried[1] !== this.now[1] || carried[2] !== this.now[2])) {
      this.now = this.from = this.to = carried;
      this.shown = "";
      this.paint(this.now);
      this.set(color);
    } else this.paint(this.now);
  }

  private paint(c: [number, number, number]): void {
    lastTint = c;
    const g = this.canvas.getContext("2d");
    if (!g) return;
    g.clearRect(0, 0, 480, 270);
    BLOBS.forEach((b, i) => {
      const [x, y, w, hh, alpha, mixWith, mixAmt] = b;
      const tint = mixAmt > 0 ? mix(c, mixWith, mixAmt) : c;
      // the box grows by the 60 dp blur on every side; dp → quarter-resolution px: ÷ 2
      const bw = (w + 120) / 2, bh = (hh + 120) / 2;
      const [tx, ty, sc] = PARKED[i];
      const cx = (x - 60) / 2 + bw / 2 + bw * tx, cy = (y - 60) / 2 + bh / 2 + bh * ty;
      const r = (Math.min(bw, bh) / 2) * sc;
      const grad = g.createRadialGradient(cx, cy, 0, cx, cy, r);
      for (const [at, a] of FALLOFF) grad.addColorStop(at, `rgba(${Math.round(tint[0])},${Math.round(tint[1])},${Math.round(tint[2])},${(alpha * a).toFixed(3)})`);
      g.fillStyle = grad;
      g.fillRect(cx - r, cy - r, r * 2, r * 2);
    });
  }

  /** Retarget the tint (at most every 250 ms, so gliding along a row doesn't strobe). */
  set(color: string): void {
    this.wanted = this.tame(color);
    if (this.timer) return;
    const wait = Math.max(0, 250 - (Date.now() - this.lastAt));
    this.timer = setTimeout(() => {
      this.timer = undefined;
      this.lastAt = Date.now();
      if (this.wanted === this.shown) return;
      this.shown = this.wanted;
      this.from = this.now;
      this.to = rgb(this.wanted);
      this.startAt = Date.now();
      // a slow lerp needs no 60 fps: ~12 small redraws a second look continuous
      if (!this.tick) this.tick = setInterval(() => this.step(), 80);
      this.step();
    }, wait);
  }

  private step(): void {
    const t = document.documentElement.classList.contains("still") ? 1 : Math.min(1, (Date.now() - this.startAt) / 5500);
    this.now = mix(this.from, this.to, t);
    this.paint(this.now);
    if (t >= 1 && this.tick) { clearInterval(this.tick); this.tick = undefined; }
  }

  destroy(): void { if (this.timer) clearTimeout(this.timer); if (this.tick) clearInterval(this.tick); }
}
