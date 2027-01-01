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
import { wallDate } from "../timeZone";
import { EDGE, stageW } from "../ui/stage";
import { favoritesActive, loadFavorites } from "../favoritesStore";
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { artUrl } from "../artUrl";
import { homeCacheTag, loadHome, loadOptions, onlineRows, sourcesFor, trackFailures, type LoadGate } from "../homeLoad";
import { IDLE_MS, TV_VISIBLE } from "../homeLoadWindow";
import { lastInput, noteInput, watchInput } from "../idle";
import { activeProfile, OWNER } from "../profileScope";
import { whoIsWatchingScreen } from "./whoIsWatching";
import { readHomeCache, writeHomeCache } from "../homeCache";
import { isServerOffline, offlineKinds, onOfflineChange } from "../serverOffline";
import { onSignedOutChange, SIGNED_OUT_BODY, signedOutKinds, signedOutServers, signedOutTitle } from "../serverAuth";
import { welcomeScreen } from "./onboarding";
import { isMobile, whenNear } from "../mobile/kit";
import { HOME_DWELL_MS, HOME_VOLUME } from "../themeMusic";
import { applyHomeRows, enabledKeys, K, mergeNextEpisodes, oneContinueRow, REQUEST_ROWS } from "../homeRows";
import { requestsHub } from "../requests/hub";
import { sameHome } from "../homeDiff";
import { demoReady, demoRowsParam, demoUsers } from "../demoHome";
import { cardLook, spoilerArt } from "../prefs";
import { onAServer, sameTitle, type Row } from "../library";
import type { MediaItem, ServerKind } from "../model";
import { configKey } from "../store";
import type { Action } from "../platform";
import { Ambient, DEFAULT_AMBIENT, headerLogo, headerStatus, topNav } from "../ui/chrome";
import { clear, h, icon } from "../ui/dom";
import { togetherOf } from "../watchTogether/appHub";
import { TOGETHER } from "../watchTogether/hub";
import { optionSheet, type OptionSheet } from "../ui/optionSheet";
import { G } from "./playerOsd";
import { prefetchLogos } from "../ui/titleLogo";
import { openCardMenu, type CardMenu } from "../ui/cardMenu";
import { hideDeleted } from "../mediaDelete";
import { Focus } from "../ui/focus";
import { holdOk } from "../ui/hold";
import { scrolledBy, webPointer } from "../ui/pointer";
import { horizontal, wheelMove } from "../ui/wheel";
import { dominantColor } from "./ambientColor";
import { card, cardArt, cardScale, hydrateArt, isNew, LAND_H, placeInOrder, PORT_H, redrawCard } from "./cards";
import { favoriteBadge } from "../ui/favoriteUi";
import { collectionScreen } from "./collection";
import { detailsScreen } from "./details";
import { detailsContent } from "./heroDetails";
import { TitleBackdrop } from "../ui/titleBackdrop";
import { playItem } from "./playItem";
import { settingsScreen } from "./settings";
import { openTab } from "./tabs";
import { livePlayerScreen } from "./livePlayer";
import { liveActive, liveTvBlocked } from "../live/store";
import { musicActive } from "../music/store";
import { primeMatchCaps } from "../identify";

// Geometry (px = dp × 2), HomeScreen.kt / Rail.kt
const ANCHOR = 40;          // the focused row's heading rests here, inside the rows area
const GAP = 24;             // card spacing

/** Where a row's cards start (heading 17 dp + 13 dp gap + the 5 % the zoom grows upwards). */
const cardTop = (cardH: number) => 60 + cardH * 0.05;
/** A row's height: up to its cards, the cards, 18 dp under them. */
const rowPitch = (cardH: number) => cardTop(cardH) + cardH + 36;

/** Every server failed: Home tries again this often. */
const RETRY_MS = 30_000;
/** While Home is in front, it reloads this often (Android HomeScreen: every 5 min) … */
export const REFRESH_EVERY_MS = 5 * 60_000;
/** … unless its rows are younger than this (HomeViewModel.refreshIfStale(60 s)). */
const REFRESH_MIN_AGE_MS = 60_000;


export function homeScreen(app: App): Screen {
  const scale = cardScale(app);
  const ambient = new Ambient(DEFAULT_AMBIENT);
  // the focused title's fanart, top right behind the details block, sliding with the move (ui/titleBackdrop.ts)
  const backdrop = new TitleBackdrop();
  const nav = topNav("home", favoritesActive(app), liveActive(app), musicActive(app));
  const status = headerStatus(app.demo ? demoUsers() : app.store.servers());
  const details = h("div", { class: "details" });
  const rowsInner = h("div", { class: "rows-inner" });
  const rowsArea = h("div", { class: `rows-area${BROWSER_OR_TEST && webPointer() ? " fade-tracks" : ""}` }, rowsInner);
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
    banner.classList.toggle("wt", !out.length && !!groupBanner());
    const g = out.length ? null : groupBanner();
    if (g) {
      banner.classList.add("on");
      bannerBtn = h("div", { class: "signout-btn", "data-row": "signout", text: g.action });
      banner.append(h("div", { class: "signout-icon" }, icon(G.people, "wt-banner-glyph")),
        h("div", { class: "signout-text" }, h("b", { text: g.title }), h("span", { text: g.sub })), bannerBtn);
      if (had && focus.element === had) focus.set(bannerBtn);
      return;
    }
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
  // ── Watch together: a group is open on a Jellyfin server (or: in one that has no title yet) ──
  const together = togetherOf(app);
  let sheet: OptionSheet | null = null;
  function groupBanner(): { title: string; sub: string; action: string } | null {
    if (together.active) return together.idle ? { title: together.name || TOGETHER.title, sub: TOGETHER.idle, action: "Leave" } : null;
    const n = together.groups.length;
    if (!n) return null;
    const g = together.groups[0].info;
    return n > 1 ? { title: TOGETHER.title, sub: `${n} groups are open`, action: "Show" }
      : { title: g.name || TOGETHER.title, sub: `Watching together: ${g.people.join(", ")}`, action: "Join" };
  }
  function openGroup(): void {
    if (together.active) { together.leave(TOGETHER.left); return; }
    const open = together.groups.slice();
    if (open.length === 1) { void together.join(open[0]); return; }
    const done = () => { sheet = null; if (bannerBtn) focus.set(bannerBtn); };
    sheet = optionSheet(el, TOGETHER.title, open.map((g) => g.info.name), -1, (i) => { done(); void together.join(open[i]); }, done);
  }
  const offTogether = together.onChange(() => { if (alive && !sheet) renderBanner(); });

  /** The banner's button: Settings → Servers on that server's card, its sign-in started. */
  function signInAgain(): void {
    if (!bannerKind) return;
    app.push(settingsScreen(app, "servers", bannerKind));
    app.push(activeProfile() !== OWNER ? whoIsWatchingScreen(app) : welcomeScreen(app, true, bannerKind)); // another person: picked again, they sign in again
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
  /** … and the rows it hadn't loaded yet ([pendingIds] = as drawn: Continue Watching and Up Next may be one). */
  let rawPending: string[] = [];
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
  /** … and where the load goes on from: several come near at once, so the first of them still loading that isn't scrolled past. */
  const near: Record<string, boolean> = {};
  function nearFocus(): string | null {
    const v = views.filter((x) => near[x.row.id] && pendingIds.indexOf(x.row.id) >= 0 && x.el.getBoundingClientRect().bottom >= 0)[0];
    return v ? v.row.id : nearRow;
  }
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
    const x = Math.max(0, Math.min(leftOf(view.widths, i), rowContent(view) - stageW()));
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
    const left = leftOf(view.widths, i);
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

  /** Where card [i] starts in its carousel. */
  function leftOf(widths: number[], i: number): number {
    let left = 0;
    for (let k = 0; k < i; k++) left += widths[k] + GAP;
    return left;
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
    const hour = wallDate(Date.now()).getUTCHours();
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
   * HomeSkeletonRows: Continue Watching thumbs — Up Next too where it is a row of its own —, then library rows as Display → Card
   * artwork draws it); the first real rows replace them (render), fading them out.
   */
  let skel: HTMLElement | null = null;
  function showSkeleton(): void {
    if (skel) return;
    skel = h("div", { class: "home-skel" });
    let y = 0;
    [true, !oneContinueRow(app.store.settings()) || cardLook().landscape, cardLook().landscape].forEach((land, r) => {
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
   * the rows that changed are touched, card by card ([updateRow]); the others stay exactly where
   * they are in the page (putting an element back in, even at the same place, replays its
   * animations and blinks its artwork). Focus stays on the same card / row.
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
    for (const row of rows) {
      const v = old[row.id];
      if (!keep(v, row) && !(v && canUpdate(v, row))) continue;
      if (v.row !== row) { if (sameHome([v.row], [row])) adoptItems(v, row); else updateRow(v, row); }
      kept.push(v);
      delete old[row.id];
    }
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
      if (v.top !== nextTop) { v.top = nextTop; v.el.style.top = `${ANCHOR + nextTop}px`; }
      views.push(v);
      nextTop += rowPitch(v.cardH);
    }
    placeInOrder(rowsInner, views.map((v) => v.el)); // (document order = row order)
    restack(activeId);
    refocus(ref);
  }

  /** [v] can show [row] by changing its cards only: both real rows, with cards of the same shape. */
  function canUpdate(v: RowView, row: Row): boolean {
    return !holders.has(v.cards[0]) && pendingIds.indexOf(row.id) < 0 && row.items.length > 0 && rowLandscape(v.row) === rowLandscape(row);
  }

  /** The same cards, fresh data behind them (what a press opens / plays). */
  function adoptItems(v: RowView, row: Row): void {
    v.row = row;
    row.items.forEach((it, i) => items.set(v.cards[i], { item: it, view: v, i }));
  }

  /**
   * [row]'s new content in the row on screen: a title that stays keeps its card (only what changed
   * on it is redrawn, its artwork isn't loaded again), titles gone leave, new ones come in at their
   * place. The carousel stays on the card it was on.
   */
  function updateRow(v: RowView, row: Row): void {
    const land = rowLandscape(row);
    const cardW = Math.round(v.cardH * (land ? 16 / 9 : 2 / 3) * 10) / 10;
    const at = v.row.items[v.index] ? v.row.items[v.index].key : "";
    const before = leftOf(v.widths, v.index);
    const sig = (it: MediaItem) => cardSig(row.id, it, land, cardW, v.shownH);
    const old: Record<string, { c: HTMLElement; item: MediaItem; w: number }> = {};
    v.cards.forEach((c, i) => { const hit = items.get(c); if (hit) old[hit.item.key] = { c, item: hit.item, w: v.widths[i] }; items.delete(c); });
    const cards: HTMLElement[] = [];
    const widths: number[] = [];
    row.items.forEach((it, i) => {
      const o = old[it.key];
      delete old[it.key];
      let c: HTMLElement;
      const sameArt = !!o && cardArt(o.item, land) === cardArt(it, land) && spoilerArt(o.item, land) === spoilerArt(it, land);
      if (o && sameArt) {
        c = o.c;
        if (sig(o.item) !== sig(it)) redrawCard(c, card(it, row.id, land, cardW, v.shownH, -1, true));
        favoriteBadge(c, it);
      } else {
        c = card(it, row.id, land, cardW, v.shownH, -1, !v.hydrated);
        c.setAttribute("data-adopt", "1");
        if (o && o.c.parentNode) o.c.parentNode.removeChild(o.c);
      }
      items.set(c, { item: it, view: v, i });
      cards.push(c);
      widths.push(o && sameArt ? o.w : cardW);
    });
    Object.keys(old).forEach((k) => { const c = old[k].c; if (c.parentNode) c.parentNode.removeChild(c); });
    placeInOrder(v.track, cards);
    const b = v.el.querySelector(".row-head b");
    if (b && b.textContent !== row.title) b.textContent = row.title;
    if (v.row.subtitle !== row.subtitle) {
      const head = v.el.querySelector(".row-head") as HTMLElement;
      const sub = head.querySelector("span");
      if (sub) head.removeChild(sub);
      if (row.subtitle) head.appendChild(h("span", { text: row.subtitle }));
    }
    v.row = row; v.cards = cards; v.widths = widths;
    const moved = row.items.map((it) => it.key).indexOf(at);
    v.index = moved >= 0 ? moved : Math.min(v.index, cards.length - 1);
    if (BROWSER_BUILD && isMobile()) return; // (scrolls natively)
    // titles came in or left before it: the carousel jumps along, so that it stays where it is on screen
    const x = Math.max(0, Math.min(v.scrollX + leftOf(widths, v.index) - before, rowContent(v) - stageW()));
    if (x === v.scrollX) return;
    v.scrollX = x;
    v.track.style.transition = "none";
    v.track.style.transform = `translate3d(${-x}px, 0, 0)`;
    void v.track.offsetWidth;
    v.track.style.transition = "";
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
    // browser, mouse: ‹ › on the row's ends while hovered (a plain wheel only scrolls down). The
    // left-edge fade then sits on the cards alone (.track-fade), so it never covers the ‹ button
    if (BROWSER_OR_TEST && webPointer()) {
      const fade = h("div", { class: "track-fade" });
      rowEl.replaceChild(fade, track);
      fade.appendChild(track);
    }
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
    // the entrance plays once: a card moved within the page later must not play it again
    track.addEventListener("animationend", (e) => { const t = e.target as HTMLElement; if (t.classList.contains("pc-enter")) { t.classList.remove("pc-enter"); t.style.animationDelay = ""; } });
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
    if (BROWSER_BUILD && isMobile()) unobserve.push(whenNear(rowEl, el, () => { nearRow = row.id; near[row.id] = true; poke(); }));
    nextTop = y + rowPitch(cardH);
  }

  /** Placeholder rows, one per key (the same object each step: an unchanged step stays unchanged). */
  const skeletonRows: Record<string, Row> = {};
  /** [real] rows with skeleton rows for [pending] keys, in [keys]' order. */
  function withSkeletons(real: Row[], pending: string[], keys: string[]): Row[] {
    if (!pending.length) return real;
    const out: Row[] = [];
    for (const k of keys) {
      if (pending.indexOf(k) >= 0) out.push(skeletonRows[k] || (skeletonRows[k] = { id: k, title: "", items: [], style: k === K.CONTINUE || k === K.UP_NEXT || k === K.ON_NOW ? "landscape" : "portrait" }));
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

  /** [rs] as Home shows them: Settings → Home's rows and filters, then Up Next inside Continue Watching. */
  function shownRows(rs: Row[], s: ReturnType<typeof app.store.settings>): Row[] {
    const two = visibleRows(applyHomeRows(onlineRows(rs), s));
    return oneContinueRow(s) ? mergeNextEpisodes(two).rows : two;
  }

  /** A step of the load: the rows so far (skeletons for [pending] ones) redrawn when they changed. */
  function showStep(step: Row[], pending: string[], keys: string[], s: ReturnType<typeof app.store.settings>): void {
    const two = withSkeletons(visibleRows(applyHomeRows(onlineRows(step), s)), pending, keys);
    const one = oneContinueRow(s) ? mergeNextEpisodes(two, pending) : { rows: two, pending };
    const shown = one.rows;
    pending = one.pending;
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
    const requests = requestsHub(app);
    const keys = enabledKeys(s.homeRows, { kinds: sources.map((x) => x.kind), liveTv: !liveTvBlocked() }).filter((k) => requests.connected || REQUEST_ROWS.indexOf(k) < 0);
    const tag = homeCacheTag(sources);
    // first load: the rows from the last visit (disk cache) show at once, then refresh in place
    if (!rows.length && !cacheTried && !app.demo) {
      cacheTried = true;
      const tokens: Record<string, string> = {};
      for (const c of app.store.servers()) tokens[configKey(c)] = c.token;
      const cached = readHomeCache(tag, undefined, tokens);
      const shown = cached ? shownRows(cached, s) : [];
      if (shown.length && cached) { rawRows = cached; rows = shown; render(); first = true; focus.set(views[0].cards[0]); first = false; }
    }
    if (!rows.length) { showDetails(null, [0, 0]); showSkeleton(); }
    // the load follows focus (homeLoadWindow.ts): the rows on screen + 2 first, the rest on idle
    const gate: LoadGate = {
      focus: () => (BROWSER_BUILD && isMobile() && nearFocus()) || (views[active] ? views[active].row.id : null),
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
    const previous = rawRows.filter((r) => rawPending.indexOf(r.id) < 0);
    let next: Row[] = [];
    try {
      if (app.demo) await demoReady();
      next = await loadHome(sources, keys, { ...loadOptions(s), requests: requests.connected ? requests : undefined, gate, previous, unknown: rawPending.slice() }, (step, done, info) => {
        if (!alive || seq !== loadSeq) return;
        rawRows = step;
        rawPending = info ? info.pending : [];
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
    rawPending = [];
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
    const final = shownRows(next, s);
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
      if (sameTitle(item, v) && all.every((x) => x.key !== v.key)) all.push(v);
    }
    return all.length > 1 ? { ...item, versions: all, alsoOn: all.map((v) => v.kind).filter((k, i, kinds) => k !== item.kind && kinds.indexOf(k) === i) } : item;
  }

  /** OK on a card: a collection opens the collection, anything else its Details. */
  function open(item: MediaItem): void {
    if (item.type === "collection") app.push(collectionScreen(app, item, scale));
    else if (item.type === "channel") app.push(livePlayerScreen(app, item.key)); // it has no page: it is watched
    else app.push(detailsScreen(app, withVersions(item), scale));
  }

  async function play(item: MediaItem, startMs?: number): Promise<void> {
    // nothing to play on a collection or a Watchlist title in no library: open it instead
    if (!onAServer(item) || item.type === "channel") { open(item); return; }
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
    if (!it || menu || it.item.type === "channel") return false;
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
    const requests = requestsHub(app).connected; // disconnected: its rows (the cache still has them) go
    return rs.filter((r) => requests || REQUEST_ROWS.indexOf(r.id) < 0).map((r) => { const it = hideDeleted(r.items); return it === r.items ? r : { ...r, items: it }; }).filter((r) => r.items.length > 0);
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
    tabPage: true,
    screensaver: true,
    offersGroups: true,
    themeItem: () => (themeFocused && themeFocused.type === "channel" ? null : themeFocused),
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
      if (sheet) return sheet.action(a);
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
      if (onBanner && a === "ok") { if (bannerKind) signInAgain(); else openGroup(); return true; }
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
      offTogether();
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
