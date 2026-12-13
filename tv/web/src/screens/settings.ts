/**
 * Settings, as on Android (settings/SettingsScreen.kt, SettingsSections.kt, ServersSection.kt,
 * HomeRowsSection.kt, SettingsKit.kt, UpdateRow.kt, AboutCredits.kt) at 2× the dp canvas: a
 * section nav on the left (accent bar sliding between items) and the section's pane on the
 * right, cross-fading with a 24 px slide when the section changes. Moving through the nav
 * switches the pane; Right / OK enters it at the row last focused there; Left / Back return to
 * the nav; Back on the nav leaves Settings. Panes scroll like Android TV lists (the focused row
 * rests 30 % down the pane). Sheets (pickers, info) trap focus and close with Back.
 *
 * Sections, as on Android: Servers, Home screen (choose + reorder rows), Playback, Audio,
 * Subtitles, Display, Sound (the navigation chime, navSound.ts), Advanced and About — each with
 * the preferences the web app can honour (prefs.ts; the rows it omits: settingsParity.test.ts).
 */
import { VERSION, type App, type Screen } from "../app";
import { addRow, genreKey, moveRow, resolveRows, rowInfo, toggleRow, type RowContext, type RowSetting } from "../homeRows";
import { fetchGenres, fetchLibraries, homeRows, knownLibraries, sourcesFor, type HomeSource } from "../homeLoad";
import { demoRows } from "../demo";
import type { Row } from "../library";
import { cardSizeStage, stageCards } from "./cardSizePreview";
import { KIND_LABEL, type ServerKind } from "../model";
import { platform, type Action } from "../platform";
import {
  ACTION_DIAGNOSTICS, ACTION_OPENSUBTITLES_KEY, ACTION_OPENSUBTITLES_LOGIN, ACTION_OPENSUBTITLES_REMOVE,
  ACTION_RESET_HOME_ROWS, ACTION_RESET_SETTINGS, ACTION_WEATHER_LOCATION, CATALOG, LANGUAGES, P, PROFILE_ITEMS,
  cardLookOf, get, getBool, getStr, isLanUrl, labelOf, resetSettings, setCardLook, setClockFormat, withPref, type Item, type Pref,
} from "../prefs";
import { checkServer, type Health } from "../serverHealth";
import { favoritesOn, withFavorites, type ServerConfig, type Settings } from "../store";
import { switchSummary } from "../favorites";
import { LICENCE_TITLES, licenceText, paragraphs, shippedComponents, summary, textsFor } from "../licences";
import { favoritesChanged } from "../favoritesStore";
import { checkForUpdate, describe, type UpdateState } from "../update";
import { headerLogo } from "../ui/chrome";
import { append, h, logoMark, markTile, serverGlyph } from "../ui/dom";
import { Focus } from "../ui/focus";
import { holdOk } from "../ui/hold";
import { focusableAt, scrolledBy } from "../ui/pointer";
import { wheelMove } from "../ui/wheel";
import { fieldsSheet, glassRow, optionSheet, pillButton, sideSheet, type Sheet } from "../ui/sheet";
import { savedPlace, setSavedPlace, weatherLocationValue } from "../weather";
import { weatherLocationSheet } from "../ui/weatherSheet";
import { builtInKey, OpenSubtitlesClient, openSubtitlesKey, type OsAccount } from "../opensubtitles";
import { welcomeScreen } from "./onboarding";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { settingsRoute } from "../routes";
import { configureNavSound, previewChime } from "../navSound";
import { prepend, subtitlesKeyNote } from "../browserNotes";
import { isMobile } from "../mobile/kit";
import { allowedKind, siteConfig } from "../siteConfig";
import { moveButtons, settingsBack, settingsLayout, touchMove, type SettingsView } from "../mobile/settingsNav";

type Section = "servers" | "home" | "playback" | "audio" | "subtitles" | "display" | "sound" | "advanced" | "about";
export const SECTIONS: Array<[Section, string, string]> = [
  ["servers", "Servers", "Sign in once — both libraries merge into one Home."],
  ["home", "Home screen", "Choose which rows appear on Home, and in what order."],
  ["playback", "Playback", "Quality, direct play and what happens between episodes."],
  ["audio", "Audio", "Which audio track plays first."],
  ["subtitles", "Subtitles", "When subtitles appear and how they look."],
  ["display", "Display", "Artwork, backgrounds and the clock."],
  ["sound", "Sound", "The navigation chime."],
  ["advanced", "Advanced", "Resets and diagnostics."],
  ["about", "About", "Version and licences."],
];
const KINDS: ServerKind[] = ["plex", "jellyfin", "emby"];
const NAV_TOP = 306;
const NAV_PITCH = 76;

/** Minimal stroke icons for the nav (SettingsScreen.drawSectionIcon, 16-unit box). */
const ICONS: Record<Section, string> = {
  servers: '<g fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round"><rect x="2" y="2.5" width="12" height="4.5" rx="2"/><rect x="2" y="9" width="12" height="4.5" rx="2"/></g><circle cx="4.5" cy="4.75" r=".8" fill="currentColor"/><circle cx="4.5" cy="11.25" r=".8" fill="currentColor"/>',
  home: '<g fill="none" stroke="currentColor" stroke-width="1.4"><rect x="2" y="2" width="12" height="3" rx="1"/><rect x="2" y="6.5" width="12" height="3" rx="1"/><rect x="2" y="11" width="12" height="3" rx="1"/></g>',
  playback: '<rect x="1.5" y="2.5" width="13" height="11" rx="2" fill="none" stroke="currentColor" stroke-width="1.4"/><path d="M6.5 5.5V10.5L10.5 8Z" fill="currentColor"/>',
  audio: '<g fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round"><path d="M1.5 6H4.5L8 3V13L4.5 10H1.5Z"/><path d="M11.5 5.5V10.5M14 4V12"/></g>',
  subtitles: '<g fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round"><rect x="1.5" y="2.5" width="13" height="11" rx="2"/><path d="M4 8.5H9M4 11H12"/></g>',
  display: '<g fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round"><rect x="1.5" y="2" width="13" height="9" rx="2"/><path d="M5 14h6"/></g>',
  sound: '<g fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round"><path d="M1.5 6h2.5l3-2.5v9l-3-2.5H1.5z"/><path d="M10.5 6a3 3 0 0 1 0 4"/><path d="M12.4 3.9a6 6 0 0 1 0 8.2"/></g>',
  advanced: '<g stroke="currentColor" stroke-width="1.4" stroke-linecap="round"><path d="M2 4H14M2 8H14M2 12H14"/></g><g fill="#0b0f18" stroke="currentColor" stroke-width="1.4"><circle cx="5" cy="4" r="1.9"/><circle cx="10.5" cy="8" r="1.9"/><circle cx="7" cy="12" r="1.9"/></g>',
  about: '<g fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round"><circle cx="8" cy="8" r="6.5"/><path d="M8 7.3v4.2"/></g><circle cx="8" cy="4.9" r=".9" fill="currentColor"/>',
};

const svg = (viewBox: string, cls: string, inner: string): SVGSVGElement => {
  const s = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  s.setAttribute("viewBox", viewBox);
  s.setAttribute("class", cls);
  s.innerHTML = inner;
  return s;
};
const GRIP = '<g fill="currentColor"><circle cx="9" cy="6" r="1.9"/><circle cx="15" cy="6" r="1.9"/><circle cx="9" cy="12" r="1.9"/><circle cx="15" cy="12" r="1.9"/><circle cx="9" cy="18" r="1.9"/><circle cx="15" cy="18" r="1.9"/></g>';
const UP_DOWN = '<g fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M7 9L12 4L17 9"/><path d="M7 15L12 20L17 15"/></g>';
const PLUS = '<g stroke="currentColor" stroke-width="2.4" stroke-linecap="round"><path d="M12 5V19M5 12H19"/></g>';
const CHECK = '<path d="M4.5 12.5L9.5 17.5L19.5 6.5" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>';
const CHEV_UP = '<path d="M6 15L12 9L18 15" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/>';
const LOCK = '<g fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><path d="M4.5 7V5a3.5 3.5 0 0 1 7 0v2"/><rect x="1.5" y="7" width="13" height="8.5" rx="2.2"/></g>';

/** QR code of https://ribinroy.com (ECC M, 25×25), encoded offline: TVs rarely have a browser. */
const SITE_QR = [
  "1111111010101111101111111", "1000001001001100001000001", "1011101011101101001011101", "1011101010001110101011101",
  "1011101010100000001011101", "1000001010110110001000001", "1111111010101010101111111", "0000000001011010000000000",
  "0011111101000000010111101", "0101110011101010101010101", "1111011001001110000010001", "1001010000101000001110000",
  "1111011010110101101001011", "0101110011000111000001110", "0011011110110010100101101", "0100010100100010100011010",
  "1010011011110100111111110", "0000000000011000100011001", "1111111010011010101011001", "1000001011001111100010011",
  "1011101010101011111111011", "1011101010100110010101111", "1011101010001000101011101", "1000001001101110001011001",
  "1111111000111011001111111",
];

/** Settings → Display classes on <html> (ambient glow, Details backdrops, header clock) + the clock format. */
export function applyLook(s: Settings): void {
  configureNavSound(getBool(s, P.NAV_SOUND), getStr(s, P.NAV_VOLUME)); // Settings → Sound, read live
  const c = document.documentElement.classList;
  c.toggle("no-ambient", !getBool(s, P.AMBIENT));
  c.toggle("blur", BROWSER_BUILD && getBool(s, P.BLUR)); // browser: frosted glass (styles/browser.css)
  c.toggle("no-backdrops", !getBool(s, P.BACKDROPS));
  c.toggle("no-clock", !getBool(s, P.SHOW_CLOCK));
  c.toggle("lite", getBool(s, P.LIGHTWEIGHT)); // Lightweight mode: no ambient drift, card reveals or long fades (styles.css)
  setClockFormat(getStr(s, P.CLOCK));
  setCardLook(cardLookOf(s)); // Card artwork, Watched badges, Spoilers (read by the cards)
}

const UPDATE_EXT = platform === "tizen" ? "wgt" : "ipk";
const KEY_UPDATE_CHECK = "lumenplay.updateCheck";
let updateState: UpdateState = { kind: "idle" };

interface Page { el: HTMLElement; viewport: HTMLElement; scroller: HTMLElement; scroll: number }

/** How long a "press OK again" confirmation stays armed (Android SettingsSections / ServersSection: 3 s). */
export const ARM_MS = 3000;

export function settingsScreen(app: App, initial?: string): Screen {
  let section: Section = (SECTIONS.filter((s) => s[0] === initial)[0] ?? SECTIONS[0])[0];
  let tab: ServerKind = (app.demo ? "plex" : app.store.servers()[0]?.kind) ?? siteConfig().kinds[0];
  let sheet: Sheet | null = null;
  const lastRow: Partial<Record<Section, string>> = {};
  const health: Partial<Record<ServerKind, Health>> = {};
  // Home rows editor
  let moving: string | null = null;
  let original: RowSetting[] | null = null;
  let homeSources: HomeSource[] | null = null;
  /** Genres across the libraries for "Add row" (null = not loaded yet). */
  let genres: string[] | null = null;
  let homeLoads = false;
  let homeSig = "";
  // "Press OK again" confirmations and short notes ("Cleared"), per row id
  // Display → Card size preview: its element, the size highlighted in the open picker, Home's rows
  let csEl: HTMLElement | null = null;
  let csHighlight: string | null = null;
  let csRows: Row[] | null = null;
  let csLoading = false;
  let csSig = "";
  let armed: string | null = null;
  let armTimer: ReturnType<typeof setTimeout> | null = null;
  /** False once the screen is gone: late checks / timers don't re-render it. */
  let alive = true;
  const notes: Record<string, string> = {};
  /** Arm [id]'s "press OK again"; it disarms by itself after [ARM_MS] (Android: 3 s), [repaint] showing it. */
  function arm(id: string, repaint: () => void): void {
    armed = id;
    if (armTimer) clearTimeout(armTimer);
    armTimer = setTimeout(() => {
      armTimer = null;
      if (armed !== id) return;
      armed = null;
      if (document.body.contains(el)) repaint();
    }, ARM_MS);
  }

  const bar = h("i", { class: "set-bar" });
  const nav = h("div", { class: "set-nav" });
  const navItems = new Map<HTMLElement, Section>();
  SECTIONS.forEach(([s, title]) => {
    const item = h("div", { class: "set-nav-item", "data-row": `nav-${s}` }, svg("0 0 16 16", "set-nav-icon", ICONS[s]), h("span", { text: title }));
    navItems.set(item, s);
    nav.appendChild(item);
  });
  const pane = h("div", { class: "set-pane2" });
  const el = h("div", { class: "screen settings-screen" },
    h("div", { class: "set-bg" }), headerLogo(),
    h("div", { class: "set-side" }, h("div", { class: "set-title", text: "Settings" }), h("div", { class: "set-lead", text: "LumenPlay preferences" }), bar, nav,
      h("div", { class: "set-version", text: `LumenPlay ${VERSION}` })),
    pane);
  const handlers = new Map<HTMLElement, () => void>();
  let page: Page | null = null;
  // mobile mode (browser build), phones: the section list is a page, a section opens as a pushed page
  let view: SettingsView = initial ? "detail" : "list";
  const stacked = () => BROWSER_BUILD && settingsLayout(document.documentElement.classList) === "stack";
  function showView(v: SettingsView): void {
    view = v;
    el.classList.toggle("m-detail", v === "detail");
    if (BROWSER_OR_TEST && me) me.route = routeNow();
  }
  // browser build: the URL follows the section (phones' section list: plain #/settings)
  let me: Screen | null = null;
  const routeNow = () => settingsRoute(stacked() && view === "list" ? undefined : section);

  const focus = new Focus(el, (f, fromPointer) => {
    const s = navItems.get(f);
    if (s && s !== section) {
      const dir = SECTIONS.findIndex((x) => x[0] === s) > SECTIONS.findIndex((x) => x[0] === section) ? 1 : -1;
      section = s;
      if (BROWSER_OR_TEST && me) me.route = routeNow();
      moving = null; original = null;
      // the servers are checked again each time their pane is shown (Android ServersSection: on active)
      if (s === "servers") for (const k of KINDS) delete health[k];
      render(dir);
    }
    const k = f.getAttribute("data-tab") as ServerKind | null;
    if (k && k !== tab) { tab = k; render(0, "tabs"); return; }
    if (armed && f.getAttribute("data-row") !== armed) { armed = null; render(0, f.getAttribute("data-row"), true); return; }
    if (!navItems.has(f)) { lastRow[section] = f.getAttribute("data-row") ?? undefined; reveal(f, fromPointer); }
    paintNav();
    paintPreview();
  });

  const settings = () => app.store.settings();
  const save = (s: Settings) => { app.store.setSettings(s); applyLook(s); };
  const servers = (): ServerConfig[] => (app.demo ? demoServers() : app.store.servers());

  function paintNav(): void {
    const i = SECTIONS.findIndex((s) => s[0] === section);
    navItems.forEach((s, item) => item.classList.toggle("selected", s === section));
    bar.style.transform = `translate3d(0, ${NAV_TOP + NAV_PITCH * i + 18}px, 0)`;
  }

  // ── pages: title + list; a new section cross-fades in with a 24 px slide ─────────────────
  function render(dir: number, keepRow?: string | null, keepScroll = false): void {
    handlers.clear();
    const meta = SECTIONS.filter((s) => s[0] === section)[0];
    const prevScroll = page ? page.scroll : 0;
    const old = page;
    const viewport = h("div", { class: "set-viewport" });
    const scroller = h("div", { class: "set-scroller" });
    viewport.appendChild(scroller);
    const pel = h("div", { class: `set-page sec-${section}` }, h("div", { class: "set-pane-title", text: meta[1] }), h("div", { class: "set-pane-sub", text: meta[2] }));
    page = { el: pel, viewport, scroller, scroll: 0 };
    if (section === "home") homePane(pel, viewport, scroller);
    else {
      pel.appendChild(viewport);
      if (section === "servers") serversPane(scroller);
      else if (section === "about") aboutPane(scroller);
      else catalog(scroller, CATALOG[section] ?? []);
    }
    if (BROWSER_BUILD && section === "subtitles") prepend(scroller, subtitlesKeyNote()); // browser build: bring your own key
    if (BROWSER_BUILD && old && dir !== 0 && isMobile() && old.el.parentNode === pane) {
      // mobile: the pane scrolls natively — a new section replaces the old one at the top
      pane.replaceChild(pel, old.el);
      pane.scrollTop = 0;
      pel.classList.add("m-in");
    } else if (old && dir === 0) {
      // in-place refresh (a value changed): no animation, same scroll
      pane.replaceChild(pel, old.el);
      if (keepScroll) setScroll(prevScroll, false);
    } else {
      if (old) {
        const o = old.el;
        Array.prototype.forEach.call(o.querySelectorAll("[data-row]"), (n: HTMLElement) => n.setAttribute("data-disabled", ""));
        o.style.transform = `translate3d(0, ${-24 * dir}px, 0)`;
        o.classList.add("out");
        setTimeout(() => { if (o.parentNode) o.parentNode.removeChild(o); }, 140);
      }
      pel.style.transform = `translate3d(0, ${24 * dir}px, 0)`;
      pel.classList.add("pre");
      pane.appendChild(pel);
      void pel.offsetWidth;
      pel.classList.remove("pre");
      pel.style.transform = "";
    }
    if (keepRow) {
      // the server tabs share one row: keep the selected tab
      const again = pel.querySelector(keepRow === "tabs" ? `[data-tab="${tab}"]` : `[data-row="${keepRow}"]`) as HTMLElement | null;
      if (again) focus.set(again);
    }
  }

  /** Android TV list scrolling: the focused row rests 30 % down the viewport (pointer: only into view). */
  function reveal(f: HTMLElement, fromPointer: boolean): void {
    if (BROWSER_BUILD && isMobile()) return; // native scrolling (keys: src/mobile reveals the focus)
    if (!page || !page.scroller.contains(f)) return;
    const vh = page.viewport.clientHeight;
    let top = 0;
    for (let n: HTMLElement | null = f; n && n !== page.scroller; n = n.offsetParent as HTMLElement | null) top += n.offsetTop;
    const content = page.scroller.offsetHeight;
    const max = Math.max(0, content - vh);
    let y: number;
    if (fromPointer) {
      y = page.scroll;
      if (top < y) y = top - 12;
      else if (top + f.offsetHeight > y + vh) y = top + f.offsetHeight - vh + 12;
    } else y = top - 0.3 * vh;
    setScroll(Math.max(0, Math.min(max, y)), true);
  }

  function setScroll(y: number, animate: boolean): void {
    if (!page) return;
    page.scroll = y;
    page.scroller.classList.toggle("instant", !animate);
    page.scroller.style.transform = `translate3d(0, ${-Math.round(y)}px, 0)`;
  }

  // ── building blocks (SettingsKit) ────────────────────────────────────────────────────────
  function rowText(title: string, summary: string | null | undefined, enabled = true, danger = false): HTMLElement {
    return h("div", { class: `row-text${enabled ? "" : " off"}${danger ? " danger" : ""}` }, h("b", { text: title }), summary ? h("span", { text: summary }) : null);
  }
  function glass(id: string, extra = ""): HTMLElement { return h("div", { class: `glass-row set-row2${extra ? " " + extra : ""}`, "data-row": id }); }
  const toggle = (on: boolean, enabled = true) => h("span", { class: `toggle${on ? " on" : ""}${enabled ? "" : " off"}` }, h("i", {}));
  function valuePill(text: string, chevron = true, enabled = true, dim = false): HTMLElement {
    return h("div", { class: `value-pill${enabled ? "" : " off"}${dim ? " dim" : ""}` }, h("span", { text }), chevron ? h("i", { text: "›" }) : null);
  }
  function badge(text: string, tone: "muted" | "on" | "danger", lock = false): HTMLElement {
    return h("span", { class: `set-badge ${tone}` }, lock ? svg("0 0 16 16", "lock", LOCK) : null, h("span", { text }));
  }
  const slab = (text: string) => h("div", { class: "slab", text: text.toUpperCase() });

  // ── catalogue panes (Playback, Audio, Subtitles, Display, Advanced; rows under Servers / Home) ──
  function catalog(body: HTMLElement, items: Item[]): void {
    const s = settings();
    for (const it of items) {
      // Profiles: only with more than one profile, as on Android — the web app has one
      if (PROFILE_ITEMS.indexOf(it.type === "setting" ? it.pref.key : it.id) >= 0) continue;
      if (it.type === "header") { body.appendChild(slab(it.title)); continue; }
      if (it.type === "locked") {
        const r = glass(`r:${it.id}`);
        r.append(rowText(it.title, it.summary), badge(it.value, "muted", true));
        body.appendChild(r);
        continue;
      }
      // the screensaver's weather: mobile mode has no screensaver (Android: PhoneSettingsRules)
      if (it.type === "action" && it.id === ACTION_WEATHER_LOCATION && BROWSER_BUILD && isMobile()) continue;
      if (it.type === "action") { body.appendChild(actionRow(it)); continue; }
      // mobile mode sizes its cards itself (styles/mobile): Card size has nothing to change there
      if (BROWSER_BUILD && it.pref.key === P.CARD_SIZE.key && isMobile()) continue;
      const enabled = it.enabledWhen ? it.enabledWhen(s) : true;
      const r = glass(`r:${it.pref.key}`);
      if (it.pref.key === P.CARD_SIZE.key) {
        // a live mini-Home preview opens under the row while it (or its picker) has focus
        const holder = h("div", { class: "cs-wrap" }, r);
        csEl = h("div", { class: "cs-preview" });
        holder.appendChild(csEl);
        csSig = "";
        r.append(rowText(it.title, it.summary, enabled), valuePill(labelOf(s, it.pref), true, enabled));
        const item = it;
        handlers.set(r, () => { if (enabled) openPicker(item, r.getAttribute("data-row") ?? ""); });
        body.appendChild(holder);
        paintPreview();
        continue;
      }
      if (it.pref.kind === "bool") {
        const on = get(s, it.pref) as boolean;
        r.append(rowText(it.title, it.summary, enabled), toggle(on, enabled));
        const pref = it.pref;
        handlers.set(r, () => { if (!enabled) return; save(withPref(settings(), pref, !on)); render(0, r.getAttribute("data-row"), true); });
      } else {
        r.append(rowText(it.title, it.summary, enabled), valuePill(labelOf(s, it.pref), true, enabled));
        const item = it;
        handlers.set(r, () => { if (enabled) openPicker(item, r.getAttribute("data-row") ?? ""); });
      }
      body.appendChild(r);
    }
  }

  function actionRow(it: Extract<Item, { type: "action" }>): HTMLElement {
    const id = `r:${it.id}`;
    const r = glass(id);
    const confirm = it.id === ACTION_RESET_SETTINGS || it.id === ACTION_RESET_HOME_ROWS || it.id === ACTION_OPENSUBTITLES_REMOVE;
    const isArmed = armed === id;
    r.append(rowText(it.title, isArmed ? "Press OK again to confirm" : it.summary, true, !!it.destructive));
    const os = settings().osAccount ?? {};
    const hasOwn = !!(os.apiKey ?? "").trim();
    const signedIn = !!(os.username && os.token);
    if (notes[id]) r.appendChild(badge(notes[id], "on"));
    else if (isArmed) r.appendChild(badge("Confirm", "danger"));
    else if (it.id === ACTION_OPENSUBTITLES_KEY) r.appendChild(valuePill(hasOwn ? "Your key" : builtInKey() ? "Built in" : "Not set", true, true, !hasOwn && !builtInKey()));
    else if (it.id === ACTION_OPENSUBTITLES_LOGIN) r.appendChild(valuePill(signedIn ? os.username ?? "" : os.username ? "Sign in again" : "Not signed in", true, true, !signedIn));
    else if (it.id === ACTION_WEATHER_LOCATION) r.appendChild(valuePill(weatherLocationValue(savedPlace())));
    else r.appendChild(valuePill(it.id === ACTION_DIAGNOSTICS ? "Open" : "Run", it.id === ACTION_DIAGNOSTICS));
    handlers.set(r, () => {
      if (confirm && armed !== id) { arm(id, () => render(0, focus.element ? focus.element.getAttribute("data-row") : id, true)); render(0, id, true); return; }
      armed = null;
      if (it.id === ACTION_RESET_HOME_ROWS) { save({ ...settings(), homeRows: undefined }); note(id, "Home rows reset"); }
      else if (it.id === ACTION_RESET_SETTINGS) { save(resetSettings(settings())); note(id, "All settings reset"); }
      else if (it.id === ACTION_DIAGNOSTICS) openDiagnostics(id);
      else if (it.id === ACTION_OPENSUBTITLES_REMOVE) { save({ ...settings(), osAccount: undefined }); note(id, "Removed"); }
      else if (it.id === ACTION_OPENSUBTITLES_KEY || it.id === ACTION_OPENSUBTITLES_LOGIN) openOsAccount(it.id, id);
      else if (it.id === ACTION_WEATHER_LOCATION) {
        sheet = weatherLocationSheet(el, { saved: savedPlace(), pick: (p) => { setSavedPlace(p); render(0, id, true); }, onClose: back(id) });
      }
    });
    return r;
  }

  /** OpenSubtitles key / sign-in sheets (Android SettingsSections ActionRow): checked with OpenSubtitles, then saved. */
  function openOsAccount(which: string, row: string): void {
    const acc = settings().osAccount ?? {};
    const builtIn = builtInKey();
    // the password only goes to OpenSubtitles' login: what's kept is the session token it returns
    const check = async (next: OsAccount): Promise<string | null> => {
      const key = openSubtitlesKey({ osAccount: next }, builtIn);
      if (!key) return null; // nothing to check: removing the key
      if (app.demo) { if (next.password) { next.token = "demo"; delete next.password; } return null; }
      try {
        const c = new OpenSubtitlesClient({ ...next, apiKey: key }, `LumenPlay v${VERSION}`);
        await c.verify();
        if (next.password) {
          const s = c.session();
          next.token = s ? s.token : undefined;
          next.apiBase = s ? s.apiBase : undefined;
          delete next.password;
        }
        return null;
      } catch (e) { return e instanceof Error ? e.message : "Couldn't reach OpenSubtitles."; }
    };
    const done = (account: OsAccount) => {
      const next = { ...account };
      delete next.password; // never stored
      const clean = next.apiKey || next.username || next.token ? next : undefined;
      save({ ...settings(), osAccount: clean });
      render(0, row, true);
    };
    if (which === ACTION_OPENSUBTITLES_KEY) {
      sheet = fieldsSheet(el, "OpenSubtitles API key",
        builtIn ? "LumenPlay has its own key — only enter yours to use it instead. Leave empty for the built-in one."
          : "Create a free API consumer at opensubtitles.com (Profile → API consumers) and enter its key. It's stored on this TV.",
        [{ label: "API key", placeholder: builtIn ? "Built-in key" : "32 characters", initial: acc.apiKey ?? "" }], "Save",
        async (v) => { const next = { ...acc, apiKey: v[0].trim() || undefined }; const err = await check(next); if (!err) done(next); return err; }, back(row));
    } else {
      sheet = fieldsSheet(el, "OpenSubtitles sign-in",
        acc.apiKey || builtIn ? "Your opensubtitles.com account. Leave both empty to search without signing in." : "Add the API key first — the sign-in is checked with it.",
        [{ label: "Username", placeholder: "username", initial: acc.username ?? "" }, { label: "Password", placeholder: "password", initial: "", secret: true }], "Sign in",
        async (v) => {
          if (!(acc.apiKey || "").trim() && !builtIn) return "Add the API key first.";
          const username = v[0].trim() || undefined;
          // empty = signed out; else a new session from the password (never stored)
          const next: OsAccount = { ...acc, username, password: username ? v[1] || undefined : undefined, token: undefined, apiBase: undefined };
          if (username && !next.password) return "Enter the password.";
          const err = await check(next);
          if (!err) done(next);
          return err;
        }, back(row));
    }
  }

  function note(id: string, text: string): void {
    notes[id] = text;
    render(0, id, true);
    setTimeout(() => { delete notes[id]; if (alive && page && page.el.querySelector(`[data-row="${id}"]`)) render(0, focus.element ? focus.element.getAttribute("data-row") : id, true); }, 3000);
  }

  // ── sheets ──────────────────────────────────────────────────────────────────────────────
  function back(row: string): () => void {
    return () => { sheet = null; const r = page ? (page.el.querySelector(`[data-row="${row}"]`) as HTMLElement | null) : null; if (r) focus.set(r); };
  }

  function openPicker(it: Extract<Item, { type: "setting" }>, row: string): void {
    const p: Pref = it.pref;
    const s = settings();
    if (p.kind === "langs") { openLanguages(it.title, p, row); return; }
    const opts = p.kind === "choice" ? p.values.map((v) => ({ id: v.id, label: v.label })) : p.kind === "int" ? p.choices.map((n) => ({ id: String(n), label: p.format(n) })) : [];
    const cur = String(get(s, p));
    const preview = p.key === P.CARD_SIZE.key ? (id: string | null) => { csHighlight = id; paintPreview(); } : undefined;
    sheet = optionSheet(el, it.title, it.summary ?? null, opts, [cur], (id) => {
      save(withPref(settings(), p, p.kind === "int" ? Number(id) : id));
      if (p.key === P.NAV_VOLUME.key) previewChime(id); // hear the chosen volume, as Android
      render(0, row, true);
    }, back(row), preview);
  }

  // ── Display → Card size preview (cardSizePreview.ts, Android CardSizePreview) ─────────────
  function paintPreview(): void {
    const box = csEl;
    if (!box || !box.isConnected) return;
    const f = focus.element;
    const active = csHighlight !== null || (!!f && f.getAttribute("data-row") === `r:${P.CARD_SIZE.key}`);
    box.classList.toggle("on", active);
    if (!active) return;
    if (csRows === null && !csLoading) {
      csLoading = true;
      const load = app.demo ? Promise.resolve(demoRows()) : homeRows(app.apis());
      void load.then((r) => r, () => [] as Row[]).then((r) => { csRows = r; csLoading = false; csSig = ""; paintPreview(); });
    }
    const s = settings();
    const size = csHighlight ?? String(get(s, P.CARD_SIZE));
    const opt = P.CARD_SIZE.kind === "choice" ? P.CARD_SIZE.values.filter((v) => v.id === size)[0] : undefined;
    const landscapeArt = getStr(s, P.CARD_ART) === "landscape";
    const sig = [size, landscapeArt, getBool(s, P.HIDE_WATCHED), csRows ? csRows.length : -1].join("|");
    if (sig === csSig) return;
    csSig = sig;
    const stage = cardSizeStage(stageCards(csRows, landscapeArt, getBool(s, P.HIDE_WATCHED)), size, opt ? opt.label : size, landscapeArt);
    while (box.firstChild) box.removeChild(box.firstChild);
    box.appendChild(stage);
  }

  /** Multi-select language list: OK adds / removes; the order picked is the priority. */
  function openLanguages(title: string, p: Pref, row: string): void {
    const opts: Array<[string, string, string?]> = ([["", "TV language", "Follow this TV's system language"]] as Array<[string, string, string?]>).concat(LANGUAGES.map((l) => [l[0], l[1]] as [string, string]));
    sheet = sideSheet(el, { title, subtitle: "OK adds or removes a language — the order you pick is the priority.", width: 660, onClose: back(row) }, (body, f) => {
      const list = h("div", { class: "sheet-list" });
      const rows = new Map<HTMLElement, string>();
      const paint = () => {
        const sel = get(settings(), p) as string[];
        const shown = sel.length ? sel : [""];
        rows.forEach((id, r) => {
          const rank = shown.indexOf(id);
          r.classList.toggle("selected", rank >= 0);
          const old = r.querySelector(".sheet-check");
          if (old) r.removeChild(old);
          if (rank < 0) return;
          const c = h("div", { class: "sheet-check" });
          if (shown.length > 1) c.appendChild(h("b", { class: "sheet-rank", text: String(rank + 1) }));
          else c.innerHTML = `<svg viewBox="0 0 24 24" class="sheet-check-glyph">${CHECK}</svg>`;
          r.appendChild(c);
        });
      };
      let start: HTMLElement | null = null;
      const first = (get(settings(), p) as string[])[0] ?? "";
      for (const [id, label, sub] of opts) {
        const r = glassRow(label, sub, `opt${rows.size}`);
        rows.set(r, id);
        if (id === first) start = r;
        list.appendChild(r);
      }
      body.appendChild(list);
      paint();
      if (start) f.set(start);
      return {
        onOk(target) {
          const id = rows.get(target);
          if (id === undefined) return;
          const cur = get(settings(), p) as string[];
          const next = id === "" ? [] : cur.indexOf(id) >= 0 ? cur.filter((c) => c !== id) : cur.concat(id);
          save(withPref(settings(), p, next));
          paint();
          render(0, null, true);
        },
      };
    });
  }

  /** Read-only lines (Diagnostics, licences, an update): label / value rows in a list. */
  function openInfo(title: string, subtitle: string | null, lines: Array<[string, string]>, row: string): void {
    sheet = sideSheet(el, { title, subtitle, width: 840, onClose: back(row) }, (body) => {
      const list = h("div", { class: "sheet-list info-list" });
      for (const [k, v] of lines) list.appendChild(h("div", { class: "glass-row info-row", "data-row": `info${list.childNodes.length}` }, h("span", { class: "info-k", text: k }), h("span", { class: "info-v", text: v })));
      body.appendChild(list);
      return { onOk() { /* read-only */ } };
    });
  }

  /**
   * Settings → About → Open-source licences (Android's LicencesSheet): the components of this
   * build, then each licence's full text. Paragraphs are focusable rows without glass (Down reads
   * on; the sheet scrolls with focus), lit only while focused.
   */
  function openLicences(row: string): void {
    const comps = shippedComponents(BROWSER_BUILD);
    sheet = sideSheet(el, { title: ABOUT_LICENCES_TITLE, subtitle: "LumenPlay is built on these projects. Their licences follow the list.", width: 1120, onClose: back(row) }, (body) => {
      const list = h("div", { class: "sheet-list info-list licence-list" });
      comps.forEach((c, i) => list.appendChild(h("div", { class: "glass-row licence-row", "data-row": `lic${i}` }, rowText(c.name, summary(c)))));
      body.appendChild(list);
      let n = 0;
      for (const id of textsFor(comps)) {
        const block = h("div", { class: "licence-text" }, h("div", { class: "slab", text: LICENCE_TITLES[id].toUpperCase() }));
        body.appendChild(block);
        void licenceText(id).then((t) => {
          for (const p of paragraphs(t)) block.appendChild(h("p", { class: "licence-para", "data-row": `para${n++}`, text: p }));
        });
      }
      return { onOk() { /* read-only */ } };
    });
  }

  // ── Servers ─────────────────────────────────────────────────────────────────────────────
  function serversPane(body: HTMLElement): void {
    // every signed-in server is checked when the pane opens (the tabs show their status dots)
    for (const c of servers()) if (!health[c.kind]) void runHealth(c);
    const shownTab = (k: ServerKind) => allowedKind(k) || servers().some((s) => s.kind === k);
    if (!shownTab(tab)) tab = KINDS.filter(shownTab)[0] ?? tab;
    const tabs = h("div", { class: "srv-tabs" });
    for (const k of KINDS) {
      const cfg = servers().filter((s) => s.kind === k)[0];
      // a self-hosted web build may offer fewer kinds (siteConfig); a signed-in server still shows
      if (!shownTab(k)) continue;
      tabs.appendChild(h("div", { class: `srv-tab${k === tab ? " selected" : ""}`, "data-row": "tabs", "data-tab": k },
        markTile(k, 56),
        h("div", { class: "srv-tab-text" },
          h("div", { class: "srv-tab-name" }, h("b", { text: KIND_LABEL[k] }), h("i", { class: `dot ${cfg ? statusOf(k)[1] : "off"}` })),
          h("span", { text: cfg ? cfg.userName || "Connected" : "Not connected" }))));
    }
    body.appendChild(tabs);
    const cfg = servers().filter((s) => s.kind === tab)[0];
    const card = h("div", { class: "srv-card srv-card2" });
    if (cfg) connectedCard(card, cfg);
    else emptyCard(card);
    body.appendChild(card);
    body.appendChild(h("div", { class: "srv-lock-note" }, svg("0 0 16 16", "lock", LOCK),
      h("span", { text: "Sign-in tokens stay in this TV app and are only sent to your own servers and plex.tv." })));
    catalog(body, CATALOG.servers);
  }

  function statusOf(k: ServerKind): [string, "on" | "wait" | "danger" | "off"] {
    const hl = health[k];
    if (!hl || hl.checking) return ["Checking", "wait"];
    return hl.reachable ? ["Connected", "on"] : ["Offline", "danger"];
  }

  function cardHeader(card: HTMLElement, k: ServerKind, sub: string, status: string, tone: string): void {
    card.appendChild(h("div", { class: "srv-card-head" }, markTile(k, 60),
      h("div", { class: "srv-card-titles" }, h("b", { text: KIND_LABEL[k] }), h("span", { text: sub })),
      h("div", { class: `status-pill ${tone}` }, h("i", {}), h("span", { text: status }))));
  }

  function connectedCard(card: HTMLElement, cfg: ServerConfig): void {
    const k = cfg.kind;
    const [st, tone] = statusOf(k);
    const via = k === "plex" ? "plex.tv" : k === "jellyfin" ? "Quick Connect" : "Emby user";
    cardHeader(card, k, k === "plex" ? "plex.tv" : k === "jellyfin" ? "Quick Connect" : "User sign-in", st, tone);
    const account = glass("account", "srv-account2");
    account.append(h("span", { class: `avatar big avatar-${k}`, text: (cfg.userName || cfg.serverName || "?").charAt(0).toUpperCase() }),
      h("div", { class: "srv-account-text" }, h("b", { text: cfg.userName || cfg.serverName }), h("span", { text: `Signed in · ${via}` })));
    card.appendChild(account);
    const host = cfg.baseUrl.replace(/^https?:\/\//, "").replace(/\/+$/, "");
    const hl = health[k];
    card.append(info("Server", cfg.serverName || "—"), info("Address", `${host} · ${isLanUrl(cfg.baseUrl) ? "LAN" : "Remote"}`),
      info("Libraries", !hl || hl.checking ? null : hl.libraries != null ? `${hl.libraries} ${hl.libraries === 1 ? "library" : "libraries"}` : "Unavailable"));
    const sync = settings().syncProgress;
    card.appendChild(h("div", { class: "srv-access" }, h("span", { class: "srv-info-label", text: "Access" }),
      sync ? badge("Progress syncs", "on") : badge("Sync off", "muted")));
    const hidden = settings().hidden ?? [];
    const shown = hidden.indexOf(k) < 0;
    const others = servers().filter((s) => s.kind !== k && hidden.indexOf(s.kind) < 0).length;
    const canToggle = !shown || others > 0;
    const show = glass("show", "srv-show");
    show.append(rowText("Show in LumenPlay", !shown ? "Hidden · still signed in, nothing is loaded." : !canToggle ? "Your only shown server." : "On Home, in Movies, Shows and Search.", canToggle), toggle(shown, canToggle));
    handlers.set(show, () => {
      if (!canToggle) return;
      const cur = settings().hidden ?? [];
      save({ ...settings(), hidden: shown ? cur.concat(k) : cur.filter((x) => x !== k) });
      favoritesChanged(app);
      render(0, "show", true);
    });
    card.appendChild(show);
    // "Use favorites" (default on): off = favorites are neither read from nor written to this server
    const favOn = favoritesOn(settings(), k);
    const favs = glass("favs", "srv-show srv-favs");
    favs.append(rowText("Use favorites", switchSummary(k, favOn), true), toggle(favOn, true));
    handlers.set(favs, () => {
      save(withFavorites(settings(), k, !favOn));
      favoritesChanged(app);
      render(0, "favs", true);
    });
    card.appendChild(favs);
    card.appendChild(h("div", { class: "srv-note2", text: sync ? `Playback progress and watched state sync back to ${KIND_LABEL[k]} as you watch.` : `Progress sync is off — ${KIND_LABEL[k]} keeps its own resume points.` }));
    card.appendChild(h("div", { class: "grow" }));
    const change = pillButton("Change server", "actions");
    const outId = "signout";
    const out = pillButton(armed === outId ? "Press again to sign out" : "Sign out", "actions");
    out.setAttribute("data-key", outId);
    handlers.set(change, () => { if (!app.demo) app.push(welcomeScreen(app, true)); });
    handlers.set(out, () => {
      if (armed !== outId) { arm(outId, () => { out.textContent = "Sign out"; }); out.textContent = "Press again to sign out"; return; }
      armed = null;
      if (app.demo) { out.textContent = "Sign out"; return; }
      app.store.remove(k);
      favoritesChanged(app);
      delete health[k];
      if (!app.store.servers().length) { app.reset(welcomeScreen(app)); return; }
      render(0, "tabs");
    });
    card.appendChild(h("div", { class: "srv-actions2" }, change, out));
  }

  function emptyCard(card: HTMLElement): void {
    const k = tab;
    cardHeader(card, k, k === "plex" ? "Sign in with a link code" : k === "jellyfin" ? "Quick Connect" : "Sign in with your Emby user", "Not connected", "off");
    const lead = k === "emby" ? "Have an Emby server too? Its library joins the same Home, next to Plex and Jellyfin."
      : k === "plex" ? "Have a Plex server? Its library joins the same Home, next to Jellyfin and Emby." : "Have a Jellyfin server? Its library joins the same Home, next to Plex and Emby.";
    const more = k === "emby" ? "Emby has no link code: you sign in once with its address, user name and password. The password is used to get a sign-in token and is never stored."
      : k === "plex" ? "Sign in with a short code at plex.tv/link — no typing on the TV." : "Approve a Quick Connect code from any signed-in device, or sign in with your Jellyfin user name and password.";
    card.append(h("div", { class: "srv-lead", text: lead }), h("div", { class: "srv-more", text: more }));
    const go = pillButton(k === "emby" ? "Connect Emby" : k === "plex" ? "Get a Plex code" : "Get a Jellyfin code", "actions", true);
    handlers.set(go, () => { if (!app.demo) app.push(welcomeScreen(app, true)); });
    card.appendChild(h("div", { class: "srv-actions2 top" }, go));
  }

  function info(label: string, value: string | null): HTMLElement {
    return h("div", { class: "srv-info" }, h("span", { class: "srv-info-label", text: label }),
      value === null ? h("i", { class: "skel" }) : h("span", { class: "srv-info-value", text: value }));
  }

  async function runHealth(cfg: ServerConfig): Promise<void> {
    health[cfg.kind] = { checking: true, reachable: false };
    // never re-render from inside the render that started the check
    const r = app.demo ? await new Promise<Health>((res) => setTimeout(() => res({ checking: false, reachable: true, libraries: 2 }), 0)) : await checkServer(cfg, app.identity);
    health[cfg.kind] = r;
    if (alive && section === "servers" && page) render(0, focus.element && page.el.contains(focus.element) ? focus.element.getAttribute("data-row") : null, true);
  }

  // ── Home screen (rows editor + live mini preview) ───────────────────────────────────────
  /** The shown servers' kinds + libraries: which rows Settings lists (a row per library once they're known). */
  function rowCtx(): RowContext & { kinds: ServerKind[] } {
    const s = settings();
    const kinds = servers().map((c) => c.kind).filter((k) => (s.hidden ?? []).indexOf(k) < 0);
    // a server shown / hidden meanwhile: other libraries and genres
    if (!homeSources || kinds.join() !== homeSig) { homeSig = kinds.join(); homeSources = sourcesFor(app); homeLoads = false; genres = null; }
    return { kinds, libraries: knownLibraries(homeSources) ?? undefined };
  }
  const rowsNow = () => resolveRows(settings().homeRows, rowCtx());

  /** Libraries (a row each) and genres (Add row) load once per visit, GETs only; the pane redraws when they land. */
  function loadHomeExtras(): void {
    if (homeLoads || !homeSources) return;
    homeLoads = true;
    const src = homeSources;
    const had = !!knownLibraries(src);
    const redraw = () => { if (section === "home" && page && !moving && !sheet) render(0, focus.element && page.el.contains(focus.element) ? focus.element.getAttribute("data-row") : null, true); };
    void fetchLibraries(src).then(() => { if (!had) redraw(); }, () => undefined);
    void fetchGenres(src).then((g) => { genres = g; }, () => { genres = []; });
  }

  function homePane(pel: HTMLElement, viewport: HTMLElement, scroller: HTMLElement): void {
    const ctx = rowCtx();
    const rows = resolveRows(settings().homeRows, ctx);
    const kinds = ctx.kinds;
    const libs = ctx.libraries ?? [];
    loadHomeExtras();
    const before = flipFirst(scroller);
    rows.forEach((r, i) => {
      const def = rowInfo(r.key, kinds, libs, settings().favoritesOff ?? []);
      const isMoving = moving === r.key;
      const line = glass(`hr:${r.key}`, `home-row${isMoving ? " selected moving" : ""}${moving && !isMoving ? " dimmed" : ""}${r.enabled ? "" : " disabled"}`);
      line.setAttribute("data-key", r.key);
      append(line,
        h("span", { class: "hr-index", text: String(i + 1) }),
        svg("0 0 24 24", "hr-grip", GRIP),
        h("span", { class: "hr-title", text: def.title }),
        isMoving ? svg("0 0 24 24", "hr-updown", UP_DOWN) : null,
        h("span", { class: "hr-source" }, ...def.marks.map((k) => serverGlyph(k, "hr-mark")), h("span", { text: def.source })),
        toggle(r.enabled));
      if (BROWSER_BUILD && isMobile()) line.insertBefore(moveKeys(rows, r.key), line.lastChild); // ▲ ▼ before the switch
      handlers.set(line, () => {
        if (moving === r.key) { moving = null; original = null; render(0, `hr:${r.key}`, true); return; }
        if (moving) return;
        save({ ...settings(), homeRows: toggleRow(rowsNow(), r.key) });
        render(0, `hr:${r.key}`, true);
      });
      scroller.appendChild(line);
    });
    const add = glass("hr:add", "home-row add-row");
    add.append(svg("0 0 24 24", "hr-plus", PLUS), h("span", { class: "hr-add", text: "Add row" }), h("span", { class: "hr-add-sub", text: "Library · Genre" }));
    handlers.set(add, () => {
      const now = rowsNow();
      const c = rowCtx();
      const off = now.filter((r) => !r.enabled).map((r) => { const d = rowInfo(r.key, c.kinds, c.libraries ?? [], settings().favoritesOff ?? []); return { id: r.key, label: d.title, sub: d.source }; });
      const genreOpts = (genres ?? []).map((g) => ({ id: genreKey(g), label: g, sub: "Genre · movies and shows" })).filter((o) => !now.some((r) => r.key === o.id));
      const all = off.concat(genreOpts);
      if (!all.length) {
        openInfo("Add row", genres === null ? "Still loading genres from your servers — try again in a moment." : "Every available row is already on Home.",
          [["Tip", "Switch a row off above to hide it, or hold OK to reorder."]], "hr:add");
        return;
      }
      sheet = optionSheet(el, "Add row", "Libraries and genres — the row is added after your last row.", all, [],
        (key) => { save({ ...settings(), homeRows: addRow(rowsNow(), key) }); render(0, `hr:${key}`, true); }, back("hr:add"));
    });
    scroller.appendChild(add);
    catalog(scroller, CATALOG.home);
    flipLast(scroller, before);

    // right column: PREVIEW, the mini Home, the hint, the move keys
    const shown = rows.filter((r) => r.enabled).slice(0, 4);
    const preview = h("div", { class: "hp-box" }, h("i", { class: "hp-bar1" }), h("i", { class: "hp-bar2" }));
    for (const r of shown) {
      const d = rowInfo(r.key, kinds, libs, settings().favoritesOff ?? []);
      const accent = r.key === moving;
      preview.append(h("div", { class: `hp-title${accent ? " accent" : ""}`, text: d.title }), tiles(d.landscape, accent));
    }
    const side = h("div", { class: "hp-side" }, h("div", { class: "hp-label", text: "PREVIEW" }), preview,
      BROWSER_BUILD && isMobile()
        ? h("div", { class: "hp-hint" }, "Tap a row to show or hide it. ", h("span", { class: "tri", text: "▲ ▼" }), " move it up or down.")
        : h("div", { class: "hp-hint" }, "Press OK to show or hide a row. Hold OK to pick it up, then move it with ", h("span", { class: "tri", text: "▲ ▼" }), " and press OK to place it."));
    const m = rows.filter((r) => r.key === moving)[0];
    if (m) {
      const d = rowInfo(m.key, kinds, libs, settings().favoritesOff ?? []);
      side.append(h("div", { class: "hp-moving", text: `Moving “${d.title}”` }),
        h("div", { class: "hp-keys" }, keycap("▲▼"), h("span", { text: "move" }), keycap("OK"), h("span", { text: "place" }), keycap("BACK"), h("span", { text: "cancel" })));
    }
    viewport.classList.add("hr-list");
    pel.appendChild(h("div", { class: "hr-cols" }, viewport, side));
  }

  /** Mobile mode: ▲ / ▼ buttons of a Home row (the touch way to reorder; see pointerClick). */
  function moveKeys(rows: RowSetting[], key: string): HTMLElement {
    const can = moveButtons(rows, key);
    const btn = (dir: "up" | "down", on: boolean) => {
      const b = h("span", { class: `hr-mv ${dir}${on ? "" : " off"}`, "data-mv": dir, role: "button", "aria-label": dir === "up" ? "Move up" : "Move down" });
      b.appendChild(svg("0 0 24 24", "hr-mv-glyph", CHEV_UP));
      return b;
    };
    return h("span", { class: "hr-moves" }, btn("up", can.up), btn("down", can.down));
  }

  function tiles(landscape: boolean, accent: boolean): HTMLElement {
    const strip = h("div", { class: `hp-tiles${accent ? " accent" : ""}` });
    const w = landscape ? 63 : 24.5;
    for (let x = 0; x < 420; x += w + 5) strip.appendChild(h("i", { style: `width:${w}px` }));
    return strip;
  }
  const keycap = (t: string) => h("span", { class: "keycap", text: t });

  /** FLIP: rows that moved slide from their old place (Android's animateItem placement spring). */
  function flipFirst(scroller: HTMLElement): Record<string, number> {
    const out: Record<string, number> = {};
    const old = page && page.el !== scroller ? pane.querySelector(".sec-home .set-scroller") : null;
    if (old) Array.prototype.forEach.call(old.querySelectorAll(".home-row[data-key]"), (n: HTMLElement) => { out[n.getAttribute("data-key") ?? ""] = n.offsetTop; });
    return out;
  }
  function flipLast(scroller: HTMLElement, before: Record<string, number>): void {
    if (!Object.keys(before).length) return;
    setTimeout(() => {
      Array.prototype.forEach.call(scroller.querySelectorAll(".home-row[data-key]"), (n: HTMLElement) => {
        const b = before[n.getAttribute("data-key") ?? ""];
        if (b === undefined || b === n.offsetTop) return;
        n.classList.add("flip");
        n.style.top = `${b - n.offsetTop}px`;
        void n.offsetWidth;
        n.classList.remove("flip");
        n.style.top = "";
      });
    }, 0);
  }

  // ── About ───────────────────────────────────────────────────────────────────────────────
  function aboutPane(body: HTMLElement): void {
    const up = glass("about:update");
    const busy = updateState.kind === "checking";
    // browser build: a newer release means a newer site, which a reload fetches (no package to install)
    const upText = BROWSER_BUILD && updateState.kind === "available" ? `Version ${updateState.release.version} available — select to reload` : describe(updateState, UPDATE_EXT);
    append(up, rowText("Check for updates", upText), busy ? h("span", { class: "spinner set-spin" }) : null, valuePill(`v${VERSION}`, false));
    handlers.set(up, () => {
      if (updateState.kind === "checking") return;
      if (updateState.kind === "available") {
        if (BROWSER_BUILD) { location.reload(); return; }
        const r = updateState.release;
        openInfo("Update available", `LumenPlay ${r.version} for ${tvName()}.`, [
          ["Version", `${r.version} (this TV has ${VERSION})`], ["File", r.asset.name], ["Download", r.asset.url],
          ["Install", platform === "tizen" ? "From a computer: tizen install -n <file> -t <tv> (see tv/README.md)." : "From a computer: ares-install -d <tv> <file> (see tv/README.md)."],
        ], "about:update");
        return;
      }
      void runUpdate(true);
    });
    body.appendChild(up);
    const ua = navigator.userAgent;
    const chrome = /Chrome\/(\d+)/.exec(ua);
    const text: Record<AboutRow, [string, string]> = {
      version: [ `LumenPlay ${VERSION}`, `${tvName()} app · one home for Plex, Jellyfin and Emby`],
      device: ["This device", `${tvName()}${chrome ? ` · Chrome ${chrome[1]}` : ""}`],
      licences: [ABOUT_LICENCES_TITLE, shippedComponents(BROWSER_BUILD).map((c) => c.name).join(", ")],
      trademarks: ["Trademarks", "Plex, Jellyfin and Emby are trademarks of their owners. LumenPlay is not affiliated with any of them."],
      privacy: ["Privacy", "Sign-in tokens stay in this TV app and are only ever sent to your own servers and plex.tv."],
      diagnostics: ["Diagnostics", "This TV, its video formats and your servers"],
    };
    for (const id of ABOUT_ROWS) {
      const [title, sub] = text[id];
      const r = glass(`about:${id}`);
      r.appendChild(rowText(title, sub));
      if (id === "licences") { r.appendChild(valuePill("View")); handlers.set(r, () => openLicences(`about:${id}`)); }
      if (id === "diagnostics") { r.appendChild(valuePill("Open")); handlers.set(r, () => openDiagnostics(`about:${id}`)); }
      body.appendChild(r);
    }
    // the maker credit closes the page (LumenTV's About)
    const credit = glass("about:credit", "credit-row");
    credit.append(logoMark("credit-logo"), rowText("Built with love", "ribinroy.com"), qr());
    // phones and tablets: the site is a tap away (the QR code is for TVs)
    if (BROWSER_BUILD && isMobile()) handlers.set(credit, () => { window.open("https://ribinroy.com", "_blank", "noopener"); });
    body.appendChild(credit);
    // one quiet check a day when About is opened (no background polling anywhere else)
    let lastCheck = 0;
    try { lastCheck = Number(localStorage.getItem(KEY_UPDATE_CHECK) ?? 0); } catch { /* private */ }
    if (updateState.kind === "idle" && !app.demo && Date.now() - lastCheck > 86_400_000) void runUpdate(false);
  }

  async function runUpdate(userInitiated: boolean): Promise<void> {
    if (userInitiated) { updateState = { kind: "checking" }; refreshAbout(); }
    const r: UpdateState = app.demo ? await new Promise<UpdateState>((res) => setTimeout(() => res({ kind: "upToDate" }), 700)) : await checkForUpdate(VERSION, UPDATE_EXT);
    try { localStorage.setItem(KEY_UPDATE_CHECK, String(Date.now())); } catch { /* private */ }
    // a quiet check only speaks up when there is something new
    if (userInitiated || r.kind === "available") updateState = r;
    refreshAbout();
  }
  function refreshAbout(): void {
    if (alive && section === "about" && page) render(0, focus.element && page.el.contains(focus.element) ? focus.element.getAttribute("data-row") : null, true);
  }

  function qr(): HTMLElement {
    const n = SITE_QR.length;
    let rects = "";
    for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) if (SITE_QR[y].charAt(x) === "1") rects += `M${x} ${y}h1.02v1.02h-1.02z`;
    const box = h("div", { class: "qr" });
    box.appendChild(svg(`0 0 ${n} ${n}`, "qr-svg", `<path d="${rects}" fill="#0b0f18"/>`));
    return box;
  }

  /** Diagnostics: the servers are checked first (a second or so), then the sheet opens. */
  function openDiagnostics(row: string): void {
    const pending = servers().filter((c) => !health[c.kind]).map((c) => runHealth(c));
    void Promise.all(pending).then(() => { if (!sheet) openInfo("Diagnostics", "This TV and your servers, as LumenPlay sees them.", diagnostics(), row); });
  }

  function diagnostics(): Array<[string, string]> {
    const out: Array<[string, string]> = [];
    const chrome = /Chrome\/([\d.]+)/.exec(navigator.userAgent);
    out.push(["App", `LumenPlay ${VERSION} (TV web app)`], ["TV", tvName()], ["Browser engine", chrome ? `Chrome ${chrome[1]}` : navigator.userAgent.slice(0, 80)]);
    out.push(["Screen", `${screen.width}×${screen.height}${window.devicePixelRatio && window.devicePixelRatio !== 1 ? ` @ ${window.devicePixelRatio}×` : ""} · app canvas 1920×1080`]);
    const v = document.createElement("video");
    const can = (type: string) => {
      try {
        const ms = (window as unknown as { MediaSource?: { isTypeSupported(t: string): boolean } }).MediaSource;
        return (ms && ms.isTypeSupported(type)) || v.canPlayType(type) !== "";
      } catch { return false; }
    };
    const video = ([["H.264", 'video/mp4; codecs="avc1.640028"'], ["HEVC", 'video/mp4; codecs="hev1.1.6.L150.B0"'], ["VP9", 'video/webm; codecs="vp9"'], ["AV1", 'video/mp4; codecs="av01.0.08M.08"'], ["Dolby Vision", 'video/mp4; codecs="dvh1.05.06"']] as Array<[string, string]>)
      .filter((x) => can(x[1])).map((x) => x[0]);
    const audio = ([["AAC", 'audio/mp4; codecs="mp4a.40.2"'], ["AC3", 'audio/mp4; codecs="ac-3"'], ["E-AC3", 'audio/mp4; codecs="ec-3"'], ["Opus", 'audio/webm; codecs="opus"']] as Array<[string, string]>)
      .filter((x) => can(x[1])).map((x) => x[0]);
    out.push(["Video formats", video.join(", ") || "—"], ["Audio formats", audio.join(", ") || "—"]);
    out.push(["Player", platform === "tizen" ? "Samsung AVPlay" : "HTML5 <video> (the TV's pipeline)"]);
    const hidden = settings().hidden ?? [];
    for (const c of servers()) {
      const hl = health[c.kind];
      const state = !hl || hl.checking ? "checking…" : hl.reachable ? `reachable${hl.libraries != null ? ` · ${hl.libraries} libraries` : ""}` : "not reachable";
      out.push([KIND_LABEL[c.kind], `${c.serverName} · ${c.baseUrl} · ${state}${hidden.indexOf(c.kind) >= 0 ? " · hidden" : ""}`]);
    }
    if (!servers().length) out.push(["Servers", "None connected"]);
    out.push(["Screensaver", labelOf(settings(), P.SCREENSAVER)]);
    return out;
  }

  // ── focus + keys ────────────────────────────────────────────────────────────────────────
  const navItemOf = (s: Section) => Array.from(navItems.keys()).filter((k) => navItems.get(k) === s)[0];

  function enterPane(): void {
    if (!page) return;
    const want = lastRow[section];
    const t = (want ? page.el.querySelector(`[data-row="${want}"]`) : null) as HTMLElement | null;
    // Android SettingsViewModel.defaultFocusKey: Servers → the shown tab, About → the version row
    // (not "Check for updates": an action a stray OK would run), else the first row
    const first = (section === "servers" ? page.el.querySelector(`[data-tab="${tab}"]`)
      : (section === "about" && page.el.querySelector('[data-row="about:version"]')) || page.el.querySelector("[data-row]")) as HTMLElement | null;
    if (t || first) focus.set((t || first) as HTMLElement);
  }

  function homeMove(a: Action): boolean {
    if (!moving) return false;
    if (a === "up" || a === "down") {
      const cur = rowsNow();
      const next = moveRow(cur, moving, a === "up" ? -1 : 1);
      if (next !== cur) { save({ ...settings(), homeRows: next }); render(0, `hr:${moving}`, true); const f = focus.element; if (f) reveal(f, false); }
      return true;
    }
    if (a === "left" || a === "right") return true;
    if (a === "back") {
      if (original) save({ ...settings(), homeRows: original });
      const k = moving;
      moving = null; original = null;
      render(0, `hr:${k}`, true);
      return true;
    }
    return false;
  }

  applyLook(settings());
  paintNav();
  render(1);
  if (BROWSER_BUILD) showView(view);

  const routed: Screen = {
    el,
    enter() {
      if (!focus.element) {
        const it = navItemOf(section);
        if (it) focus.set(it);
        if (BROWSER_BUILD && stacked() && view === "detail") enterPane(); // opened at a section
        return;
      }
      // back from a sign-in: re-read the servers
      for (const k of KINDS) delete health[k];
      render(0, focus.element.getAttribute("data-row"), true);
    },
    destroy() {
      alive = false;
      holdOk.cancel();
      if (armTimer) { clearTimeout(armTimer); armTimer = null; }
    },
    // browser, wheel / trackpad: the section's page scrolls (nothing else does); focus stays
    wheel(_dx: number, dy: number, target: Element | null) {
      if (sheet || (BROWSER_BUILD && isMobile())) return false; // a sheet scrolls natively; mobile too
      if (!page || !target || !page.viewport.contains(target)) return true;
      const max = page.scroller.offsetHeight - page.viewport.clientHeight;
      const y = scrolledBy(page.scroll, dy, max);
      if (y !== page.scroll) { page.scroll = y; page.scroller.classList.remove("instant"); wheelMove(page.scroller, `translate3d(0, ${-Math.round(y)}px, 0)`); }
      return true;
    },
    pointerClick(target: Element) {
      if (sheet) return false;
      if (BROWSER_BUILD && isMobile()) {
        // a Home row's ▲ / ▼ (mobile mode): move it one place, keep it focused
        const mv = target.closest(".hr-mv");
        const row = mv ? mv.closest(".home-row") : null;
        if (mv && row) {
          const key = row.getAttribute("data-key");
          const next = key && !moving ? touchMove(rowsNow(), key, mv.getAttribute("data-mv") === "up" ? -1 : 1) : null;
          if (key && next) { save({ ...settings(), homeRows: next }); render(0, `hr:${key}`, true); }
          return true;
        }
      }
      const hit = focusableAt(target);
      if (!hit || !hit.el.classList.contains("home-row") || hit.el.classList.contains("add-row")) return false;
      // a click is a short press: toggle (or place the row being moved), never a pick-up
      hit.focus.set(hit.el, true);
      handlers.get(hit.el)?.();
      return true;
    },
    action(a: Action, repeat: boolean) {
      if (sheet) { sheet.action(a); return true; }
      if (homeMove(a)) return true;
      const f = focus.element;
      const onNav = !!f && navItems.has(f);
      if (BROWSER_BUILD && stacked()) {
        // phones: list → detail; Back (or Left off the pane's edge) returns to the list
        const toList = () => { showView("list"); const item = navItemOf(section); if (item) focus.set(item); return true; };
        if (onNav && (a === "right" || a === "ok")) { enterPane(); showView("detail"); return true; }
        if (a === "back") return settingsBack("stack", view, onNav) === "list" ? toList() : false;
        if (a === "left" && view === "detail" && !onNav && !focus.move("left")) return toList();
        if (a === "left" && view === "detail") return true;
      }
      if (onNav && (a === "right" || a === "ok")) { enterPane(); return true; }
      if (onNav && (a === "up" || a === "down")) {
        const i = SECTIONS.findIndex((s) => s[0] === section) + (a === "up" ? -1 : 1);
        const target = Array.from(navItems.keys())[i];
        if (target) focus.set(target);
        return true;
      }
      if (a === "left" || a === "right" || a === "up" || a === "down") {
        if (!focus.move(a) && a === "left") { const item = navItemOf(section); if (item) focus.set(item); }
        return true;
      }
      if (a === "ok") {
        if (!f || repeat) return true;
        if (f.classList.contains("home-row") && !f.classList.contains("add-row") && !moving) {
          // short press (released before 450 ms) = toggle on key-up; held = pick the row up
          // (ui/hold.ts, the same timing as the card long-press menu)
          holdOk.press(() => { if (focus.element === f) handlers.get(f)?.(); }, () => {
            const key = f.getAttribute("data-key");
            if (!key || moving) return;
            original = rowsNow();
            moving = key;
            render(0, `hr:${key}`, true);
          }, repeat);
          return true;
        }
        handlers.get(f)?.();
        return true;
      }
      if (a === "back" && !onNav) { const item = navItemOf(section); if (item) { focus.set(item); return true; } }
      return false;
    },
  };
  if (BROWSER_OR_TEST) { me = routed; routed.route = routeNow(); }
  return routed;
}

function tvName(): string { return platform === "webos" ? "LG webOS" : platform === "tizen" ? "Samsung Tizen" : "Browser"; }

/** Settings → About's rows after "Check for updates", in Android's order (aboutRows(), SettingsSections.kt). */
export const ABOUT_ROWS = ["version", "device", "licences", "trademarks", "privacy", "diagnostics"] as const;
type AboutRow = typeof ABOUT_ROWS[number];
export const ABOUT_LICENCES_TITLE = "Open-source licences";

function demoServers(): ServerConfig[] {
  return [
    { kind: "plex", baseUrl: "http://media.local:32400", token: "", machineId: "demo-plex", serverName: "Home Server", userName: "Alex" },
    { kind: "jellyfin", baseUrl: "http://media.local:8096", token: "", userId: "", serverId: "demo-jellyfin", serverName: "Media Room", userName: "Alex" },
  ];
}

