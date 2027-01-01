/**
 * The volume: an icon, and a small pane with an upright slider over it. The mouse over the icon opens it
 * until it leaves; a click, or OK, keeps it open until the next one, a click elsewhere, Esc or Back. While it is
 * kept open ↑ ↓ are the volume's. Browser only: a TV's remote and a phone's keys have their own.
 */
import type { App } from "../app";
import { h } from "../ui/dom";
import { setGlyph, slider, type Glyph } from "./parts";
import { music } from "./store";

const LEAVE_MS = 350;
const STEP = 0.05;

export interface VolumeButton { el: HTMLElement; btn: HTMLElement; readonly open: boolean; toggle(): void; close(): void; sync(): void }

export const volumeGlyph = (volume: number, muted: boolean): Glyph => (muted || volume <= 0 ? "muted" : volume < 0.5 ? "low" : "volume");

/** The same place where the app can't set the volume (TVs): the music's sound off and on. */
export function muteButton(app: App, row: string): { btn: HTMLElement; toggle(): void; sync(): void } {
  const p = music(app).player;
  const btn = h("div", { class: "mu-btn small np-mute", "data-row": row, "data-do": "mute", role: "button" });
  return {
    btn, toggle: () => p.hush(!p.muted),
    sync() { setGlyph(btn, p.muted ? "muted" : "volume"); btn.setAttribute("aria-label", p.muted ? "Unmute" : "Mute"); btn.classList.toggle("lit", p.muted); },
  };
}

export function volumeButton(app: App, row: string): VolumeButton {
  const p = music(app).player;
  const btn = h("div", { class: "mu-btn small", "data-row": row, "data-do": "volume", role: "button", "aria-label": "Volume", "aria-expanded": "false" });
  const s = slider({ label: "Volume", cls: "vol", live: true, upright: true, set: (v) => p.setVolume(v) });
  const mute = h("div", { class: "mu-btn small", role: "button", "aria-label": "Mute" });
  const pop = h("div", { class: "mu-vol-pop" }, s.el, mute);
  const el = h("div", { class: "mu-vol" }, btn, pop);
  let open = false, pinned = false;
  let timer: ReturnType<typeof setTimeout> | undefined;
  const stay = (): void => { if (timer) clearTimeout(timer); timer = undefined; };
  const step = (by: number): void => p.setVolume((p.muted ? 0 : p.volume) + by);

  const keys = (e: KeyboardEvent): void => {
    const k = e.keyCode, up = k === 38, down = k === 40;
    if (k === 27 || (k === 8 && pinned)) me.close();
    else if (pinned && (up || down) && !e.shiftKey && !e.ctrlKey && !e.metaKey && !e.altKey) step(up ? STEP : -STEP);
    else { if (pinned && (k === 37 || k === 39) && !e.shiftKey) me.close(); return; }
    e.preventDefault();
    e.stopImmediatePropagation();
  };
  const outside = (e: Event): void => { if (!el.contains(e.target as Node)) me.close(); };
  function show(): void {
    stay();
    if (open) return;
    open = true;
    el.classList.add("open");
    btn.setAttribute("aria-expanded", "true");
    window.addEventListener("keydown", keys, true);
    document.addEventListener("pointerdown", outside, true);
  }
  const me: VolumeButton = {
    el, btn,
    get open() { return open; },
    toggle() { if (open && pinned) me.close(); else { show(); pinned = true; } },
    close() {
      stay();
      if (!open) return;
      open = pinned = false;
      el.classList.remove("open");
      btn.setAttribute("aria-expanded", "false");
      window.removeEventListener("keydown", keys, true);
      document.removeEventListener("pointerdown", outside, true);
    },
    sync() {
      const off = p.muted || p.volume <= 0;
      setGlyph(btn, volumeGlyph(p.volume, p.muted));
      setGlyph(mute, off ? "muted" : "volume");
      mute.setAttribute("aria-label", off ? "Unmute" : "Mute");
      s.show(p.muted ? 0 : p.volume);
    },
  };
  btn.addEventListener("mouseenter", show);
  el.addEventListener("mouseenter", stay); // back in time; a pane closed by a key under the mouse stays closed
  const leave = (): void => { stay(); if (open && !pinned) timer = setTimeout(() => { timer = undefined; if (s.dragging) leave(); else if (!pinned) me.close(); }, LEAVE_MS); };
  el.addEventListener("mouseleave", leave);
  el.addEventListener("wheel", (e) => {
    if (!open) return;
    e.preventDefault();
    e.stopPropagation();
    step(Math.max(-STEP, Math.min(STEP, -e.deltaY * (e.deltaMode ? 0.03 : 0.0008))));
  }, { passive: false });
  // the pane's own clicks are no click on the page behind it
  pop.addEventListener("click", (e) => { e.stopPropagation(); if (mute.contains(e.target as Node)) p.setVolume(p.volume || 0.5, !p.muted && p.volume > 0); });
  return me;
}
