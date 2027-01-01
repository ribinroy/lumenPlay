/**
 * Details, as on Android (details/DetailsScreen.kt) at 2× the dp canvas: full-bleed backdrop
 * under left + bottom scrims, source line ("PLEX also on Jellyfin"), the title set large and
 * letter-spaced, meta + tech chips, overview, progress, actions (Resume · Play from start ·
 * "⋯ More": Identify…, Refresh metadata, Unmatch on every server that has it), the version picker when the title is on several servers, the
 * episodes row of a show, and cast & crew. Play opens the player with the chosen version.
 */
import { isKidsBlocked } from "../kidsGate";
import { kidsGate } from "../kidsState";
import { kidsBlockedScreen } from "./kids";
import { scoreText } from "../titleMeta";
import { EDGE, barRoom, stageW, stageH } from "../ui/stage";
import { serverMarks } from "../serverMarks";
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { itemTabName, titleRoute } from "../routes";
import { artUrl } from "../artUrl";
import { demoEpisodes, demoExtras, demoMissingSources, demoRemoteTrailers, demoSeasons, demoSimilar } from "../demo";
import { demoUsers } from "../demoHome";
import { episodeCells, missingCode, missingStatus, missingTitle, MissingLoader, NO_EPISODES, withMissingSeasons, type MissingEpisode, type MissingSource } from "../missingEpisodes";
import { missingInfo } from "../ui/missingInfo";
import { rankYouTubeTrailers, type YouTubeTrailer } from "../youtubeTrailer";
import { youtubeTrailerScreen } from "./youtubeTrailer";
import { extraLine, extrasSupported, extraTitle, loadExtras, type Extra, type ExtrasSource } from "../extras";
import { loadSimilar, similarSupported, type SimilarSource } from "../similar";
import { isMobile } from "../mobile/kit";
import { chipsOf, episodeCode, KIND_LABEL, progress, type MediaItem, type Person } from "../model";
import { offlineKinds, onlineItem } from "../serverOffline";
import type { Action } from "../platform";
import { headerLogo, headerStatus, headerTabs } from "../ui/chrome";
import { clear, h, serverGlyph, revealArt } from "../ui/dom";
import { titleOrLogo } from "../ui/titleLogo";
import { hideLineEndDots, keepFitted } from "../ui/metaFit";
import { openCardMenu, openMatchMenu, type CardMenu } from "../ui/cardMenu";
import { canMatchTitle, primeMatchCaps, reloadTitle } from "../identify";
import { isGone, withoutDeleted } from "../deletePlan";
import { canDeleteTitle, primeDeleteCaps, seasonItem } from "../mediaDelete";
import { initialTab, playTarget as showPlayTarget, seasonEpisodes, showTabs, tabsFromEpisodes, type SeasonTab } from "../seasonTabs";
import { Focus, showFocused } from "../ui/focus";
import { holdOk } from "../ui/hold";
import { scrolledBy } from "../ui/pointer";
import { contentWidth, horizontal, wheelMove } from "../ui/wheel";
import { card, watchedBadge, watchedKinds } from "./cards";
import { runtime } from "./titleText";
import { cardLook, showMissingEpisodes, spoilerArt, summaryHidden } from "../prefs";
import { inLibrary, NOT_IN_LIBRARY } from "../library";
import { playerScreen, START_AUTO } from "./player";
import { isInProgress } from "../policies";
import { entryKey, expandFiles, fileCount, fileCountLabel, fileLabels, pairEpisodes, shownEpisode } from "../playableFiles";
import { apiOf, copiesOf, copyOf, episodeElsewhere, findCopies, groupFiles, pickEntry, rememberEntry, twinEpisodes } from "../titleFiles";
import { canFavorite, isFavorite, onFavorites } from "../favoritesStore";
import { heartSvg, toggleFromUi } from "../ui/favoriteUi";
import { personRef } from "../person";
import { personScreen } from "./person";
import { openPage, personPageKey } from "../pageChain";
import { openTab } from "./tabs";
import { togetherOf } from "../watchTogether/appHub";
import { TOGETHER } from "../watchTogether/hub";
import { optionSheet, type OptionSheet } from "../ui/optionSheet";
import { G } from "./playerOsd";
import { requestTitleScreen } from "./requestTitle";
import { fromRequests } from "../requests/rules";
import { castConnect, castState, castTitle, onCastChange } from "../cast";
import { castIcon } from "../ui/castUi";

const EPISODE_H = 160; // 80 dp at card size L
const SEASON_SWITCH_MS = 200;
const PORT_H = 250;    // "More like this": Home's poster card (125 dp) …
const LAND_H = 228;    // … or its landscape card (114 dp) with Display → Card artwork

export function detailsScreen(app: App, asked: MediaItem, cardScale = 1): Screen {
  const kids = kidsGate();
  const shown = kids ? kids.title(asked) : asked;
  if (!shown) return kidsBlockedScreen(app);
  if (fromRequests(shown)) return requestTitleScreen(app, shown, cardScale); // a title from the request server
  const opened: MediaItem = shown;
  // copies on a server found offline aren't offered (serverOffline.ts; the opened one stays if it's the only)
  const title = onlineItem(opened, offlineKinds()) ?? opened;
  /** What the picker lists: a movie / an episode by file of every copy (playableFiles.ts), a show by server. */
  const entriesOf = (copies: MediaItem[]): MediaItem[] => copies[0] && copies[0].type === "show"
    ? copies.filter((c, i) => copies.findIndex((x) => x.kind === c.kind && x.serverId === c.serverId) === i) : expandFiles(copies);
  let versions = entriesOf(title.versions && title.versions.length > 1 ? title.versions : [title]);
  // the file picked here last time for this title, else the best one (Android DetailsViewModel.defaultIndex)
  let selected = pickEntry(app, versions);
  /** The user picked a version on this page: what loads later never changes it (its entryKey). */
  let pickedKey: string | null = null;
  let item: MediaItem = versions[selected];
  let episodes: MediaItem[] = [];
  let playTarget: MediaItem | null = item.type === "show" ? null : item;
  /** The page's own data (details, episodes) is still loading: skeleton rows. */
  let loading = true;
  /** The selected copy's trailer (loaded after the page; null = none / not yet). */
  let trailer: MediaItem | null = null;
  let alive = true;

  const backdrop = h("div", { class: "det-backdrop" });
  const column = h("div", { class: "det-column" });
  // scrolled down to the rows: a dark veil fades in with the scroll (Android's RowsVeil)
  const rowsVeil = h("div", { class: "det-scrim-rows" });
  function veil(y: number): void { rowsVeil.style.opacity = String(Math.min(1, y / 600)); }
  const page = h("div", { class: "det-page" }, column);
  // scrolled: the page's text fades out under the logo (never runs into it; Android's DstIn fade)
  const view = h("div", { class: "det-view" }, page);
  function scrolled(y: number): void { page.classList.toggle("scrolled", y > 0); view.classList.toggle("scrolled", y > 0); veil(y); }
  // search · settings in the header (focus row "hdr"): before the page in the DOM, so they're
  // the top focus row (Up from the buttons)
  const hdr = headerTabs();
  const status = headerStatus(app.demo ? demoUsers() : app.store.servers(), hdr);
  const el = h("div", { class: "screen details-screen" }, backdrop, h("div", { class: "det-scrim-left" }), h("div", { class: "det-scrim-bottom" }), rowsVeil,
    status.el, view, headerLogo());
  const focus = new Focus(el, (f) => onFocus(f));
  const handlers = new Map<HTMLElement, () => void>();
  /** Episode cards → their episode (hold OK opens the card menu on them). */
  const epOf = new Map<HTMLElement, MediaItem>();
  /** The shown season's episodes no server has (Display → Show missing episodes): shown only, never in [episodes]. */
  let missing: MissingEpisode[] = [];
  let missingFrom: MissingLoader | null = null;
  /** [missing] isn't known yet (a season with nothing else shows its skeleton). */
  let missingLoading = false;
  /** Not in Kids: these entries have no rating to go by, and nothing to play (Android: KidsLibrarySource answers none). */
  const wantsMissing = () => !kidsGate() && showMissingEpisodes(app.store.settings());
  let missingShown = wantsMissing();
  const missOf = new Map<HTMLElement, MissingEpisode>();
  /** Behind the scenes, deleted scenes, … (movies / shows), merged over the servers; loaded with [similar]. */
  let extras: Extra[] = [];
  /** "More like this" (movies / shows): every server's similar titles, merged; loaded after the page. */
  let similar: MediaItem[] = [];
  /** Similar cards → their title (OK opens its Details, hold OK the card menu). */
  const simOf = new Map<HTMLElement, MediaItem>();
  let scrollY = 0;
  let moved = false;
  // a show's every episode (loaded at once) and its seasons: tabs over the row when more than one
  let allEps: MediaItem[] = [];
  /** The show's own episodes as its server lists them, and those of its other copies there (two libraries). */
  let rawEps: MediaItem[] = [];
  let twinEps: MediaItem[][] = [];
  /** Per episode card (its key): its files when it has several, and which one plays. */
  let epFiles: Record<string, MediaItem[]> = {};
  let epPicks: Record<string, number> = {};
  /** The episode the show page's version row stands for: the focused card's; null = the one Play plays. */
  let versionEp: string | null = null;
  /** An episode of the show has several files: the version row stays from then on. */
  let severalFiles = false;
  let tabs: SeasonTab[] = [];
  let tabIndex = -1;
  /** A focused season tab switches the row after this pause (Android SEASON_SWITCH_DELAY_MS). */
  let tabTimer: ReturnType<typeof setTimeout> | null = null;
  let pageY = 0;
  /** The episodes row has had focus (its own memory decides then; before, Down lands on the current episode). */
  let epVisited = false;
  if (BROWSER_BUILD) el.addEventListener("scroll", () => { if (el.isConnected) pageY = el.scrollTop; }, { passive: true });

  function setBackdrop(it: MediaItem): void {
    const src = artUrl(it.backdrop ?? it.poster, 1280, 720);
    if (!src) return;
    const img = new Image();
    img.onload = () => {
      if (!alive) return;
      // the entry settles in 230 ms; a version switch cross-fades in 380 ms (Android Backdrop)
      const layer = h("div", { class: backdrop.children.length ? "det-bd sw" : "det-bd" });
      layer.style.backgroundImage = `url("${src}")`; // the property: a URL can't add other declarations
      backdrop.appendChild(layer);
      void layer.offsetWidth;
      layer.classList.add("in");
      const old = Array.prototype.slice.call(backdrop.children, 0, -1) as HTMLElement[];
      setTimeout(() => old.forEach((o) => o.parentNode && o.parentNode.removeChild(o)), 420);
    };
    img.src = src;
  }

  /** The page scrolls only as far as needed to show the focused element (never "pivots"). */
  function onFocus(f: HTMLElement): void {
    if (tabTimer) { clearTimeout(tabTimer); tabTimer = null; }
    if (f.getAttribute("data-row") === "episodes") epVisited = true;
    const ep = epOf.get(f);
    if (ep || f.getAttribute("data-row") === "actions") followEpisode(ep ? ep.key : null);
    if (f.getAttribute("data-row") === "seasons" && !(BROWSER_BUILD && isMobile())) {
      const i = Number(f.getAttribute("data-tab"));
      if (i !== tabIndex) tabTimer = setTimeout(() => { tabTimer = null; if (alive && focus.element === f) selectSeason(i); }, SEASON_SWITCH_MS);
    }
    if (BROWSER_BUILD && isMobile()) return; // native scrolling; src/mobile reveals keyboard focus
    // the header's search / settings: the page back at its top (the title in full), as from the buttons
    if (hdr.pills.has(f)) {
      if (scrollY !== 0) { scrollY = 0; page.style.transform = "translate3d(0, 0, 0)"; scrolled(0); }
      return;
    }
    const top = f.offsetTop + offsetIn(f.offsetParent as HTMLElement | null);
    const bottom = top + f.offsetHeight;
    const view = stageH() - 48 - barRoom();
    let y = scrollY;
    if (bottom - y > view) y = bottom - view;
    if (top - y < 152) y = Math.max(0, top - 152);
    // back on the buttons: the page returns to its top (the title in full), as on Android
    if (f.getAttribute("data-row") === "actions") y = 0;
    if (y !== scrollY) { scrollY = y; page.style.transform = `translate3d(0, ${-y}px, 0)`; scrolled(y); }
    // a carousel row scrolls just enough to show its focused card
    const track = f.parentElement;
    if (track && (track.classList.contains("det-track") || track.classList.contains("det-versions-row"))) {
      const x = Number(track.getAttribute("data-x") || 0);
      const left = f.offsetLeft, right = left + f.offsetWidth;
      let nx = x;
      if (right - nx > stageW() - EDGE * 2) nx = right - (stageW() - EDGE * 2);
      if (left - nx < 0) nx = left;
      if (nx !== x) { track.setAttribute("data-x", String(nx)); track.style.transform = `translate3d(${-nx}px, 0, 0)`; }
    }
  }
  /**
   * Browser build, wheel / trackpad: the page scrolls (as far as the focus could take it), or —
   * sideways over a carousel (episodes, cast) — that carousel; focus stays.
   */
  function wheel(dx: number, dy: number, target: Element | null): void {
    if (horizontal(dx, dy)) {
      const wrap = target ? target.closest(".det-track-wrap") : null;
      const track = wrap ? wrap.querySelector(".det-track") as HTMLElement | null : null;
      if (!track) return;
      const x = Number(track.getAttribute("data-x") || 0);
      const nx = scrolledBy(x, dx, contentWidth(track) - (stageW() - EDGE * 2));
      if (nx !== x) { track.setAttribute("data-x", String(nx)); wheelMove(track, `translate3d(${-nx}px, 0, 0)`); }
      return;
    }
    const y = scrolledBy(scrollY, dy, column.offsetHeight - stageH() + barRoom());
    if (y === scrollY) return;
    scrollY = y;
    scrolled(y);
    wheelMove(page, `translate3d(0, ${-y}px, 0)`);
  }
  function offsetIn(p: HTMLElement | null): number {
    let y = 0;
    while (p && p !== page) { y += p.offsetTop; p = p.offsetParent as HTMLElement | null; }
    return y;
  }

  function render(keepRole?: string | null): void {
    handlers.clear();
    epOf.clear();
    missOf.clear();
    simOf.clear();
    clear(column);
    const text = h("div", { class: "det-text" });
    // no server line above the title (the title / logo gets the room): the meta line ends with the
    // marks of the servers that have it, the shown copy's first (Android DetailsScreen Meta)
    const kinds = [item.kind].concat(versions.map((v) => v.kind)).filter((k, i, all) => all.indexOf(k) === i);
    text.appendChild(titleBlock(item, [item].concat(versions.filter((v) => v !== item))));
    text.appendChild(meta(item, kinds));
    // "✓ Watched on Plex · Jellyfin" (one server: "✓ Watched"; Android WatchedOnLine)
    const on = watchedKinds({ ...item, versions: versions.length > 1 ? versions : undefined });
    if (on.length) text.appendChild(watchedOnLine(on));
    const ov = summaryHidden(item) ? "" : (item.overview ?? "").trim(); // Display → Hide unwatched episode summaries
    if (ov) {
      const o = h("div", { class: "det-overview", text: ov });
      // mobile: a tap shows the whole overview (clamped to a few lines)
      if (BROWSER_BUILD && isMobile()) o.addEventListener("click", () => o.classList.toggle("open"));
      text.appendChild(o);
    }
    const target = playTarget;
    if (target && isInProgress(target)) {
      const pos = runtime(target.positionMs) ?? "0m", total = runtime(target.durationMs);
      text.appendChild(h("div", { class: "det-progress" }, h("span", { class: "prog" }, h("i", { style: `width:${(progress(target) * 100).toFixed(2)}%` })),
        total ? h("span", { class: "det-pos", text: `${pos} of ${total}` }) : null));
    }
    column.appendChild(text);
    column.appendChild(actions());
    if (versions.length > 1) column.appendChild(versionPicker());
    const ev = episodeVersions();
    if (ev) column.appendChild(ev);
    // still loading: skeletons hold the rows' places (Android EpisodesSkeleton / CastSkeleton)
    if (episodes.length || missing.length || (allEps.length && showTabs(tabs))) column.appendChild(episodeRow());
    else if (loading && (item.type === "show" || item.type === "episode") && inLibrary(item)) column.appendChild(episodesSkeleton());
    if (item.people && item.people.length) column.appendChild(castRow(item.people.slice(0, 16)));
    else if (loading && !app.demo && inLibrary(item)) column.appendChild(castSkeleton());
    // nothing found (or not loaded yet) → no row at all, no empty header
    if (extras.length) column.appendChild(extrasRow());
    if (similar.length) column.appendChild(similarRow());
    focus.remember("seasons", tabIndex); // down from the buttons / up from the episodes: the shown season
    const again = keepRole ? (column.querySelector(`[data-role="${keepRole}"]`) as HTMLElement | null) : null;
    focus.set(again ?? (column.querySelector(".det-actions [data-row]") as HTMLElement | null) ?? (column.querySelector("[data-row]") as HTMLElement | null));
  }

  function actions(): HTMLElement {
    const row = h("div", { class: "det-actions" });
    if (!inLibrary(item)) {
      // a Watchlist title none of the user's servers has: nothing to play
      row.appendChild(h("div", { class: "ro" }, h("div", { class: "ro-dot" }, svg(CHECK_ICON, "ro-check")),
        h("div", { class: "ro-text" }, h("span", { text: NOT_IN_LIBRARY }), h("span", { text: "On your Plex Watchlist" }))));
      return row;
    }
    const target = playTarget;
    if (!target) { row.appendChild(h("div", { class: "det-skel-btn" })); addFavorite(row); addMore(row); return row; }
    const resumable = isInProgress(target);
    const label = resumable ? "Resume" : item.type === "show" && target.type === "episode" ? `Play ${episodeCode(target) ?? ""}`.trim() : "Play";
    const primary = button(label, PLAY_ICON, null, "play"); // a fixed label: the time left sits by the progress bar
    handlers.set(primary, () => play(toPlay(target), resumable ? target.positionMs ?? 0 : 0));
    row.appendChild(primary);
    if (resumable) {
      const fromStart = revealButton("Play from start", RESTART_ICON, "start");
      handlers.set(fromStart, () => play(toPlay(target), 0));
      row.appendChild(fromStart);
    }
    // the selected copy's trailer, once its server has named one (Android DetailsScreen Actions):
    // after Play from start (else Play / Resume), before ♡
    // (browser build: no local trailer → the title's YouTube trailers, in an overlay with a shelf)
    const tr = trailer;
    const yt = BROWSER_BUILD && !tr ? youTubeTrailers() : [];
    if (tr || yt.length) {
      const b = revealButton("Trailer", TRAILER_ICON, "trailer"); // icon only, as ↺ / ♡ / ⋯ (label on focus)
      handlers.set(b, () => { if (tr) play(tr, 0); else if (BROWSER_BUILD) app.push(youtubeTrailerScreen(app, item, yt)); });
      row.appendChild(b);
    }
    addTogether(row);
    addFavorite(row);
    addMore(row);
    if (BROWSER_BUILD) addCast(row);
    return row;
  }

  // ── Watch together (Jellyfin SyncPlay, src/watchTogether): the title's Jellyfin copy, whichever is shown ──
  const together = togetherOf(app);
  let sheet: OptionSheet | null = null;
  /** The Jellyfin copy to play (a show: its episode Play would start), when the user may watch it together. */
  function togetherTarget(): MediaItem | null {
    const t = playTarget && toPlay(playTarget);
    if (!t || t.type === "other" || t.type === "show") return null;
    const copy = [t].concat(item.type !== "show" ? versions : t.versions ?? []).filter((v) => v.kind === "jellyfin" && v.type === t.type)[0];
    if (!copy) return null;
    const a = together.access(copy.serverId);
    return a.create || (a.join && groupsFor(copy).length) ? copy : null;
  }
  const groupsFor = (copy: MediaItem) => together.groups.filter((g) => g.cfg.serverId === copy.serverId);
  function addTogether(row: HTMLElement): void {
    const copy = togetherTarget();
    if (!copy) return;
    const b = revealButton(TOGETHER.title, G.people, "together");
    handlers.set(b, () => {
      if (together.active) { together.leave(TOGETHER.left); return; } // (a group without a title)
      const may = together.access(copy.serverId).create;
      const open = groupsFor(copy);
      const go = () => app.push(playerScreen(app, copy, isInProgress(copy) ? copy.positionMs ?? 0 : 0, 1, { together: true }));
      if (!open.length) { go(); return; }
      const done = () => { sheet = null; const m = column.querySelector('[data-role="together"]') as HTMLElement | null; if (m) focus.set(m); };
      const names = (may ? ["Start a group"] : []).concat(open.map((g) => `Join ${g.info.name}`));
      sheet = optionSheet(el, TOGETHER.title, names, -1, (i) => { done(); const n = i - (may ? 1 : 0); if (n < 0) go(); else void together.join(open[n]); }, done);
    });
    row.appendChild(b);
  }
  const offTogether = together.onChange(() => {
    if (alive && !sheet && !menu && !!column.querySelector('[data-role="together"]') !== !!togetherTarget()) render(focus.element ? focus.element.getAttribute("data-role") : null);
  });

  // ── Google Cast (browser build, Chrome, a Cast device found: src/cast.ts) ──
  function addCast(row: HTMLElement): void {
    const c = castState();
    if (!BROWSER_BUILD || !c.visible) return;
    const b = revealButton(c.connectedTo ? `Casting to ${c.connectedTo}` : "Cast", castIcon(!!c.connectedTo), "cast");
    if (c.connectedTo) b.classList.add("on");
    handlers.set(b, () => { void castConnect(); });
    row.appendChild(b);
  }
  // a device appears / goes, a session starts / ends: the button follows (and Play casts)
  const offCast = BROWSER_BUILD ? onCastChange((s, prev) => {
    if (alive && (s.visible !== prev.visible || s.connectedTo !== prev.connectedTo)) render(focus.element ? focus.element.getAttribute("data-role") : null);
  }) : () => undefined;

  /** Browser build: the selected copy's YouTube trailers (Jellyfin / Emby RemoteTrailers, the pick first). */
  function youTubeTrailers(): YouTubeTrailer[] {
    if (!BROWSER_BUILD || (item.type !== "movie" && item.type !== "show")) return [];
    if (app.demo) return rankYouTubeTrailers(demoRemoteTrailers(item));
    return item.youtubeTrailers ?? [];
  }

  // ── ♡ Favorite: movies / shows in the library while favorites are on (favoritesStore.ts) ──
  function addFavorite(row: HTMLElement): void {
    const t = merged();
    if (!canFavorite(app, t)) return;
    const on = isFavorite(t);
    const b = revealButton(favLabel(on), heartSvg(on), "favorite");
    b.classList.add("det-fav");
    if (on) b.classList.add("on");
    handlers.set(b, () => { void toggleFromUi(app, t, el); });
    row.appendChild(b);
  }
  // the book changed (this button, a menu, a load): the button follows
  const offFav = onFavorites(() => {
    if (!alive) return;
    const b = column.querySelector('[data-role="favorite"]') as HTMLElement | null;
    const on = isFavorite(merged());
    if (!b || b.classList.contains("on") === on) return;
    b.classList.toggle("on", on);
    const icon = b.querySelector(".btn-icon");
    if (icon) icon.innerHTML = heartSvg(on);
    b.setAttribute("aria-label", favLabel(on));
    const label = b.querySelector(".btn-label");
    if (label) label.textContent = favLabel(on);
  });

  // ── "⋯ More": Identify… · Refresh metadata · Unmatch (movies and shows the user may change) ──
  /** The title with every copy: the match actions run on each server that has it. */
  const merged = (): MediaItem => { const all = copiesOf(versions); return { ...item, versions: all.length > 1 ? all : undefined }; };
  /** Delete entries (admins only): this title ("Delete show…" / "Delete episode…" / "Delete…") and a show's shown season. */
  function deletes(): Array<{ id: "delete" | "delete-season"; label: string; item: MediaItem }> {
    const out: Array<{ id: "delete" | "delete-season"; label: string; item: MediaItem }> = [];
    const t = merged();
    if (canDeleteTitle(t)) out.push({ id: "delete", label: item.type === "show" ? "Delete show…" : item.type === "episode" ? "Delete episode…" : "Delete…", item: { ...item, versions: t.versions } });
    const first = item.type === "show" ? episodes.filter((e) => e.kind === item.kind && e.serverId === item.serverId && e.season != null && (e.seriesId === undefined || e.seriesId === item.id))[0] : undefined;
    const sid = first ? first.seasonId ?? (app.demo ? `${item.id}-s${first.season}` : undefined) : undefined;
    if (first && sid && first.season != null) {
      const s = seasonItem(item, sid, first.season);
      if (canDeleteTitle(s)) out.push({ id: "delete-season", label: `Delete ${s.title}…`, item: s });
    }
    return out;
  }
  function addMore(row: HTMLElement): void {
    if (!canMatchTitle(app, merged()) && !deletes().length) return;
    const more = revealButton("More", MORE_ICON, "more");
    more.classList.add("det-more");
    handlers.set(more, () => openMore());
    row.appendChild(more);
  }
  function openMore(): void {
    if (menu) return;
    // the button settles under the scrim while the menu / sheet is up (as the card menu's card)
    const f = focus.element;
    if (f) f.classList.remove("focused");
    const back = () => { const m = column.querySelector('[data-role="more"]') as HTMLElement | null; if (m) { if (focus.element === m) showFocused(m); else focus.set(m); } };
    menu = openMatchMenu({
      app, host: el, item: merged(),
      closed: () => { menu = null; back(); },
      matched: () => { void reloadAfterMatch(); },
      match: canMatchTitle(app, merged()),
      deletes: deletes(),
      deleted: (gone) => afterDelete(gone),
    });
  }
  /** Copies deleted: they leave the page; no copy left → back to where the user came from. */
  function afterDelete(gone: MediaItem[]): void {
    if (!alive) return;
    const left = versions.filter((v) => !isGone(gone, v));
    if (!left.length) { app.pop(); return; }
    if (left.length < versions.length) { const all = copiesOf(left); app.replaceTop(detailsScreen(app, { ...all[0], versions: all.length > 1 ? all : undefined }, cardScale)); return; }
    // (an episode's card goes with its last file: another entry of it takes the card over)
    rawEps = rawEps.filter((e) => !isGone(gone, e));
    twinEps = twinEps.map((l) => l.filter((e) => !isGone(gone, e)));
    regroup();
    if (playTarget && isGone(gone, playTarget)) playTarget = episodes[0] ?? null;
    render(null);
    void loadFiles();
  }
  /** After a match: the title again from every server (its copies merge or split), in place of this page. */
  async function reloadAfterMatch(): Promise<void> {
    const next = await reloadTitle(app, merged());
    if (!alive || !next || app.top !== routed) return;
    app.replaceTop(detailsScreen(app, next, cardScale));
  }

  function versionPicker(): HTMLElement {
    return versionRow(`VERSION · ${versions.length} AVAILABLE`, versions, selected, "v", select);
  }

  /** One title's files as chips ([role] + index); a single one is shown, dimmed, and not picked. */
  function versionRow(heading: string, files: MediaItem[], on: number, role: string, pick: (i: number) => void): HTMLElement {
    const chips = h("div", { class: "det-versions-row", "data-x": "0" });
    const labels = fileLabels(files), several = files.length > 1;
    files.forEach((v, i) => {
      const sel = several && i === on;
      const chip = h("div", { class: `vchip${sel ? " selected" : ""}${several ? "" : " only"}` },
        h("span", { class: "vchip-tile" }, serverGlyph(v.kind, "vchip-glyph")),
        h("div", { class: "vchip-text" }, h("b", { text: labels[i].title }), h("span", { text: labels[i].sub })),
        sel ? h("span", { class: "vchip-check" }, svg(CHECK_ICON, "vchip-check-glyph")) : null);
      if (several) {
        chip.setAttribute("data-row", role === "v" ? "versions" : "ep-versions");
        chip.setAttribute("data-role", `${role}${i}`);
        handlers.set(chip, () => pick(i));
      }
      chips.appendChild(chip);
    });
    return h("div", { class: `det-versions${role === "v" ? "" : " det-ep-versions"}` }, h("div", { class: "det-label", text: heading }), chips);
  }

  // ── an episode's files (Android details/EpisodeVersions.kt) ─────────────────────────────
  const filesOf = (e: MediaItem): MediaItem[] => epFiles[e.key] ?? [e];
  const countOf = (e: MediaItem): number => epFiles[e.key]?.length ?? fileCount(e);
  /** What playing [e] plays: an episode card's chosen file (at [e]'s position), else [e] itself. */
  function toPlay(e: MediaItem): MediaItem {
    const f = epFiles[e.key]?.[epPicks[e.key] ?? 0];
    return f ? { ...f, positionMs: e.positionMs, played: e.played } : e;
  }
  /**
   * The show page's version row for one episode: "VERSION · S1 E3 · 2 AVAILABLE". Once an episode of
   * the show has several files it is always there, also for one with a single file, so moving along
   * the episodes never moves the page.
   */
  function episodeVersions(): HTMLElement | null {
    if (item.type !== "show") return null;
    severalFiles = severalFiles || allEps.some((e) => countOf(e) > 1);
    if (!severalFiles) return null;
    const e = (versionEp && episodes.filter((x) => x.key === versionEp)[0]) || playTarget;
    if (!e || e.type !== "episode") return null;
    const n = countOf(e);
    const row = versionRow(["VERSION", episodeCode(e), n > 1 ? `${n} AVAILABLE` : "1 FILE"].filter(Boolean).join(" · "), filesOf(e), epPicks[e.key] ?? 0, "ev", (i) => chooseEpisodeFile(e, i));
    row.setAttribute("data-ep", e.key);
    return row;
  }
  /** The version row alone drawn again (focus moved to another episode; a file was picked). */
  function redrawEpisodeVersions(): void {
    const old = column.querySelector(".det-ep-versions") as HTMLElement | null;
    const next = old && episodeVersions();
    if (!old || !next) return;
    const f = focus.element, role = f && old.contains(f) ? f.getAttribute("data-role") : null;
    Array.prototype.forEach.call(old.querySelectorAll("[data-row]"), (c: HTMLElement) => handlers.delete(c));
    column.replaceChild(next, old);
    if (role) focus.set((next.querySelector(`[data-role="${role}"]`) ?? column.querySelector("[data-row]")) as HTMLElement | null);
  }
  function followEpisode(key: string | null): void {
    if (item.type !== "show") return;
    versionEp = key;
    const row = column.querySelector(".det-ep-versions");
    const want = key ?? (playTarget ? playTarget.key : null);
    if (row && want && row.getAttribute("data-ep") !== want) redrawEpisodeVersions();
  }
  /** [e] plays its file [i] from now on, and the show's other episodes follow (titleFiles.rememberEntry). */
  function chooseEpisodeFile(e: MediaItem, i: number): void {
    const files = epFiles[e.key];
    if (!files || !files[i]) return;
    rememberEntry(app, files, files[i]);
    pickAll();
    redrawEpisodeVersions();
    redrawEpisodes();
  }
  function pickAll(): void { epPicks = {}; for (const k of Object.keys(epFiles)) epPicks[k] = pickEntry(app, epFiles[k]); }
  /** "Choose version…" from an episode card's menu. */
  function versionSheet(c: HTMLElement, e: MediaItem): void {
    const files = filesOf(e);
    c.classList.remove("focused");
    const back = () => { sheet = null; const at = c.isConnected ? c : column.querySelector(`[data-role="${c.getAttribute("data-role")}"]`) as HTMLElement | null; if (at) { if (focus.element === at) showFocused(at); else focus.set(at); } };
    sheet = optionSheet(el, ["Version", episodeCode(e)].filter(Boolean).join(" · "), fileLabels(files).map((l) => ({ text: l.title, detail: l.sub })), epPicks[e.key] ?? 0,
      (i) => { sheet = null; chooseEpisodeFile(e, i); back(); }, back);
  }

  /** [rawEps] and [twinEps] as one card per episode; the newest played entry says where it is left. */
  function regroup(): void {
    const groups = pairEpisodes([rawEps].concat(twinEps)).map((g) => (g.length > 1 && g.some((e) => e.key === item.key) ? g.filter((e) => e.key === item.key).concat(g.filter((e) => e.key !== item.key)) : g));
    epGroups = groups;
    allEps = groups.map(shownEpisode);
    const tab = tabs[tabIndex];
    episodes = tab ? seasonEpisodes(allEps, tab) : episodes.map((e) => allEps.filter((x) => x.key === e.key)[0]).filter((e) => !!e);
  }
  let epGroups: MediaItem[][] = [];
  /** Every episode's files, once the page's episodes are up: nothing waits for it, the row keeps its place. */
  async function loadFiles(): Promise<void> {
    const at = item.key;
    const files = await groupFiles(app, epGroups);
    if (!alive || item.key !== at) return;
    epFiles = files;
    pickAll();
    // an episode's own page: its other entries on this server join its picker
    if (item.type === "episode" && files[item.key]) addCopies(files[item.key]);
    if (!Object.keys(files).length || item.type !== "show") { if (Object.keys(files).length) redrawEpisodes(); return; }
    if (column.querySelector(".det-ep-versions")) { redrawEpisodeVersions(); redrawEpisodes(); }
    else render(moved && focus.element ? focus.element.getAttribute("data-role") : null);
  }
  /** The show's other copies on its server (the same show in another library): their episodes join the cards. */
  async function loadTwins(): Promise<void> {
    const at = item.key;
    const twins = (await twinEpisodes(app, item.type === "show" ? item.id : item.seriesId, item)).filter((l) => l.length > 0);
    if (!alive || item.key !== at || !twins.length) return;
    const own = tabs[tabIndex];
    const target = playTarget && playTarget.key;
    twinEps = twins;
    regroup();
    // seasons only another copy has join the tabs
    const all = tabsFromEpisodes(allEps);
    if (all.length > tabs.length) { tabs = all; tabIndex = own ? all.findIndex((t) => t.number === own.number) : -1; regroup(); }
    if (item.type === "show" && playTarget) {
      const k = playTarget.key, t = allEps.filter((e) => e.key === k)[0] ?? playTarget;
      // (watched in the other copy: Play goes on after it)
      const regular = allEps.filter((e) => e.season !== 0);
      playTarget = t.played && !isInProgress(t) ? showPlayTarget(regular.length ? regular : allEps) ?? t : t;
    }
    if (playTarget && playTarget.key !== target) render(moved && focus.element ? focus.element.getAttribute("data-role") : null);
    else redrawEpisodes();
    await loadFiles();
  }

  // ── every copy of the title ─────────────────────────────────────────────────────────────
  /** [found] joins the picker: what the user picked stays; the default follows only while they haven't moved. */
  function addCopies(found: MediaItem[]): void {
    const fresh = found.filter((f) => versions.every((v) => entryKey(v) !== entryKey(f)) && (f.fileId !== undefined || versions.every((v) => v.key !== f.key)));
    if (fresh.length) setVersions(versions.concat(fresh));
  }
  function setVersions(all: MediaItem[]): void {
    const was = versions[selected], f = focus.element, role = f ? f.getAttribute("data-role") : null;
    const onChip = role && f && f.getAttribute("data-row") === "versions" ? entryKey(versions[Number(role.slice(1))]) : null;
    versions = entriesOf(all);
    const at = (k: string) => versions.findIndex((v) => entryKey(v) === k);
    const stay = at(pickedKey ?? entryKey(was));
    selected = stay >= 0 && (pickedKey || moved || item.type === "show") ? stay : pickEntry(app, versions);
    const before = item;
    item = versions[selected];
    if (item.type !== "show") playTarget = { ...item };
    if (item.key !== before.key) setBackdrop(item);
    render(onChip ? `v${Math.max(0, at(onChip))}` : moved ? role : null);
    if (item.key !== before.key) app.topChanged();
  }
  /** Copies the row didn't know: other servers', and further entries on a server that has one (GETs). */
  async function loadCopies(): Promise<void> {
    if (app.demo || !inLibrary(item)) return;
    const of = versions[0];
    const have = copiesOf(versions);
    const rows = of.type === "episode" ? await episodeElsewhere(app, of, have).catch(() => []) : await findCopies(app, of).catch(() => []);
    const fresh = rows.filter((r) => have.every((v) => v.key !== r.key) && (of.type !== "show" || have.every((v) => v.kind !== r.kind || v.serverId !== r.serverId)));
    if (!alive || !fresh.length) return;
    const full = await Promise.all(fresh.map((r) => { const a = apiOf(app, r); return a ? a.item(r.id).then((x) => (x ? { ...x, seriesTitle: x.seriesTitle ?? r.seriesTitle } : r), () => r) : Promise.resolve(r); }));
    if (alive) addCopies(full);
  }

  function episodeRow(): HTMLElement {
    const hh = Math.round(EPISODE_H * cardScale), w = Math.round(hh * 16 / 9);
    const track = h("div", { class: "det-track", "data-x": "0" });
    const current = playTarget && playTarget.type === "episode" ? playTarget : item;
    const cells = episodeCells(episodes, missing);
    let i = -1; // the episode's place among the real ones: its role survives missing cards arriving
    cells.forEach((cell) => {
      if (cell.missing) { track.appendChild(missingCard(cell.missing, w, hh)); return; }
      const e = cell.real;
      i++;
      const art = h("div", { class: "pc-art" });
      const c = h("div", { class: "pcard", "data-row": "episodes", "data-role": e.key === current.key ? "ep-current" : `ep${i}`, style: `width:${w}px;height:${hh}px` },
        art, h("div", { class: "pc-scrim" }),
        h("div", { class: "pc-text" }, h("b", { text: e.title || (episodeCode(e) ?? "") }), h("span", { text: [episodeCode(e), runtime(toPlay(e).durationMs ?? e.durationMs), fileCountLabel(countOf(e))].filter(Boolean).join(" · ") })));
      if (progress(e) > 0) c.appendChild(h("div", { class: "pc-clip" }, h("div", { class: "pc-bar" }, h("i", { style: `width:${(progress(e) * 100).toFixed(2)}%` }))));
      if (cardLook().watchedBadges) { const b = watchedBadge(e); if (b) c.appendChild(b); }
      if (spoilerArt(e, true)) c.classList.add("pc-spoiler"); // Display → Blur unwatched episode images (styles.css)
      const src = artUrl(e.still ?? e.thumb ?? e.backdrop, w * 1.1, hh * 1.1);
      if (src) revealArt(art, src);
      // an episode tile is an implicit "play": Settings → Resume decides (may ask; Android POS_AUTO)
      handlers.set(c, () => play(toPlay(e), isInProgress(e) ? START_AUTO : 0));
      epOf.set(c, e);
      track.appendChild(c);
    });
    // open the row at the episode being looked at / played next (Android: initialFirstVisibleItemIndex),
    // and Down from the buttons lands on it (Android: the row's focus `enter`)
    const at = cells.findIndex((c) => !!c.real && c.real.key === current.key);
    if (at > 0 && !(BROWSER_BUILD && isMobile())) {
      const nx = Math.max(0, Math.min(at * (w + 36), EDGE * 2 + cells.length * w + 36 * (cells.length - 1) - stageW()));
      track.setAttribute("data-x", String(nx));
      track.style.transform = `translate3d(${-nx}px, 0, 0)`;
    }
    if (!epVisited && at >= 0) focus.remember("episodes", at);
    const season = current.type === "episode" && current.season != null ? `Season ${current.season}` : episodes[0] && episodes[0].season != null ? `Season ${episodes[0].season}` : missing[0] ? `Season ${missing[0].season}` : null;
    const head: HTMLElement = showTabs(tabs) ? seasonTabsHead()
      : h("div", { class: "det-section", text: ["EPISODES", season ? season.toUpperCase() : null].filter(Boolean).join(" · ") });
    const cls = `det-episodes${showTabs(tabs) ? " tabbed" : ""}`;
    if (!cells.length) return h("div", { class: cls }, head, missingLoading ? skeletonTrack() : h("div", { class: "det-ep-none", text: NO_EPISODES }));
    return h("div", { class: cls }, head, h("div", { class: "det-track-wrap" }, track));
  }

  /** An episode no server has: greyed out; OK / a click shows what is known about it — nothing plays. */
  function missingCard(e: MissingEpisode, w: number, hh: number): HTMLElement {
    const art = h("div", { class: "pc-art" });
    const c = h("div", { class: `pcard pc-missing${cardLook().blurUnwatched ? " pc-spoiler" : ""}`, "data-row": "episodes", "data-role": e.key, style: `width:${w}px;height:${hh}px` },
      art, h("div", { class: "pc-scrim" }),
      h("div", { class: "pc-text" }, h("b", { text: missingTitle(e) }), h("span", { text: `${missingCode(e)} · ${missingStatus(e)}` })));
    const src = artUrl(e.art, w * 1.1, hh * 1.1);
    if (src) revealArt(art, src);
    handlers.set(c, () => { openMissing(c, e); });
    missOf.set(c, e);
    return c;
  }
  function openMissing(c: HTMLElement, e: MissingEpisode): boolean {
    if (menu) return false;
    menu = missingInfo(el, e, c, () => { menu = null; });
    return true;
  }

  /** The row alone drawn again (missing cards arrived), where the user left it. */
  function redrawEpisodes(): void {
    const old = column.querySelector(".det-episodes") as HTMLElement | null;
    if (!old || old.classList.contains("det-skel") || menu) { render(moved && focus.element ? focus.element.getAttribute("data-role") : null); return; }
    const f = focus.element;
    const role = f && old.contains(f) ? f.getAttribute("data-role") : null;
    const next = episodeRow();
    const was = old.querySelector(".det-track") as HTMLElement | null, track = next.querySelector(".det-track") as HTMLElement | null;
    const strip = old.querySelector(".season-tabs"), scrolledTo = [was ? was.scrollLeft : 0, strip ? strip.scrollLeft : 0];
    if (was && track && epVisited) { track.setAttribute("data-x", was.getAttribute("data-x") || "0"); track.style.transform = was.style.transform; }
    column.replaceChild(next, old);
    if (track) track.scrollLeft = scrolledTo[0];
    const tabsNow = next.querySelector(".season-tabs");
    if (tabsNow) tabsNow.scrollLeft = scrolledTo[1];
    if (role) focus.set((next.querySelector(`[data-role="${role}"]`) ?? next.querySelector("[data-row]") ?? column.querySelector("[data-row]")) as HTMLElement | null);
  }

  /** The missing / upcoming episodes, once the page's own are up: the season tabs' first, then the shown season's. */
  async function loadMissing(): Promise<void> {
    missingShown = wantsMissing();
    const copies = copiesOf([item].concat(versions));
    const from = new MissingLoader(copies, app.demo ? demoMissingSources() : app.apis() as MissingSource[]);
    missingFrom = from;
    if (!missingShown || !allEps.length) {
      if (missing.length || missingLoading) { missing = []; missingLoading = false; redrawEpisodes(); }
      return;
    }
    from.know(item, allEps);
    const extra = await from.seasons();
    if (!alive || missingFrom !== from) return;
    const shown = tabs[tabIndex];
    const all = extra.length ? withMissingSeasons(tabs, extra) : tabs;
    if (all.length !== tabs.length) {
      tabs = all;
      tabIndex = shown ? tabs.indexOf(shown) : -1;
      if (tabIndex < 0 && shown) tabIndex = tabs.findIndex((t) => t.number === shown.number);
      focus.remember("seasons", tabIndex);
      redrawEpisodes();
    }
    await loadMissingOf();
  }
  async function loadMissingOf(): Promise<void> {
    const from = missingFrom;
    const n = tabs[tabIndex] ? tabs[tabIndex].number : episodes[0] ? episodes[0].season : item.season;
    if (!from || !missingShown || n == null) return;
    const at = tabIndex;
    const found = await from.episodes(n);
    if (!alive || missingFrom !== from || tabIndex !== at) return;
    const changed = missingLoading || found.length > 0 || missing.length > 0;
    missingLoading = false;
    missing = found;
    if (changed) redrawEpisodes();
  }

  // ── season tabs (more than one season; Android SeasonTabsRow): the top nav's pills ──────
  function seasonTabsHead(): HTMLElement {
    const row = h("div", { class: "season-tabs" });
    tabs.forEach((t, i) => {
      const tab = h("div", { class: `season-tab${i === tabIndex ? " selected" : ""}`, "data-row": "seasons", "data-role": `season${i}`, "data-tab": String(i) },
        h("span", { text: t.label }), h("i", { class: "season-dot" }));
      handlers.set(tab, () => selectSeason(i));
      row.appendChild(tab);
    });
    return h("div", { class: "det-ep-head" }, h("div", { class: "det-section", text: "EPISODES" }), row);
  }
  /** A season tab picked: the row shows its episodes (all loaded already); focus stays on the tab. */
  function selectSeason(i: number): void {
    if (i === tabIndex || !tabs[i]) return;
    tabIndex = i;
    episodes = seasonEpisodes(allEps, tabs[i]);
    missing = [];
    missingLoading = missingShown;
    // down into the row: the episode being looked at when it is in this season, else the first
    const current = playTarget && playTarget.type === "episode" ? playTarget : item;
    focus.remember("episodes", Math.max(0, episodes.findIndex((e) => e.key === current.key)));
    render(`season${i}`);
    const strip = column.querySelector(".season-tabs") as HTMLElement | null;
    const on = column.querySelector(`[data-role="season${i}"]`) as HTMLElement | null;
    if (strip && on && BROWSER_BUILD && isMobile()) strip.scrollLeft = Math.max(0, on.offsetLeft - 16);
    void loadMissingOf();
  }

  function skeletonTrack(): HTMLElement {
    const hh = Math.round(EPISODE_H * cardScale), w = Math.round(hh * 16 / 9);
    const track = h("div", { class: "det-track det-skel-track" });
    for (let i = 0; i < 7; i++) track.appendChild(h("i", { class: "det-skel-card", style: `width:${w}px;height:${hh}px` }));
    return h("div", { class: "det-track-wrap" }, track);
  }
  function episodesSkeleton(): HTMLElement {
    return h("div", { class: "det-episodes det-skel" }, h("i", { class: "det-skel-line", style: "width:220px" }), skeletonTrack());
  }
  function castSkeleton(): HTMLElement {
    const track = h("div", { class: "det-track det-cast-track det-skel-track" });
    for (let i = 0; i < 10; i++) track.appendChild(h("div", { class: "person" }, h("i", { class: "det-skel-face" }), h("i", { class: "det-skel-line", style: "width:104px;margin:12px auto 0" }), h("i", { class: "det-skel-line", style: "width:76px;margin:8px auto 0;height:10px" })));
    return h("div", { class: "det-cast det-skel" }, h("i", { class: "det-skel-line", style: "width:180px" }), h("div", { class: "det-track-wrap" }, track));
  }

  function castRow(people: Person[]): HTMLElement {
    const track = h("div", { class: "det-track det-cast-track", "data-x": "0" });
    people.forEach((p, i) => {
      const face = h("div", { class: "face" }, h("span", { text: p.name.charAt(0).toUpperCase() }));
      const src = artUrl(p.photo, 240, 240);
      if (src) { const img = new Image(); img.onload = () => { face.style.backgroundImage = `url("${src}")`; face.classList.add("photo"); }; img.src = src; }
      const tile = h("div", { class: "person", "data-row": "cast", "data-role": `cast${i}` }, face, h("b", { text: p.name }), p.role ? h("small", { text: p.role }) : null);
      // a person the server gave an id: OK opens their page (Back returns to this tile)
      const ref = personRef(p, item);
      if (ref) handlers.set(tile, () => openPage(app, [personPageKey(ref)], () => personScreen(app, ref, cardScale)));
      track.appendChild(tile);
    });
    return h("div", { class: "det-cast" }, h("div", { class: "det-section", text: "CAST & CREW" }), h("div", { class: "det-track-wrap" }, track));
  }

  // ── "Extras" (DetailsRows.Extras): landscape cards like the episodes'; OK plays one from the start ──
  function extrasRow(): HTMLElement {
    const hh = Math.round(EPISODE_H * cardScale), w = Math.round(hh * 16 / 9);
    const track = h("div", { class: "det-track", "data-x": "0" });
    extras.forEach((e) => {
      const art = h("div", { class: "pc-art" });
      const c = h("div", { class: "pcard", "data-row": "extras", "data-role": `extra:${e.item.key}`, style: `width:${w}px;height:${hh}px` },
        art, h("div", { class: "pc-scrim" }), h("div", { class: "pc-text" }, h("b", { text: extraTitle(e) }), h("span", { text: extraLine(e) })));
      const src = artUrl(e.item.thumb, w * 1.1, hh * 1.1);
      if (src) revealArt(art, src);
      handlers.set(c, () => play(e.item, 0));
      track.appendChild(c);
    });
    return h("div", { class: "det-extras" }, h("div", { class: "det-section", text: "EXTRAS" }), h("div", { class: "det-track-wrap" }, track));
  }

  // ── "More like this" (DetailsScreen.Similar): Home's poster cards, merged across servers ──
  function similarRow(): HTMLElement {
    const land = cardLook().landscape;
    const cardH = (land ? LAND_H : PORT_H) * cardScale;
    const w = Math.round(cardH * (land ? 16 / 9 : 2 / 3) * 10) / 10;
    const shown = Math.round((cardH - 4) * 10) / 10;
    const track = h("div", { class: `det-track det-similar-track${land ? " land" : ""}`, "data-x": "0" });
    similar.forEach((t) => {
      const c = card(t, "similar", land, w, shown, -1);
      c.setAttribute("data-role", `sim:${t.key}`);
      handlers.set(c, () => openSimilar(t));
      simOf.set(c, t);
      track.appendChild(c);
    });
    return h("div", { class: "det-similar" }, h("div", { class: "det-section", text: "MORE LIKE THIS" }), h("div", { class: "det-track-wrap" }, track));
  }

  /**
   * A similar title's Details on top of this page; Back returns here with focus on its card. A
   * title already open further down (A → B → A) is popped back to instead, and the run of
   * Details / person pages is capped (src/pageChain.ts, Android ui/nav/ChainNav.kt).
   */
  function openSimilar(t: MediaItem): void {
    openPage(app, [t.key].concat((t.versions || []).map((v) => v.key)), () => detailsScreen(app, t, cardScale));
  }

  /** Every server that has this title, asked once the rest of the page is in (GETs; failures = none). */
  async function findSimilar(): Promise<MediaItem[]> {
    if (!similarSupported(item.type) || !inLibrary(item)) return [];
    const sources: SimilarSource[] = app.demo
      ? (["plex", "jellyfin"] as const).map((kind) => ({ kind, similar: (it: MediaItem, n: number) => Promise.resolve(demoSimilar(it, n)) }))
      : app.apis();
    return loadSimilar(copiesOf(versions), sources);
  }

  async function loadSimilarRow(): Promise<void> {
    const found = await findSimilar();
    if (alive && found.length) { similar = found; showLoaded(); }
  }

  /** The two rows that come after the page, drawn together: Extras never pushes More like this down. */
  async function loadLastRows(): Promise<void> {
    const sources: ExtrasSource[] = app.demo
      ? (["plex", "jellyfin"] as const).map((kind) => ({ kind, extras: (it: MediaItem) => Promise.resolve(demoExtras(it)) }))
      : app.apis();
    const more = extrasSupported(item.type) && inLibrary(item) ? loadExtras(copiesOf(versions), sources) : Promise.resolve([]);
    const [found, own] = await Promise.all([findSimilar(), more]);
    if (!alive || (!found.length && !own.length)) return;
    similar = found;
    extras = own;
    showLoaded();
  }

  const showLoaded = (): void => render(moved && focus.element ? focus.element.getAttribute("data-role") : null);

  function select(i: number): void {
    if (i === selected) return;
    const before = item;
    selected = i;
    pickedKey = entryKey(versions[i]);
    rememberEntry(app, versions, versions[i]);
    const keep = playTarget;
    item = versions[i];
    // another file of the same entry: the page stays as it is
    if (item.key === before.key) { playTarget = { ...item }; render(`v${i}`); return; }
    trailer = null;
    versionEp = null;
    // the same episode / movie on the other server
    playTarget = item.type === "show" ? (keep && keep.type === "episode" ? keep : null) : item;
    setBackdrop(item);
    render(`v${i}`);
    if (item.type === "show") void loadEpisodes();
    void loadTrailer();
    app.topChanged(); // theme music: another server's copy
  }

  async function loadEpisodes(): Promise<void> {
    if (item.type !== "show" && item.type !== "episode" || !inLibrary(item)) return;
    const ver = item.key; // another version picked meanwhile: its own load fills the page
    epFiles = {}; epPicks = {}; twinEps = []; // (the picks follow once their files are known)
    let eps: MediaItem[] = [];
    try {
      if (app.demo) eps = demoEpisodes(item);
      else {
        const api = app.apis().find((a) => a.kind === item.kind);
        if (api) {
          const show = item.type === "show" ? item : { ...item, id: item.seriesId ?? item.id, type: "show" as const };
          const all = await api.episodes(show);
          if (item.key !== ver) return;
          // (two files of one episode may be two episodes there: one card)
          rawEps = all.map((e) => (e.seriesTitle || item.type !== "show" ? e : { ...e, seriesTitle: item.title }));
          tabs = []; tabIndex = -1;
          regroup();
          // the season the page opens on (core SeasonTabs.initial: an episode's own; a show's first
          // regular season with something left — Specials skipped), and Play's episode in it
          const t = tabsFromEpisodes(allEps);
          const at = initialTab(t, item);
          eps = at >= 0 ? seasonEpisodes(allEps, t[at]) : item.type === "episode" ? allEps.filter((e) => e.season === item.season) : allEps;
          if (item.type === "show") playTarget = showPlayTarget(eps);
        }
      }
    } catch { eps = []; }
    if (!alive || item.key !== ver) return;
    if (app.demo && item.type === "show") playTarget = showPlayTarget(eps);
    if (app.demo) { rawEps = demoSeasons(item); regroup(); }
    // the seasons as tabs: opened on the season the row starts with (Play's / the episode's own)
    tabs = tabsFromEpisodes(allEps);
    const anchor = eps[0] && eps[0].season != null ? eps[0] : item;
    tabIndex = tabs.findIndex((t) => t.number === anchor.season);
    if (tabIndex < 0) tabIndex = initialTab(tabs, item);
    episodes = eps;
    missing = [];
    void loadMissing();
    // the primary button appears once a show's episodes are known: it takes focus unless the
    // user has already moved on this page
    render(moved && focus.element ? focus.element.getAttribute("data-role") : null);
    void loadFiles().then(() => { if (alive && !app.demo && item.key === ver) return loadTwins(); });
  }

  async function loadDetails(): Promise<void> {
    if (app.demo || !inLibrary(item)) return;
    const api = app.apis().find((a) => a.kind === item.kind);
    if (!api) return;
    const ver = item.key;
    try {
      const full = await api.item(item.id);
      // another version picked meanwhile: this copy's details must not land on it
      if (!full || !alive || item.key !== ver) return;
      // keep what the row knew (resume point, versions); add people, media, overview
      const own = { ...copyOf(item), people: full.people ?? item.people, media: full.media ?? item.media, overview: item.overview ?? full.overview, genres: item.genres ?? full.genres,
        files: full.files ?? item.files, mediaSourceId: full.mediaSourceId ?? item.mediaSourceId, partKey: full.partKey ?? item.partKey, mediaIndex: full.mediaIndex, durationMs: full.durationMs ?? item.durationMs };
      if (BROWSER_BUILD) own.youtubeTrailers = full.youtubeTrailers ?? item.youtubeTrailers;
      // every file of this copy, with its details, in place of what the row knew of it
      const all: MediaItem[] = [];
      versions.forEach((v) => { if (v.key !== own.key) all.push(v); else if (all.indexOf(own) < 0) all.push(own); });
      setVersions(all);
    } catch (e) {
      // (the row's data is enough, unless Kids doesn't show the title after all)
      if (isKidsBlocked(e) && alive && app.top === routed) app.replaceTop(kidsBlockedScreen(app));
    }
  }

  /** The selected copy's trailer from its server (GETs; none / a failure = no button). */
  async function loadTrailer(): Promise<void> {
    const it = item;
    if (app.demo || !inLibrary(it) || (it.type !== "movie" && it.type !== "show")) return;
    const api = app.apis().find((a) => a.kind === it.kind);
    if (!api) return;
    let found: MediaItem | null = null;
    try { found = await api.trailer(it); } catch { found = null; }
    if (!alive || item.key !== it.key || !found) return;
    trailer = found;
    render(focus.element ? focus.element.getAttribute("data-role") : null);
  }

  function play(target: MediaItem, positionMs: number): void {
    // connected to a Cast device: the title plays there (trailers stay here)
    if (BROWSER_BUILD && castState().connectedTo && target.type !== "other") {
      const api = app.demo ? undefined : app.apis().find((a) => a.kind === target.kind);
      void castTitle(target, positionMs >= 0 ? positionMs : target.positionMs ?? 0, api, app.store.settings().syncProgress !== false);
      return;
    }
    app.push(playerScreen(app, target, positionMs));
  }

  // ── card long-press menu on the episode cards (hold OK >= 450 ms / Magic Remote long click) ──
  let menu: CardMenu | null = null;
  function openMenu(c: HTMLElement): boolean {
    const s = simOf.get(c);
    if (s) return openSimilarMenu(c, s);
    const gone = missOf.get(c);
    if (gone) return openMissing(c, gone);
    const e = epOf.get(c);
    if (!e || menu) return false;
    const entries = copiesOf(filesOf(e));
    menu = openCardMenu({
      app, host: el, item: entries.length > 1 ? { ...e, versions: entries } : e, place: "episodes", card: c,
      play: (target, startMs) => play(toPlay(target), startMs),
      deletes: entries.length > 1 ? { ...copyOf(toPlay(e)), versions: entries } : undefined,
      versions: countOf(e) > 1 && epFiles[e.key] ? () => versionSheet(c, e) : undefined,
      changed: (updated) => {
        if (!alive) return;
        // (every entry of it was marked)
        const keys = [updated.key].concat(filesOf(updated).map((x) => x.key));
        const mark = (x: MediaItem) => (keys.indexOf(x.key) >= 0 ? { ...x, played: updated.played, positionMs: updated.positionMs } : x);
        rawEps = rawEps.map(mark);
        twinEps = twinEps.map((l) => l.map(mark));
        for (const k of Object.keys(epFiles)) epFiles[k] = epFiles[k].map(mark);
        episodes = episodes.map((x) => (x.key === updated.key ? updated : x));
        allEps = allEps.map((x) => (x.key === updated.key ? updated : x));
        if (playTarget && playTarget.key === updated.key) playTarget = updated;
        render(c.getAttribute("data-role"));
      },
      deleted: (gone) => afterDelete(gone),
      closed: () => { menu = null; },
    });
    return true;
  }
  /** A "More like this" card: the grids' menu (movies play, every title opens its Details). */
  function openSimilarMenu(c: HTMLElement, t: MediaItem): boolean {
    if (menu) return false;
    menu = openCardMenu({
      app, host: el, item: t, place: "grid", card: c,
      play: (target, startMs) => play(target, startMs),
      details: () => openSimilar(t),
      changed: (updated) => {
        if (!alive) return;
        similar = similar.map((x) => (x.key === updated.key ? { ...updated, versions: x.versions, alsoOn: x.alsoOn } : x));
        render(c.getAttribute("data-role"));
      },
      matched: () => { if (alive) void loadSimilarRow(); },
      deleted: (gone) => {
        if (!alive) return;
        similar = withoutDeleted(gone, similar);
        render(similar.length ? c.getAttribute("data-role") : null);
      },
      closed: () => { menu = null; },
    });
    return true;
  }

  setBackdrop(item);
  render();
  // Extras and "More like this" last, once the page's own data is in: it never slows the page down
  void Promise.all([loadDetails(), loadEpisodes()]).then(() => {
    if (!alive) return;
    if (loading) { loading = false; if (column.querySelector(".det-skel")) render(focus.element ? focus.element.getAttribute("data-role") : null); }
    return loadCopies();
  }).then(() => { if (alive) return loadTrailer(); }).then(() => { if (alive) return loadLastRows(); });
  // may this user change matches? (once per session) — the More button appears when a server says yes
  void together.prime().then(() => {
    if (alive && !column.querySelector('[data-role="together"]') && togetherTarget()) render(moved && focus.element ? focus.element.getAttribute("data-role") : null);
  });
  void primeMatchCaps(app).then(() => {
    if (alive && !column.querySelector('[data-role="more"]') && canMatchTitle(app, merged())) render(focus.element ? focus.element.getAttribute("data-role") : null);
  });
  // … and delete (admins only): the More button appears once a server says yes
  void primeDeleteCaps(app).then(() => {
    if (alive && !column.querySelector('[data-role="more"]') && deletes().length) render(focus.element ? focus.element.getAttribute("data-role") : null);
  });

  const routed: Screen = {
    el,
    offersGroups: true,
    enter() {
      if (BROWSER_BUILD && isMobile()) el.scrollTop = pageY; // back from the player
      if (!focus.element) render();
      // Settings → Show missing episodes switched meanwhile
      if (missingFrom && missingShown !== wantsMissing()) void loadEpisodes();
    },
    longPress: (c: HTMLElement) => openMenu(c),
    themeItem: () => item, // Settings → Theme music (src/themeMusic.ts)
    pageKeys: versions.map((v) => v.key),
    action(a: Action, repeat: boolean) {
      if (sheet) return sheet.action(a);
      if (menu) return menu.action(a, repeat);
      if (a === "left" || a === "right" || a === "up" || a === "down") { moved = true; focus.move(a); return true; }
      if (a === "ok" || a === "play") {
        const f = focus.element;
        if (!f) return true;
        const tab = hdr.pills.get(f);
        if (tab) { if (a === "ok") openTab(app, tab); return true; }
        // an episode card: OK plays on key-up, held >= 450 ms opens the card menu
        // (a "More like this" card: OK opens its Details, held opens the card menu)
        if (a === "ok" && (epOf.has(f) || simOf.has(f) || missOf.has(f))) { holdOk.press(() => { if (focus.element === f && !menu) handlers.get(f)?.(); }, () => { openMenu(f); }, repeat); return true; }
        handlers.get(f)?.();
        return true;
      }
      return false;
    },
    wheel(dx: number, dy: number, target: Element | null) {
      if (menu || sheet || (BROWSER_BUILD && isMobile())) return false; // a menu doesn't scroll; mobile scrolls natively
      wheel(dx, dy, target);
      return true;
    },
    destroy() { alive = false; if (tabTimer) clearTimeout(tabTimer);
      offFav(); offCast(); offTogether(); holdOk.cancel(); status.destroy(); },
  };
  if (BROWSER_OR_TEST) { routed.route = titleRoute(title) ?? undefined; routed.tabName = itemTabName(title); }
  return routed;
}

// ── pieces ───────────────────────────────────────────────────────────────────────────────

const PLAY_ICON = '<path d="M7 4.5V19.5L20 12Z" fill="currentColor"/>';
const RESTART_ICON = '<path d="M6.2 6.7A8.5 8.5 0 1 1 3.6 12.5" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round"/><path d="M3.5 4V9H8.5" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/>';
const TRAILER_ICON = '<rect x="3" y="5" width="18" height="14" rx="3" fill="none" stroke="currentColor" stroke-width="2.4"/><path d="M10 9.2V14.8L14.6 12Z" fill="currentColor"/>';
const MORE_ICON = '<circle cx="5" cy="12" r="2.2" fill="currentColor"/><circle cx="12" cy="12" r="2.2" fill="currentColor"/><circle cx="19" cy="12" r="2.2" fill="currentColor"/>';
const CHECK_ICON = '<path d="M4.5 12.5L9 17L19.5 6.5" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/>';

function svg(inner: string, cls: string): SVGSVGElement {
  const s = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  s.setAttribute("viewBox", "0 0 24 24");
  s.setAttribute("class", cls);
  s.innerHTML = inner;
  return s;
}

/** LumenButton with an icon and an optional "· 1h 06m left". */
function button(text: string, icon: string, sub: string | null, role: string): HTMLElement {
  return h("div", { class: "lumen-btn with-icon", "data-row": "actions", "data-role": role }, svg(icon, "btn-icon"), h("span", { text }),
    sub ? h("span", { class: "btn-sub", text: `· ${sub}` }) : null);
}

/**
 * Icon only (a 76 px square) until focused / hovered, then [label] slides out to the icon's right
 * (Play from start · ♡ · ⋯; Android LumenButton reveal = true). [label] is also its accessible name.
 */
function revealButton(label: string, icon: string, role: string): HTMLElement {
  return h("div", { class: "lumen-btn reveal", "data-row": "actions", "data-role": role, role: "button", "aria-label": label },
    svg(icon, "btn-icon"), h("span", { class: "btn-label", text: label }));
}

const favLabel = (on: boolean): string => on ? "Favorited" : "Favorite";

/** The title set like the mock's "DUNE / PART TWO": large, letter-spaced, the rest under it. */
export function titleBlock(item: MediaItem, copies: MediaItem[]): HTMLElement {
  let main = item.title, sub: string | null = null;
  if (item.type === "episode") { main = item.seriesTitle ?? item.title; sub = [episodeCode(item), item.title].filter(Boolean).join(" · "); }
  else { const i = item.title.indexOf(": "); if (i > 0) { main = item.title.slice(0, i); sub = item.title.slice(i + 2); } }
  const upper = main.toUpperCase();
  const [size, spacing] = upper.length <= 6 ? [100, 26] : upper.length <= 10 ? [84, 12] : upper.length <= 16 ? [68, 4] : [56, 0];
  // the title's logo (the shown copy's, else another copy's) replaces the name once loaded; the
  // name's box keeps the layout; at most 1.6 lines of the name tall (lines are 0.95 em on Android)
  const wrap = h("div", { class: "det-title" }, titleOrLogo(copies, main,
    h("div", { class: "det-title-main", text: upper, style: `font-size:${size}px;letter-spacing:${spacing}px` }), size * 1.52));
  if (sub) {
    const track = sub.length <= 12 ? 18 : sub.length <= 24 ? 8 : 3;
    wrap.appendChild(h("div", { class: "det-title-sub", text: sub.toUpperCase(), style: `letter-spacing:${track}px` }));
  }
  return wrap;
}

export function meta(item: MediaItem, kinds: MediaItem["kind"][]): HTMLElement {
  const parts = [item.year ? String(item.year) : null, runtime(item.durationMs), item.rating ?? null, scoreText(item.score), item.genres && item.genres.length ? item.genres.slice(0, 2).join(", ") : null]
    .filter((x): x is string => !!x);
  const row = h("div", { class: "det-meta" });
  const marked = kinds.length > 0 && serverMarks();
  // each part with the dot after it (one unit): on a phone the row wraps between units, and a
  // dot left at a line's end is hidden (ui/metaFit.ts)
  parts.forEach((p, i) => {
    row.appendChild(h("span", { class: "mp" }, h("span", { text: p }), i < parts.length - 1 || marked ? h("span", { class: "dot", text: "·" }) : null));
  });
  if (BROWSER_BUILD) keepFitted(row, () => hideLineEndDots(row));
  if (marked) {
    const marks = h("span", { class: "det-servers" });
    kinds.forEach((k) => { const m = serverGlyph(k, "det-server-mark"); m.setAttribute("aria-label", KIND_LABEL[k]); marks.appendChild(m); });
    row.appendChild(marks);
  }
  const chips = chipsOf(item.media).length ? chipsOf(item.media) : item.chips && item.chips.length ? item.chips : item.media && item.media.resolution ? [item.media.resolution] : [];
  if (chips.length) {
    const c = h("span", { class: "det-chips" });
    chips.forEach((t) => c.appendChild(h("span", { class: "chip-t", text: t })));
    row.appendChild(c);
  }
  return row;
}

function watchedOnLine(kinds: MediaItem["kind"][]): HTMLElement {
  const tick = h("span", { class: "det-wtick" });
  tick.innerHTML = '<svg viewBox="0 0 26 26"><path d="M7 13.5L11.4 17.7L19.2 8.8"/></svg>';
  const row = h("div", { class: "det-watched" }, tick);
  if (!serverMarks()) { row.appendChild(h("span", { text: "Watched" })); return row; }
  row.appendChild(h("span", { text: "Watched on" }));
  kinds.forEach((k, i) => {
    if (i > 0) row.appendChild(h("span", { class: "det-wdot", text: "·" }));
    row.appendChild(serverGlyph(k, "det-wmark"));
    row.appendChild(h("span", { text: KIND_LABEL[k] }));
  });
  return row;
}
