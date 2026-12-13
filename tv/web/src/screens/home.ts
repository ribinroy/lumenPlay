/**
 * Home, as on Android (home/HomeScreen.kt, components/Rail.kt, PosterCard.kt, DetailsBlock.kt)
 * on the same 960×540 dp layout ×2: header (logo · top nav · status), the details block
 * following the focused card, and a stack of left-anchored carousels. Up / Down moves between
 * rows (the focused row slides to the anchor line, each row remembers its card); Left / Right
 * moves along a row (the focused card rests at the 48 dp edge; at the end the highlight drifts
 * right). Cards zoom 1.1× from the centre with a 1.5 dp white rim. The ambient glow takes the
 * focused card's colour. OK plays (resuming); a show plays its first unwatched episode.
 * Rows load as you go (homeLoad.ts, homeLoadWindow.ts): Continue Watching / Up Next, then the
 * rows on screen + 2 from the focused row down; the rest once input has rested 5 s. A row not
 * loaded yet is a skeleton row focus can land on (it fills in place); rows far below the focused
 * one get their artwork when focus nears.
 * A collection card opens the collection; a Watchlist title in no library opens Details
 * (nothing to play).
 */
import { stageW } from "../ui/stage";
import { serverMarks } from "../serverMarks";
import { favoritesActive, loadFavorites } from "../favoritesStore";
import { favoriteBadge } from "../ui/favoriteUi";
import { blurHashPixels, colorsPixels } from "../ambientHints";
import { PlexApi } from "../api/plex";
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { artUrl } from "../demo";
import { loadHome, loadOptions, onlineRows, sourcesFor, trackFailures, type HomeSource, type LoadGate } from "../homeLoad";
import { IDLE_MS, TV_VISIBLE } from "../homeLoadWindow";
import { lastInput, noteInput, watchInput } from "../idle";
import { readHomeCache, writeHomeCache } from "../homeCache";
import { isServerOffline, offlineKinds, onOfflineChange } from "../serverOffline";
import { onSignedOutChange, SIGNED_OUT_BODY, signedOutKinds, signedOutTitle } from "../serverAuth";
import type { ServerConfig } from "../store";
import { welcomeScreen } from "./onboarding";
import { isMobile, whenNear } from "../mobile/kit";
import { HOME_DWELL_MS, HOME_VOLUME } from "../themeMusic";
import { applyHomeRows, BUILT_IN, enabledKeys, K, type RowSetting } from "../homeRows";
import { cardLook, spoilerArt, summaryHidden } from "../prefs";
import { inLibrary, NOT_IN_LIBRARY, onAServer, sameTitle, type Row } from "../library";
import { episodeCode, KIND_LABEL, progress, type MediaItem, type ServerKind } from "../model";
import { configKey } from "../store";
import { scoreText, timeLeftText } from "../titleMeta";
import type { Action } from "../platform";
import { Ambient, DEFAULT_AMBIENT, headerLogo, headerStatus, topNav } from "../ui/chrome";
import { clear, h, serverGlyph, revealArt } from "../ui/dom";
import { prefetchLogos, titleOrLogo } from "../ui/titleLogo";
import { fitHeroParts, keepFitted } from "../ui/metaFit";
import { openCardMenu, type CardMenu } from "../ui/cardMenu";
import { hideDeleted } from "../mediaDelete";
import { Focus } from "../ui/focus";
import { holdOk } from "../ui/hold";
import { scrolledBy, webPointer } from "../ui/pointer";
import { horizontal, wheelMove } from "../ui/wheel";
import { collectionScreen } from "./collection";
import { detailsScreen } from "./details";
import { TitleBackdrop } from "../ui/titleBackdrop";
import { playItem } from "./playItem";
import { settingsScreen } from "./settings";
import { openTab } from "./tabs";
import { primeMatchCaps } from "../identify";

// Geometry (px = dp × 2), HomeScreen.kt / Rail.kt
const EDGE = 96;            // Grid.EdgeX: content left edge / carousel anchor
const ANCHOR = 40;          // the focused row's heading rests here, inside the rows area
const GAP = 24;             // card spacing
export const LAND_H = 228;         // CARD_HEIGHT 114 dp
export const PORT_H = 250;         // POSTER_CARD_HEIGHT 125 dp
export const CARD_SCALE: Record<string, number> = { s: 0.82, m: 0.91, l: 1, xl: 1.1, xxl: 1.2 };

/** Where a row's cards start (heading 17 dp + 13 dp gap + the 5 % the zoom grows upwards). */
const cardTop = (cardH: number) => 60 + cardH * 0.05;
/** A row's height: up to its cards, the cards, 18 dp under them. */
const rowPitch = (cardH: number) => cardTop(cardH) + cardH + 36;

const NEW_WINDOW_MS = 10 * 24 * 3_600_000;
/** Every server failed: Home tries again this often. */
const RETRY_MS = 30_000;
/** While Home is in front, it reloads this often (Android HomeScreen: every 5 min) … */
export const REFRESH_EVERY_MS = 5 * 60_000;
/** … unless its rows are younger than this (HomeViewModel.refreshIfStale(60 s)). */
const REFRESH_MIN_AGE_MS = 60_000;

/** Which servers a Home snapshot came from (the disk cache's tag; Android HomeViewModel.tag). */
const cacheTag = (sources: HomeSource[]) => sources.map((s) => `${s.kind}:${s.serverId}`).join(",");

export function homeScreen(app: App): Screen {
  const scale = cardScale(app);
  const ambient = new Ambient(DEFAULT_AMBIENT);
  // the focused title's fanart, top right behind the details block, sliding with the move (ui/titleBackdrop.ts)
  const backdrop = new TitleBackdrop();
  const nav = topNav("home", favoritesActive(app));
  const status = headerStatus(app.demo ? demoUsers() : app.store.servers());
  const details = h("div", { class: "details" });
  const rowsInner = h("div", { class: "rows-inner" });
  const rowsArea = h("div", { class: "rows-area" }, rowsInner);
  const notice = h("div", { class: "home-notice" });
  // a server whose sign-in was revoked (serverAuth.ts): "<server>: sign in again" + Sign in
  const banner = h("div", { class: "signout-banner" });
  const el = h("div", { class: "screen home" }, ambient.el, backdrop.el, headerLogo(), nav.el, status.el, banner, details, rowsArea, notice);
  let bannerBtn: HTMLElement | null = null;
  let bannerKind: ServerKind | null = null;
  function renderBanner(): void {
    const out = signedOutServers(app.demo ? demoUsers() : app.store.servers(), signedOutKinds());
    const had = bannerBtn;
    clear(banner);
    bannerBtn = null;
    bannerKind = out.length ? out[0].kind : null;
    banner.classList.toggle("on", out.length > 0);
    if (!out.length) {
      if (had && focus.element === had) { const v = views[active]; if (v) focus.set(v.cards[Math.min(v.index, v.cards.length - 1)]); else focus.first("nav"); }
      return;
    }
    bannerBtn = h("div", { class: "signout-btn", "data-row": "signout", text: "Sign in" });
    banner.append(h("div", { class: "signout-icon", text: "!" }),
      h("div", { class: "signout-text" }, h("b", { text: signedOutTitle(out.map((o) => o.name)) }), h("span", { text: SIGNED_OUT_BODY })),
      bannerBtn);
    if (had && focus.element === had) focus.set(bannerBtn);
  }
  /** The banner's button: Settings → Servers on that server's card, its sign-in started. */
  function signInAgain(): void {
    if (!bannerKind) return;
    app.push(settingsScreen(app, "servers", bannerKind));
    app.push(welcomeScreen(app, true, bannerKind));
  }

  interface RowView { row: Row; el: HTMLElement; track: HTMLElement; cards: HTMLElement[]; widths: number[]; top: number; cardH: number; index: number; scrollX: number; hydrated: boolean; shownH: number }
  let rows: Row[] = [];
  let views: RowView[] = [];
  const items = new Map<HTMLElement, { item: MediaItem; view: RowView; i: number }>();
  /** Rows not loaded yet, drawn as skeleton rows (their keys); [holders] = their focus targets. */
  let pendingIds: string[] = [];
  const holders = new Map<HTMLElement, RowView>();
  /** The last load's rows as loaded (before Display / hidden filters): the next load's `previous`. */
  let rawRows: Row[] = [];
  const revealed = new Set<string>();
  let active = 0;
  /** Browser build: the rows area's wheel scroll offset (null = resting on the active row; see wheelRows). */
  let freeY: number | null = null;
  let loading = false;
  /** The running load has the rows on screen; the rest wait for input to rest (Android `settled`). */
  let settled = false;
  /** Bumped by every load: a load that isn't the latest stops ([LoadGate.cancelled]). */
  let loadSeq = 0;
  /** Wakes a lazy load waiting for focus to move / input to rest ([LoadGate.changed]). */
  let wakeLoad: (() => void) | null = null;
  const poke = (): void => { if (wakeLoad) wakeLoad(); };
  /** Mobile mode: the skeleton row last scrolled near (the lazy load's focus there). */
  let nearRow: string | null = null;
  watchInput();  /** Every server failed on the last load (HomeViewModel `offline`). */
  let offline = false;
  let retryTimer: ReturnType<typeof setTimeout> | null = null;
  /** When the last load finished (the 5-min refresh skips fresh rows). */
  let lastLoadAt = 0;
  /** The disk cache is read once, on the first load. */
  let cacheTried = false;
  // while Home is in front (top of the stack, page visible), reload every 5 min (Android
  // HomeScreen's RESUMED loop): Continue Watching / Up Next follow what was watched elsewhere
  const refreshTimer = setInterval(() => {
    const hidden = typeof document !== "undefined" && document.hidden;
    if (alive && app.top === routed && !hidden && !loading && Date.now() - lastLoadAt >= REFRESH_MIN_AGE_MS) void load(true);
  }, REFRESH_EVERY_MS);
  let first = true;
  let alive = true;
  // a server found offline (its titles leave, the row subtitles recount) or back (its rows return)
  // by the probe or Settings: load again, keeping the focus (Android HomeViewModel). Not while
  // Home's own load runs: that load is what reported it (its end already has the server, or
  // filters it out); one the probe brought back meanwhile is caught when the load ends (loadOnce)
  const unwatchOffline = onOfflineChange(() => { if (alive && (!loading || settled)) void load(true); });
  // signed out / back: the banner and the avatar (the rows reload through onOfflineChange)
  const unwatchAuth = onSignedOutChange(() => { if (alive) renderBanner(); });

  const focus = new Focus(el, (f, fromPointer) => onFocus(f, fromPointer));
  renderBanner();

  // ── focus → rows, details, ambient ────────────────────────────────────────────────────
  let lastFocusAt = 0;
  let shownKey = "";
  let detailsTimer: ReturnType<typeof setTimeout> | undefined;
  let colorTimer: ReturnType<typeof setTimeout> | undefined;
  let prevRow = -1;
  let prevIdx = -1;
  let themeFocused: MediaItem | null = null;

  function onFocus(f: HTMLElement, fromPointer = false): void {
    const holder = holders.get(f);
    if (holder) { onHolderFocus(holder, fromPointer); return; }
    const hit = items.get(f);
    if (!hit) return; // the top nav: rows and details stay as they are
    poke();
    // Settings → Theme music: the focused card's theme once focus rests on it (src/themeMusic.ts; not in touch mode)
    if (hit.item !== themeFocused && !(BROWSER_BUILD && isMobile())) { themeFocused = hit.item; app.topChanged(); }
    const r = views.indexOf(hit.view);
    const travel: [number, number] = prevRow < 0 ? [0, 1] : r !== prevRow ? [0, Math.sign(r - prevRow)] : hit.i !== prevIdx ? [Math.sign(hit.i - prevIdx), 0] : [0, 0];
    // the logos of the next cards in the direction of travel load before focus gets there
    prefetchLogos(hit.view.row.items, hit.i, travel[0] < 0 ? -1 : 1);
    prevRow = r; prevIdx = hit.i;
    backdrop.set(hit.item, travel); // debounced: loads once focus settles; slides with the move
    // mobile mode: the page and rails scroll natively (src/mobile reveals keyboard focus)
    if (BROWSER_BUILD && isMobile()) { active = r; hit.view.index = hit.i; }
    else if (fromPointer) pointerScroll(hit.view, hit.i, f);
    else scrollTo(hit.view, hit.i);
    // gliding (key repeat): only the card zoom runs; the details settle when the glide stops
    const now = Date.now();
    const gliding = now - lastFocusAt < 150;
    lastFocusAt = now;
    if (detailsTimer) clearTimeout(detailsTimer);
    if (gliding && shownKey) detailsTimer = setTimeout(() => showDetails(hit.item, travel), 90);
    else showDetails(hit.item, travel);
    if (colorTimer) clearTimeout(colorTimer);
    colorTimer = setTimeout(() => {
      const art = cardArt(hit.item, rowLandscape(hit.view.row));
      void dominantColor(hit.item.key, artUrl(art, hit.view.cards[hit.i].offsetWidth * 1.1, hit.view.cards[hit.i].offsetHeight * 1.1), hit.item, app).then((c) => { if (focus.element === f) ambient.set(c); });
    }, 120);
  }

  /** Focus on a row still loading: it slides to the anchor like any row; the details show bars. */
  function onHolderFocus(view: RowView, fromPointer: boolean): void {
    const r = views.indexOf(view);
    const travel: [number, number] = [0, prevRow < 0 ? 1 : Math.sign(r - prevRow) || 1];
    prevRow = r; prevIdx = 0;
    if (BROWSER_BUILD && isMobile()) active = r;
    else if (!fromPointer || !webPointer()) scrollTo(view, 0);
    showDetails(null, travel, true);
    poke(); // the window starts here now
  }

  /**
   * Focus-driven scrolling, in one place: the focused row slides to the anchor line, the other
   * rows dim (rows above leave), and the row's carousel scrolls so the focused card rests at
   * the left edge — clamped at the end of the row, where the highlight drifts right instead.
   */
  function scrollTo(view: RowView, i: number): void {
    const r = views.indexOf(view);
    if (r !== active || first || freeY !== null) {
      freeY = null;
      active = r;
      hydrateNear(r);
      rowsInner.style.transform = `translate3d(0, ${-view.top}px, 0)`;
      views.forEach((v, k) => {
        v.el.classList.toggle("active", k === r);
        v.el.classList.toggle("above", k < r);
        v.el.classList.toggle("below", k > r);
      });
    }
    let left = 0;
    for (let k = 0; k < i; k++) left += view.widths[k] + GAP;
    const x = Math.max(0, Math.min(left, rowContent(view) - stageW()));
    view.index = i;
    if (x !== view.scrollX) {
      view.scrollX = x;
      view.track.style.transform = `translate3d(${-x}px, 0, 0)`;
    }
  }

  /**
   * Pointer hover (Magic Remote): the card stays under the pointer. A row slides only to bring
   * a card that is partly off screen into view — vertically as the remote would, horizontally
   * just enough to show the card. A fully visible card in another row just becomes the active row.
   */
  function pointerScroll(view: RowView, i: number, f: HTMLElement): void {
    // browser (mouse / trackpad): the wheel scrolls, a hover never moves the rows
    const web = webPointer();
    const box = el.getBoundingClientRect();
    const b = f.getBoundingClientRect();
    if (!web && (b.top < box.top || b.bottom > box.bottom)) { scrollTo(view, i); return; }
    const r = views.indexOf(view);
    if (r !== active) {
      active = r;
      hydrateNear(r);
      views.forEach((v, k) => { v.el.classList.toggle("active", k === r); if (k === r) v.el.classList.remove("below"); });
    }
    view.index = i;
    if (web) return;
    let left = 0;
    for (let k = 0; k < i; k++) left += view.widths[k] + GAP;
    const content = rowContent(view);
    let x = view.scrollX;
    if (b.left < box.left + EDGE / 2) x = left;
    else if (b.right > box.right - EDGE / 2) x = left + view.widths[i] + 2 * EDGE - stageW();
    x = Math.max(0, Math.min(x, content - stageW()));
    if (x !== view.scrollX) {
      view.scrollX = x;
      view.track.style.transform = `translate3d(${-x}px, 0, 0)`;
    }
  }

  /** A row's carousel width: its cards, the gaps, the edges each side. */
  function rowContent(view: RowView): number {
    return EDGE * 2 + view.widths.reduce((a, c) => a + c, 0) + GAP * Math.max(0, view.widths.length - 1);
  }

  /**
   * Browser build, wheel / trackpad: the rows area scrolls freely ([freeY], null = resting on
   * the active row as the remote leaves it); a row reads as active until half of it has passed
   * the anchor line, then fades like a row above. The next key snaps back to the focused row.
   */
  function wheelRows(dy: number): void {
    if (!views.length) return;
    const y = scrolledBy(freeY ?? views[Math.min(active, views.length - 1)].top, dy, views[views.length - 1].top);
    freeY = y;
    let r = 0;
    while (r < views.length - 1 && views[r].top + rowPitch(views[r].cardH) / 2 < y) r++;
    if (r !== active) {
      active = r;
      hydrateNear(r);
      views.forEach((v, k) => {
        v.el.classList.toggle("active", k === r);
        v.el.classList.toggle("above", k < r);
        v.el.classList.toggle("below", k > r);
      });
      poke();
    }
    wheelMove(rowsInner, `translate3d(0, ${-y}px, 0)`);
  }

  /** Browser build, wheel / trackpad sideways over [view]: its carousel scrolls; focus stays. */
  function wheelRow(view: RowView, dx: number): void {
    const x = scrolledBy(view.scrollX, dx, rowContent(view) - stageW());
    if (x === view.scrollX) return;
    view.scrollX = x;
    wheelMove(view.track, `translate3d(${-x}px, 0, 0)`);
  }

  // ── details block (fixed 110 dp tall; cross-fade + 12 dp slide in the direction of travel) ──
  function showDetails(item: MediaItem | null, travel: [number, number], loadingRow = false): void {
    const key = item ? item.key : loadingRow ? "\u0001" : "";
    if (key === shownKey && details.firstChild) return;
    shownKey = key;
    const [dx, dy] = travel[0] !== 0 ? [travel[0], 0] : [0, travel[1]];
    const old = details.lastElementChild as HTMLElement | null;
    if (old) {
      old.style.transform = `translate3d(${-dx * 24}px, ${-dy * 24}px, 0)`;
      old.classList.add("out");
      setTimeout(() => { if (old.parentNode) old.parentNode.removeChild(old); }, 180);
    }
    const node = item ? detailsContent(item) : emptyDetails(loadingRow);
    node.style.transform = `translate3d(${dx * 24}px, ${dy * 24}px, 0)`;
    node.classList.add("pre");
    details.appendChild(node);
    void node.offsetWidth;
    node.classList.remove("pre");
    node.style.transform = "";
  }

  function emptyDetails(loadingRow = false): HTMLElement {
    // first load / a row still loading: bars at the details lines' places (Android DetailsSkeleton, ×2 px)
    if ((loading && !settled) || loadingRow) {
      const line = (w: number, bar: number, lineH: number, top: number) =>
        h("div", { class: "sk-line", style: `height:${lineH}px;margin-top:${top}px` }, h("div", { class: "sk", style: `width:${w}px;height:${bar}px` }));
      return h("div", { class: "details-content empty skel" }, line(92, 14, 28, 0), line(600, 44, 88, 10), line(420, 18, 36, 8), line(860, 16, 34, 14));
    }
    const hour = new Date().getHours();
    const greet = hour >= 5 && hour <= 11 ? "Good morning" : hour >= 12 && hour <= 16 ? "Good afternoon" : "Good evening";
    return h("div", { class: "details-content empty" },
      h("div", { class: "hero-title", text: greet }),
      h("div", { class: "hero-meta", text: emptyHint(offline) }));
  }

  // ── rows ──────────────────────────────────────────────────────────────────────────────
  let nextTop = 0;
  /** Cards on screen, by what they show: a refresh reuses a card whose content didn't change. */
  let reuse: Record<string, HTMLElement> = {};
  /** The Display → card settings the rows on screen were drawn with. */
  let shownLook = "";
  const cardSig = (rowId: string, it: MediaItem, land: boolean, w: number, hh: number) =>
    [rowId, it.key, land ? 1 : 0, w, hh, it.title, it.seriesTitle, it.positionMs, it.durationMs, it.played ? 1 : 0, it.unwatched,
      (it.alsoOn ?? []).join(","), cardArt(it, land), isNew(it) ? 1 : 0, cardLook().watchedBadges ? 1 : 0, spoilerArt(it, land) ? 1 : 0].join("|");

  /** Mobile mode: lazy-art observers of the rows on screen (dropped on a re-render). */
  let unobserve: Array<() => void> = [];
  /**
   * First load with nothing cached: skeleton rows at the real rows' places (Android
   * HomeSkeletonRows: Continue Watching + Up Next thumbs, then a library row as Display → Card
   * artwork draws it); the first real rows replace them (render), fading them out.
   */
  let skel: HTMLElement | null = null;
  function showSkeleton(): void {
    if (skel) return;
    skel = h("div", { class: "home-skel" });
    let y = 0;
    [true, true, cardLook().landscape].forEach((land, r) => {
      const cardH = (land ? LAND_H : PORT_H) * scale;
      skel!.appendChild(skeletonRow("sk-row", land, r, y));
      y += rowPitch(cardH);
    });
    rowsInner.appendChild(skel);
  }
  /** A skeleton row (heading bar + a screenful of card blocks) at [y] (Android SkeletonRail). */
  function skeletonRow(cls: string, land: boolean, r: number, y: number): HTMLElement {
    const cardH = (land ? LAND_H : PORT_H) * scale;
    const cardW = Math.round(cardH * (land ? 16 / 9 : 2 / 3) * 10) / 10;
    const track = h("div", { class: "sk-track", style: `top:${cardTop(cardH).toFixed(1)}px` });
    for (let i = 0; i * (cardW + GAP) < stageW() - EDGE; i++) {
      track.appendChild(h("div", { class: "sk sk-card", style: `left:${(i * (cardW + GAP)).toFixed(1)}px;width:${cardW}px;height:${(cardH - 4).toFixed(1)}px` }));
    }
    return h("div", { class: cls, style: `top:${ANCHOR + y}px;height:${rowPitch(cardH).toFixed(1)}px` }, h("div", { class: "sk sk-head", style: `width:${r === 0 ? 256 : 192}px` }), track);
  }
  /** The skeleton fades out where it is (over the first rows, or over an empty Home). */
  function hideSkeleton(): void {
    const s = skel;
    skel = null;
    if (!s) return;
    s.classList.add("out");
    el.appendChild(s); // (out of rowsInner, which a render clears) — over the rows area
    s.style.top = rowsArea.offsetTop ? `${rowsArea.offsetTop}px` : "336px";
    s.style.zIndex = "3";
    setTimeout(() => { if (s.parentNode) s.parentNode.removeChild(s); }, 300);
  }

  function render(): void {
    hideSkeleton();
    shownLook = lookKey();
    if (BROWSER_BUILD) { unobserve.forEach((u) => u()); unobserve = []; }
    reuse = {};
    items.forEach((v, c) => { reuse[cardSig(v.view.row.id, v.item, rowLandscape(v.view.row), v.view.widths[v.i], v.view.shownH)] = c; });
    items.clear();
    holders.clear();
    clear(rowsInner);
    views = [];
    nextTop = 0;
    rows.forEach(addRow);
  }

  /**
   * [rows] changed while Home is up (a row landed, a skeleton filled, an empty row left): only
   * the rows that changed are rebuilt; the others keep their element, cards and scroll position
   * and just move to their new place. Focus stays on the same card / row.
   */
  function patch(): void {
    if (!views.length || lookKey() !== shownLook) { const ref = focusRef(); render(); restack(null); refocus(ref); return; }
    hideSkeleton();
    const ref = focusRef();
    const activeId = views[active] ? views[active].row.id : null;
    const old: Record<string, RowView> = {};
    for (const v of views) old[v.row.id] = v;
    const keep = (v: RowView | undefined, row: Row): v is RowView => {
      if (!v) return false;
      const wasPending = holders.has(v.cards[0]);
      const isPending = pendingIds.indexOf(row.id) >= 0;
      if (wasPending || isPending) return wasPending && isPending;
      return v.row === row || sameHome([v.row], [row]);
    };
    const kept: RowView[] = [];
    for (const row of rows) if (keep(old[row.id], row)) { kept.push(old[row.id]); delete old[row.id]; }
    // the rows going: their cards may come back in a rebuilt row (same content: kept as they are)
    reuse = {};
    Object.keys(old).forEach((id) => {
      const v = old[id];
      v.cards.forEach((c) => {
        const hit = items.get(c);
        if (hit) { reuse[cardSig(v.row.id, hit.item, rowLandscape(v.row), v.widths[hit.i], v.shownH)] = c; items.delete(c); }
        holders.delete(c);
      });
      if (v.el.parentNode) v.el.parentNode.removeChild(v.el);
    });
    views = [];
    nextTop = 0;
    for (const row of rows) {
      const v = kept.filter((x) => x.row.id === row.id)[0];
      if (!v) { addRow(row); continue; }
      v.top = nextTop;
      v.el.style.top = `${ANCHOR + nextTop}px`;
      views.push(v);
      rowsInner.appendChild(v.el); // (document order = row order)
      nextTop += rowPitch(v.cardH);
    }
    restack(activeId);
    refocus(ref);
  }

  /** After a redraw: the active row (by [activeId], else its old place) at the anchor, the others above / below it. */
  function restack(activeId: string | null): void {
    if (!views.length) return;
    let r = activeId === null ? -1 : views.map((v) => v.row.id).indexOf(activeId);
    if (r < 0) r = Math.min(Math.max(active, 0), views.length - 1);
    active = r;
    views.forEach((v, k) => {
      v.el.classList.toggle("active", k === r);
      v.el.classList.toggle("above", k < r);
      v.el.classList.toggle("below", k > r);
    });
    if (!(BROWSER_BUILD && isMobile()) && freeY === null) rowsInner.style.transform = `translate3d(0, ${-views[r].top}px, 0)`;
    hydrateNear(r);
  }

  /** Rows near the focused one get their artwork (the others wait: the TV decodes every image it loads). */
  function hydrateNear(r: number): void {
    for (let k = Math.max(0, r - 1); k <= Math.min(views.length - 1, r + 2); k++) {
      const v = views[k];
      if (v.hydrated) continue;
      v.hydrated = true;
      v.cards.forEach(hydrateArt);
    }
  }

  function addRow(row: Row): void {
    if (pendingIds.indexOf(row.id) >= 0) { addPendingRow(row); return; }
    const y = nextTop;
    const index = views.length;
    const land = rowLandscape(row);
    const cardH = (land ? LAND_H : PORT_H) * scale;
    const cardW = Math.round(cardH * (land ? 16 / 9 : 2 / 3) * 10) / 10;
    // As on Android: the carousel's paddings leave the cards 2 dp less height than their
    // nominal size (the width keeps the nominal aspect), so they render 4 px shorter.
    const shownH = Math.round((cardH - 4) * 10) / 10;
    const track = h("div", { class: "track", style: `top:${cardTop(cardH).toFixed(1)}px;height:${shownH}px` });
    if (BROWSER_BUILD) track.classList.toggle("land", land); // mobile CSS sizes landscape vs poster cards
    const head = h("div", { class: "row-head" }, h("b", { text: row.title }), row.subtitle ? h("span", { text: row.subtitle }) : null);
    const rowEl = h("div", { class: "row below", style: `top:${ANCHOR + y}px;height:${rowPitch(cardH).toFixed(1)}px` }, head, track);
    // browser, mouse: ‹ › on the row's ends while hovered (a plain wheel only scrolls down)
    if (BROWSER_OR_TEST && webPointer()) for (const d of ["prev", "next"]) {
      rowEl.appendChild(h("div", { class: `row-arrow ${d}`, "data-dir": d, style: `top:${cardTop(cardH).toFixed(1)}px;height:${shownH}px` },
        h("i", { text: d === "prev" ? "\u2039" : "\u203a" })));
    }
    const lazy = index > Math.max(active, 0) + 2;
    const view: RowView = { row, el: rowEl, track, cards: [], widths: [], top: y, cardH, index: 0, scrollX: 0, hydrated: !lazy, shownH };
    const enter = !revealed.has(row.id);
    revealed.add(row.id);
    row.items.forEach((it, i) => {
      const sig = cardSig(row.id, it, land, cardW, shownH);
      const old = reuse[sig];
      if (old) { delete reuse[sig]; old.classList.remove("pc-enter", "focused"); old.style.animationDelay = ""; }
      // entrance stagger: 30 ms a card (Android Rail enterDelayMs)
      const c = old ?? card(it, row.id, land, cardW, shownH, enter ? Math.min(i, 6) * 30 : -1, lazy);
      if (!old) c.setAttribute("data-adopt", "1");
      items.set(c, { item: it, view, i });
      view.cards.push(c);
      view.widths.push(cardW);
      track.appendChild(c);
    });
    // a card took its art's real shape: the row's scroll maths follow its new width
    track.addEventListener("pc-aspect", (e) => { const k = view.cards.indexOf(e.target as HTMLElement); if (k >= 0) view.widths[k] = Number((e as CustomEvent).detail) || view.widths[k]; });
    views.push(view);
    rowsInner.appendChild(rowEl);
    // mobile mode: rows below the fold get their artwork as they scroll near (not as focus nears)
    if (BROWSER_BUILD && lazy && isMobile()) unobserve.push(whenNear(rowEl, el, () => { if (!view.hydrated) { view.hydrated = true; view.cards.forEach(hydrateArt); } }));
    nextTop = y + rowPitch(cardH);
  }

  /**
   * A row still loading (Android PendingRowFocus + PendingRowSkeleton): skeleton blocks at the
   * row's place and height, and one invisible focus target, so Up / Down move onto it like any
   * row; the row fills in place when it lands. Not dimmed below the focused row (as on Android).
   */
  function addPendingRow(row: Row): void {
    const y = nextTop;
    const land = rowLandscape(row);
    const cardH = (land ? LAND_H : PORT_H) * scale;
    const rowEl = skeletonRow("row below row-pending", land, views.length, y);
    const holder = h("div", { class: "row-holder", "data-row": row.id, style: `left:${EDGE}px;top:${cardTop(cardH).toFixed(1)}px;height:${(cardH - 4).toFixed(1)}px` });
    rowEl.appendChild(holder);
    const view: RowView = { row, el: rowEl, track: holder, cards: [holder], widths: [0], top: y, cardH, index: 0, scrollX: 0, hydrated: true, shownH: cardH - 4 };
    holders.set(holder, view);
    views.push(view);
    rowsInner.appendChild(rowEl);
    // mobile mode: rows scroll natively, focus doesn't follow — the lazy load follows what nears
    if (BROWSER_BUILD && isMobile()) unobserve.push(whenNear(rowEl, el, () => { nearRow = row.id; poke(); }));
    nextTop = y + rowPitch(cardH);
  }

  /** Placeholder rows, one per key (the same object each step: an unchanged step stays unchanged). */
  const skeletonRows: Record<string, Row> = {};
  /** [real] rows with skeleton rows for [pending] keys, in [keys]' order. */
  function withSkeletons(real: Row[], pending: string[], keys: string[]): Row[] {
    if (!pending.length) return real;
    const out: Row[] = [];
    for (const k of keys) {
      if (pending.indexOf(k) >= 0) out.push(skeletonRows[k] || (skeletonRows[k] = { id: k, title: "", items: [], style: k === K.CONTINUE || k === K.UP_NEXT ? "landscape" : "portrait" }));
      else { const r = real.filter((x) => x.id === k)[0]; if (r) out.push(r); }
    }
    for (const r of real) if (keys.indexOf(r.id) < 0) out.push(r);
    return out;
  }

  type FocusRef = "nav" | { row: string; key?: string; i: number; at: number } | null;
  /** What has focus now (restored by key after a redraw). */
  function focusRef(): FocusRef {
    const f = focus.element;
    if (f && nav.pills.has(f)) return "nav";
    const hit = f ? items.get(f) : undefined;
    if (hit) return { row: hit.view.row.id, key: hit.item.key, i: hit.i, at: views.indexOf(hit.view) };
    const hv = f ? holders.get(f) : undefined;
    return hv ? { row: hv.row.id, i: 0, at: views.indexOf(hv) } : null;
  }
  /** Focus back where [ref] was after [render]: the same card, else the row's place; nothing focused → the first row. */
  function refocus(ref: FocusRef): void {
    if (ref === "nav") return; // the user is in the top nav: rows arriving don't take focus
    first = true;
    let target: HTMLElement | null = null;
    if (ref) {
      const v = views.filter((x) => x.row.id === ref.row)[0];
      if (v) {
        if (ref.key) items.forEach((hit, c) => { if (!target && hit.view === v && hit.item.key === ref.key) target = c; });
        if (!target) target = v.cards[Math.min(ref.i, v.cards.length - 1)] ?? null;
      } else if (views.length) {
        // the focused row turned out empty: the row now in its place
        const w = views[Math.min(ref.at, views.length - 1)];
        target = w.cards[Math.min(w.index, w.cards.length - 1)] ?? null;
      }
    }
    if (!target && views.length) target = views[0].cards[0];
    // (still on the same card, kept by [patch]: nothing moves — a wheel-scrolled view stays put)
    if (target && target === focus.element && target.classList.contains("focused")) { first = false; return; }
    if (target) focus.set(target);
    else { showDetails(null, [0, 0]); focus.first("nav"); }
    first = false;
  }

  /** A step of the load: the rows so far (skeletons for [pending] ones) redrawn when they changed. */
  function showStep(step: Row[], pending: string[], keys: string[], s: ReturnType<typeof app.store.settings>): void {
    const shown = withSkeletons(visibleRows(applyHomeRows(onlineRows(step), s)), pending, keys);
    if (sameHome(shown, rows) && pending.join("\n") === pendingIds.join("\n") && lookKey() === shownLook) return;
    rows = shown;
    pendingIds = pending;
    patch();
  }

  /** A refresh asked for while a load runs (back from the player mid-load): one more after it. */
  let reload: boolean | null = null;
  async function load(keepFocus: boolean): Promise<void> {
    if (loading && !settled) { reload = !!reload || keepFocus; return; }
    // a load that only waits for input to rest (the rows on screen are in): start over now
    if (loading) { loadSeq++; poke(); }
    // (focus stays where it is through a load: on the same card / row, or in the top nav)
    if (await loadOnce()) return; // (superseded: the newer load goes on)
    while (reload !== null && alive) { reload = null; if (await loadOnce()) return; }
  }

  /** One load; true = a newer load superseded it (it stopped, leaving the screen to that one). */
  async function loadOnce(): Promise<boolean> {
    const seq = ++loadSeq;
    loading = true;
    settled = false;
    const settings = app.store.settings();
    const override = app.demo ? demoRowsParam() : null;
    const s = override ? { ...settings, homeRows: override } : settings;
    // every shown server, offline ones too: this load is how one is found offline / back (its
    // titles are filtered out below, onlineRows)
    const tracked = trackFailures(sourcesFor(app, true));
    const sources = tracked.sources;
    const offAtStart = app.demo ? [] : app.store.servers().map(configKey).filter(isServerOffline);
    const keys = enabledKeys(s.homeRows, { kinds: sources.map((x) => x.kind) });
    const tag = cacheTag(sources);
    // first load: the rows from the last visit (disk cache) show at once, then refresh in place
    if (!rows.length && !cacheTried && !app.demo) {
      cacheTried = true;
      const tokens: Record<string, string> = {};
      for (const c of app.store.servers()) tokens[configKey(c)] = c.token;
      const cached = readHomeCache(tag, undefined, tokens);
      const shown = cached ? visibleRows(applyHomeRows(onlineRows(cached), s)) : [];
      if (shown.length && cached) { rawRows = cached; rows = shown; render(); first = true; focus.set(views[0].cards[0]); first = false; }
    }
    if (!rows.length) { showDetails(null, [0, 0]); showSkeleton(); }
    // the load follows focus (homeLoadWindow.ts): the rows on screen + 2 first, the rest on idle
    const gate: LoadGate = {
      focus: () => (BROWSER_BUILD && isMobile() && nearRow) || (views[active] ? views[active].row.id : null),
      visible: () => TV_VISIBLE,
      idle: () => Date.now() - lastInput() >= IDLE_MS,
      changed: () => new Promise<void>((resolve) => {
        const done = (): void => { clearTimeout(t); if (wakeLoad === done) wakeLoad = null; resolve(); };
        const t = setTimeout(done, Math.max(0, lastInput() + IDLE_MS - Date.now()) + 20);
        wakeLoad = done;
      }),
      cancelled: () => !alive || seq !== loadSeq,
    };
    // the rows on screen stay until each one's refresh lands; skeleton rows stay skeletons
    const previous = rawRows.filter((r) => pendingIds.indexOf(r.id) < 0);
    let next: Row[] = [];
    try {
      if (app.demo) await demoReady();
      next = await loadHome(sources, keys, { ...loadOptions(s), gate, previous, unknown: pendingIds.slice() }, (step, done, info) => {
        if (!alive || seq !== loadSeq) return;
        rawRows = step;
        if (info && info.settled) settled = true;
        // (the card menu stays over the rows as they are; the last step redraws below)
        if (!done && !menu) showStep(step, info ? info.pending : [], keys, s);
      });
    } catch { next = []; }
    if (!alive || seq !== loadSeq) return true;
    loading = false;
    settled = false;
    lastLoadAt = Date.now();
    rawRows = next;
    // offline when this load began, not listed by it, back now (the probe, meanwhile): once more
    const listed = tracked.listed();
    if (offAtStart.some((k) => !isServerOffline(k) && listed.indexOf(k) < 0)) reload = true;
    // every server failed (HomeViewModel `offline`): keep what is on screen, say so when Home is
    // empty, and try again
    offline = tracked.allFailed();
    if (retryTimer) { clearTimeout(retryTimer); retryTimer = null; }
    if (offline) retryTimer = setTimeout(() => { retryTimer = null; if (alive) void load(true); }, RETRY_MS);
    // the next visit starts from these rows (not after every server failed: the old ones stay)
    if (!offline && !app.demo) writeHomeCache(tag, next, app.store.servers().map((c) => c.token));
    const final = visibleRows(applyHomeRows(onlineRows(next), s));
    const hadSkeletons = pendingIds.length > 0;
    pendingIds = [];
    if (!final.length && !rows.some((r) => r.items.length > 0)) {
      // the empty hint, now that loading is over
      hideSkeleton(); rows = []; render(); shownKey = "\u0000"; showDetails(null, [0, 0]); focus.first("nav");
      return false;
    }
    // (servers found offline: their titles leave the rows on screen too)
    if (offline && rows.length && !offlineKinds().length && !hadSkeletons) return false;
    // a refresh that found nothing new leaves the rows on screen as they are: no rebuild, so no
    // artwork flashing back in (a Display setting changed: rebuild)
    if (!hadSkeletons && sameHome(final, rows) && lookKey() === shownLook) return false;
    rows = final;
    patch();
    return false;
  }

  /** The title with every copy Home knows of (any row), this card's copy first: Details' version picker. */
  function withVersions(item: MediaItem): MediaItem {
    const all: MediaItem[] = [item];
    for (const r of rows) for (const it of r.items) for (const v of it.versions ?? [it]) {
      if (sameTitle(item, v) && all.every((x) => x.key !== v.key && x.kind !== v.kind)) all.push(v);
    }
    return all.length > 1 ? { ...item, versions: all, alsoOn: all.slice(1).map((v) => v.kind) } : item;
  }

  /** OK on a card: a collection opens the collection, anything else its Details. */
  function open(item: MediaItem): void {
    if (item.type === "collection") app.push(collectionScreen(app, item, scale));
    else app.push(detailsScreen(app, withVersions(item), scale));
  }

  async function play(item: MediaItem, startMs?: number): Promise<void> {
    // nothing to play on a collection or a Watchlist title in no library: open it instead
    if (!onAServer(item)) { open(item); return; }
    await playItem(app, item, routed, undefined, startMs);
  }

  let noticeTimer: ReturnType<typeof setTimeout> | undefined;
  function say(text: string): void {
    notice.textContent = text;
    notice.classList.add("on");
    if (noticeTimer) clearTimeout(noticeTimer);
    noticeTimer = setTimeout(() => notice.classList.remove("on"), 2600);
  }

  // ── card long-press menu (CardMenu: hold OK ≥ 450 ms / Magic Remote long click) ─────────
  let menu: CardMenu | null = null;
  function openMenu(c: HTMLElement): boolean {
    const it = items.get(c);
    if (!it || menu) return false;
    menu = openCardMenu({
      app, host: el, item: it.item, place: "home", card: c,
      play: (target, startMs) => { void play(target, startMs); },
      details: () => open(it.item),
      changed: () => { void load(true); },
      // Identify / Refresh / Unmatch: the rows load again, so the title's copies merge (or split)
      matched: () => { void load(true); },
      // Delete…: the deleted copies' cards go at once, then the rows load again (a row refills)
      deleted: () => { dropDeleted(); void load(true); },
      closed: () => { menu = null; },
      say,
    });
    return true;
  }

  /** [rs] without what was deleted this session (Delete…), empty rows dropped. */
  function visibleRows(rs: Row[]): Row[] {
    return rs.map((r) => { const it = hideDeleted(r.items); return it === r.items ? r : { ...r, items: it }; }).filter((r) => r.items.length > 0);
  }
  /** Take deleted copies off the rows on screen now; focus stays in the same row. */
  function dropDeleted(): void {
    const cur = focus.element ? items.get(focus.element) : undefined;
    const next = visibleRows(rows);
    if (next.length === rows.length && next.every((r, i) => r === rows[i])) return;
    rows = next;
    render();
    const v = cur ? views.filter((x) => x.row.id === cur.view.row.id)[0] : views[0];
    const target = v ? v.cards[Math.min(cur ? cur.view.index : 0, v.cards.length - 1)] : null;
    if (target) focus.set(target);
    else { showDetails(null, [0, 0]); focus.first("nav"); }
  }

  const routed: Screen = {
    el,
    screensaver: true,
    themeItem: () => themeFocused,
    themeDelayMs: HOME_DWELL_MS,
    themeVolume: HOME_VOLUME,
    enter() {
      // first show: load; back from the player / settings: refresh resume points, keep focus
      void load(!first || rows.length > 0);
      void loadFavorites(app); // the ♡ badges, the Details button (once per set of servers)
      void primeMatchCaps(app); // may this user Identify titles (card menu)? asked once per session
    },
    longPress: (c: HTMLElement) => openMenu(c),
    // browser, mouse: a row's ‹ › scroll it by most of a screen (focus stays)
    pointerClick(t: Element) {
      const arrow = BROWSER_OR_TEST && !menu ? t.closest(".row-arrow") : null;
      if (!arrow) return false;
      const v = views.filter((x) => x.el === arrow.parentElement)[0];
      if (v) wheelRow(v, (arrow.getAttribute("data-dir") === "prev" ? -1 : 1) * (stageW() - EDGE * 2) * 0.8);
      return true;
    },
    wheel(dx: number, dy: number, target: Element | null) {
      noteInput();
      if (menu || (BROWSER_BUILD && isMobile())) return false; // nothing scrolls under the menu; mobile scrolls natively
      if (horizontal(dx, dy)) {
        const rowEl = target ? target.closest(".row") : null;
        const v = views.filter((x) => x.el === rowEl)[0];
        if (v) wheelRow(v, dx);
      } else wheelRows(dy);
      return true;
    },
    action(a: Action, repeat: boolean) {
      noteInput(); // (the lazy load waits for input to rest; key events note it too)
      if (menu) return menu.action(a, repeat);
      const f = focus.element;
      const onNav = !!f && nav.pills.has(f);
      // a row still loading: its ends are walls too (nothing to move along yet)
      if ((a === "left" || a === "right") && f && holders.has(f)) return true;
      if (a === "down" && onNav) {
        const v = views[active];
        if (v) focus.set(v.cards[Math.min(v.index, v.cards.length - 1)]);
        return true;
      }
      const onBanner = !!f && f === bannerBtn;
      if (onBanner && a === "down") {
        const v = views[active];
        if (v) focus.set(v.cards[Math.min(v.index, v.cards.length - 1)]);
        return true;
      }
      if (onBanner && a === "ok") { signInAgain(); return true; }
      if (a === "up" && !onNav && active === 0 && bannerBtn && !onBanner) { focus.set(bannerBtn); return true; }
      if (a === "up" && !onNav && active === 0) {
        focus.set(Array.prototype.filter.call(nav.el.children, (p: HTMLElement) => p.classList.contains("active"))[0] as HTMLElement);
        return true;
      }
      const cur = f ? items.get(f) : undefined;
      if ((a === "left" || a === "right") && cur) {
        // a carousel's ends are walls
        const next = cur.view.cards[cur.i + (a === "left" ? -1 : 1)];
        if (next) focus.set(next);
        return true;
      }
      if ((a === "up" || a === "down") && !onNav) {
        // rows keep their own card (Android's per-row focus memory; a new row starts at its first card)
        const v = views[active + (a === "up" ? -1 : 1)];
        if (v) focus.set(v.cards[Math.min(v.index, v.cards.length - 1)]);
        return true;
      }
      if (a === "left" || a === "right" || a === "up" || a === "down") { focus.move(a); return true; }
      if (a === "ok") {
        if (f && onNav) {
          const tab = nav.pills.get(f);
          if (tab === "settings") app.push(settingsScreen(app));
          else if (tab === "home") { const v = views[active]; if (v) focus.set(v.cards[v.index]); }
          else if (tab) openTab(app, tab);
          else say("Coming soon to the TV app");
          return true;
        }
        // OK opens Details on key-up (as on Android); held ≥ 450 ms opens the card menu; Play on
        // the remote plays straight away
        const it = f ? items.get(f) : undefined;
        if (it && f) holdOk.press(() => { if (focus.element === f && !menu) open(it.item); }, () => { openMenu(f); }, repeat);
        return true;
      }
      // the remote's Play: the focused title plays (Settings → Resume applies; a show its first
      // unwatched episode); a collection / Watchlist title opens. Android HomeScreen does the same
      if (a === "play" || a === "playpause") {
        const it = f ? items.get(f) : undefined;
        if (it) void play(it.item);
        return true;
      }
      return false;
    },
    destroy() {
      alive = false;
      poke(); // a lazy load waiting for input to rest stops now
      if (BROWSER_BUILD) unobserve.forEach((u) => u());
      unwatchOffline();
      unwatchAuth();
      holdOk.cancel();
      status.destroy();
      ambient.destroy();
      backdrop.destroy();
      if (detailsTimer) clearTimeout(detailsTimer);
      if (colorTimer) clearTimeout(colorTimer);
      if (noticeTimer) clearTimeout(noticeTimer);
      if (retryTimer) clearTimeout(retryTimer);
      clearInterval(refreshTimer);
    },
  };
  if (BROWSER_OR_TEST) routed.route = "";
  return routed;
}

// ── cards (PosterCard.kt) ───────────────────────────────────────────────────────────────

export function cardArt(item: MediaItem, land: boolean): string | undefined {
  if (land) return item.type === "episode" ? item.still ?? item.thumb ?? item.backdrop ?? item.poster : item.backdrop ?? item.thumb ?? item.poster;
  return item.poster ?? item.thumb ?? item.backdrop;
}

export function card(item: MediaItem, row: string, land: boolean, w: number, hh: number, enterDelay: number, deferArt = false): HTMLElement {
  const art = h("div", { class: "pc-art" });
  const c = h("div", { class: `pcard${land ? " pc-land" : ""}${enterDelay >= 0 ? " pc-enter" : ""}`, "data-row": row, style: `width:${w}px;height:${hh}px${enterDelay >= 0 ? `;animation-delay:${enterDelay}ms` : ""}` },
    art, h("div", { class: "pc-scrim" }));
  // ask for the zoomed on-screen size, so the 1.1× card stays sharp
  const src = artUrl(cardArt(item, land), w * 1.1, hh * 1.1);
  if (spoilerArt(item, land)) c.classList.add("pc-spoiler"); // Display → Blur unwatched episode images (styles.css)
  // loading: a shimmer on the card's base; no art / failed: a gradient (Android PosterCard
  // SkeletonBlock / FallbackArt); a row card adopts its art's real shape (see adoptAspect)
  if (src) c.classList.add("pc-loading");
  else c.classList.add("pc-fallback");
  if (src && deferArt) c.setAttribute("data-art", src);
  else if (src) revealArt(art, src, (img) => artSettled(c, img, land));
  if (isNew(item)) c.appendChild(h("div", { class: "pc-new", text: "NEW" }));
  else if (cardLook().watchedBadges) { const b = watchedBadge(item); if (b) c.appendChild(b); }
  c.appendChild(h("div", { class: "pc-text" }, h("b", { text: cardTitle(item) }), sub(item, land) ? h("span", { text: sub(item, land) }) : null));
  c.appendChild(sourceBadges(item.kind, item.alsoOn ?? []));
  favoriteBadge(c, item); // ♡ top-left, after the NEW tag / watched badge
  const p = progress(item);
  if (p > 0) c.appendChild(h("div", { class: "pc-clip" }, h("div", { class: "pc-bar" }, h("i", { style: `width:${(p * 100).toFixed(2)}%` }))));
  return c;
}

/**
 * Watched tick / unwatched count, top-left (Marks.WatchedBadge, 13 dp; styles/browse.css). Every
 * card() gets it unless Display → Watched badges is off. Null when there is nothing to badge.
 */
export function watchedBadge(item: MediaItem, on?: ServerKind[]): HTMLElement | null {
  if (!item.played && (item.unwatched ?? 0) > 0) {
    const n = item.unwatched as number;
    return h("div", { class: "pc-count", text: n > 99 ? "99+" : String(n) });
  }
  if (!item.played) return null;
  const b = h("div", { class: "pc-watched" });
  b.innerHTML = '<svg viewBox="0 0 26 26"><path d="M7 13.5L11.4 17.7L19.2 8.8"/></svg>';
  // under the tick: the marks of the servers it was watched on (Android WatchedBadge; one server: none)
  const kinds = serverMarks() ? (on && on.length ? on : watchedKinds(item)) : [];
  if (kinds.length) {
    b.classList.add("marks");
    if (kinds.length > 1) b.style.width = `${Math.max(26, 13 * kinds.length + 3 * (kinds.length - 1) + 10.4)}px`;
    b.appendChild(h("i", { class: "pc-wline" }));
    const row = h("span", { class: "pc-wmarks" });
    kinds.forEach((k) => row.appendChild(serverGlyph(k, "pc-wmark")));
    b.appendChild(row);
  }
  return b;
}

/** Where [item] is watched: its played copies' servers (alphabetical; Android WatchedAnywhere.watchedOn). */
export function watchedKinds(item: MediaItem): ServerKind[] {
  const copies = item.versions && item.versions.length ? item.versions : [item];
  const kinds = copies.filter((v) => v.played).map((v) => v.kind);
  if (item.played && kinds.indexOf(item.kind) < 0) kinds.push(item.kind);
  return kinds.filter((k, i) => kinds.indexOf(k) === i).sort();
}

/** Home with nothing to show (HomeScreen.EmptyDetails): every server failed, or simply empty. */
export function emptyHint(offline: boolean): string {
  return offline ? "Can't reach your server — retrying…" : "Nothing to show yet";
}

const lookKey = (): string => { const l = cardLook(); return [l.landscape, l.watchedBadges, l.blurUnwatched, l.hideSummaries].join(); };

/** Library rows (not Continue Watching / Up Next) follow Display → Card artwork (HomeScreen.displayRows). */
export function rowLandscape(row: Pick<Row, "id" | "style">): boolean {
  if (row.style === "landscape" || row.id === K.CONTINUE || row.id === K.UP_NEXT) return true;
  return cardLook().landscape;
}

/** A card made with deferred artwork starts loading it. */
export function hydrateArt(c: HTMLElement): void {
  const src = c.getAttribute("data-art");
  if (!src) return;
  c.removeAttribute("data-art");
  const art = c.querySelector(".pc-art") as HTMLElement | null;
  if (art) revealArt(art, src, (img) => artSettled(c, img, c.classList.contains("pc-land")));
}

/**
 * A card's art arrived ([img]) or failed (null): the shimmer stops (failed: the gradient). A row
 * card (`data-adopt`) whose art is clearly another shape than the row's (> 15 % off) takes the
 * art's ratio (0.6 – 1.85), as Android PosterCard's onAspect: its width settles with the size
 * spring and the row hears a `pc-aspect` event (its scroll maths use the new width).
 */
function artSettled(c: HTMLElement, img: HTMLImageElement | null, land: boolean): void {
  c.classList.remove("pc-loading");
  if (!img) { c.classList.add("pc-fallback"); return; }
  if (!c.hasAttribute("data-adopt") || c.classList.contains("pc-spoiler") || !img.naturalWidth || !img.naturalHeight) return;
  const base = land ? 16 / 9 : 2 / 3;
  const a = img.naturalWidth / img.naturalHeight;
  if (Math.abs(a - base) / base <= 0.15) return;
  const hh = parseFloat(c.style.height) || 0;
  if (!hh) return;
  const w = Math.round(hh * Math.max(0.6, Math.min(1.85, a)) * 10) / 10;
  c.style.width = `${w}px`;
  const ev = document.createEvent("CustomEvent"); // (old TV browsers: initCustomEvent, not `new CustomEvent`)
  ev.initCustomEvent("pc-aspect", true, false, w);
  c.dispatchEvent(ev);
}

/** Source marks, alphabetical (Emby, Jellyfin, Plex), fanned like a stack when there are several. */
function sourceBadges(primary: ServerKind, others: ServerKind[]): HTMLElement {
  if (!serverMarks()) return h("div", { class: "pc-badges" }); // one server: no mark
  const kinds = others.concat(primary).filter((k, i, a) => a.indexOf(k) === i).sort();
  if (kinds.length === 1) return h("div", { class: "pc-badges" }, h("span", { class: "pc-badge single" }, serverGlyph(primary)));
  const wrap = h("div", { class: "pc-badges", style: `width:${(26 + 18.72 * (kinds.length - 1)).toFixed(1)}px` });
  kinds.forEach((k, i) => wrap.appendChild(h("span", { class: "pc-badge stacked", style: `left:${(18.72 * i).toFixed(1)}px` }, serverGlyph(k))));
  return wrap;
}

export function isNew(item: MediaItem, now = Date.now()): boolean {
  if (!item.addedAt || item.played || (item.positionMs ?? 0) > 0) return false;
  const age = now - item.addedAt;
  return age >= 0 && age <= NEW_WINDOW_MS;
}

// ── formatting (components/Format.kt) ──────────────────────────────────────────────────

/** "2h 46m", "52m", "2h". */
export function runtime(ms?: number): string | null {
  if (!ms) return null;
  const m = Math.floor(ms / 60_000);
  if (m <= 0) return null;
  if (m < 60) return `${m}m`;
  return m % 60 === 0 ? `${Math.floor(m / 60)}h` : `${Math.floor(m / 60)}h ${m % 60}m`;
}

/** "1h 06m left" / "34m left" (titleMeta.ts; null = no progress bar on the hero either). */
export function timeLeft(item: MediaItem): string | null {
  return timeLeftText(item.durationMs, item.positionMs);
}

export function cardTitle(item: MediaItem): string { return item.type === "episode" ? item.seriesTitle ?? item.title : item.title; }

/** Card second line ("Movie · 2h 46m", "S2 · E4 · Woe's Hollow", "13 unwatched"). */
export function sub(item: MediaItem, long: boolean): string | null {
  if (!inLibrary(item)) return NOT_IN_LIBRARY;
  if (item.type === "collection") return collectionSize(item);
  if (item.type === "episode") return [episodeCode(item), long && item.title ? item.title : null].filter(Boolean).join(" · ") || null;
  if (item.type === "movie") return ["Movie", long ? runtime(item.durationMs) : null].filter(Boolean).join(" · ");
  if (item.type === "show") return item.unwatched && item.unwatched > 0 ? `${item.unwatched} unwatched` : "Series";
  return null;
}

/** "Collection · 4 titles" (Format.collectionSize). */
export function collectionSize(item: MediaItem): string {
  const n = item.childCount ?? 0;
  return ["Collection", n > 0 ? (n === 1 ? "1 title" : `${n} titles`) : null].filter(Boolean).join(" · ");
}

/** One part of the hero's meta line; a [soft] part (genre, episode name) gives up its room first. */
export interface MetaPart { text: string; soft?: boolean }

/** "2024 · 2h 4m · Drama · PG-13 · ★ 7.4" (episodes lead with S·E · name) — Android DetailsBlock.metaParts. */
export function metaParts(item: MediaItem): MetaPart[] {
  const out: MetaPart[] = [];
  if (item.type === "collection") return [{ text: collectionSize(item) }];
  if (item.type === "episode") {
    const code = episodeCode(item);
    if (code) out.push({ text: code });
    if (item.title) out.push({ text: item.title, soft: true });
  } else if (item.year) out.push({ text: String(item.year) });
  const rt = runtime(item.durationMs);
  if (rt) out.push({ text: rt });
  if (item.type !== "episode" && item.genres && item.genres[0]) out.push({ text: item.genres[0], soft: true });
  if (item.rating) out.push({ text: item.rating });
  const score = scoreText(item.score);
  if (score) out.push({ text: score });
  if (!inLibrary(item)) out.push({ text: NOT_IN_LIBRARY });
  return out;
}

export function detailsContent(item: MediaItem): HTMLElement {
  // one server: no "JELLYFIN" source label (the line keeps its height: chips only)
  const src = h("div", { class: "hero-source" }, serverMarks() ? h("span", { class: "src", text: KIND_LABEL[item.kind].toUpperCase() }) : null);
  for (const chip of item.chips ?? []) src.appendChild(h("span", { class: "chip-t", text: chip }));
  const other = (item.alsoOn ?? [])[0];
  if (other) src.appendChild(h("span", { class: "also" }, "also on", serverGlyph(other, "also-mark"), KIND_LABEL[other]));
  const meta = h("div", { class: "hero-meta" });
  // each part carries its leading dot, so a part squeezed to nothing takes its dot with it; a
  // line too long for its room is cut at its end like Android's (no lone "·", ui/metaFit.ts)
  const parts = h("span", { class: "parts" });
  metaParts(item).forEach((p, i) => {
    parts.appendChild(h("span", { class: p.soft ? "part soft" : "part" }, i > 0 ? h("span", { class: "dot", text: "·" }) : null, h("span", { class: "t", text: p.text })));
  });
  meta.appendChild(parts);
  keepFitted(meta, () => fitHeroParts(parts));
  // the bar shows exactly when there is a time left to show; both keep their room (styles.css)
  const tl = item.played ? null : timeLeft(item);
  if (tl) {
    meta.appendChild(h("span", { class: "prog" }, h("i", { style: `width:${(progress(item) * 100).toFixed(2)}%` })));
    meta.appendChild(h("span", { class: "left", text: tl }));
  }
  // Display → Hide unwatched episode summaries (Format.summaryHidden)
  const overview = summaryHidden(item) ? "" : (item.overview ?? "").replace(/\n/g, " ").trim();
  return h("div", { class: "details-content" },
    // the title's logo replaces the name once loaded (ui/titleLogo.ts); the name's box keeps the layout
    homeLogo(titleOrLogo(item.versions || [item], cardTitle(item),
      h("div", { class: "hero-head" }, src, h("div", { class: "hero-title", text: cardTitle(item) })),
      undefined, serverMarks() ? logoBadge(item) : undefined)), meta,
    overview ? h("div", { class: "hero-text", text: overview }) : null);
}

/** The server mark(s) over the logo's top-left corner (Android LogoServerBadge). */
function logoBadge(item: MediaItem): HTMLElement {
  const b = h("div", { class: "logo-badge" }, serverGlyph(item.kind, "logo-badge-mark"));
  const other = (item.alsoOn ?? [])[0];
  if (other) b.appendChild(serverGlyph(other, "logo-badge-mark"));
  return b;
}

/** Home: the logo replaces the source line AND the name, top-aligned in their joint box with
 *  space left below it (styles.css `.tl-home`, Android TitleLogo.HOME_HEIGHT_FACTOR). */
function homeLogo(wrap: HTMLElement): HTMLElement { wrap.classList.add("tl-home"); return wrap; }

// ── ambient colour (LumenTV's pick: vibrant → light vibrant → muted → dominant) ─────────

const colorCache: Record<string, string> = {};

/**
 * The ambient colour of [item]'s art: the art's own pixels (Palette pick), else — when the server
 * doesn't let the page read them (CORS) or there is no art — the colours the server sends in its
 * metadata (ambientHints.ts), else the default glow.
 */
export function dominantColor(key: string, url: string | undefined, item?: MediaItem, app?: App): Promise<string> {
  if (colorCache[key]) return Promise.resolve(colorCache[key]);
  const fallback = (): Promise<string> => metadataColor(item, app)
    .then((c) => (c ? (colorCache[key] = c) : DEFAULT_AMBIENT), () => DEFAULT_AMBIENT);
  if (!url) return fallback();
  return pixelColor(url).then((c) => (c ? (colorCache[key] = c) : fallback()));
}

/** Palette pick of the image's pixels; null when they can't be read. */
function pixelColor(url: string): Promise<string | null> {
  return new Promise((resolve) => {
    const img = new Image();
    if (url.indexOf("data:") !== 0) img.crossOrigin = "anonymous";
    img.onload = () => {
      try {
        // Palette.resizeBitmapArea(48 × 48), keeping the art's aspect
        const k = Math.sqrt((48 * 48) / Math.max(1, img.width * img.height));
        const w = Math.max(1, Math.round(img.width * Math.min(1, k))), hh = Math.max(1, Math.round(img.height * Math.min(1, k)));
        const cv = document.createElement("canvas");
        cv.width = w; cv.height = hh;
        const g = cv.getContext("2d");
        if (!g) throw new Error("no canvas");
        g.drawImage(img, 0, 0, w, hh);
        resolve(pickColor(g.getImageData(0, 0, w, hh).data));
      } catch { resolve(null); } // tainted canvas: the server doesn't allow reading the pixels
    };
    img.onerror = () => resolve(null);
    img.src = url;
  });
}

/** The colour from the server's metadata: Jellyfin BlurHash, Plex UltraBlur (from the item, else
 *  asked from the server once). undefined = none. */
async function metadataColor(item: MediaItem | undefined, app: App | undefined): Promise<string | undefined> {
  if (!item) return undefined;
  const bh = blurHashPixels(item.blurHash);
  if (bh) return pickColor(bh);
  let ub = item.ultraBlur;
  if (!ub && item.kind === "plex" && item.artPath && app && !app.demo) {
    const api = app.apis().find((a): a is PlexApi => a instanceof PlexApi && a.cfg.machineId === item.serverId);
    ub = api ? await api.ultraBlur(item.artPath).catch(() => undefined) : undefined;
    item.ultraBlur = ub ?? [];
  }
  return ub && ub.length ? pickColor(colorsPixels(ub)) : undefined;
}

/**
 * androidx Palette, condensed: RGB555 histogram → median cut into ≤ 12 boxes (ColorCutQuantizer)
 * → swatches; then the Vibrant target (lightness 0.3–0.7 → 0.5, saturation ≥ 0.35 → 1), falling
 * back to Light Vibrant, Muted and the dominant swatch, scored with Palette's weights
 * (saturation 0.24, lightness 0.52, population 0.24).
 */
export function pickColor(px: Uint8ClampedArray | number[], maxColors = 12): string {
  const hist: Record<number, number> = {};
  for (let i = 0; i < px.length; i += 4) {
    const k = ((px[i] >> 3) << 10) | ((px[i + 1] >> 3) << 5) | (px[i + 2] >> 3);
    hist[k] = (hist[k] || 0) + 1;
  }
  const colors = Object.keys(hist).map(Number);
  if (!colors.length) return DEFAULT_AMBIENT;
  const ch = (c: number, d: number) => (d === 0 ? c >> 10 : d === 1 ? (c >> 5) & 31 : c & 31);
  type Box = { cs: number[]; vol: number };
  const box = (cs: number[]): Box => {
    let vol = 1;
    for (let d = 0; d < 3; d++) { let lo = 31, hi = 0; for (const c of cs) { const v = ch(c, d); if (v < lo) lo = v; if (v > hi) hi = v; } vol *= hi - lo + 1; }
    return { cs, vol };
  };
  let boxes: Box[] = [box(colors)];
  while (boxes.length < maxColors) {
    boxes.sort((x, y) => y.vol - x.vol);
    const bx = boxes[0];
    if (bx.cs.length < 2) break;
    // split along the longest dimension at the population median
    let dim = 0, len = -1;
    for (let d = 0; d < 3; d++) { let lo = 31, hi = 0; for (const c of bx.cs) { const v = ch(c, d); if (v < lo) lo = v; if (v > hi) hi = v; } if (hi - lo > len) { len = hi - lo; dim = d; } }
    const sorted = bx.cs.slice().sort((x, y) => ch(x, dim) - ch(y, dim));
    const total = sorted.reduce((a, c) => a + hist[c], 0);
    let acc = 0, cut = 1;
    for (let i = 0; i < sorted.length - 1; i++) { acc += hist[sorted[i]]; if (acc >= total / 2) { cut = i + 1; break; } }
    boxes = boxes.slice(1).concat([box(sorted.slice(0, cut)), box(sorted.slice(cut))]);
  }
  const sw = boxes.map((bx) => {
    let n = 0, r = 0, g = 0, b = 0;
    for (const c of bx.cs) { const k = hist[c]; n += k; r += ch(c, 0) * k; g += ch(c, 1) * k; b += ch(c, 2) * k; }
    const rgb = [r / n, g / n, b / n].map((v) => Math.round((v * 255) / 31));
    const rr = rgb[0] / 255, gg = rgb[1] / 255, bb = rgb[2] / 255;
    const max = Math.max(rr, gg, bb), min = Math.min(rr, gg, bb), l = (max + min) / 2;
    const s = max === min ? 0 : (max - min) / (1 - Math.abs(2 * l - 1));
    return { n, rgb, s, l };
  });
  const maxN = Math.max(...sw.map((x) => x.n));
  const pick = (lMin: number, lMax: number, lT: number, sMin: number, sMax: number, sT: number) => {
    let best: (typeof sw)[0] | null = null, bestScore = -1;
    for (const x of sw) {
      if (x.l < lMin || x.l > lMax || x.s < sMin || x.s > sMax) continue;
      const score = (1 - Math.abs(x.s - sT)) * 0.24 + (1 - Math.abs(x.l - lT)) * 0.52 + (x.n / maxN) * 0.24;
      if (score > bestScore) { bestScore = score; best = x; }
    }
    return best;
  };
  const c = pick(0.3, 0.7, 0.5, 0.35, 1, 1) ?? pick(0.55, 1, 0.74, 0.35, 1, 1) ?? pick(0.3, 0.7, 0.5, 0, 0.4, 0.3)
    ?? sw.reduce((a, b) => (b.n > a.n ? b : a), sw[0]);
  return "#" + c.rgb.map((n) => (n < 16 ? "0" : "") + n.toString(16)).join("");
}

// ── misc ────────────────────────────────────────────────────────────────────────────────

export function cardScale(app: App): number {
  const q = /[?&]cards=([a-z]+|[0-9.]+)/.exec(location.search);
  if (q && /^[0-9.]+$/.test(q[1])) return Number(q[1]) || 1;
  const size = q ? q[1] : app.store.settings().cardSize ?? "l";
  return CARD_SCALE[size] ?? 1;
}

/** Same rows, same titles in the same order (a finished load that changed nothing isn't redrawn). */
function sameRows(a: Row[], b: Row[]): boolean {
  if (a.length !== b.length) return false;
  return a.every((r, i) => r.id === b[i].id && r.items.length === b[i].items.length &&
    r.items.every((t, j) => t.key === b[i].items[j].key && !!t.played === !!b[i].items[j].played && (t.positionMs ?? 0) === (b[i].items[j].positionMs ?? 0)));
}

/** Everything a card or row head shows is the same (a refresh may then keep the rows on screen). */
function sameHome(a: Row[], b: Row[]): boolean {
  if (!sameRows(a, b)) return false;
  // what the card shows: "NEW" rather than the raw added date
  const card = (t: MediaItem) => [t.title, t.seriesTitle, t.durationMs, t.unwatched, (t.alsoOn ?? []).join(","), t.thumb, t.poster, t.backdrop, isNew(t) ? 1 : 0].join("|");
  return a.every((r, i) => r.title === b[i].title && r.subtitle === b[i].subtitle && r.style === b[i].style &&
    r.items.every((t, j) => card(t) === card(b[i].items[j])));
}

/** `?demo&rows=continue,collections,genre:Drama`: preview a Home row set (demo only; nothing is stored). */
function demoRowsParam(): RowSetting[] | null {
  const m = /[?&]rows=([^&]+)/.exec(location.search);
  if (!m) return null;
  const keys = decodeURIComponent(m[1]).split(",").filter(Boolean);
  // the built-in rows not listed are off
  return keys.map((key) => ({ key, enabled: true })).concat(BUILT_IN.filter((k) => keys.indexOf(k) < 0).map((key) => ({ key, enabled: false })));
}

/** Demo art draws Manrope into canvases: wait for the faces first. */
export function demoReady(): Promise<void> {
  const fonts = (document as Document & { fonts?: { load(f: string): Promise<unknown> } }).fonts;
  if (!fonts) return Promise.resolve();
  return Promise.all([fonts.load("800 20px Manrope"), fonts.load("600 20px Manrope")]).then(() => undefined, () => undefined);
}

/**
 * The signed-out servers among [configs] (kinds in [out]), named for Home's banner: the server's
 * name, else its kind ("Jellyfin"). Pure.
 */
export function signedOutServers(configs: readonly ServerConfig[], out: readonly ServerKind[]): Array<{ kind: ServerKind; name: string }> {
  return configs.filter((c) => out.indexOf(c.kind) >= 0).map((c) => ({ kind: c.kind, name: c.serverName || KIND_LABEL[c.kind] }));
}

export function demoUsers() {
  return [
    { kind: "plex" as const, baseUrl: "", token: "", machineId: "", serverName: "Home Server", userName: "Alex" },
    { kind: "jellyfin" as const, baseUrl: "", token: "", userId: "", serverId: "", serverName: "Media Room", userName: "Alex" },
  ];
}
