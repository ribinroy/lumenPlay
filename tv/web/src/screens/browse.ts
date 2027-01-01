/**
 * Movies / Shows, as on Android (browse/BrowseScreen.kt, BrowseViewModel.kt, FilterBar.kt) on the
 * same 960×540 dp layout ×2: header + top nav, the details block following the focused poster
 * (the screen's summary while the chips / nav have focus), library · Sort · Genre · Filter chips
 * (and "From" a letter while sorted A–Z), and a poster grid over every library of the kind on every server (or one chosen library), merged
 * and de-duplicated, paged server-side. The focused row slides to one anchor line (rows above
 * slide under the chips and fade); only the rows around it are in the DOM. OK opens Details.
 *
 * Favorites (nav tab, `#/favorites`) is the same grid over the favorites book (favoritesStore.ts):
 * every participating server's favorites merged, the Sort chip only (sorted here, default A–Z),
 * following the book as titles are added / removed.
 */
import { EDGE, stageW } from "../ui/stage";
import { prefetchLogos } from "../ui/titleLogo";
import { serverMarks } from "../serverMarks";
import { PlexApi } from "../api/plex";
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import {
  comparator, countLabel, gridMove, gridSpec, gridSub, LibraryPager, libraryKey, mergeGenres, SORTS, sortLabel,
  type BrowseKind, type BrowseSort, type GridSpec, type Library, type Page, type Stream,
} from "../browse";
import { artUrl } from "../artUrl";
import { demoBrowse, demoGenres, demoLibraries, demoWatchedTitles } from "../demoBrowse";
import { clearOfBar, gridChanged, mobileGrid, visibleRows, type MobileGrid } from "../mobile/grid";
import { isMobile } from "../mobile/kit";
import { asWatched, KIND_LABEL, type MediaItem, type ServerKind } from "../model";
import { cardLook } from "../prefs";
import type { Action } from "../platform";
import { Ambient, DEFAULT_AMBIENT, headerLogo, headerStatus, topNav } from "../ui/chrome";
import { clear, h, serverGlyph } from "../ui/dom";
import { openCardMenu, type CardMenu } from "../ui/cardMenu";
import { Focus } from "../ui/focus";
import { holdOk } from "../ui/hold";
import { scrolledBy, webPointer } from "../ui/pointer";
import { horizontal, wheelMove } from "../ui/wheel";
import { optionSheet, type OptionSheet } from "../ui/optionSheet";
import { chipSheet } from "../ui/chipSheet";
import { filterChipValue, filterEmptyText, filterNote, filterSections, filtersKey, filterWords, LETTERS, noFilters, pickFilter, type BrowseMore, type LibraryFilters } from "../libraryFilters";
import { detailsScreen } from "./details";
import { demoReady, demoUsers } from "../demoHome";
import { dominantColor } from "./ambientColor";
import { card, cardArt, cardScale } from "./cards";
import { detailsContent } from "./heroDetails";
import { playItem } from "./playItem";
import { openTab } from "./tabs";
import { liveActive } from "../live/store";
import { musicActive } from "../music/store";
import { onLibraryChanged, onServersChanged } from "../libraryEvents";
import { profileSuffix } from "../profileScope";
import { hideDeleted } from "../mediaDelete";
import { FAV_EMPTY, sortFavorites } from "../favorites";
import { favoriteServers, favoritesActive, favoritesBook, loadFavorites, onFavorites } from "../favoritesStore";
import { offlineKinds, onlineItems } from "../serverOffline";
import { TitleBackdrop } from "../ui/titleBackdrop";

const INITIAL = 54;
const PAGE = 54;
const PREFETCH_AHEAD = 36;
/** Every server failed: the grid asks again this often while it is shown (Home: 30 s too). */
const RETRY_MS = 30_000;

/** What a grid shows: a library kind, or the favorites. */
export type GridKind = BrowseKind | "favorites";

const KIND: Record<GridKind, { title: string; noun: string; tab: "movies" | "shows" | "favorites" }> = {
  movies: { title: "Movies", noun: "films", tab: "movies" },
  shows: { title: "Shows", noun: "shows", tab: "shows" },
  favorites: { title: "Favorites", noun: "titles", tab: "favorites" },
};

// ── process-wide caches (BrowseCache): re-opening a tab or switching back is instant ─────

const lastSort: Partial<Record<GridKind, BrowseSort>> = {};
/** Genre, filters and letter per tab, as long as the app runs and the same people are signed in. */
const lastAsked: Partial<Record<GridKind, BrowseMore & { genre: string | null }>> = {};
const pagerCache: Array<{ key: string; pager: LibraryPager; at: number }> = [];
const PAGER_MAX = 8;
const PAGER_TTL = 10 * 60_000;

function cachedPager(key: string, create: () => LibraryPager): LibraryPager {
  const now = Date.now();
  for (let i = 0; i < pagerCache.length; i++) {
    const e = pagerCache[i];
    if (e.key !== key) continue;
    pagerCache.splice(i, 1);
    if (now - e.at < PAGER_TTL && !e.pager.failedStreams.length) { pagerCache.push(e); return e.pager; }
    break;
  }
  const pager = create();
  pagerCache.push({ key, pager, at: now });
  while (pagerCache.length > PAGER_MAX) pagerCache.shift();
  return pager;
}
const genreCache: Record<string, string[]> = {};
/** (another person may see other titles) */
const genreKey = (lib: Library): string => libraryKey(lib) + profileSuffix();
// a title was re-matched: the grids load again (its copies merge or split)
onLibraryChanged(() => { pagerCache.length = 0; });
// another sign-in / a server hidden (the key has the addresses and offline servers, not the user)
onServersChanged(() => { pagerCache.length = 0; delete lastAsked.movies; delete lastAsked.shows; });

/** The signed-in servers (or the demo ones) as library sources. */
interface Source {
  libraries(): Promise<Library[]>;
  genres(lib: Library): Promise<string[]>;
  browse(lib: Library, sort: BrowseSort, genre: string | null, start: number, size: number, more: BrowseMore): Promise<Page>;
  watchedTitles(lib: Library): Promise<MediaItem[]>;
}

function sourceFor(app: App): Source {
  if (app.demo) return { libraries: () => Promise.resolve(demoLibraries()), genres: demoGenres, browse: demoBrowse, watchedTitles: demoWatchedTitles };
  const apis = app.apis();
  const apiOf = (lib: Library) => apis.filter((a) => a.kind === lib.kind)[0];
  return {
    libraries: () => Promise.all(apis.map((a) => a.libraries().catch(() => [] as Library[]))).then((l) => ([] as Library[]).concat(...l)),
    genres: (lib) => { const a = apiOf(lib); return a ? a.genres(lib.id) : Promise.resolve([] as string[]); },
    watchedTitles: (lib) => { const a = apiOf(lib); return a ? a.watchedTitles(lib) : Promise.resolve([]); },
    browse: (lib, sort, genre, start, size, more) => {
      const a = apiOf(lib);
      if (!a) return Promise.reject(new Error("no server"));
      return a instanceof PlexApi ? a.browse(lib.id, sort, genre, start, size, lib.type, more) : a.browse(lib, sort, genre, start, size, more);
    },
  };
}

/** [stayOnNav] (browser, opened from the top nav): the nav pill keeps focus when titles arrive. */
export function browseScreen(app: App, kind: GridKind, stayOnNav = false): Screen {
  const K = KIND[kind];
  const fav = kind === "favorites";
  const scale = cardScale(app);
  // Display → Card artwork = Landscape: 16:9 thumbs, 4 to a row at L (Android BrowseScreen.gridSpec);
  // phones keep posters (their grid sizes cells from the viewport)
  const land = cardLook().landscape && !(BROWSER_BUILD && isMobile());
  let g: GridSpec, cellW = 0, cellH = 0, gapX = 0, pitch = 0, anchor = 0;
  /** The grid for the canvas as it is now; false = the same as before. */
  function measure(): boolean {
    const n = gridSpec(scale, land, BROWSER_BUILD && !isMobile() ? stageW() / 2 - EDGE : 0);
    if (g && n.cols === g.cols && n.gapX === g.gapX && n.cellW === g.cellW) return false;
    g = n;
    cellW = g.cellW * 2; cellH = g.cellH * 2; gapX = g.gapX * 2; pitch = g.pitch * 2; anchor = g.anchor * 2;
    return true;
  }
  measure();
  const src = sourceFor(app);

  const ambient = new Ambient(DEFAULT_AMBIENT);
  // Home's backdrop (ui/titleBackdrop.ts): the focused poster's fanart, top right behind the details
  // block, sliding with the move; it leaves with the details (chips / nav focused)
  const backdrop = new TitleBackdrop();
  const nav = topNav(K.tab, favoritesActive(app), liveActive(app), musicActive(app));
  const status = headerStatus(app.demo ? demoUsers() : app.store.servers());
  const details = h("div", { class: "details" });
  const chips = h("div", { class: "bchips" });
  const count = h("div", { class: "bcount" });
  const inner = h("div", { class: "bgrid-inner" });
  const skel = h("div", { class: "bskel-rows" });
  const empty = h("div", { class: "bempty" });
  const grid = h("div", { class: "bgrid" }, skel, inner, empty);
  const el = h("div", { class: "screen browse" }, ambient.el, backdrop.el, headerLogo(), nav.el, status.el, details, chips, count, grid);

  // ── state (BrowseUiState) ──────────────────────────────────────────────────────────────
  let libraries: Library[] = [];
  let filter: string | null = null;
  let sort: BrowseSort = lastSort[kind] ?? (fav ? "title" : "added");
  let genre: string | null = lastAsked[kind]?.genre ?? null;
  let filters: LibraryFilters = lastAsked[kind]?.filters ?? {};
  let letter: string | null = lastAsked[kind]?.letter ?? null;
  /** [letter], where it means something. */
  const from = (): string | null => (sort === "title" && !fav ? letter : null);
  const label = (): string | null => countLabel(titles.length, exhausted, genre, K.noun, filterWords(filters).concat(from() ? [`from ${from()}`] : []));
  let genres: string[] = [];
  let titles: MediaItem[] = [];
  let loading = true;
  let exhausted = false;
  let offline = false;
  let generation = 0;
  let pager: LibraryPager | null = null;
  let loadingMore = false;
  let alive = true;
  let focusedIndex = 0;
  let hasFocused = false;
  let activeRow = 0;
  /** Browser build: the grid's wheel scroll offset (null = resting on [activeRow]; see wheelGrid). */
  let gridY: number | null = null;
  const revealed: Record<number, true> = {};
  let sheet: OptionSheet | null = null;
  let lastChip: string | null = null;
  /** Grid columns: the TV's, or (mobile mode) as many as the viewport fits. */
  let cols = g!.cols;
  // mobile mode (browser build): cells sized from the viewport, the page scrolls natively and
  // its scroll position (not focus) picks the rows in the DOM; [pageY] survives a pushed screen
  let mg: MobileGrid | null = null;
  let pageY = 0;

  const cells = new Map<number, { el: HTMLElement; item: MediaItem }>();
  const byEl = new Map<HTMLElement, number>();
  const chipActs = new Map<HTMLElement, { key: string; run: () => void }>();

  const focus = new Focus(el, (f, fromPointer) => onFocus(f, fromPointer));

  // ── focus → details, ambient, rows ─────────────────────────────────────────────────────
  let shownKey: string | null = null;
  let lastFocusAt = 0;
  let detailsTimer: ReturnType<typeof setTimeout> | undefined;
  let colorTimer: ReturnType<typeof setTimeout> | undefined;
  let focusInGrid = false;

  function onFocus(f: HTMLElement, fromPointer: boolean): void {
    const i = byEl.get(f);
    if (i === undefined) {
      const c = chipActs.get(f);
      if (c) { lastChip = c.key; keepChipInView(f); }
      if (focusInGrid) { focusInGrid = false; showDetails(null, [0, -1]); backdrop.set(null, [0, -1]); }
      return;
    }
    // mobile mode: a tap opens Details at once and the page scrolls itself (src/mobile reveals
    // keyboard focus): the details block keeps the screen's summary
    if (BROWSER_BUILD && mg) {
      focusedIndex = i;
      hasFocused = true;
      if (!fromPointer) clearOfBar(el, f, chips); // keyboard: never under the sticky chips
      if (!exhausted && i >= titles.length - PREFETCH_AHEAD) void loadMore(PAGE);
      return;
    }
    const prev = focusedIndex;
    const travel: [number, number] = !focusInGrid ? [0, 1]
      : Math.floor(i / cols) !== Math.floor(prev / cols) ? [0, Math.sign(Math.floor(i / cols) - Math.floor(prev / cols))]
      : i !== prev ? [Math.sign(i - prev), 0] : [0, 0];
    // the logos of the next titles in the direction of travel load before focus gets there
    prefetchLogos(titles, i, !focusInGrid || prev < 0 ? 1
      : Math.floor(i / cols) !== Math.floor(prev / cols) ? (i > prev ? cols : -cols)
      : i < prev ? -1 : 1);
    focusInGrid = true;
    focusedIndex = i;
    hasFocused = true;
    const row = Math.floor(i / cols);
    // the pointer keeps a fully visible card where it is; the remote slides its row to the anchor
    // (browser, mouse / trackpad: a hover or click never moves the grid; the wheel scrolls it)
    if (!fromPointer || (!webPointer() && !fullyVisible(f))) scrollToRow(row);
    const item = cells.get(i)?.item;
    if (!item) return;
    backdrop.set(item, travel); // debounced: loads once focus settles; slides with the move
    const now = Date.now();
    const gliding = now - lastFocusAt < 150;
    lastFocusAt = now;
    if (detailsTimer) clearTimeout(detailsTimer);
    if (gliding && shownKey) detailsTimer = setTimeout(() => showDetails(item, travel), 90);
    else showDetails(item, travel);
    if (colorTimer) clearTimeout(colorTimer);
    colorTimer = setTimeout(() => {
      void dominantColor(item.key, artUrl(cardArt(item, land), cellW * 1.1, cellH * 1.1), item, app).then((c) => { if (focus.element === f) ambient.set(c); });
    }, 120);
    if (!exhausted && i >= titles.length - PREFETCH_AHEAD) void loadMore(PAGE);
  }

  function fullyVisible(f: HTMLElement): boolean {
    const box = grid.getBoundingClientRect();
    const b = f.getBoundingClientRect();
    const s = box.width / stageW() || 1; // the stage is scaled to the screen
    return b.top >= box.top + 32 * s && b.bottom <= box.bottom - 40 * s;
  }

  function scrollToRow(row: number): void {
    if (row === activeRow && inner.style.transform && gridY === null) return;
    gridY = null;
    activeRow = row;
    inner.style.transform = `translate3d(0, ${-row * pitch}px, 0)`;
    syncWindow();
  }

  /**
   * Browser build, wheel / trackpad: the grid scrolls freely ([gridY], null = resting on
   * [activeRow] as the remote leaves it); the window of cards in the DOM follows the first row
   * in view, and the next page loads as the end comes near. Focus stays.
   */
  function wheelGrid(dy: number): void {
    const rows = Math.ceil(titles.length / cols);
    if (!rows) return;
    const y = scrolledBy(gridY ?? activeRow * pitch, dy, (rows - 1) * pitch);
    gridY = y;
    const r = Math.floor(y / pitch);
    if (r !== activeRow) { activeRow = r; syncWindow(); }
    wheelMove(inner, `translate3d(0, ${-y}px, 0)`);
    if (!exhausted && (r + 4) * cols >= titles.length - PREFETCH_AHEAD) void loadMore(PAGE);
  }

  // ── details block (DetailsBlock: cross-fade + 12 dp slide; the summary when no poster has focus) ──
  function showDetails(item: MediaItem | null, travel: [number, number]): void {
    const key = item ? item.key : "";
    if (key === shownKey && details.firstChild) return;
    shownKey = key;
    const [dx, dy] = travel[0] !== 0 ? [travel[0], 0] : [0, travel[1]];
    const old = details.lastElementChild as HTMLElement | null;
    if (old) {
      old.style.transform = `translate3d(${-dx * 24}px, ${-dy * 24}px, 0)`;
      old.classList.add("out");
      setTimeout(() => { if (old.parentNode) old.parentNode.removeChild(old); }, 180);
    }
    const node = item ? detailsContent(item) : summary();
    node.style.transform = `translate3d(${dx * 24}px, ${dy * 24}px, 0)`;
    node.classList.add("pre");
    details.appendChild(node);
    void node.offsetWidth;
    node.classList.remove("pre");
    node.style.transform = "";
  }

  /** Summary: the screen's name + what's in view ("18 films · Plex + Jellyfin"). */
  function summary(): HTMLElement {
    if (loading && !titles.length) {
      return h("div", { class: "details-content bdet-skel" },
        h("i", { style: "width:92px;height:14px;margin-top:7px" }), h("i", { style: "width:600px;height:44px;margin-top:39px" }),
        h("i", { style: "width:420px;height:18px;margin-top:39px" }), h("i", { style: "width:860px;height:16px;margin-top:32px" }));
    }
    if (fav) {
      // "3 titles · Plex + Jellyfin": the servers the favorites come from
      const kinds: ServerKind[] = [];
      for (const t of titles) for (const v of t.versions ?? [t]) if (kinds.indexOf(v.kind) < 0) kinds.push(v.kind);
      // one server connected: just the count
      const from = serverMarks() ? (["plex", "jellyfin", "emby"] as ServerKind[]).filter((k) => kinds.indexOf(k) >= 0).map((k) => KIND_LABEL[k]).join(" + ") : "";
      const n = titles.length;
      return h("div", { class: "details-content empty" }, h("div", { class: "hero-title", text: K.title }),
        h("div", { class: "hero-meta bsum-meta", text: n ? [`${n} ${n === 1 ? "title" : "titles"}`, from || null].filter(Boolean).join("  ·  ") : participating() }));
    }
    const servers = serverMarks() ? libraries.map((l) => KIND_LABEL[l.kind]).filter((x, i, a) => a.indexOf(x) === i).join(" + ") : "";
    const hint = offline ? "Can't reach your servers — retrying…"
      : !libraries.length && !loading ? `No ${K.noun} libraries yet`
      : [label(), servers || null].filter(Boolean).join("  ·  ");
    return h("div", { class: "details-content empty" }, h("div", { class: "hero-title", text: K.title }), h("div", { class: "hero-meta bsum-meta", text: hint }));
  }
  /** No favorites yet: the servers they would come from ("Plex + Jellyfin"; the grid says the rest). */
  function participating(): string {
    if (!serverMarks()) return ""; // one server connected: nothing to name
    const kinds = favoriteServers(app).map((k) => k.split(":")[0] as ServerKind);
    return (["plex", "jellyfin", "emby"] as ServerKind[]).filter((k) => kinds.indexOf(k) >= 0).map((k) => KIND_LABEL[k]).join(" + ");
  }
  const refreshSummary = () => { if (!focusInGrid) { shownKey = null; showDetails(null, [0, 0]); } };

  // ── chips (FilterChip): library filter · Sort · Genre ─────────────────────────────────
  function chip(label: string, key: string, run: () => void, o: { selected?: boolean; mark?: ServerKind; value?: string } = {}): HTMLElement {
    const c = h("div", { class: `fchip${o.selected ? " selected" : ""}`, "data-row": "chips" });
    if (o.mark && serverMarks()) c.appendChild(serverGlyph(o.mark, "fchip-mark"));
    if (o.value == null) c.appendChild(h("span", { text: label }));
    else {
      c.appendChild(h("span", { class: "fchip-label", text: label }));
      c.appendChild(h("b", { text: o.value }));
      const caret = document.createElementNS("http://www.w3.org/2000/svg", "svg");
      caret.setAttribute("viewBox", "0 0 14 14");
      caret.setAttribute("class", "fchip-caret");
      caret.innerHTML = '<path d="M1.68 4.76L7 10.08L12.32 4.76"/>';
      c.appendChild(caret);
    }
    chipActs.set(c, { key, run });
    return c;
  }

  function renderChips(): void {
    const had = focus.element && chipActs.has(focus.element) ? chipActs.get(focus.element)?.key : null;
    chipActs.clear();
    clear(chips);
    if (libraries.length > 1) {
      chips.appendChild(chip("All", "chip:all", () => setFilter(null), { selected: filter === null }));
      for (const lib of libraries) {
        const k = libraryKey(lib);
        chips.appendChild(chip(lib.title, k, () => setFilter(k), { selected: filter === k, mark: lib.kind }));
      }
      chips.appendChild(h("i", { class: "fchip-sep" }));
    }
    chips.appendChild(chip("Sort", "chip:sort", () => openSort(), { value: sortLabel(sort) }));
    if (genres.length) chips.appendChild(chip("Genre", "chip:genre", () => openGenre(), { value: genre ?? "All", selected: genre !== null }));
    if (!fav && (libraries.length || !loading)) {
      chips.appendChild(chip("Filter", "chip:filter", () => openFilter(), { value: filterChipValue(filters), selected: !noFilters(filters) }));
      if (sort === "title") chips.appendChild(chip("From", "chip:letter", () => openLetter(), { value: letter ?? "A–Z", selected: letter !== null }));
      if (genre !== null || !noFilters(filters) || from()) chips.appendChild(chip("Clear", "chip:clear", () => clearAll()));
    }
    if (had) { const c = chipEl(had); if (c) focus.set(c); }
    showCount();
  }
  /** The count beside the chips (the summary says what is on); gone while the chips need its place. */
  function showCount(): void {
    count.textContent = countLabel(titles.length, exhausted, genre, K.noun) ?? "";
    const last = chips.lastElementChild as HTMLElement | null;
    count.style.visibility = last && chips.offsetLeft + last.offsetLeft + last.offsetWidth + 24 > count.offsetLeft ? "hidden" : "";
  }
  /** More chips than the canvas is wide: the row slides so the focused one shows (phones swipe it). */
  function keepChipInView(c: HTMLElement): void {
    if (BROWSER_BUILD && mg) { chips.style.transform = ""; return; }
    const over = c.offsetLeft + c.offsetWidth - (stageW() - EDGE * 2);
    chips.style.transform = over > 0 ? `translate3d(${-over - 4}px, 0, 0)` : "";
  }

  function chipEl(key: string): HTMLElement | null {
    let out: HTMLElement | null = null;
    chipActs.forEach((v, c) => { if (!out && v.key === key) out = c; });
    return out;
  }
  function chipKeys(): string[] { const out: string[] = []; chipActs.forEach((v) => out.push(v.key)); return out; }
  function defaultChip(): string {
    const keys = chipKeys();
    if (lastChip && keys.indexOf(lastChip) >= 0) return lastChip;
    return libraries.length > 1 ? filter ?? "chip:all" : "chip:sort";
  }
  function focusChips(): void { const c = chipEl(defaultChip()); if (c) focus.set(c); }
  function focusNavActive(): void {
    nav.pills.forEach((tab, p) => { if (tab === K.tab) focus.set(p); });
  }

  function openSort(): void {
    const from = "chip:sort";
    sheet = optionSheet(el, "Sort by", SORTS.map((s) => s[1]), SORTS.map((s) => s[0]).indexOf(sort), (i) => {
      closeSheet(from);
      setSort(SORTS[i][0]);
    }, () => closeSheet(from));
    unfocusPage();
  }
  function openGenre(): void {
    const from = "chip:genre";
    const sel = genre ? genres.map((x) => x.toLowerCase()).indexOf(genre.toLowerCase()) + 1 : 0;
    sheet = optionSheet(el, "Genre", ["All genres"].concat(genres), sel, (i) => {
      closeSheet(from);
      setGenre(i === 0 ? null : genres[i - 1]);
    }, () => closeSheet(from));
    unfocusPage();
  }
  /** The Filter sheet: the choices are taken over when it closes. */
  function openFilter(): void {
    let draft = filters;
    const shows = kind === "shows";
    sheet = chipSheet(el, {
      title: `Filter ${K.title}`,
      sections: () => filterSections(draft, new Date().getFullYear()),
      note: () => filterNote(draft, shows, selected().map((l) => l.kind)),
      pick: (id) => { draft = pickFilter(draft, id); return false; },
      clear: { on: () => !noFilters(draft), run: () => { draft = {}; } },
      closed: () => {
        const changed = filtersKey(draft) !== filtersKey(filters);
        filters = draft;
        if (changed) apply(true);
        closeSheet("chip:filter");
      },
    });
    unfocusPage();
  }
  function openLetter(): void {
    let to = letter;
    sheet = chipSheet(el, {
      title: "Jump to",
      sections: () => [{ title: "", options: [{ id: "", label: "Start", on: letter === null }].concat(LETTERS.map((l) => ({ id: l, label: l, on: l === letter }))) }],
      pick: (id) => { to = id || null; return true; },
      closed: () => {
        const changed = to !== letter;
        letter = to;
        if (changed) apply(true);
        closeSheet("chip:letter");
      },
    });
    unfocusPage();
  }
  function clearAll(): void {
    genre = null; filters = {}; letter = null;
    lastChip = "chip:filter";
    apply(true);
    focusChips();
  }
  /** A sheet has the focus now: the chip under the scrim loses its focused look. */
  function unfocusPage(): void { const f = focus.element; if (f) f.classList.remove("focused"); }
  function closeSheet(from: string): void {
    sheet = null;
    const c = chipEl(from);
    if (c) focus.set(c);
  }

  // ── state changes (BrowseViewModel) ───────────────────────────────────────────────────
  function selected(): Library[] { return filter === null ? libraries : libraries.filter((l) => libraryKey(l) === filter); }
  function genresFor(libs: Library[]): string[] { return mergeGenres(libs.map((l) => genreCache[genreKey(l)]).filter((x): x is string[] => !!x)); }

  function setFilter(key: string | null): void {
    if (key === filter) return;
    filter = key;
    const keep = genre;
    genres = genresFor(selected());
    genre = keep && (!genres.length || genres.some((x) => x.toLowerCase() === keep.toLowerCase())) ? keep : null;
    apply(true);
  }
  function setSort(s: BrowseSort): void {
    if (s === sort) return;
    sort = s;
    lastSort[kind] = s;
    apply(true);
  }
  function setGenre(x: string | null): void {
    if (x === genre) return;
    genre = x;
    apply(true);
  }

  function apply(reset: boolean): void {
    if (fav) {
      // the book, merged across servers and sorted here (no paging)
      pager = null;
      if (reset) { focusedIndex = 0; generation++; if (BROWSER_BUILD && mg) el.scrollTop = 0; }
      titles = hideDeleted(onlineItems(sortFavorites(favoritesBook().titles(), sort), offlineKinds())); // (an offline server's favorites leave until it is back)
      focusedIndex = Math.min(focusedIndex, Math.max(0, titles.length - 1));
      exhausted = true;
      offline = false;
      renderChips();
      renderGrid();
      refreshSummary();
      return;
    }
    const libs = selected();
    const more: BrowseMore = { filters, letter: from() };
    lastAsked[kind] = { genre, filters, letter };
    // (offline servers are in the key: a grid cached with one up isn't reused while it is down, nor back)
    const key = [app.demo ? "demo" : app.store.servers().map((s) => s.kind + ":" + s.baseUrl).join(",") + "~" + offlineKinds().join(","), kind, filter ?? "*", sort, genre ? genre.toLowerCase() : "*", filtersKey(filters), more.letter ?? "*"].join("|");
    const p = cachedPager(key, () => new LibraryPager(libs.map((lib): Stream => ({
      id: libraryKey(lib),
      fetch: (start, size) => src.browse(lib, sort, genre, start, size, more),
    })), comparator(sort), undefined, undefined,
    // watched on any server = watched, whichever library is shown (one that can't say is left out)
    filters.watch && libraries.length > 1
      ? () => Promise.all(libraries.map((l) => src.watchedTitles(l).catch((): MediaItem[] => []))).then((w) => ([] as MediaItem[]).concat(...w)) : null));
    pager = p;
    loadingMore = false;
    if (reset) { focusedIndex = 0; generation++; if (BROWSER_BUILD && mg) el.scrollTop = 0; }
    titles = hideDeleted(p.titles);
    exhausted = p.exhausted;
    loading = !titles.length && !exhausted;
    offline = false;
    renderChips();
    renderGrid();
    refreshSummary();
    if (!titles.length && !exhausted) void loadMore(INITIAL);
    else if (!exhausted && focusedIndex >= titles.length - PREFETCH_AHEAD) void loadMore(PAGE);
  }

  async function loadMore(n: number): Promise<void> {
    const p = pager;
    if (!p || loadingMore) return;
    loadingMore = true;
    const rev = p.revision;
    const list = await p.loadMore(n);
    if (!alive || p !== pager) return;
    loadingMore = false;
    const wasEmpty = !titles.length;
    const changed = p.revision !== rev;
    titles = hideDeleted(list);
    exhausted = p.exhausted;
    loading = false;
    offline = !list.length && p.failedStreams.length > 0;
    if (offline) scheduleRetry();
    showCount();
    if (wasEmpty) { renderGrid(); refreshSummary(); if (titles.length && !gridHasFocus() && !overlayOrUserElsewhere()) focusCell(focusedIndex); }
    else { syncWindow(changed); refreshSummary(); }
    if (!exhausted && list.length && focusedIndex >= list.length - PREFETCH_AHEAD) void loadMore(PAGE);
  }

  // ── every server failed: "retrying…" means it — again every 30 s while this grid is on top,
  // and at once when the user comes back to it (Android BrowseViewModel.retryIfFailed) ──
  let retryTimer: ReturnType<typeof setTimeout> | undefined;
  function scheduleRetry(): void {
    if (retryTimer) clearTimeout(retryTimer);
    retryTimer = setTimeout(() => { retryTimer = undefined; if (app.top === routed) retryIfFailed(); else if (alive) scheduleRetry(); }, RETRY_MS);
  }
  function retryIfFailed(): void {
    if (!alive || fav || !offline || titles.length || !libraries.length) return;
    apply(false); // (a pager with failed streams isn't reused: cachedPager)
  }

  function gridHasFocus(): boolean { const f = focus.element; return !!f && byEl.has(f); }
  /** The user moved to the chips / nav themselves, or a sheet is up: never steal focus. */
  function overlayOrUserElsewhere(): boolean { return !!sheet || !!menu || (!!focus.element && !navAuto); }
  let navAuto = false;

  // ── grid (GridRow: rows positioned once, moved by translation; a window of rows in the DOM) ──
  function renderGrid(): void {
    cells.forEach((c) => byEl.delete(c.el));
    cells.clear();
    clear(inner);
    if (BROWSER_BUILD) relayout();
    activeRow = BROWSER_BUILD && mg ? firstRow() : Math.floor(focusedIndex / cols);
    gridY = null;
    inner.style.transition = "none";
    inner.style.transform = `translate3d(0, ${-activeRow * pitch}px, 0)`;
    void inner.offsetWidth;
    inner.style.transition = "";
    renderSkeleton();
    empty.textContent = !titles.length && !loading ? emptyText() : "";
    syncWindow();
    if (!revealed[generation] && titles.length) { const gen = generation; setTimeout(() => { revealed[gen] = true; }, 900); }
  }

  function emptyText(): string {
    if (fav) return FAV_EMPTY;
    if (offline) return "Can't reach your servers right now";
    if (!libraries.length) return `No ${K.noun} libraries on your servers`;
    return filterEmptyText(K.noun, genre, filters, from()) ?? "Nothing here yet";
  }

  function renderSkeleton(): void {
    clear(skel);
    skel.classList.toggle("on", loading && !titles.length);
    if (!(loading && !titles.length)) return;
    for (let r = 0; r < 3; r++) for (let c = 0; c < cols; c++) {
      skel.appendChild(h("i", { style: BROWSER_BUILD && mg ? cellBox(mg, r, c)
        : `left:${(EDGE + c * (cellW + gapX)).toFixed(1)}px;top:${(anchor + r * pitch).toFixed(1)}px;width:${cellW.toFixed(1)}px;height:${cellH.toFixed(1)}px` }));
    }
  }

  /** Cards for the rows around the focused one (2 above, 3 below); [refresh] = re-draw cards whose copies changed. */
  function syncWindow(refresh = false): void {
    const rows = Math.ceil(titles.length / cols);
    let lo = Math.max(0, activeRow - 2), hi = Math.min(rows - 1, activeRow + 3);
    if (BROWSER_BUILD && mg) {
      // the rows on screen from [activeRow] (the first visible one) on, plus a buffer each side
      const v = visibleRows(activeRow * mg.pitch, el.clientHeight, mg.pitch, rows);
      lo = v.lo; hi = v.hi;
      grid.style.height = `${(rows * mg.pitch).toFixed(1)}px`;
    }
    cells.forEach((c, i) => {
      const r = Math.floor(i / cols);
      if (r < lo || r > hi || i >= titles.length) { byEl.delete(c.el); if (c.el.parentNode) c.el.parentNode.removeChild(c.el); cells.delete(i); }
    });
    const enter = !revealed[generation];
    for (let r = lo; r <= hi; r++) {
      for (let c = 0; c < cols; c++) {
        const i = r * cols + c;
        if (i >= titles.length) break;
        const item = titles[i];
        const have = cells.get(i);
        if (have && (have.item === item || (!refresh && have.item.key === item.key))) continue;
        const wasFocused = !!have && focus.element === have.el;
        const cell = gridCard(item, r, c, enter && r <= 2 ? Math.min(c + r, 6) * 30 : -1);
        if (have) { byEl.delete(have.el); inner.replaceChild(cell, have.el); } else inner.appendChild(cell);
        cells.set(i, { el: cell, item });
        byEl.set(cell, i);
        if (wasFocused) focus.set(cell);
      }
    }
  }

  function gridCard(item: MediaItem, r: number, c: number, delay: number): HTMLElement {
    const el = card(item, `g${r}`, land, Math.round(cellW * 10) / 10, Math.round(cellH * 10) / 10, delay);
    el.style.position = "absolute";
    el.style.left = `${(EDGE + c * (cellW + gapX)).toFixed(1)}px`;
    el.style.top = `${(anchor + r * pitch).toFixed(1)}px`;
    // mobile mode: the viewport's cell size (the art stays requested at the TV size: sharp on 2-3× screens)
    if (BROWSER_BUILD && mg) el.style.cssText += `;${cellBox(mg, r, c)}`;
    const sub = el.querySelector(".pc-text span");
    const text = gridSub(item, sort);
    if (sub) sub.textContent = text;
    else { const t = el.querySelector(".pc-text"); if (t) t.appendChild(h("span", { text })); }
    return el; // (card() adds the watched badge, per Display → Watched badges)
  }

  function focusCell(i: number): void {
    const idx = Math.max(0, Math.min(i, titles.length - 1));
    if (!titles.length) return;
    const row = Math.floor(idx / cols);
    if ((!(BROWSER_BUILD && mg) && Math.abs(row - activeRow) > 2) || !cells.get(idx)) { activeRow = row; gridY = null; inner.style.transform = `translate3d(0, ${-row * pitch}px, 0)`; syncWindow(); }
    const c = cells.get(idx);
    if (c) focus.set(c.el);
  }

  // ── mobile mode (browser build): viewport-sized grid, native page scrolling ────────────
  function cellBox(m: MobileGrid, r: number, c: number): string {
    return `left:${(c * (m.cellW + m.gapX)).toFixed(1)}px;top:${(r * m.pitch).toFixed(1)}px;width:${m.cellW.toFixed(1)}px;height:${m.cellH.toFixed(1)}px`;
  }
  /** The first grid row on screen (mobile mode). */
  function firstRow(): number {
    return mg ? visibleRows(el.scrollTop - grid.offsetTop, el.clientHeight, mg.pitch, Math.ceil(titles.length / cols)).first : 0;
  }
  /** Mobile geometry for the current viewport (null = the TV grid); true = the cells must move. */
  function relayout(): boolean {
    let next: MobileGrid | null = null;
    if (isMobile()) {
      const cs = getComputedStyle(grid);
      next = mobileGrid(grid.clientWidth || window.innerWidth - 32, parseFloat(cs.columnGap) || 12, parseFloat(cs.getPropertyValue("--m-pw")) || 112);
    }
    const fresh = measure();
    const changed = gridChanged(mg, next) || (!next && fresh);
    mg = next;
    cols = next ? next.cols : g.cols;
    if (!next) grid.style.height = "";
    return changed;
  }
  const onResize = () => {
    // rotation / resize: the same titles stay at the top of the page
    const at = mg && el.scrollTop > grid.offsetTop ? firstRow() * cols : -1;
    if (!relayout()) return;
    renderGrid();
    if (mg && at >= 0) el.scrollTop = grid.offsetTop + Math.floor(at / cols) * mg.pitch;
  };
  const onScroll = () => {
    if (!mg || !el.isConnected) return;
    pageY = el.scrollTop;
    // the chips stuck under the header get a solid band (the posters pass under it)
    el.classList.toggle("m-stuck", el.scrollTop > details.offsetHeight + 6);
    const r = firstRow();
    if (r !== activeRow) { activeRow = r; syncWindow(); }
    if (!exhausted && (r + Math.ceil(el.clientHeight / mg.pitch) + 1) * cols >= titles.length - PREFETCH_AHEAD) void loadMore(PAGE);
  };
  if (BROWSER_BUILD) {
    window.addEventListener("resize", onResize);
    el.addEventListener("scroll", onScroll, { passive: true });
  }

  // ── load ──────────────────────────────────────────────────────────────────────────────
  async function start(): Promise<void> {
    showDetails(null, [0, 0]);
    renderChips();
    renderGrid();
    // nothing to focus yet: the nav (tabs stay reachable); the grid takes over when titles arrive
    // (browser, opened from the nav: the nav keeps it — the user is still on the tabs)
    navAuto = !stayOnNav;
    focusNavActive();
    if (app.demo) await demoReady();
    if (fav) {
      await loadFavorites(app, true);
      if (!alive) return;
      loading = false;
      apply(false);
      if (titles.length && navAuto) focusCell(focusedIndex);
      // a title added / removed (here, on Details, a card menu): the grid follows, the focus stays near
      offFav = onFavorites(() => {
        if (!alive) return;
        const had = gridHasFocus();
        apply(false);
        if (had && titles.length) focusCell(focusedIndex);
        else if (had) focusNavActive();
      });
      return;
    }
    const all = await src.libraries().catch(() => [] as Library[]);
    if (!alive) return;
    libraries = all.filter((l) => l.type === kind);
    if (!libraries.length) {
      loading = false; exhausted = true;
      renderChips(); renderGrid(); refreshSummary();
      return;
    }
    apply(false);
    if (titles.length && navAuto) focusCell(focusedIndex);
    // genres per library, then the chip appears
    await Promise.all(libraries.map((lib) => genreCache[genreKey(lib)] ? Promise.resolve() :
      src.genres(lib).then((gs) => { if (alive) genreCache[genreKey(lib)] = gs; }).catch(() => undefined)));
    if (!alive) return;
    genres = genresFor(selected());
    const keep = genre;
    if (keep && genres.length && !genres.some((x) => x.toLowerCase() === keep.toLowerCase())) { genre = null; apply(true); } // (remembered, but gone from the libraries)
    renderChips();
  }

  // ── actions ───────────────────────────────────────────────────────────────────────────
  function open(i: number): void {
    const item = titles[i];
    if (item) app.push(detailsScreen(app, item, scale));
  }
  async function play(item: MediaItem, startMs?: number): Promise<void> { await playItem(app, item, routed, undefined, startMs); }

  // ── card long-press menu (hold OK >= 450 ms / Magic Remote long click) ─────────────────
  let menu: CardMenu | null = null;
  function openMenu(c: HTMLElement): boolean {
    const i = byEl.get(c);
    const item = i !== undefined ? titles[i] : undefined;
    if (i === undefined || !item || menu || sheet) return false;
    menu = openCardMenu({
      app, host: el, item, place: "grid", card: c,
      play: (target, startMs) => { void play(target, startMs); },
      details: () => open(i),
      changed: (updated) => {
        if (!alive) return;
        // the grid's copy takes the new state (and the cached pager keeps it for re-opening)
        if (pager) { pager.update(updated.key, (it) => asWatched(it, !!updated.played)); titles = hideDeleted(pager.titles); }
        syncWindow(true);
        const now = titles[focusedIndex];
        if (now && now.key === shownKey) { shownKey = null; showDetails(now, [0, 0]); }
      },
      // Identify / Refresh / Unmatch: the grid loads again (the cached pagers were dropped)
      matched: () => { if (alive) apply(false); },
      // Delete…: the deleted copies leave the grid at once (and stay out of later pages)
      deleted: () => {
        if (!alive) return;
        titles = hideDeleted(titles);
        focusedIndex = Math.min(focusedIndex, Math.max(0, titles.length - 1));
        renderGrid();
        refreshSummary();
      },
      closed: () => { menu = null; },
    });
    return true;
  }

  let offFav: (() => void) | null = null;
  let entered = false;
  const routed: Screen = {
    el,
    tabPage: true,
    screensaver: true, // as on Android: the grids get the screensaver too
    longPress: (c: HTMLElement) => openMenu(c),
    enter() {
      if (!entered) { entered = true; void start(); return; }
      retryIfFailed();
      // back from Details: the card we left keeps focus (mobile: and the page its scroll position)
      if (BROWSER_BUILD && mg) el.scrollTop = pageY;
      if (hasFocused && titles.length) focusCell(focusedIndex);
    },
    wheel(dx: number, dy: number) {
      if (sheet || menu || (BROWSER_BUILD && mg)) return false; // a sheet scrolls natively, the menu not at all; mobile scrolls natively
      if (!horizontal(dx, dy)) wheelGrid(dy); // anywhere on the page, as a web page scrolls
      return true;
    },
    action(a: Action, repeat: boolean) {
      if (sheet) return sheet.action(a);
      if (menu) return menu.action(a, repeat);
      // browser: the wheel scrolled the focused card out of the DOM window — a key brings it back
      if (gridY !== null && !focus.element && hasFocused && titles.length && a !== "back") { focusCell(focusedIndex); return true; }
      const cur = focus.element;
      if (cur) navAuto = false;
      if (cur && nav.pills.has(cur)) {
        if (a === "down") { focusChips(); return true; }
        if (a === "left" || a === "right") { focus.move(a); return true; }
        if (a === "up") return true;
        if (a === "ok") {
          const tab = nav.pills.get(cur);
          if (tab === K.tab) focusChips();
          else if (tab) openTab(app, tab);
          return true;
        }
        return false;
      }
      if (cur && chipActs.has(cur)) {
        const keys = chipKeys();
        const at = keys.indexOf(chipActs.get(cur)?.key ?? "");
        if (a === "up") { focusNavActive(); return true; }
        if (a === "down") { if (titles.length) focusCell(focusedIndex); return true; }
        if (a === "left") { if (at > 0) { const c = chipEl(keys[at - 1]); if (c) focus.set(c); } return true; }
        if (a === "right") { if (at < keys.length - 1) { const c = chipEl(keys[at + 1]); if (c) focus.set(c); } return true; }
        if (a === "ok") { if (!repeat) chipActs.get(cur)?.run(); return true; }
        return a !== "back";
      }
      const i = cur ? byEl.get(cur) : undefined;
      if (i !== undefined) {
        if (a === "left" || a === "right" || a === "up" || a === "down") {
          const t = gridMove(i, a, cols, titles.length);
          if (t === "chips") focusChips();
          else if (t !== null) focusCell(t);
          return true;
        }
        if (a === "ok" && cur) { holdOk.press(() => { if (focus.element === cur && !menu) open(i); }, () => { openMenu(cur); }, repeat); return true; }
        if (a === "play" || a === "playpause") { const it = titles[i]; if (it) void play(it); return true; }
        return false;
      }
      if (a === "left" || a === "right" || a === "up" || a === "down") { focus.first("nav"); return true; }
      return false;
    },
    destroy() {
      alive = false;
      if (offFav) offFav();
      holdOk.cancel();
      if (BROWSER_BUILD) window.removeEventListener("resize", onResize);
      status.destroy();
      ambient.destroy();
      backdrop.destroy();
      if (detailsTimer) clearTimeout(detailsTimer);
      if (colorTimer) clearTimeout(colorTimer);
      if (retryTimer) clearTimeout(retryTimer);
    },
  };
  if (BROWSER_OR_TEST) routed.route = kind;
  return routed;
}

/** Watched tick / unwatched count (moved to home.ts: card() adds it, per Display → Watched badges). */
export { watchedBadge } from "./cards";
