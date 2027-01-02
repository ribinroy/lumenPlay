/**
 * "A new version is out", under the header at the right, on the tabs' pages only (src/updateNotice.ts).
 * It lives beside the screens (App.dock). It takes the focus once when it appears, as soon as no key is
 * pressed (in a browser only while the keyboard is in use), and gives it back where it was; later: Up to
 * the menu, then Right past its last icon. Android: ui/update/UpdateCard.kt, which installs by itself; here a TV shows where
 * the new version is, and an open browser page offers to load again.
 */
import { VERSION, type App } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { kidsActive } from "../kidsState";
import { music } from "../music/store";
import type { Action } from "../platform";
import { getBool, P } from "../prefs";
import { KEY_UPDATE_CHECK, releaseQr, UPDATE_EXT } from "../screens/settingsAbout";
import { selfHosted } from "../siteConfig";
import { keepFound, readFound } from "../update";
import { CHECK_EVERY_MS, checkDue, newerForServer, newerForTv, newerPage, noticeShows, okCounts, takesFocus, type Found, type Later } from "../updateNotice";
import { clear, h } from "./dom";
import { Focus, highlightHidden, revealHighlight } from "./focus";
import { webPointer } from "./pointer";

/** Home has loaded and settled before anything is asked. */
const CHECK_AFTER_MS = 5000;
const LOOK_EVERY_MS = 250;
/** Over the page: a menu or sheet, the screensaver, the launch logo, "Stopped · Undo" with the focus. */
const OVER = ".sheet-layer, .pp-layer, .screensaver, .intro, .mu-undo.focused";
const KEY_LATER = "lumenplay.updateLater";
export const RELEASE_PAGE = "github.com/ribinroy/lumenPlay/releases";

const load = (k: string): string | null => { try { return localStorage.getItem(k); } catch { return null; } };
const save = (k: string, v: string): void => { try { localStorage.setItem(k, v); } catch { /* private */ } };
function readLater(): Later {
  try { const o = JSON.parse(load(KEY_LATER) || "{}") as Partial<Later>; return { version: typeof o.version === "string" ? o.version : null, at: Number(o.at) || 0 }; } catch { return { version: null, at: 0 }; }
}

export interface UpdateCard { el: HTMLElement; readonly shown: boolean; check(): Promise<void>; stop(): void }

/** [reload]: load the page again (tests). [demo]: what is found in the demo, instead of asking anyone. */
export function installUpdateCard(app: App, demo: Found | null = null, reload: () => void = () => location.reload()): UpdateCard {
  const el = h("div", { class: "upd", role: "status" });
  const focus = new Focus(el);
  app.dock(el);
  let found: Found | null = null, later: Later = app.demo ? { version: null, at: 0 } : readLater();
  let shown = false, back: (() => void) | null = null, pageAsked = 0, drawn = "";
  let taken: string | null = null, tookAt = 0, inputAt = Date.now(), keyed = false;

  const on = (): boolean => getBool(app.store.settings(), P.UPDATE_NOTICE);

  async function check(): Promise<void> {
    if (app.demo) { found = demo; place(); return; }
    const now = Date.now(), asked = Number(load(KEY_UPDATE_CHECK)) || 0;
    if (!on() || kidsActive()) return;
    if (BROWSER_OR_TEST && BROWSER_BUILD) {
      // this site's own file: no limit to mind, and every open page has its own age
      if (checkDue(true, false, pageAsked, now)) { pageAsked = now; found = await newerPage(VERSION) || found; }
      if (!found && selfHosted() && checkDue(true, false, asked, now)) { save(KEY_UPDATE_CHECK, String(now)); found = await newerForServer(VERSION); }
    } else {
      if (checkDue(true, false, asked, now)) {
        save(KEY_UPDATE_CHECK, String(now));
        const r = await newerForTv(VERSION, UPDATE_EXT);
        if (r) keepFound(r === "none" ? null : r);
      }
      // kept over a restart: known without asking again
      const r = readFound(VERSION);
      found = r ? { version: r.version, how: "tv" } : null;
    }
    place();
  }

  function draw(f: Found): void {
    const playing = f.how === "reload" && music(app).player.state === "playing";
    const key = f.version + f.how + playing;
    if (key === drawn) return;
    drawn = key;
    el.classList.toggle("code", f.how === "tv");
    clear(el);
    const btn = (what: string, text: string): HTMLElement => h("div", { class: "upd-btn", "data-row": "upd", "data-do": what, role: "button", text });
    const words = h("div", { class: "upd-words" },
      h("b", { text: f.how === "reload" ? `LumenPlay ${f.version} is here` : `LumenPlay ${f.version} is available` }),
      h("span", { text: f.how === "reload" ? `This page is still ${VERSION}.${playing ? " Loading it again stops the music; the queue stays." : ""}`
        : f.how === "server" ? "Whoever runs this server can update it." : "A TV can't update the app by itself. Scan the code for the new version:" }),
      f.how === "tv" ? h("span", { class: "upd-page", text: RELEASE_PAGE }) : null);
    const row = h("div", { class: "upd-row" }, f.how === "reload" ? btn("reload", "Reload") : null, btn("later", f.how === "reload" ? "Later" : "OK"), h("span", { class: "upd-hint", text: "Up, then right" }));
    words.appendChild(row);
    el.appendChild(words);
    if (f.how === "tv") el.appendChild(releaseQr());
    if (back) focus.set(el.querySelector(".upd-btn") as HTMLElement);
  }

  let watched: Element | null = null;
  const banners = typeof MutationObserver === "function" ? new MutationObserver(() => place()) : null;

  function place(): void {
    const top = app.top, tab = top && !top.el.classList.contains("mu-page") ? top.el.querySelector(".topnav .nav-pill.active") : null, banner = top ? top.el.querySelector(".signout-banner") : null;
    // Home's own notices stand in the same place: they go first
    if (banners && banner !== watched) { banners.disconnect(); watched = banner; if (banner) banners.observe(banner, { attributes: true, attributeFilter: ["class"] }); }
    const show = !!found && !(banner && banner.classList.contains("on")) && !(top && (top.playsVideo || top.ownsMusic)) &&
      noticeShows(on(), kidsActive(), tab ? tab.getAttribute("data-tab") : null, found.version, later, Date.now());
    if (show && found) draw(found);
    if (show === shown) return;
    shown = show;
    if (!show) leave();
    el.classList.toggle("on", show);
    look();
  }

  let looking: ReturnType<typeof setTimeout> | undefined;
  /** While the card hasn't had the focus yet: is it time? */
  function look(): void {
    if (looking) clearTimeout(looking);
    looking = undefined;
    if (!shown || !found || back || taken === found.version) return;
    const at = app.inHand, from = at ? at.querySelector(".focused") as HTMLElement | null : null;
    const clear = !!from && !document.hidden && !(webPointer() && (!keyed || highlightHidden())) &&
      !(document.activeElement instanceof HTMLInputElement) && !document.querySelector(OVER);
    if (from && takesFocus(found.version, taken, clear, Date.now() - inputAt)) { hold(from); tookAt = Date.now(); }
    else looking = setTimeout(look, LOOK_EVERY_MS);
  }
  const onKey = (): void => { inputAt = Date.now(); keyed = true; };
  let pointerAt = "";
  const onPointer = (e: Event): void => {
    // (Chrome sends a move too when the page slides under a still pointer)
    if (e.type === "mousemove") { const at = `${(e as MouseEvent).clientX} ${(e as MouseEvent).clientY}`; if (at === pointerAt) return; pointerAt = at; }
    inputAt = Date.now(); keyed = false;
    // pointing at the page: it goes on there
    if (back && e.target instanceof Element && !el.contains(e.target) && (e.type !== "mousemove" || e.target.closest("[data-row]"))) leave();
  };
  const POINTER = ["mousemove", "mousedown", "touchstart"];
  for (const t of ["keydown", "keyup"]) document.addEventListener(t, onKey, true);
  for (const t of POINTER) document.addEventListener(t, onPointer, { capture: true, passive: true });

  /** The page moved its focus while the card has it (rows loaded again): not drawn twice, and it goes back there. */
  let from: HTMLElement | null = null;
  const strays = typeof MutationObserver === "function" ? new MutationObserver((all) => {
    for (const m of all) { const t = m.target as HTMLElement; if (back && !el.contains(t) && t.classList.contains("focused")) { from = t; t.classList.remove("focused"); } }
  }) : null;

  function leave(): void {
    const b = back;
    back = null;
    if (strays) strays.disconnect();
    el.classList.remove("held");
    if (focus.element) focus.element.classList.remove("focused");
    if (b) b();
  }
  function hold(was: HTMLElement): void {
    const page = app.top, of = Focus.of(was);
    from = was;
    was.classList.remove("focused");
    back = () => {
      if (page !== app.top || !from) return;
      if (from.isConnected) { const f = Focus.of(from); if (f) f.set(from); } else if (of) { if (of.element) of.set(of.element); else of.first(); }
    };
    taken = found ? found.version : null;
    tookAt = 0;
    el.classList.add("held", "had");
    if (strays) strays.observe((el.parentElement as HTMLElement).parentElement as HTMLElement, { subtree: true, attributes: true, attributeFilter: ["class"] });
    if (BROWSER_OR_TEST) revealHighlight();
    focus.set(el.querySelector(".upd-btn") as HTMLElement);
  }
  function dismiss(): void {
    if (!found) return;
    later = { version: found.version, at: Date.now() };
    taken = null;
    if (!app.demo) save(KEY_LATER, JSON.stringify(later));
    place();
    el.classList.remove("had");
  }
  function ok(f: Element): void { if (f.getAttribute("data-do") === "reload") reload(); else dismiss(); }
  el.addEventListener("click", (e) => { const f = (e.target as Element).closest(".upd-btn"); if (f) ok(f); });

  /** The header's last stop has the focus: nothing but this card is to its right. */
  function lastStop(): HTMLElement | null {
    const f = app.top ? app.top.el.querySelector(".topnav .nav-pill.focused") as HTMLElement | null : null;
    for (let n = f && f.nextElementSibling; n; n = n.nextElementSibling) if (n.classList.contains("nav-pill") && !n.hasAttribute("data-disabled")) return null;
    return f;
  }
  const others = app.dockKeys;
  app.dockKeys = (a: Action, repeat = false): boolean => {
    onKey();
    if (back) {
      if (a === "left" || a === "right") { if (!focus.move(a) && !repeat) leave(); }
      else if (a === "up" || a === "down") leave();
      else if (a === "back") dismiss();
      else if (a === "ok" && focus.element && okCounts(Date.now() - tookAt, repeat)) ok(focus.element);
      return true;
    }
    if (others && others(a, repeat)) return true;
    const last = shown && a === "right" ? lastStop() : null;
    if (last) hold(last);
    return !!last;
  };
  app.watch((e) => { if (e === "stack") { if (back) { back = null; leave(); } place(); } else if (e === "shown") soon(); });

  let timer: ReturnType<typeof setTimeout> | undefined;
  const soon = (): void => { if (timer) clearTimeout(timer); timer = setTimeout(() => void check(), app.demo ? 600 : CHECK_AFTER_MS); };
  soon();
  const hourly = setInterval(() => { if (!document.hidden) void check(); }, CHECK_EVERY_MS + 1000); // an app or page that stays open
  return { el, get shown() { return shown; }, check, stop() { if (timer) clearTimeout(timer); clearInterval(hourly); if (looking) clearTimeout(looking); if (banners) banners.disconnect(); if (strays) strays.disconnect(); for (const t of ["keydown", "keyup"]) document.removeEventListener(t, onKey, true); for (const t of POINTER) document.removeEventListener(t, onPointer, true); } };
}
