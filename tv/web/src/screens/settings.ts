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
import { ageLabel, DEFAULT_KIDS_AGE, KIDS_AGES, KIDS_COPY, type KidsFilter } from "../kids";
import { changeKidsPin, kidsActive, kidsConfig, kidsSettingsOpen, openKidsSettings, setKidsFilter, setUpKids } from "../kidsState";
import { kidsGateFor, kidsPinScreen, switchKids, turnOffKids } from "./kids";
import { profilesOf } from "../profileManager";
import { activeProfile, OWNER } from "../profileScope";
import { PROFILE_COPY, usersOf, type LikeKind } from "../profiles";
import { profileSignInScreen } from "./profileSignIn";
import { whoIsWatchingScreen } from "./whoIsWatching";
import { VERSION, type App, type Screen } from "../app";
import { addRow, genreKey, K, moveShownRow, oneContinueRow, REQUEST_ROWS, resolveRows, rowInfo, SHOWN_IN_CONTINUE, toggleRow, type RowContext, type RowSetting } from "../homeRows";
import { fetchGenres, fetchLibraries, homeRows, knownLibraries, sourcesFor, type HomeSource } from "../homeLoad";
import { demoRows } from "../demo";
import type { Row } from "../library";
import { cardSizeStage, stageCards } from "./cardSizePreview";
import { KIND_LABEL, type ServerKind } from "../model";
import { platform, type Action } from "../platform";
import {
  ACTION_DIAGNOSTICS,
  ACTION_RESET_HOME_ROWS, ACTION_RESET_SETTINGS, ACTION_WEATHER_LOCATION, CATALOG, LANGUAGES, P, PROFILE_ITEMS,
  formatTime, get, getBool, getStr, isLanUrl, labelOf, resetSettings, withPref, type Item, type Pref,
} from "../prefs";
import { checkServer, type Health } from "../serverHealth";
import { isKindSignedOut, SIGNED_OUT_STATUS } from "../serverAuth";
import { favoritesOn, withFavorites, type JellyfinLikeConfig, type ServerConfig, type Settings } from "../store";
import { switchSummary } from "../favorites";
import { LICENCE_TITLES, licenceText, paragraphs, shippedComponents, summary, textsFor } from "../licences";
import { favoritesChanged } from "../favoritesStore";
import { checkForUpdate, describe, keepFound, readFound, type UpdateState } from "../update";
import { headerLogo } from "../ui/chrome";
import { append, h, logoMark, markTile, serverGlyph } from "../ui/dom";
import { Focus } from "../ui/focus";
import { holdOk } from "../ui/hold";
import { focusableAt, scrolledBy } from "../ui/pointer";
import { wheelMove } from "../ui/wheel";
import { demoServers } from "../demoHome";
import { ABOUT_LICENCES_TITLE, ABOUT_ROWS, diagnosticsLines, KEY_UPDATE_CHECK, qr, tvName, UPDATE_EXT, type AboutRow } from "./settingsAbout";
import { CHECK, GRIP, ICONS, LOCK, PLUS, svg, UP_DOWN } from "./settingsIcons";
import { flipLast, keycap, moveKeys, tiles } from "./settingsRowsEditor";
import { glassRow, optionSheet, pillButton, quickConnectApproveSheet, sideSheet, type Sheet } from "../ui/sheet";
import { approveQuickConnect } from "../api/jellyfin";
import { APPROVE_COPY, normalizeApproveCode, type ApproveResult } from "../quickConnectApproval";
import { savedPlace, setSavedPlace, weatherLocationValue } from "../weather";
import { weatherLocationSheet } from "../ui/weatherSheet";
import { deviceZone, zoneOffset, zoneValue } from "../timeZone";
import { timeZoneSheet } from "../ui/timeZoneSheet";
import { connectedLine, openRequestsConnect, REQUESTS_ROW_HINT, REQUESTS_SIGNED_OUT, REQUESTS_TITLE } from "../requests/connect";
import { requestsHub } from "../requests/hub";
import { requestsScreen } from "./requests";
import type { Library } from "../browse";
import { welcomeScreen } from "./onboarding";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { settingsRoute } from "../routes";
import { previewChime, soundTrouble } from "../navSound";
import { applyLook } from "../ui/look";
import { isMobile } from "../mobile/kit";
import { liveActive } from "../live/store";
import { allowedKind, siteConfig } from "../siteConfig";
import { settingsBack, settingsLayout, type SettingsView } from "../mobile/settingsNav";

export type Section = "servers" | "home" | "kids" | "playback" | "audio" | "subtitles" | "display" | "sound" | "advanced" | "about";
export const SECTIONS: Array<[Section, string, string]> = [
  ["servers", "Servers", "Sign in once — both libraries merge into one Home."],
  ["home", "Home screen", "Choose which rows appear on Home, and in what order."],
  ["kids", KIDS_COPY.NAME, KIDS_COPY.SECTION],
  ["playback", "Playback", "Quality, direct play and what happens between episodes."],
  ["audio", "Audio", "Which audio track plays first."],
  ["subtitles", "Subtitles", "When subtitles appear and how they look."],
  ["display", "Display", "Artwork, backgrounds and the clock."],
  ["sound", "Sound", "The navigation chime."],
  ["advanced", "Advanced", "Resets and diagnostics."],
  ["about", "About", "Version and licences."],
];
const KINDS: ServerKind[] = ["plex", "jellyfin", "emby"];
const NAV_TOP = 284;
const NAV_PITCH = 72;

/** Kids' filter before it is turned on. */
let kidsDraft: KidsFilter = { maxAge: DEFAULT_KIDS_AGE, showUnrated: false };
let updateState: UpdateState = { kind: "idle" };

interface Page { el: HTMLElement; viewport: HTMLElement; scroller: HTMLElement; scroll: number }

/** How long a "press OK again" confirmation stays armed (Android SettingsSections / ServersSection: 3 s). */
export const ARM_MS = 3000;

/** [serverTab]: Settings → Servers opens on that server's tab (Home's "sign in again" banner). */
export function settingsScreen(app: App, initial?: string, serverTab?: ServerKind): Screen {
  const gate = kidsGateFor(app, () => settingsScreen(app, initial, serverTab));
  if (gate) return gate;
  let section: Section = (SECTIONS.filter((s) => s[0] === initial)[0] ?? SECTIONS[0])[0];
  let tab: ServerKind = serverTab ?? (app.demo ? "plex" : app.store.servers()[0]?.kind) ?? siteConfig().kinds[0];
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
  /** Time zone's value shows a time: kept up to date while the pane is up. */
  let zonePill: HTMLElement | null = null;
  const zoneTimer = setInterval(() => { if (zonePill && zonePill.isConnected && zonePill.textContent !== zoneLabel()) zonePill.textContent = zoneLabel(); }, 1000);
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
    bar.style.transform = `translate3d(0, ${NAV_TOP + NAV_PITCH * i + 16}px, 0)`;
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
      else if (section === "kids") kidsPane(scroller);
      else if (section === "about") aboutPane(scroller);
      else catalog(scroller, CATALOG[section] ?? []);
    }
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
      // Profiles: only with more than one profile, as on Android
      if (!profilesOf(app).several && PROFILE_ITEMS.indexOf(it.type === "setting" ? it.pref.key : it.id) >= 0) continue;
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
        const text = rowText(it.title, it.summary, enabled);
        r.append(text, toggle(on, enabled));
        if (it.pref.key === P.NAV_SOUND.key) {
          const line = text.lastChild as HTMLElement, usual = it.summary || "";
          const say = (): void => { line.textContent = soundTrouble() || usual; };
          soundTrouble(say);
          say();
        }
        const pref = it.pref;
        handlers.set(r, () => { if (!enabled) return; save(withPref(settings(), pref, !on)); render(0, r.getAttribute("data-row"), true); });
      } else {
        const pill = valuePill(it.pref.kind === "zone" ? zoneLabel() : labelOf(s, it.pref), true, enabled);
        if (it.pref.kind === "zone") zonePill = pill.firstChild as HTMLElement;
        r.append(rowText(it.title, it.summary, enabled), pill);
        const item = it;
        handlers.set(r, () => { if (enabled) openPicker(item, r.getAttribute("data-row") ?? ""); });
      }
      body.appendChild(r);
    }
  }

  function actionRow(it: Extract<Item, { type: "action" }>): HTMLElement {
    const id = `r:${it.id}`;
    const r = glass(id);
    const confirm = it.id === ACTION_RESET_SETTINGS || it.id === ACTION_RESET_HOME_ROWS;
    const isArmed = armed === id;
    r.append(rowText(it.title, isArmed ? "Press OK again to confirm" : it.summary, true, !!it.destructive));
    if (notes[id]) r.appendChild(badge(notes[id], "on"));
    else if (isArmed) r.appendChild(badge("Confirm", "danger"));
    else if (it.id === ACTION_WEATHER_LOCATION) r.appendChild(valuePill(weatherLocationValue(savedPlace())));
    else r.appendChild(valuePill(it.id === ACTION_DIAGNOSTICS ? "Open" : "Run", it.id === ACTION_DIAGNOSTICS));
    handlers.set(r, () => {
      if (confirm && armed !== id) { arm(id, () => render(0, focus.element ? focus.element.getAttribute("data-row") : id, true)); render(0, id, true); return; }
      armed = null;
      if (it.id === ACTION_RESET_HOME_ROWS) { save({ ...settings(), homeRows: undefined }); note(id, "Home rows reset"); }
      else if (it.id === ACTION_RESET_SETTINGS) { save(resetSettings(settings())); note(id, "All settings reset"); }
      else if (it.id === ACTION_DIAGNOSTICS) openDiagnostics(id);
      else if (it.id === ACTION_WEATHER_LOCATION) {
        sheet = weatherLocationSheet(el, { saved: savedPlace(), pick: (p) => { setSavedPlace(p); render(0, id, true); }, onClose: back(id) });
      }
    });
    return r;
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

  /** "Automatic · Berlin · 21:16": what was found or picked, and its time now. */
  function zoneLabel(): string {
    const now = Date.now(), pick = getStr(settings(), P.TIME_ZONE);
    return zoneValue(pick, deviceZone(), zoneOffset(now, pick), formatTime(new Date(now), getStr(settings(), P.CLOCK), pick));
  }

  function openPicker(it: Extract<Item, { type: "setting" }>, row: string): void {
    const p: Pref = it.pref;
    const s = settings();
    if (p.kind === "langs") { openLanguages(it.title, p, row); return; }
    if (p.kind === "zone") {
      sheet = timeZoneSheet(el, it.title, it.summary ?? null, getStr(s, p), getStr(s, P.CLOCK), (id) => { save(withPref(settings(), p, id)); render(0, row, true); }, back(row));
      return;
    }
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
          h("span", { text: cfg ? (isKindSignedOut(k) ? "Signed out" : cfg.userName || "Connected") : "Not connected" }))));
    }
    body.appendChild(tabs);
    const cfg = servers().filter((s) => s.kind === tab)[0];
    // not connected: the card wraps its short content (Android: a sign-in step's compact card)
    const card = h("div", { class: cfg ? "srv-card srv-card2" : "srv-card srv-card2 compact" });
    if (cfg) connectedCard(card, cfg);
    else emptyCard(card);
    body.appendChild(card);
    body.appendChild(h("div", { class: "srv-lock-note" }, svg("0 0 16 16", "lock", LOCK),
      h("span", { text: "Sign-in tokens stay in this TV app and are only sent to your own servers and plex.tv." })));
    body.appendChild(requestsRow());
    catalog(body, CATALOG.servers);
  }

  /** Requests: the Seerr / Jellyseerr / Overseerr server, or "Not connected" (src/requests/connect.ts). */
  function requestsRow(): HTMLElement {
    const hub = requestsHub(app), c = hub.stored;
    const r = glass("requests", "srv-requests");
    r.append(rowText(REQUESTS_TITLE, c ? connectedLine(c) : REQUESTS_ROW_HINT), valuePill(!c ? "Connect" : hub.signedOut ? REQUESTS_SIGNED_OUT : "Connected", true, true, !c));
    handlers.set(r, () => openRequestsConnect({
      app, el, setSheet: (s) => { sheet = s; },
      back: () => { if (alive && section === "servers") render(0, "requests", true); },
      openRequests: () => app.push(requestsScreen(app)),
    }));
    return r;
  }

  function statusOf(k: ServerKind): [string, "on" | "wait" | "danger" | "off"] {
    // signed out (serverAuth.ts: its sign-in was revoked): before the check's answer, which is a 401
    if (isKindSignedOut(k)) return [SIGNED_OUT_STATUS, "wait"];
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
      h("div", { class: "srv-account-text" }, h("b", { text: cfg.userName || cfg.serverName }), h("span", { text: `${isKindSignedOut(k) ? "Signed out" : "Signed in"} · ${via}` })));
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
    if (activeProfile() !== OWNER) {
      // the sign-in is this person's, the server the owner's: picked again, they sign in again
      const owner = profilesOf(app).list[0];
      card.appendChild(h("div", { class: "srv-note2", text: `${owner ? owner.name : "The first profile"} connects and signs out of servers.` }));
      const who = pillButton(PROFILE_COPY.TITLE, "actions");
      handlers.set(who, () => app.push(whoIsWatchingScreen(app)));
      card.appendChild(h("div", { class: "srv-actions2" }, who));
      return;
    }
    // signed out: the first button signs in to it again (its code / form starts at once)
    const out1 = isKindSignedOut(k);
    const change = pillButton(out1 ? "Sign in again" : "Change server", "actions");
    const outId = "signout";
    const out = pillButton(armed === outId ? "Press again to sign out" : "Sign out", "actions");
    out.setAttribute("data-key", outId);
    handlers.set(change, () => {
      if (out1) app.push(welcomeScreen(app, true, k));
      else if (!app.demo) app.push(welcomeScreen(app, true));
    });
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
    // Jellyfin: approve another device's Quick Connect code as this user (hidden while signed out)
    const approve = cfg.kind === "jellyfin" && !out1 ? pillButton(APPROVE_COPY.action, "actions") : null;
    if (approve) approve.classList.add("srv-approve");
    if (approve && cfg.kind === "jellyfin") {
      handlers.set(approve, () => {
        sheet = quickConnectApproveSheet(el, cfg.userName || null, (code) => approveCode(cfg, code), back("actions"));
      });
    }
    card.appendChild(h("div", { class: "srv-actions2" }, change, approve, out));
  }

  /** "Sign in a device": the demo approves any code without network. */
  function approveCode(cfg: JellyfinLikeConfig, code: string): Promise<ApproveResult> {
    if (app.demo) return new Promise((res) => setTimeout(() => res({ outcome: normalizeApproveCode(code) ? "approved" : "empty" }), 500));
    return approveQuickConnect(cfg.baseUrl, app.identity, cfg.token, code);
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
    handlers.set(go, () => { if (activeProfile() !== OWNER) app.push(whoIsWatchingScreen(app)); else if (!app.demo) app.push(welcomeScreen(app, true)); });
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
    return { kinds, libraries: knownLibraries(homeSources) ?? undefined, requests: requestsHub(app).connected };
  }
  const rowsNow = () => resolveRows(settings().homeRows, rowCtx());
  /** "On now" is listed only while a server has Live TV, the request rows only with a request server (they keep their place and state meanwhile). */
  const offered = (key: string) => (key !== K.ON_NOW || liveActive(app)) && (REQUEST_ROWS.indexOf(key) < 0 || requestsHub(app).connected);
  const listed = (rows: RowSetting[]) => rows.filter((r) => offered(r.key));
  const rowInfoOf = (key: string, kinds: ServerKind[], libs: Library[]) => {
    const info = rowInfo(key, kinds, libs, settings().favoritesOff ?? [], requestsHub(app).name);
    return key === K.UP_NEXT && oneContinueRow(settings()) ? { ...info, source: SHOWN_IN_CONTINUE } : info;
  };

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
    const rows = listed(resolveRows(settings().homeRows, ctx));
    const kinds = ctx.kinds;
    const libs = ctx.libraries ?? [];
    loadHomeExtras();
    const before = flipFirst(scroller);
    rows.forEach((r, i) => {
      const def = rowInfoOf(r.key, kinds, libs);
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
      const now = listed(rowsNow());
      const c = rowCtx();
      const off = now.filter((r) => !r.enabled).map((r) => { const d = rowInfoOf(r.key, c.kinds, c.libraries ?? []); return { id: r.key, label: d.title, sub: d.source }; });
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
    profileRows(scroller);
    flipLast(scroller, before);

    // right column: PREVIEW, the mini Home, the hint, the move keys
    const oneRow = oneContinueRow(settings());
    const shown = rows.filter((r) => r.enabled && !(oneRow && r.key === K.UP_NEXT)).slice(0, 4);
    const preview = h("div", { class: "hp-box" }, h("i", { class: "hp-bar1" }), h("i", { class: "hp-bar2" }));
    for (const r of shown) {
      const d = rowInfoOf(r.key, kinds, libs);
      const accent = r.key === moving;
      preview.append(h("div", { class: `hp-title${accent ? " accent" : ""}`, text: d.title }), tiles(d.landscape, accent));
    }
    const side = h("div", { class: "hp-side" }, h("div", { class: "hp-label", text: "PREVIEW" }), preview,
      BROWSER_BUILD && isMobile()
        ? h("div", { class: "hp-hint" }, "Tap a row to show or hide it. ", h("span", { class: "tri", text: "▲ ▼" }), " move it up or down.")
        : h("div", { class: "hp-hint" }, "Press OK to show or hide a row. Hold OK to pick it up, then move it with ", h("span", { class: "tri", text: "▲ ▼" }), " and press OK to place it."));
    const m = rows.filter((r) => r.key === moving)[0];
    if (m) {
      const d = rowInfoOf(m.key, kinds, libs);
      side.append(h("div", { class: "hp-moving", text: `Moving “${d.title}”` }),
        h("div", { class: "hp-keys" }, keycap("▲▼"), h("span", { text: "move" }), keycap("OK"), h("span", { text: "place" }), keycap("BACK"), h("span", { text: "cancel" })));
    }
    viewport.classList.add("hr-list");
    pel.appendChild(h("div", { class: "hr-cols" }, viewport, side));
  }

  /** Under "Profiles": who is watching, and people who sign in to Jellyfin / Emby by hand (servers hide most users by default). */
  function profileRows(body: HTMLElement): void {
    const people = profilesOf(app);
    const like = people.owners().filter((c): c is JellyfinLikeConfig => c.kind !== "plex");
    if (!people.several && !like.length) return;
    const row = (id: string, title: string, sub: string, end: HTMLElement | null, run: () => void): void => { const r = glass(id); append(r, rowText(title, sub), end); handlers.set(r, run); body.appendChild(r); };
    if (people.several) row("who", PROFILE_COPY.TITLE, "Switch to another person's profile.", valuePill(kidsActive() ? KIDS_COPY.NAME : people.active ? people.active.name : ""), () => app.push(whoIsWatchingScreen(app)));
    else body.appendChild(slab("Profiles"));
    if (like.length) row("who:add", "Add someone", `They sign in to ${like.map((c) => KIND_LABEL[c.kind]).join(" or ")} once, then pick themselves in “Who's watching?”.`, valuePill("Add"), () => {
      const open = (c: JellyfinLikeConfig): void => app.push(profileSignInScreen(app, {
        cfg: c, user: null, onCancel: () => app.pop(),
        onDone: async (s) => { const error = app.demo ? null : await people.add(c.kind as LikeKind, s); if (!error && alive) { while (app.top && app.top.el !== el && app.depth > 1) app.pop(); render(0, "who:add", true); } return error; },
      }));
      if (like.length === 1) { open(like[0]); return; }
      sheet = optionSheet(el, "Add someone", "Which server do they use?", like.map((c) => ({ id: c.kind, label: KIND_LABEL[c.kind], sub: c.serverName })), [], (id) => { const c = like.filter((x) => x.kind === id)[0]; setTimeout(() => open(c), 0); }, back("who:add"));
    });
    const kept = people.list.filter((p) => people.signedInHere(p));
    if (kept.length) row("who:remove", "Remove someone", "Deletes their sign-in and what was saved for them on this device.", valuePill("Choose"), () => {
      sheet = optionSheet(el, "Remove someone", "Nothing changes on the servers.", kept.map((p) => ({ id: p.id, label: p.name, sub: usersOf(p).map((u) => KIND_LABEL[u.kind]).join(" · ") })), [], (id) => {
        const p = people.find(id);
        if (p) void people.remove(p).then((error) => { if (!alive) return; render(0, "who:remove", true); if (error) setTimeout(() => openInfo("Remove someone", error, [], "who:remove"), 0); });
      }, back("who:remove"));
    });
  }

  /** FLIP, first half: where the rows were (settingsRowsEditor.flipLast slides them from there). */
  function flipFirst(scroller: HTMLElement): Record<string, number> {
    const out: Record<string, number> = {};
    const old = page && page.el !== scroller ? pane.querySelector(".sec-home .set-scroller") : null;
    if (old) Array.prototype.forEach.call(old.querySelectorAll(".home-row[data-key]"), (n: HTMLElement) => { out[n.getAttribute("data-key") ?? ""] = n.offsetTop; });
    return out;
  }
  // ── Kids (kidsState.ts; every change asks for the PIN once it is set up) ─────────────────
  function kidsPane(body: HTMLElement): void {
    const cfg = kidsConfig();
    const f = cfg ? cfg.filter : kidsDraft;
    const row = (id: string, title: string, sub: string | null, end: HTMLElement | null, run: () => void): void => {
      const r = glass(id);
      append(r, rowText(title, sub), end);
      handlers.set(r, run);
      body.appendChild(r);
    };
    const again = (id: string) => { if (section === "kids") render(0, id, true); };
    /** [run] at once before Kids is set up or while the PIN given earlier counts, else after the PIN. */
    const guarded = (run: () => void): void => {
      if (!kidsConfig() || kidsSettingsOpen()) { run(); return; }
      app.push(kidsPinScreen(app, { choose: false, onPin: () => { openKidsSettings(); app.pop(); run(); } }));
    };
    const set = (next: KidsFilter, id: string): void => { if (kidsConfig()) setKidsFilter(next); else kidsDraft = next; again(id); };
    row("kids:on", KIDS_COPY.TOGGLE, KIDS_COPY.TOGGLE_SUMMARY, toggle(!!cfg), () => {
      if (kidsConfig()) { guarded(() => { turnOffKids(app); again("kids:on"); }); return; }
      const no = profilesOf(app).noKids();
      if (no) { openInfo(KIDS_COPY.TOGGLE, no, [], "kids:on"); return; }
      app.push(kidsPinScreen(app, { choose: true, onPin: async (pin) => { await setUpKids(kidsDraft, pin); if (alive) app.pop(); } }));
    });
    row("kids:age", KIDS_COPY.AGE, KIDS_COPY.AGE_SUMMARY, valuePill(ageLabel(f.maxAge)), () => guarded(() => {
      sheet = optionSheet(el, KIDS_COPY.AGE, KIDS_COPY.AGE_SUMMARY, KIDS_AGES.map((a) => ({ id: String(a), label: ageLabel(a) })), [String(f.maxAge)],
        (id) => set({ ...f, maxAge: Number(id) }, "kids:age"), back("kids:age"));
    }));
    row("kids:unrated", KIDS_COPY.UNRATED, KIDS_COPY.UNRATED_SUMMARY, toggle(f.showUnrated), () => guarded(() => set({ ...f, showUnrated: !f.showUnrated }, "kids:unrated")));
    if (cfg) {
      row("kids:pin", KIDS_COPY.CHANGE_PIN, null, valuePill("Change"), () => guarded(() => {
        app.push(kidsPinScreen(app, { choose: true, onPin: async (pin) => { await changeKidsPin(pin); if (alive) app.pop(); } }));
      }));
      if (!kidsActive()) row("kids:switch", KIDS_COPY.SWITCH, KIDS_COPY.SWITCH_SUMMARY, null, () => { const error = switchKids(app, true); if (error) openInfo(KIDS_COPY.SWITCH, error, [], "kids:switch"); });
    }
    body.appendChild(h("div", { class: "kids-honest", text: KIDS_COPY.HONEST }));
  }

  // ── About ───────────────────────────────────────────────────────────────────────────────
  function aboutPane(body: HTMLElement): void {
    const up = glass("about:update");
    // (the update card may have asked already: what it found is there at once)
    const known = !BROWSER_BUILD && updateState.kind === "idle" && !app.demo ? readFound(VERSION) : null;
    if (known) updateState = { kind: "available", release: known };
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
    if (!app.demo && r.kind !== "failed") keepFound(r.kind === "available" ? r.release : null);
    // a quiet check only speaks up when there is something new
    if (userInitiated || r.kind === "available") updateState = r;
    refreshAbout();
  }
  function refreshAbout(): void {
    if (alive && section === "about" && page) render(0, focus.element && page.el.contains(focus.element) ? focus.element.getAttribute("data-row") : null, true);
  }

  /** Diagnostics: the servers are checked first (a second or so), then the sheet opens. */
  function openDiagnostics(row: string): void {
    const pending = servers().filter((c) => !health[c.kind]).map((c) => runHealth(c));
    void Promise.all(pending).then(() => { if (!sheet) openInfo("Diagnostics", "This TV and your servers, as LumenPlay sees them.", diagnosticsLines(servers(), health, settings()), row); });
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
      const next = moveShownRow(cur, moving, a === "up" ? -1 : 1, offered);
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
    kidsGuarded: true,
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
      clearInterval(zoneTimer);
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
          const cur = rowsNow();
          const next = key && !moving ? moveShownRow(cur, key, mv.getAttribute("data-mv") === "up" ? -1 : 1, offered) : null;
          if (key && next && next !== cur) { save({ ...settings(), homeRows: next }); render(0, `hr:${key}`, true); }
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

