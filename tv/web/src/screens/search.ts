/**
 * Search, as on Android (search/SearchScreen.kt, Keyboard.kt, PeopleRail.kt, SearchViewModel.kt)
 * on the same 960×540 dp layout ×2: the query line and LumenTV's 6 × 6 on-screen keyboard on the
 * left (+ space · ⌫ · clear, the TV's own keyboard, recent searches), results on the right as
 * Home-style rows — Movies / Shows / Episodes / People across every server, merged. Typing is
 * debounced; focus never jumps while results update. A person opens their page (screens/person.ts).
 * The remote's number keys and a computer keyboard type too.
 *
 * Browser build (desktop + phones): no on-screen keyboard — a full-width search field (a real
 * <input>) right under the top nav, recent searches as chips under it while it's empty, and the
 * results across the whole width below. The webOS / Tizen packages keep the keyboard layout.
 */
import { kidsActive } from "../kidsState";
import { EDGE, stageW } from "../ui/stage";
import { requestsHub } from "../requests/hub";
import { NOT_IN_YOUR_LIBRARY, notOwned } from "../requests/rules";
import { serverMarks } from "../serverMarks";
import { favoritesActive } from "../favoritesStore";
import { PlexApi } from "../api/plex";
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { artUrl } from "../artUrl";
import { demoSearchSources } from "../demoBrowse";
import { clearOfBar } from "../mobile/grid";
import { isMobile } from "../mobile/kit";
import type { MediaItem, ServerKind } from "../model";
import type { Action } from "../platform";
import { cardLook } from "../prefs";
import {
  addRecent, emptyGroups, isEmpty, MAX_LEN, MIN_LEN, searchAll, serverLabel,
  type PersonRef, type PersonResult, type SearchGroups, type SearchSource,
} from "../search";
import { Ambient, DEFAULT_AMBIENT, headerLogo, headerStatus, topNav } from "../ui/chrome";
import { clear, h, serverGlyph, revealArt } from "../ui/dom";
import { openCardMenu, type CardMenu } from "../ui/cardMenu";
import { Focus } from "../ui/focus";
import { holdOk } from "../ui/hold";
import { scrolledBy, webPointer } from "../ui/pointer";
import { horizontal, wheelMove } from "../ui/wheel";
import { detailsScreen } from "./details";
import { demoReady, demoUsers } from "../demoHome";
import { dominantColor } from "./ambientColor";
import { card, cardArt, cardScale, placeInOrder } from "./cards";
import { personScreen } from "./person";
import { openPage, personPageKey } from "../pageChain";
import { playItem } from "./playItem";
import { openTab } from "./tabs";
import { liveActive } from "../live/store";
import { makeActs } from "../music/acts";
import type { MusicItem, Track } from "../music/model";
import { songRow } from "../music/page";
import { artSrc, entry } from "../music/parts";
import { musicFound, searchMusic } from "../music/search";
import { music, musicActive } from "../music/store";
import { profileKey } from "../profileScope";
import { onLibraryChanged, onServersChanged, serversEpoch } from "../libraryEvents";
import { hideDeleted } from "../mediaDelete";

/** Results area: x = 282 dp, top = 52 dp, rows anchored 14 dp inside it. */
const RESULTS_W = 1920 - 564;
const ROW_ANCHOR = 28;
/** People rows (and the fallback) are 156 dp apart. */
const PEOPLE_PITCH = 312;
const KB_COLS = 6;
const KB_CHARS = "abcdefghijklmnopqrstuvwxyz1234567890".split("");
const MAX_RECENT = 4;
const DEBOUNCE_MS = 300;
const RECENT_KEY = "lumenplay.search.recent.v1";
const TYPABLE = /^[a-z0-9 '\-:&.!?]$/i;
/** A physical key's character that types into the query: ASCII letters / digits / a little punctuation, or any non-ASCII character (é, ß, ñ, ü, 日本…). */
export const typable = (ch: string): boolean => ch.length === 1 && (TYPABLE.test(ch) || ch.charCodeAt(0) >= 0xa0);
/** Key ids: "c<n>" characters, "r<n>" recent searches, else space / del / clear / ime. */
const isChar = (id: string) => /^c\d+$/.test(id);
const isRecent = (id: string) => /^r\d+$/.test(id);

/** Where a heading + carousel row's cards start (heading 17 dp + 13 dp gap + the zoom's 5 %), px. */
const railCardTop = (cardH: number) => 60 + cardH * 0.05;
const railRowPitch = (cardH: number) => railCardTop(cardH) + cardH + 36;

interface ResultRow { key: string; title: string; subtitle: string; items?: MediaItem[]; people?: PersonResult[]; land?: boolean; /** Artists, albums or playlists. */ music?: MusicItem[]; songs?: Track[] }
/** Songs stand under each other, so many to a column; the columns go sideways. */
const SONGS_HIGH = 4;
const SONG_H = 68;
const SONG_PITCH = 72;
/** Music tiles: a cover (artists: a round one) over its name. */
const COVER_W = 196;
const FACE_W = 160;
const MUSIC_TOP = 54;

// the query and results survive tab switches (Android restores the Search tab's state); results
// from another set of servers ([serversEpoch]: a sign-in / out, a server shown / hidden / offline)
// aren't shown again — the query is searched anew
let saved: { query: string; results: SearchGroups; epoch: number } | null = null;
const resultCache: Array<[string, SearchGroups]> = [];
onLibraryChanged(() => { resultCache.length = 0; }); // a title was re-matched: search again
onServersChanged(() => { resultCache.length = 0; });

function cacheGet(q: string): SearchGroups | undefined {
  for (let i = 0; i < resultCache.length; i++) if (resultCache[i][0] === q) { const e = resultCache.splice(i, 1)[0]; resultCache.push(e); return e[1]; }
  return undefined;
}
function cachePut(q: string, g: SearchGroups): void {
  resultCache.push([q, g]);
  while (resultCache.length > 24) resultCache.shift();
}

/** Demo mode keeps its recent searches for the tab's session only (never the real list). */
function recentStorage(app: App): Storage { return app.demo ? sessionStorage : localStorage; }
/** What the grown-ups searched for is not offered in Kids (nor the other way round). */
const recentKey = (): string => profileKey(RECENT_KEY + (kidsActive() ? ".kids" : ""));
function readRecent(app: App): string[] {
  try { const v = JSON.parse(recentStorage(app).getItem(recentKey()) ?? "[]"); return Array.isArray(v) ? v.filter((x) => typeof x === "string").slice(0, 8) : []; } catch { return []; }
}
function writeRecent(app: App, list: string[]): void {
  try { recentStorage(app).setItem(recentKey(), JSON.stringify(list)); } catch { /* storage off */ }
}

/** The signed-in servers (or the demo ones) as search sources. */
function sourcesFor(app: App): SearchSource[] {
  if (app.demo) return demoSearchSources();
  return app.apis().map((a) => ({
    search: (q: string, limit: number) => a.search(q, limit),
    personTitles: (ref: PersonRef) => (a instanceof PlexApi ? a.personTitles(ref) : a.personTitles(ref)),
    owns: (ref: PersonRef) => ref.kind === a.kind && ref.serverId === (a instanceof PlexApi ? a.cfg.machineId : a.cfg.serverId),
  }));
}

// ── icons (Keyboard.drawKeyIcon, 24-unit grid, 2.2 stroke) ─────────────────────────────────
const ICON: Record<string, string> = {
  space: '<path d="M4 11V16H20V11"/>',
  del: '<path d="M8.5 5H21V19H8.5L2.5 12Z"/><path d="M11.5 9L17.5 15M17.5 9L11.5 15"/>',
  keyboard: '<rect x="2.5" y="5.5" width="19" height="13" rx="2.5"/><circle cx="7" cy="10" r="1.1" class="dot"/><circle cx="12" cy="10" r="1.1" class="dot"/><circle cx="17" cy="10" r="1.1" class="dot"/><path d="M8 14.5H16"/>',
  clock: '<circle cx="12" cy="12" r="8.5"/><path d="M12 7.5V12L15 14"/>',
  search: '<circle cx="10.5" cy="10.5" r="6.5"/><path d="M15.5 15.5L20 20"/>',
  close: '<path d="M7 7L17 17M17 7L7 17"/>',
};
function keyIcon(name: string, cls = "skey-icon"): SVGSVGElement {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("class", cls);
  svg.innerHTML = ICON[name];
  return svg;
}

export function searchScreen(app: App): Screen {
  /** Browser build: the full-width field instead of the on-screen keyboard (see the header). */
  const full = BROWSER_BUILD;
  /** Desktop browser (the scaled 1920×1080 stage): the field is the arrow-key / typing home. */
  const desk = () => full && !isMobile();
  const resultsW = () => (full ? stageW() : RESULTS_W);
  const scale = cardScale(app);
  const sources = sourcesFor(app);
  const ambient = new Ambient(DEFAULT_AMBIENT);
  const nav = topNav("search", favoritesActive(app), liveActive(app), musicActive(app));
  const status = headerStatus(app.demo ? demoUsers() : app.store.servers());

  // ── left panel: query line, keyboard, recents ─────────────────────────────────────────
  const qText = h("span", { class: "squery-text" });
  const caret = h("i", { class: "squery-caret" });
  const input = h("input", { class: "squery-input", type: "text", autocomplete: "off", autocapitalize: "off", spellcheck: "false" }) as HTMLInputElement;
  const qBox = h("div", { class: "squery-box" }, qText, caret, input);
  const qLine = h("div", { class: "squery-line" });
  const query = h("div", { class: "squery" }, qBox, qLine);
  const kb = h("div", { class: "skb" });
  const recentBox = h("div", { class: "srecent" });

  // ── results ───────────────────────────────────────────────────────────────────────────
  const resInner = h("div", { class: "sres-inner" });
  const hint = h("div", { class: "shint" });
  const skel = h("div", { class: "sskel" });
  const results = h("div", { class: "sresults" }, skel, resInner, hint);
  const el = h("div", { class: full ? "screen search sfull" : "screen search" }, ambient.el, headerLogo(), nav.el, status.el, query, kb, results);
  // mobile mode (browser build): the field is a real search input (the phone's keyboard); the
  // on-screen keyboard is hidden (styles/mobile/browse.css)
  let pageY = 0;
  if (BROWSER_BUILD) {
    input.setAttribute("enterkeyhint", "search");
    input.setAttribute("placeholder", `${isMobile() ? "Movies" : "Search movies"}, shows, people${musicActive(app) ? ", music" : ""}`);
    if (isMobile()) input.type = "search";
    input.addEventListener("focus", () => {
      imeActive = true;
      el.classList.add("ime");
      // desktop: a click into the field (or Tab) makes the field the focused element too
      if (!isMobile() && focus.element !== qBox) focus.set(qBox);
    });
    el.addEventListener("scroll", () => {
      if (!el.isConnected) return;
      pageY = el.scrollTop;
      el.classList.toggle("m-stuck", pageY > 2); // phones: the field gets its band while results pass under it
    }, { passive: true });
  }

  const keys = new Map<string, HTMLElement>();
  const keyOf = new Map<HTMLElement, string>();
  let lastKb = full ? "field" : "c0";

  // state (SearchUiState)
  const stale = !!saved && saved.epoch !== serversEpoch(); // searched on other servers: again
  let q = saved && !stale ? saved.query : "";
  let groups: SearchGroups = saved && !stale ? saved.results : emptyGroups();
  const again = saved && stale ? saved.query : "";
  let searching = false;
  // "Not in your library" (src/requests/): asked on its own, so a slow request server never holds up the library results
  const requests = requestsHub(app);
  let wanted: { query: string; items: MediaItem[] } = { query: "", items: [] };
  let wantedSeq = 0;
  let musicSeq = 0;
  let recent = readRecent(app);
  let imeActive = false;
  let alive = true;
  let timer: ReturnType<typeof setTimeout> | undefined;
  let seq = 0;
  let leavingForTab = false;

  // result rows
  interface RowView { row: ResultRow; el: HTMLElement; track: HTMLElement; tiles: HTMLElement[]; widths: number[]; gap: number; start: number; top: number; index: number; scrollX: number }
  let rows: ResultRow[] = [];
  let views: RowView[] = [];
  let activeKey: string | null = null;
  /** Browser build: the results' wheel scroll offset (null = resting on the active row). */
  let resY: number | null = null;
  const rowMemory: Record<string, number> = {};
  const tileOf = new Map<HTMLElement, { view: RowView; i: number }>();

  const focus = new Focus(el, (f, fromPointer) => onFocus(f, fromPointer));

  // ── keyboard (SearchKeyboard: 6 × 6 keys, [space · ⌫ · clear], [system keyboard]) ─────
  function key(id: string, row: string, width: number, label: string | null, icon?: string, small = false): HTMLElement {
    const k = h("div", { class: `skey${small ? " small" : ""}`, "data-row": row, style: `width:${width}px` });
    if (icon) k.appendChild(keyIcon(icon));
    if (label) k.appendChild(h("span", { text: label }));
    keys.set(id, k);
    keyOf.set(k, id);
    return k;
  }
  // the full-width field (browser build): [search icon · input · ×]; the box itself takes the
  // arrow-key focus, OK / Enter (or a click) puts the caret in the input
  const clearBtn = h("div", { class: "sclear", "data-row": "sq", title: "Clear" }, keyIcon("close", "sclear-icon"));
  if (full) {
    qBox.insertBefore(keyIcon("search", "sfield-icon"), qBox.firstChild);
    qBox.appendChild(clearBtn);
    qBox.setAttribute("data-row", "sq");
    keys.set("field", qBox); keyOf.set(qBox, "field");
    keys.set("clear", clearBtn); keyOf.set(clearBtn, "clear");
  } else {
    for (let r = 0; r < KB_CHARS.length / KB_COLS; r++) {
      const line = h("div", { class: "skb-row" });
      for (let c = 0; c < KB_COLS; c++) { const i = r * KB_COLS + c; line.appendChild(key(`c${i}`, `k${r}`, 72, KB_CHARS[i])); }
      kb.appendChild(line);
    }
    kb.appendChild(h("div", { class: "skb-row actions" }, key("space", "ka", 196, "space", "space", true), key("del", "ka", 136, null, "del"), key("clear", "ka", 136, "clear", undefined, true)));
    // no speech recogniser in the TVs' web runtimes: the TV's own keyboard (with its mic) instead of "voice"
    kb.appendChild(h("div", { class: "skb-row" }, key("ime", "kb", 492, "system keyboard", "keyboard", true)));
  }
  // TV: the recent searches are a chip row right under the query line, above the keys (Android
  // SearchScreen's RecentChip row); the browser build keeps them under its full-width field
  if (full) kb.appendChild(recentBox); else kb.insertBefore(recentBox, kb.firstChild);
  /** Up from the keys' top row returns to the chip focused last; Down from a chip to that column. */
  let lastRecent = 0;
  let lastTopCol = 0;

  function renderRecent(): void {
    for (const id of Array.from(keys.keys())) if (isRecent(id)) { const k = keys.get(id); if (k) keyOf.delete(k); keys.delete(id); }
    clear(recentBox);
    if (full) el.classList.toggle("srecent-on", recent.length > 0);
    const list = recent.slice(0, MAX_RECENT);
    if (!list.length) return;
    if (full) recentBox.appendChild(h("div", { class: "srecent-label", text: "RECENT" }));
    list.forEach((text, i) => {
      // chips in one line (one focus row, left / right between them); phones: a list
      const r = h("div", { class: "srecent-row", "data-row": "rc" }, keyIcon("clock", "srecent-icon"), h("span", { text }));
      keys.set(`r${i}`, r);
      keyOf.set(r, `r${i}`);
      recentBox.appendChild(r);
    });
  }

  function focusKb(id: string = lastKb): void {
    // mobile mode: the on-screen keys are hidden — the recent searches, the results or the tab
    if (BROWSER_BUILD && isMobile() && !(isRecent(id) && !q)) {
      if (recent.length && !q) id = "r0";
      else { if (views.length) toResults(); else focusNav(); return; }
    }
    // the × shows only with a query, the recent chips only without one
    if (full && ((id === "clear" && !q) || (isRecent(id) && q))) id = "field";
    const k = keys.get(id) ?? keys.get(full ? "field" : "c0");
    if (k) focus.set(k);
    if (k && !full && isRecent(id)) {
      lastRecent = Number(id.slice(1));
      // the chip row scrolls sideways (overflow hidden) to keep the focused chip whole
      const l = k.offsetLeft, r = l + k.offsetWidth, w = recentBox.clientWidth;
      if (l < recentBox.scrollLeft) recentBox.scrollLeft = l;
      else if (r > recentBox.scrollLeft + w) recentBox.scrollLeft = r - w;
    }
  }

  /** Desktop browser: Down from the field — the recent chips (empty query) or the results. */
  function belowField(): void {
    if (!q && recent.length) focusKb("r0");
    else toResults();
  }

  /** Arrow-key moves around the full-width field (desktop browser): field · × · recent chips. */
  function moveField(from: string, a: Action): void {
    const nRecent = Math.min(recent.length, MAX_RECENT);
    if (a === "up") { if (isRecent(from)) focusKb("field"); else focusNav(); return; }
    if (a === "down") { if (!isRecent(from)) belowField(); else toResults(); return; }
    if (from === "field") { if (a === "right" && q) focusKb("clear"); return; }
    if (from === "clear") { if (a === "left") focusKb("field"); return; }
    if (isRecent(from)) {
      const i = Number(from.slice(1));
      if (a === "left" && i > 0) focusKb(`r${i - 1}`);
      if (a === "right" && i < nRecent - 1) focusKb(`r${i + 1}`);
    }
  }

  /** D-pad moves on the left panel (moveKb: by hand, never escapes into results / nav by accident). */
  function moveKb(from: string, a: Action): void {
    if (desk()) { moveField(from, a); return; }
    const up = a === "up", down = a === "down", left = a === "left";
    const nRecent = Math.min(recent.length, MAX_RECENT);
    let target: string | null = null;
    if (isChar(from)) {
      const i = Number(from.slice(1)), r = Math.floor(i / KB_COLS), c = i % KB_COLS, lastRow = Math.floor((KB_CHARS.length - 1) / KB_COLS);
      if (up) {
        if (r > 0) target = `c${i - KB_COLS}`;
        else if (nRecent && !(BROWSER_BUILD && isMobile())) { lastTopCol = c; target = `r${Math.min(lastRecent, nRecent - 1)}`; }
        else { focusNav(); return; }
      }
      else if (down) target = r < lastRow ? `c${i + KB_COLS}` : c <= 1 ? "space" : c <= 3 ? "del" : "clear";
      else if (left) target = c === 0 ? null : `c${i - 1}`;
      else { if (c === KB_COLS - 1) { toResults(); return; } target = `c${i + 1}`; }
    } else if (from === "space") target = up ? "c30" : down ? "ime" : left ? null : "del";
    else if (from === "del") target = up ? "c32" : down ? "ime" : left ? "space" : "clear";
    else if (from === "clear") { if (!up && !down && !left) { toResults(); return; } target = up ? "c34" : down ? "ime" : "del"; }
    else if (from === "ime") {
      if (!up && !down && !left) { toResults(); return; }
      target = up ? "clear" : null;
    } else if (isRecent(from)) {
      const i = Number(from.slice(1));
      // the chip row above the keys — Left / Right along it, Down into the keys (phones: their
      // keys are hidden → the results)
      if (up) { focusNav(); return; }
      if (down) { if (BROWSER_BUILD && isMobile()) { toResults(); return; } target = `c${lastTopCol}`; }
      else if (left) target = i > 0 ? `r${i - 1}` : null;
      else { if (i < nRecent - 1) target = `r${i + 1}`; else { toResults(); return; } }
    }
    if (target) focusKb(target);
  }

  function pressKey(id: string, repeat: boolean): void {
    // OK fires once per press; holding ⌫ clears (Android: hold ≥ 450 ms)
    if (repeat) { if (id === "del" && q) setQuery(""); return; }
    if (full) {
      if (id === "field") startIme();
      else if (id === "clear") { setQuery(""); if (desk()) startIme(); }
      else if (isRecent(id)) { setQuery(recent[Number(id.slice(1))] ?? q); if (desk()) focusKb("field"); }
      return;
    }
    if (isChar(id)) setQuery(q + KB_CHARS[Number(id.slice(1))]);
    else if (id === "space") { if (q && q.charAt(q.length - 1) !== " ") setQuery(q + " "); }
    else if (id === "del") setQuery(q.slice(0, -1));
    else if (id === "clear") setQuery("");
    else if (id === "ime") startIme();
    else if (isRecent(id)) setQuery(recent[Number(id.slice(1))] ?? q);
  }

  // ── the TV's own keyboard (IME mode: the query line becomes a real text field) ────────
  function startIme(): void {
    imeActive = true;
    el.classList.add("ime");
    input.value = q;
    if (desk()) focus.set(qBox);
    input.focus();
  }
  /** Leave the text field; [then] = where the focus goes (default: the key / field it came from). */
  function endIme(then?: () => void): void {
    if (!imeActive) return;
    imeActive = false;
    el.classList.remove("ime");
    if (document.activeElement === input) input.blur();
    if (then) then(); else focusKb(full ? "field" : "ime");
  }
  input.addEventListener("input", () => setQuery(input.value));
  input.addEventListener("keydown", (e) => {
    if (e.keyCode !== 13) return;
    e.preventDefault();
    // mobile: Search on the phone's keyboard puts it away and keeps the query as a recent search
    if (BROWSER_BUILD && isMobile()) { input.blur(); commitRecent(); return; }
    // desktop browser: Enter = into the results (or the recent chips); nothing there → stay typing
    if (full) { if (views.length || (!q && recent.length)) endIme(belowField); return; }
    endIme();
  });
  input.addEventListener("blur", () => { if (imeActive) { imeActive = false; el.classList.remove("ime"); } });

  // ── query + search (SearchViewModel) ──────────────────────────────────────────────────
  function renderQuery(): void {
    qText.textContent = q || "Search";
    qText.classList.toggle("empty", !q);
    if ((imeActive || full) && input.value !== q) input.value = q; // browser: the field is always shown
    if (BROWSER_BUILD) el.classList.toggle("m-hasq", !!q);
    // TV: the chips stay (still reachable, the keys never jump) but dim once something is typed
    recentBox.classList.toggle("dim", !!q);
    if (full) clearBtn.classList.toggle("on", !!q);
  }

  function setQuery(raw: string): void {
    const nq = raw.slice(0, MAX_LEN);
    if (nq === q) return;
    q = nq;
    renderQuery();
    const norm = q.trim();
    if (timer) clearTimeout(timer);
    if (norm.length < MIN_LEN) { seq++; wantedSeq++; musicSeq++; searching = false; groups = emptyGroups(norm); refresh(); return; }
    searchRequests(norm);
    searchSongs(norm);
    const hit = cacheGet(norm.toLowerCase());
    if (hit) { seq++; searching = false; groups = hit; refresh(); return; }
    searching = true;
    refresh();
    const mine = ++seq;
    timer = setTimeout(() => {
      void searchAll(sources, norm).then((g) => {
        if (!alive || mine !== seq) return;
        if (!g.failed) cachePut(norm.toLowerCase(), g);
        if (q.trim() === norm) { groups = g; searching = false; refresh(); }
      });
    }, DEBOUNCE_MS);
  }

  /** The request server's titles for [norm], after the same pause as the library search. */
  function searchRequests(norm: string): void {
    const mine = ++wantedSeq;
    if (!requests.connected || wanted.query === norm) return;
    setTimeout(() => {
      if (!alive || mine !== wantedSeq) return;
      void requests.search(norm).then((items) => items, () => [] as MediaItem[]).then((items) => {
        if (!alive || mine !== wantedSeq) return;
        wanted = { query: norm, items };
        if (!searching) refresh();
      });
    }, DEBOUNCE_MS);
  }
  /** Music for [norm], after the same pause and on its own: the films never wait for it. */
  function searchSongs(norm: string): void {
    const mine = ++musicSeq;
    if (!musicActive(app) || musicFound(app, norm)) return;
    setTimeout(() => {
      if (!alive || mine !== musicSeq) return;
      void searchMusic(app, norm).then(() => { if (alive && mine === musicSeq && !searching) refresh(); }, () => undefined);
    }, DEBOUNCE_MS);
  }
  const offMusic = music(app).listen(() => { if (alive && q.trim().length >= MIN_LEN) { searchSongs(q.trim()); refresh(); } });
  /** Its row: nothing until the library results are in (they say what is owned already). */
  function notOwnedNow(): MediaItem[] {
    if (!requests.connected || searching || wanted.query !== groups.query) return NONE_WANTED;
    const owned = groups.movies.concat(groups.shows);
    if (shownWanted.from !== wanted.items || shownWanted.owned !== groups) shownWanted = { from: wanted.items, owned: groups, items: notOwned(wanted.items, owned) };
    return shownWanted.items;
  }
  const NONE_WANTED: MediaItem[] = [];
  let shownWanted: { from: MediaItem[]; owned: SearchGroups | null; items: MediaItem[] } = { from: [], owned: null, items: [] };

  function commitRecent(): void {
    const t = q.trim();
    if (t.length < MIN_LEN) return;
    recent = addRecent(recent, t);
    writeRecent(app, recent);
    const f = focus.element;
    renderRecent();
    if (f) focus.set(f);
  }

  /** A person in the People row: their page (who they are + their titles on every server). */
  function openPerson(p: PersonResult): void {
    commitRecent();
    const ref = p.refs[0];
    openPage(app, [personPageKey(ref)], () => personScreen(app, ref, scale));
  }

  // ── rows (buildRows) ──────────────────────────────────────────────────────────────────
  function buildRows(): ResultRow[] {
    const g = groups;
    if (!g.query) return [];
    // one server connected: the rows' subtitles don't name it
    const named = serverMarks();
    const servers = (items: MediaItem[]) => named ? serverLabel(([] as ServerKind[]).concat(...items.map((t) => (t.versions ?? [t]).map((v) => v.kind)))) : "";
    const k = g.query.toLowerCase();
    const out: Array<ResultRow | null> = [
      g.movies.length ? { key: `q:${k}:movies`, title: "Movies", subtitle: servers(g.movies), items: g.movies } : null,
      g.shows.length ? { key: `q:${k}:shows`, title: "Shows", subtitle: servers(g.shows), items: g.shows } : null,
      g.episodes.length ? { key: `q:${k}:episodes`, title: "Episodes", subtitle: servers(g.episodes), items: g.episodes, land: true } : null,
      g.people.length ? { key: `q:${k}:people`, title: "People", subtitle: named ? serverLabel(([] as ServerKind[]).concat(...g.people.map((p) => p.refs.map((r) => r.kind)))) : "", people: g.people } : null,
    ];
    const w = notOwnedNow();
    if (w.length) out.push({ key: `q:${k}:requests`, title: NOT_IN_YOUR_LIBRARY, subtitle: "Can be requested", items: w });
    // music last, whenever it comes: what is above it stays where it is
    const m = musicFound(app, g.query);
    if (m) {
      if (m.artists.length) out.push({ key: `q:${k}:artists`, title: "Artists", subtitle: "", music: m.artists });
      if (m.albums.length) out.push({ key: `q:${k}:albums`, title: "Albums", subtitle: "", music: m.albums });
      if (m.songs.length) out.push({ key: `q:${k}:songs`, title: "Songs", subtitle: "", songs: m.songs });
      if (m.playlists.length) out.push({ key: `q:${k}:playlists`, title: "Playlists", subtitle: "", music: m.playlists });
    }
    // Display → Card artwork = Landscape: the Movies / Shows rows too (Android SearchScreen titleStyle)
    const land = cardLook().landscape;
    return visible(out.filter((x): x is ResultRow => !!x)).map((r) => (land && r.items && !r.land ? { ...r, land: true } : r));
  }
  /** Rows without what was deleted this session (Delete…); a row left empty goes. */
  function visible(rows: ResultRow[]): ResultRow[] {
    return rows.map((r) => (r.items ? { ...r, items: hideDeleted(r.items) } : r)).filter((r) => !r.items || r.items.length > 0);
  }

  function pending(): boolean {
    const t = q.trim();
    return t.length >= MIN_LEN && (searching || groups.query !== t);
  }

  const contents = (r: ResultRow): unknown => r.items ?? r.people ?? r.music ?? r.songs;
  const rowSame = (a: ResultRow, b: ResultRow): boolean => a.key === b.key && !a.land === !b.land && contents(a) === contents(b);
  function rowsSame(a: ResultRow[], b: ResultRow[]): boolean {
    return a.length === b.length && a.every((r, i) => rowSame(r, b[i]));
  }

  /** Re-draw the results for the current state (only when the rows really changed). */
  function refresh(): void {
    const next = buildRows();
    if (!rowsSame(rows, next)) {
      const hadFocus = resultsHaveFocus();
      rows = next;
      renderRows();
      if (!rows.some((r) => r.key === activeKey) && !hadFocus) { activeKey = rows.length ? rows[0].key : null; scrollRows(false); }
      if (hadFocus && !resultsHaveFocus()) {
        // the focused result disappeared (new query): back to the keyboard
        if (!imeActive) focusKb();
      }
    }
    renderHint();
    updateLit();
  }

  function cardH(land: boolean): number { return (land ? 228 : 250) * scale; }
  function rowPitch(r: ResultRow): number { if (r.songs) return MUSIC_TOP + Math.min(SONGS_HIGH, r.songs.length) * SONG_PITCH + 40;
    if (r.music) return r.music[0].type === "artist" ? MUSIC_TOP + FACE_W + 84 : MUSIC_TOP + COVER_W + 108;
    return r.people ? PEOPLE_PITCH : railRowPitch(cardH(!!r.land)); }

  function renderRows(): void {
    // a row that stays keeps its cards: later answers only add to what is there
    const old = views;
    tileOf.clear();
    views = [];
    let y = 0;
    for (const row of rows) {
      const kept = old.filter((v) => rowSame(v.row, row))[0];
      if (kept) {
        kept.row = row; kept.top = y;
        kept.el.style.top = `${ROW_ANCHOR + y}px`;
        kept.tiles.forEach((t, i) => tileOf.set(t, { view: kept, i }));
        views.push(kept);
        y += rowPitch(row);
        continue;
      }
      const head = h("div", { class: "row-head" }, h("b", { text: row.title }), row.subtitle ? h("span", { text: row.subtitle }) : null);
      const rowEl = h("div", { class: "row srow active", style: `top:${ROW_ANCHOR + y}px;height:${rowPitch(row).toFixed(1)}px` }, head);
      let track: HTMLElement;
      const tiles: HTMLElement[] = [];
      const widths: number[] = [];
      if (row.people) {
        track = h("div", { class: "ptrack" });
        row.people.forEach((p, i) => { const t = personTile(p, row.key, i); tiles.push(t); widths.push(176); track.appendChild(t); });
      } else if (row.music) {
        const round = row.music[0].type === "artist", w = round ? FACE_W : COVER_W;
        track = h("div", { class: "track s-covers", style: `top:${MUSIC_TOP}px;height:${rowPitch(row) - MUSIC_TOP}px` });
        row.music.forEach((m, i) => { const t = kit.item(m, `res-${row.key}`, { delay: entry(i) }); t.style.width = `${w}px`; tiles.push(t); widths.push(w); track.appendChild(t); });
      } else if (row.songs) {
        const list = row.songs, w = Math.min(720, Math.floor((resultsW() - EDGE * 2 - 24) / 2));
        track = h("div", { class: "track s-songs", style: `top:${MUSIC_TOP}px` });
        list.forEach((s, i) => {
          if (i % SONGS_HIGH === 0) { track.appendChild(h("div", { class: "s-col pc-enter", style: `width:${w}px;animation-delay:${entry(i / SONGS_HIGH)}ms` })); widths.push(w); }
          const t = songRow(kit, app, s, { row: `res-${row.key}`, n: String(i + 1), art: true, play: () => { commitRecent(); music(app).player.play(list, i, false); } });
          t.style.height = `${SONG_H}px`;
          tiles.push(t);
          (track.lastChild as HTMLElement).appendChild(t);
        });
      } else {
        const ch = cardH(!!row.land);
        const w = Math.round(ch * (row.land ? 16 / 9 : 2 / 3) * 10) / 10;
        const shown = Math.round((ch - 4) * 10) / 10;
        track = h("div", { class: "track", style: `top:${railCardTop(ch).toFixed(1)}px;height:${shown}px` });
        if (BROWSER_BUILD && row.land) track.classList.add("land"); // mobile CSS: landscape card size
        (row.items ?? []).forEach((it, i) => {
          const c = resultCard(it, row, w, shown, Math.min(i, 6) * 30);
          tiles.push(c); widths.push(w); track.appendChild(c);
        });
      }
      rowEl.appendChild(track);
      const view: RowView = { row, el: rowEl, track, tiles, widths, gap: row.people ? 20 : 24, start: row.people ? EDGE - 16 : EDGE, top: y, index: 0, scrollX: 0 };
      tiles.forEach((t, i) => tileOf.set(t, { view, i }));
      const mem = rowMemory[row.key];
      if (mem !== undefined) scrollRail(view, Math.min(mem, tiles.length - 1), false);
      views.push(view);
      resInner.appendChild(rowEl);
      y += rowPitch(row);
    }
    for (const v of old) if (views.indexOf(v) < 0) resInner.removeChild(v.el);
    placeInOrder(resInner, views.map((v) => v.el)); // phones lay the rows out in this order
    kit.mark();
  }
  /** Artists, albums and songs: open, play, menu, heart. */
  const kit = makeActs(app, el, resInner, commitRecent);

  function resultCard(it: MediaItem, row: ResultRow, w: number, shown: number, delay: number): HTMLElement {
    const c = card(it, `res-${row.key}`, !!row.land, w, shown, delay);
    return c;
  }

  // ── card long-press menu (hold OK >= 450 ms / Magic Remote long click) ────────────────
  let menu: CardMenu | null = null;
  function openMenu(t: HTMLElement): boolean {
    if (kit.get(t)) return !menu && kit.openMenu(t);
    const hit = tileOf.get(t);
    const item = hit ? (hit.view.row.items ?? [])[hit.i] : undefined;
    if (!hit || !item || menu) return false;
    menu = openCardMenu({
      app, host: el, item, place: "grid", card: t,
      play: (target, startMs) => { void play(target, startMs); },
      details: () => { commitRecent(); app.push(detailsScreen(app, item, scale)); },
      changed: (updated) => {
        if (!alive) return;
        // the result list (and the cached search) takes the new state; the card is redrawn in place
        const list = hit.view.row.items;
        if (!list || list[hit.i] !== item) return;
        const next = { ...updated, versions: item.versions, alsoOn: item.alsoOn };
        list[hit.i] = next;
        const old = hit.view.tiles[hit.i];
        if (!old || !old.parentNode) return;
        const ch = cardH(!!hit.view.row.land);
        const c = resultCard(next, hit.view.row, hit.view.widths[hit.i], Math.round((ch - 4) * 10) / 10, -1);
        old.parentNode.replaceChild(c, old);
        hit.view.tiles[hit.i] = c;
        tileOf.delete(old);
        tileOf.set(c, hit);
        if (focus.element === old) focus.set(c);
      },
      // Identify / Refresh / Unmatch: search again (the cached results were dropped)
      matched: () => { if (!alive) return; const again = q; q = ""; setQuery(again); },
      // Delete…: search again (the deleted copies stay out, see [visible])
      deleted: () => { if (!alive) return; const again = q; q = ""; setQuery(again); },
      closed: () => { menu = null; },
    });
    return true;
  }

  async function play(item: MediaItem, startMs?: number): Promise<void> { await playItem(app, item, screen, undefined, startMs); }

  function personTile(p: PersonResult, rowKey: string, i: number): HTMLElement {
    const ref = p.refs[0];
    const initials = p.name.split(" ").filter(Boolean).slice(0, 2).map((w) => w.charAt(0)).join("").toUpperCase();
    const face = h("div", { class: "pface" }, h("span", { class: "pface-initials", text: initials }));
    const src = artUrl(ref.photo, 160, 160);
    if (src) {
      const img = h("div", { class: "pface-img" });
      face.appendChild(img);
      revealArt(img, src);
    }
    face.appendChild(h("i", { class: "pface-ring" }));
    const role = p.refs.map((r) => r.role).filter(Boolean)[0];
    return h("div", { class: "ptile pc-enter", "data-row": `res-${rowKey}`, style: `animation-delay:${Math.min(i, 6) * 30}ms` },
      h("div", { class: "pface-wrap" }, face, serverMarks() ? h("span", { class: "pc-badge single ptile-badge" }, serverGlyph(ref.kind)) : null),
      h("div", { class: "ptile-name", text: p.name }),
      h("div", { class: "ptile-role", text: role ? role.charAt(0).toUpperCase() + role.slice(1) : "Person" }));
  }

  function renderHint(): void {
    // nothing but music may be coming
    const isPending = pending() || (!rows.length && q.trim().length >= MIN_LEN && musicActive(app) && !musicFound(app, q.trim()));
    clear(skel);
    skel.classList.toggle("on", isPending && !rows.length);
    if (isPending && !rows.length) {
      // two result rows (heading + cards) at the real rows' places
      const ch = cardH(false), w = ch * 2 / 3;
      for (let r = 0; r < 2; r++) {
        const top = ROW_ANCHOR + r * railRowPitch(ch);
        skel.appendChild(h("i", { class: "line", style: `left:${EDGE}px;top:${top + 8}px;width:${r === 0 ? 140 : 112}px;height:18px` }));
        for (let c = 0; c < 8; c++) skel.appendChild(h("i", { style: `left:${(EDGE + c * (w + 24)).toFixed(1)}px;top:${(top + railCardTop(ch)).toFixed(1)}px;width:${w.toFixed(1)}px;height:${ch.toFixed(1)}px` }));
      }
    }
    clear(hint);
    if (rows.length || isPending) return;
    const t = q.trim();
    const [title, sub] = t.length < MIN_LEN ? ["Search your libraries", musicActive(app) ? "Movies · Shows · People · Artists · Albums · Songs — on every server" : "Movies · Shows · Episodes · People — on every server"]
      : groups.failed && isEmpty(groups) ? ["Can't reach your servers", "Try again in a moment"]
      : ["No results", `Nothing matches “${t}”`];
    hint.appendChild(h("div", { class: "shint-title", text: title }));
    hint.appendChild(h("div", { class: "shint-sub", text: sub }));
  }

  // ── results focus + motion (Rail / RowHeading) ─────────────────────────────────────────
  function resultsHaveFocus(): boolean { const f = focus.element; return !!f && tileOf.has(f); }
  function activeIndex(): number { const i = views.findIndex((v) => v.row.key === activeKey); return i < 0 ? 0 : i; }

  /** While typing every row reads at full strength; in the results only the focused one. */
  function updateLit(): void {
    const inRes = resultsHaveFocus();
    const a = activeIndex();
    views.forEach((v, k) => {
      const lit = !inRes || k === a;
      v.el.classList.toggle("active", lit);
      v.el.classList.toggle("below", !lit);
    });
  }

  function scrollRows(animate = true): void {
    resY = null;
    const a = activeIndex();
    const y = views[a] ? views[a].top : 0;
    if (!animate) resInner.style.transition = "none";
    resInner.style.transform = `translate3d(0, ${-y}px, 0)`;
    if (!animate) { void resInner.offsetWidth; resInner.style.transition = ""; }
  }

  function scrollRail(v: RowView, i: number, animate = true): void {
    let left = 0;
    const n = v.row.songs ? Math.floor(i / SONGS_HIGH) : i;
    for (let k = 0; k < n; k++) left += v.widths[k] + v.gap;
    const x = Math.max(0, Math.min(left, railMax(v)));
    v.index = i;
    if (x === v.scrollX) return;
    v.scrollX = x;
    if (!animate) v.track.style.transition = "none";
    v.track.style.transform = `translate3d(${-x}px, 0, 0)`;
    if (!animate) { void v.track.offsetWidth; v.track.style.transition = ""; }
  }

  /** How far [v]'s rail can scroll. */
  function railMax(v: RowView): number {
    return v.start + v.widths.reduce((s, w) => s + w, 0) + v.gap * Math.max(0, v.widths.length - 1) + EDGE - resultsW();
  }

  /** Browser build, wheel / trackpad over the results: the rows (or the rail under it, sideways) scroll; focus stays. */
  function wheelResults(dx: number, dy: number, target: Element): void {
    if (horizontal(dx, dy)) {
      const rowEl = target.closest(".srow");
      const v = views.filter((x) => x.el === rowEl)[0];
      if (!v) return;
      const x = scrolledBy(v.scrollX, dx, railMax(v));
      if (x !== v.scrollX) { v.scrollX = x; wheelMove(v.track, `translate3d(${-x}px, 0, 0)`); }
      return;
    }
    if (!views.length) return;
    const y = scrolledBy(resY ?? (views[activeIndex()] ? views[activeIndex()].top : 0), dy, views[views.length - 1].top);
    resY = y;
    wheelMove(resInner, `translate3d(0, ${-y}px, 0)`);
  }

  function focusRow(r: number, snap = false): void {
    const v = views[r];
    if (!v || !v.tiles.length) return;
    const i = Math.min(rowMemory[v.row.key] ?? 0, v.tiles.length - 1);
    activeKey = v.row.key;
    scrollRows(!snap);
    focus.set(v.tiles[i]);
  }
  function toResults(): void { if (views.length) focusRow(activeIndex()); }
  function focusNav(): void { nav.pills.forEach((tab, p) => { if (tab === "search") focus.set(p); }); }

  let colorTimer: ReturnType<typeof setTimeout> | undefined;
  function onFocus(f: HTMLElement, fromPointer: boolean): void {
    const k = keyOf.get(f);
    el.classList.toggle("kbfocus", !!k);
    if (k) { lastKb = k; updateLit(); return; }
    const hit = tileOf.get(f);
    if (!hit) { updateLit(); return; }
    rowMemory[hit.view.row.key] = hit.i;
    // mobile, keyboard: the row (heading included) never under the sticky search field
    if (BROWSER_BUILD && isMobile() && !fromPointer) clearOfBar(el, hit.view.el, query);
    const changedRow = activeKey !== hit.view.row.key;
    activeKey = hit.view.row.key;
    if (fromPointer && webPointer()) {
      hit.view.index = hit.i; // browser (mouse / trackpad): the wheel scrolls, a hover never moves the rows
    } else if (fromPointer) {
      // the pointer keeps a fully visible card where it is
      const box = results.getBoundingClientRect(), b = f.getBoundingClientRect();
      const s = box.width / resultsW() || 1;
      if (b.top < box.top + 28 * s || b.bottom > box.bottom - 40 * s) scrollRows();
      if (b.left < box.left + 72 * s || b.right > box.right) scrollRail(hit.view, hit.i);
      else hit.view.index = hit.i;
    } else {
      if (changedRow) scrollRows();
      scrollRail(hit.view, hit.i);
    }
    updateLit();
    const item = (hit.view.row.items ?? [])[hit.i];
    if (colorTimer) clearTimeout(colorTimer);
    const tune = (hit.view.row.music ?? hit.view.row.songs ?? [])[hit.i];
    if (tune) colorTimer = setTimeout(() => { void dominantColor(`music:${tune.art ?? ""}`, artSrc(tune.art, 240)).then((c) => { if (focus.element === f) ambient.set(c); }); }, 120);
    if (item) {
      colorTimer = setTimeout(() => {
        const ch = cardH(!!hit.view.row.land);
        void dominantColor(item.key, artUrl(cardArt(item, !!hit.view.row.land), ch * 1.6, ch * 1.1), item, app).then((c) => { if (focus.element === f) ambient.set(c); });
      }, 120);
    }
  }

  // physical keys (a computer keyboard, the remote's number keys) type anywhere on the screen
  let self: Screen | null = null;
  const onKey = (e: KeyboardEvent) => {
    // desktop browser: "/" or Ctrl / Cmd + K → the caret in the field, its text selected
    if (desk() && self && app.top === self && !menu && (e.ctrlKey || e.metaKey ? (e.key === "k" || e.key === "K") : e.key === "/" && document.activeElement !== input)) {
      e.preventDefault(); e.stopPropagation(); focusField(true); return;
    }
    if (!self || app.top !== self || imeActive || menu || document.activeElement === input) return;
    if (e.keyCode === 8) { e.preventDefault(); e.stopPropagation(); setQuery(q.slice(0, -1)); return; }
    const ch = e.key && e.key.length === 1 ? e.key : e.keyCode >= 48 && e.keyCode <= 57 ? String(e.keyCode - 48) : "";
    if (!ch || !typable(ch) || e.ctrlKey || e.metaKey || e.altKey) return;
    e.preventDefault();
    e.stopPropagation();
    // desktop browser: typing anywhere goes into the field (caret in the input)
    if (desk()) { setQuery(q + ch); startIme(); return; }
    if (resultsHaveFocus()) focusKb();
    setQuery(q + ch.toLowerCase());
  };
  document.addEventListener("keydown", onKey, true);

  /**
   * Browser build: the text cursor in the field (desktop: the field focused too; phones: their
   * keyboard opens — this runs inside the tap that opened Search). [select] = select its text.
   */
  function focusField(select = false): void {
    if (desk()) startIme(); else { input.value = q; input.focus(); }
    if (select) { try { input.select(); } catch { /* not selectable */ } }
  }

  async function start(): Promise<void> {
    if (app.demo) await demoReady();
    if (!alive) return;
    renderQuery();
    renderRecent();
    refresh();
    if (q.trim().length >= MIN_LEN) { searchRequests(q.trim()); searchSongs(q.trim()); }
    if (again) setQuery(again);
    // desktop browser: a normal search box — the caret is in the field on open
    // (browser: enter() already put the cursor in the field; only if nothing has focus now)
    if (full) { if (!focus.element && document.activeElement !== input) focusField(); }
    // TV: nothing typed yet with recent searches → the first chip (one OK re-runs it)
    else focusKb(!q && recent.length ? "r0" : "c0");
  }

  let entered = false;
  const screen: Screen = {
    el,
    tabPage: true,
    enter() {
      if (!entered) {
        entered = true;
        // browser: the cursor in the field at once (still inside the click / tap on the nav's
        // search icon, so a phone opens its keyboard), before the results load
        if (full) { renderQuery(); focusField(); }
        void start();
        return;
      }
      if (BROWSER_BUILD && isMobile()) el.scrollTop = pageY;
      const f = focus.element;
      if (f) focus.set(f); else focusKb();
      kit.mark();
    },
    longPress: (t: HTMLElement) => openMenu(t),
    // browser build: a click into the field puts the caret there (the × is a plain click target)
    pointerClick(target: Element): boolean {
      if (!menu && !kit.menu && kit.click(target, (f) => focus.set(f, true))) return true;
      if (!full || !qBox.contains(target) || clearBtn.contains(target)) return false;
      if (desk()) startIme(); else input.focus();
      return true;
    },
    wheel(dx: number, dy: number, target: Element | null) {
      if (menu || kit.menu || (BROWSER_BUILD && isMobile())) return false; // nothing scrolls under the menu; mobile scrolls natively
      if (target && results.contains(target)) wheelResults(dx, dy, target);
      return true;
    },
    action(a: Action, repeat: boolean) {
      if (menu) return menu.action(a, repeat);
      if (kit.menu) return kit.menu.action(a);
      // desktop: a click elsewhere (a card, the ×) took the focus off the field — typing is over
      if (imeActive && desk() && focus.element !== qBox) endIme(() => undefined);
      if (imeActive && desk()) {
        // in the field: Down → the chips / results; Up → the nav; Esc clears, then leaves Search
        if (a === "down") { if (views.length || (!q && recent.length)) endIme(belowField); return true; }
        if (a === "up") { endIme(focusNav); return true; }
        if (a === "back") { if (q) { setQuery(""); return true; } endIme(); return false; }
        return true;
      }
      if (imeActive) {
        if (a === "down" || a === "up" || a === "back" || a === "ok") { endIme(); return true; }
        return true;
      }
      const f = focus.element;
      if (!f) { focusKb(); return true; }
      if (nav.pills.has(f)) {
        if (a === "down") { focusKb(full ? "field" : lastKb); return true; }
        if (a === "left" || a === "right") { focus.move(a); return true; }
        if (a === "up") return true;
        if (a === "ok") { const tab = nav.pills.get(f); if (tab === "search") { if (full) focusField(true); else focusKb(); } else if (tab) { leavingForTab = tab === "movies" || tab === "shows" || tab === "favorites"; openTab(app, tab); } return true; }
        return a !== "back";
      }
      const k = keyOf.get(f);
      if (k) {
        if (a === "left" || a === "right" || a === "up" || a === "down") { moveKb(k, a); return true; }
        // OK fires on key-up, as Android's keys (SelectKeyState); held ≥ 450 ms: ⌫ clears, other keys type once
        if (a === "ok") { holdOk.press(() => pressKey(k, false), () => pressKey(k, k === "del"), repeat); return true; }
        // desktop browser: Esc on the × / a chip → the field; on the field it leaves Search
        if (a === "back" && desk() && k !== "field") { focusKb("field"); return true; }
        return a !== "back";
      }
      const hit = tileOf.get(f);
      if (hit) {
        const r = views.indexOf(hit.view);
        if (hit.view.row.songs) {
          // a column of songs: up and down inside it first, then the rows above and below
          const at = hit.i % SONGS_HIGH, n = hit.view.tiles.length, to = (i: number): boolean => { focus.set(hit.view.tiles[i]); return true; };
          if (a === "down" && at < SONGS_HIGH - 1 && hit.i + 1 < n) return to(hit.i + 1);
          if (a === "up" && at > 0) return to(hit.i - 1);
          if (a === "left" && hit.i >= SONGS_HIGH) return to(hit.i - SONGS_HIGH);
          if (a === "right") return hit.i - at + SONGS_HIGH < n ? to(Math.min(n - 1, hit.i + SONGS_HIGH)) : true;
        }
        if (a === "left" && hit.view.row.songs) { if (!desk()) focusKb(); return true; }
        if (kit.get(f) && (a === "ok" || a === "play" || a === "playpause")) { const act = kit.get(f); if (a === "ok") kit.ok(f, repeat, () => focus.element === f); else if (act) (act.play || act.ok)(); return true; }
        if (a === "down") { if (r < views.length - 1) focusRow(r + 1); return true; }
        if (a === "up") { if (r > 0) focusRow(r - 1); else if (desk()) focusKb("field"); else focusNav(); return true; }
        if (a === "left") { if (hit.i > 0) focus.set(hit.view.tiles[hit.i - 1]); else if (!desk()) focusKb(); return true; }
        if (a === "right") { if (hit.i < hit.view.tiles.length - 1) focus.set(hit.view.tiles[hit.i + 1]); return true; }
        if (a === "ok" && !repeat) {
          const item = (hit.view.row.items ?? [])[hit.i];
          const p = (hit.view.row.people ?? [])[hit.i];
          // a title: OK on key-up opens Details, held >= 450 ms opens the card menu
          if (item) holdOk.press(() => { if (focus.element === f && !menu) { commitRecent(); app.push(detailsScreen(app, item, scale)); } }, () => { openMenu(f); }, repeat);
          else if (p) openPerson(p);
          return true;
        }
        // desktop browser: Back / Esc from the results → the field
        if (a === "back" && desk()) { focusKb("field"); return true; }
        return a !== "back";
      }
      return false;
    },
    destroy() {
      alive = false;
      offMusic();
      kit.destroy();
      holdOk.cancel();
      // a tab switch keeps the query (Android restores the tab's state); Back to Home forgets it
      saved = leavingForTab && q ? { query: q, results: groups, epoch: serversEpoch() } : null;
      document.removeEventListener("keydown", onKey, true);
      if (timer) clearTimeout(timer);
      if (colorTimer) clearTimeout(colorTimer);
      status.destroy();
      ambient.destroy();
    },
  };
  self = screen;
  if (BROWSER_OR_TEST) screen.route = "search";
  return screen;
}
