/**
 * Mobile mode (browser build only; vite.config.ts stubs this module out of the TV builds, and
 * main.ts calls it behind BROWSER_BUILD). Phones and tablets get a real responsive layout
 * instead of the scaled 1920×1080 TV stage:
 *
 * - mode: `html.m` (+ `m-phone` / `m-tablet`, `m-portrait` / `m-landscape`) from the viewport
 *   and pointer type (mode.ts), re-checked on resize / rotation; `?mobile=1|0` forces it;
 * - the stage: no scaling — #stage / #app fill the viewport (styles/mobile/base.css), main.ts's
 *   fit() steps aside ([mobileFit]);
 * - touch: tap = the existing click path (focus + OK, ui/pointer.ts); a long press on a
 *   focusable = the screen's long press (the card menu, as hold OK); rails and pages scroll
 *   natively (CSS);
 * - a visible Back button (top left) wherever the TV relies on the Back key: pushed screens,
 *   sheets and menus; a tap on a sheet's scrim is Back too;
 * - keyboards keep working: after a key, the focused element is scrolled into view, and
 *   `html.m-kbd` (keyboard in use) brings the TV focus look back.
 */
import { showTip } from "../ui/navTip";
import type { App } from "../app";
import { focusableAt } from "../ui/pointer";
import { holdOk } from "../ui/hold";
import { LongPress, moved } from "./gestures";
import { revealInScrollers } from "./kit";
import { ALL_MODE_CLASSES, modeClasses } from "./mode";
import { scrollsPage, syncBand } from "./topBand";
import "../styles/mobile/base.css";
import "../styles/mobile/home.css";
import "../styles/mobile/browse.css"; // Movies / Shows
import "../styles/mobile/search.css";
import "../styles/mobile/details.css";
import "../styles/mobile/collection.css";
import "../styles/mobile/person.css";
import "./keyboard"; import "../styles/mobile/onboarding.css"; import "../styles/mobile/settings.css"; // first run, Settings, phone keyboards
import "../styles/mobile/player.css";
import "../styles/mobile/live.css"; // Live TV and its player
import "../styles/mobile/shelf.css"; // the player's episode shelf
import "../styles/mobile/identify.css";
import "../styles/mobile/delete.css";
import "../styles/mobile/requests.css";
import "../styles/mobile/kids.css";
import "../styles/mobile/music.css"; // Music, the now-playing bar, Now playing

const html = document.documentElement;

/** Overlay layers that Back closes (sheets, pickers, the card menu, the player's panels). */
const LAYERS = ".sheet-layer, .osheet-layer, .cmenu-layer, .pp-layer";
const SCRIMS = ".sheet-scrim, .osheet-scrim, .cmenu-scrim, .pp-scrim";

let active = false;

/** main.ts fit(): true = mobile mode owns the layout (clear the TV scaling). */
export function mobileFit(stage: HTMLElement, root: HTMLElement): boolean {
  if (!active) return false;
  root.style.transform = "";
  stage.style.width = "";
  stage.style.height = "";
  return true;
}

function coarse(): boolean {
  return typeof window.matchMedia === "function" && window.matchMedia("(pointer: coarse)").matches;
}

/** Apply the mode classes for the current viewport; returns whether mobile mode is on. */
function applyMode(): boolean {
  const want = modeClasses({ search: location.search, width: window.innerWidth, height: window.innerHeight, coarse: coarse() });
  for (const c of ALL_MODE_CLASSES) if (want.indexOf(c) < 0) html.classList.remove(c);
  for (const c of want) html.classList.add(c);
  active = want.length > 0;
  return active;
}

/**
 * Install mobile mode (once, at boot, before the first screen). [refit] = main.ts's fit(), run
 * again when the mode flips (a rotation or resize across the threshold).
 */
export function installMobile(app: App, stage: HTMLElement, root: HTMLElement, refit: () => void): void {
  applyMode();
  window.addEventListener("resize", () => {
    const was = active;
    if (applyMode() !== was) refit();
    syncBack();
  });

  // ── Back button ────────────────────────────────────────────────────────────────────────
  const back = document.createElement("div");
  back.className = "m-back";
  back.setAttribute("role", "button");
  back.setAttribute("aria-label", "Back");
  back.innerHTML = '<svg viewBox="0 0 24 24"><path d="M15.25 5.5 8.75 12l6.5 6.5"/></svg>';
  // the mouse gets its name below, as on the header's icons
  back.addEventListener("pointerenter", (e) => { if (!active && e.pointerType === "mouse") showTip(back); });
  back.addEventListener("pointerleave", () => showTip(null));
  stage.appendChild(back);
  back.addEventListener("click", (e) => {
    e.stopPropagation();
    // a page-level Back: in the player it leaves (the button shows with its controls up)
    showTip(null);
    app.pageBack();
    syncBack();
  });

  function syncBack(): void {
    const top = app.top;
    const overlay = !!top && !!top.el.querySelector(LAYERS);
    // tab screens (Movies / Shows / Search) carry the tab bar: Home is one tap away there
    const tab = !!top && !!top.el.querySelector(".topnav") && !top.el.classList.contains("mu-page"); // (an album has the menu and Back)
    // (Now playing under a finger isn't there yet)
    const can = !!top && (overlay || (app.depth > 1 && !tab && !top.el.classList.contains("np-hand")));
    html.classList.toggle("m-can-back", active && can);
    // desktop (mouse): the same button in the logo's place; in the player only with its controls
    const player = !!top && top.el.classList.contains("player");
    html.classList.toggle("d-in-player", player);
    html.classList.toggle("d-can-back", !active && can && (!player || overlay || top!.el.classList.contains("osd-on")));
  }
  let queued = false;
  const queueSync = () => {
    if (queued) return;
    queued = true;
    requestAnimationFrame(() => { queued = false; syncBack(); if (active && app.top) syncBand(app.top.el, true); });
  };
  // screens swap and sheets open by DOM changes: re-check then (batched per frame)
  // (+ class changes: the desktop player shows the button only with its controls, "osd-on")
  if (typeof MutationObserver !== "undefined") new MutationObserver(queueSync).observe(root, { childList: true, subtree: true, attributes: true, attributeFilter: ["class"] });

  // the header's band: only while the page passes under it (scroll events don't bubble: caught on the way down)
  document.addEventListener("scroll", (e) => {
    if (active && scrollsPage(e.target)) syncBand((e.target as Element).closest(".screen"));
  }, { capture: true, passive: true });

  // a tap / click outside a sheet, menu or picker (on its scrim) closes it, as Back would —
  // phones and the desktop / TV-browser layout alike
  document.addEventListener("click", (e) => {
    const t = e.target instanceof Element ? e.target : null;
    if (!t || !t.matches(SCRIMS)) return;
    e.stopPropagation();
    app.dispatch("back", false);
  }, true);

  // ── touch: long press = the screen's long press; keyboard vs touch look ────────────────
  let target: HTMLElement | null = null;
  let x0 = 0, y0 = 0;
  const lp = new LongPress(() => {
    const el = target;
    if (!el || !el.isConnected) return;
    if (app.longPress(el)) {
      holdOk.pointerReleased(); // the click the finger's lift makes is dropped (ui/pointer.ts)
      if (typeof navigator.vibrate === "function") { try { navigator.vibrate(12); } catch { /* not allowed */ } }
    }
  });
  document.addEventListener("touchstart", (e) => {
    html.classList.remove("m-kbd");
    if (!active) return;
    const t = e.touches[0];
    const hit = focusableAt(e.target);
    target = hit ? hit.el : null;
    x0 = t.clientX; y0 = t.clientY;
    if (target) lp.start(t.clientX, t.clientY, e.touches.length);
    else lp.cancel();
  }, { passive: true });
  document.addEventListener("touchmove", (e) => {
    const t = e.touches[0];
    if (t) lp.move(t.clientX, t.clientY);
    // a pan is not a press: it never becomes a long press later
    if (t && moved(x0, y0, t.clientX, t.clientY)) target = null;
  }, { passive: true });
  const lift = () => {
    if (lp.end()) holdOk.pointerReleased(); // keep swallowing until the lift's click is gone
  };
  document.addEventListener("touchend", lift, { passive: true });
  document.addEventListener("touchcancel", lift, { passive: true });
  document.addEventListener("mousedown", () => html.classList.remove("m-kbd"), true);

  // keyboard in mobile mode: TV focus look on, focused element scrolled into view
  document.addEventListener("keydown", (e) => {
    if (!active || e.target instanceof HTMLInputElement) return;
    html.classList.add("m-kbd");
    requestAnimationFrame(() => {
      const top = app.top;
      if (!top) return;
      const all = top.el.querySelectorAll(".focused");
      const f = all[all.length - 1] as HTMLElement | undefined; // a sheet's focus comes last
      if (f) revealInScrollers(f);
      syncBack();
    });
  });

  syncBack();
}
