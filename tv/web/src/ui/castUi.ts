/**
 * The Cast UI of the browser build (Android ui/phone/PhoneCast.kt): the Cast glyph, and the
 * "Casting to <device>" mini controller — a glass bar over the bottom of the page (above the
 * mobile tab bar; hidden while a player is open) with the title, its progress, ⏪ · play /
 * pause · ⏩ · stop. Driven by src/cast.ts's state. Browser build only (callers: BROWSER_BUILD).
 */
import { playPause, showPlaying } from "./playPause";
import { castDisconnect, castSeekBy, castState, castTogglePlay, clearCastError, onCastChange, type CastState } from "../cast";
import { h } from "./dom";

/** The standard Cast mark (a screen open at its lower left, waves from that corner); [on]: connected. */
export function castIcon(on: boolean): string {
  return '<path d="M3 8.5V6.5L4.5 5H19.5L21 6.5V17.5L19.5 19H13.5" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>' +
    '<path d="M3 11A8 8 0 0 1 11 19M3 15A4 4 0 0 1 7 19" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>' +
    '<circle cx="3.4" cy="18.6" r="1.4" fill="currentColor"/>' +
    (on ? '<rect x="7.5" y="8.5" width="10" height="7" rx="1.2" fill="currentColor" opacity=".85"/>' : "");
}

const svg = (inner: string, cls: string) => `<svg viewBox="0 0 24 24" class="${cls}">${inner}</svg>`;
const PLAY = '<path d="M7 4.5V19.5L19.5 12Z" fill="currentColor"/>';
const PAUSE = '<rect x="6" y="4.5" width="4" height="15" rx="1.5" fill="currentColor"/><rect x="14" y="4.5" width="4" height="15" rx="1.5" fill="currentColor"/>';
const BACK = '<path d="M4.3 8.2A8.5 8.5 0 1 1 3.5 12M4 3.5L4.3 8.2L9 8" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>';
const FWD = '<path d="M19.7 8.2A8.5 8.5 0 1 0 20.5 12M20 3.5L19.7 8.2L15 8" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>';
const STOP = '<rect x="6.5" y="6.5" width="11" height="11" rx="2" fill="currentColor"/>';

function btn(icon: string, label: string, cls: string, onClick: () => void): HTMLElement {
  const b = h("button", { class: `cm-btn ${cls}`, type: "button", "aria-label": label });
  b.innerHTML = svg(icon, "cm-ic");
  b.addEventListener("click", (e) => { e.stopPropagation(); onClick(); });
  return b;
}

/** Mount the mini controller (once) on [host] (the page body); it follows the Cast state. */
export function installCastMini(host: HTMLElement, backSec = 10, fwdSec = 30): () => void {
  const label = h("div", { class: "cm-label" });
  const title = h("div", { class: "cm-title" });
  const sub = h("div", { class: "cm-sub" });
  const bar = h("i");
  const play = btn("", "Pause", "cm-play", castTogglePlay);
  play.innerHTML = "";
  let mark: HTMLElement | null = null;
  const toast = h("div", { class: "cast-toast" });
  const el = h("div", { class: "cast-mini", role: "region", "aria-label": "Casting" },
    h("div", { class: "cm-row" },
      h("div", { class: "cm-text" }, label, title, sub),
      btn(BACK, `Back ${backSec} seconds`, "cm-back", () => castSeekBy(-backSec * 1000)),
      play,
      btn(FWD, `Forward ${fwdSec} seconds`, "cm-fwd", () => castSeekBy(fwdSec * 1000)),
      btn(STOP, "Stop casting", "cm-stop", castDisconnect)),
    h("div", { class: "cm-prog" }, bar));
  host.appendChild(el);
  host.appendChild(toast);
  let toastTimer: ReturnType<typeof setTimeout> | null = null;
  const paint = (s: CastState) => {
    const n = s.now;
    el.classList.toggle("on", !!n && !!s.connectedTo);
    if (n) {
      label.innerHTML = svg(castIcon(true), "cm-mark");
      // as text: the device says its own name, and any device on the network can offer itself
      label.appendChild(h("span", { text: `CASTING TO ${(s.connectedTo || "").toUpperCase()}` }));
      title.textContent = n.title;
      sub.textContent = n.sub || "";
      sub.style.display = n.sub ? "" : "none";
      bar.style.width = `${(n.durationMs > 0 ? Math.min(1, n.positionMs / n.durationMs) * 100 : 0).toFixed(2)}%`;
      if (mark) showPlaying(mark, n.playing); else play.appendChild(mark = playPause(PLAY, PAUSE, n.playing));
      play.setAttribute("aria-label", n.playing ? "Pause" : "Play");
      play.classList.toggle("busy", n.buffering);
    }
    toast.textContent = s.error || "";
    toast.classList.toggle("on", !!s.error);
    if (s.error && !toastTimer) toastTimer = setTimeout(() => { toastTimer = null; clearCastError(); }, 4000);
  };
  paint(castState());
  return onCastChange((s) => paint(s));
}
