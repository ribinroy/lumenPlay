/**
 * The player's picker panels (Android PlayerOverlays.kt): Audio | Subtitles side by side (with
 * "Search online…" → the playing version's server's results), and the sleep timer. Their own focus (columns ×
 * rows), opened over the OSD, sliding in and out. (ui/optionSheet.ts is a different, centred
 * sheet: these keep Android's player look.)
 */
import { QUALITY_NOTE, QUALITY_TITLE, type QualityRow } from "../playerQuality";
import { STILL_CONTINUE, STILL_STOP, STILL_TITLE } from "../stillWatching";
import { SPEEDS, speedRowLabel } from "../playbackSpeed";
import type { App } from "../app";
import { audioCodecName } from "../audioTracks";
import type { Track } from "../engine";
import type { MediaItem, ServerKind } from "../model";
import { resultKey, searchSubtitles, searchVia, type OnlineSubtitle, type SubtitleSearchResult } from "../serverSubtitles";
import type { Action } from "../platform";
import { getLangs, langName, P } from "../prefs";
import { searchLanguages, type SearchLanguages } from "../searchLanguages";
import type { Settings } from "../store";
import { h, icon } from "../ui/dom";
import { demoSearch, demoSrt } from "../demoPlayer";
import { renderSearch, scrollResults, type SearchState } from "./playerExtras";
import { G } from "./playerOsd";
import type { TogetherRow } from "./playerTogether";
import { keepInView, languageSheet } from "./playerSearchLanguage";
import { timingControl, timingSheetRow, type TimingControl, type TimingHost } from "./playerTiming";

export type SleepOption = "off" | "end" | 30 | 60 | 90;
export const SLEEP: SleepOption[] = ["off", "end", 30, 60, 90];

export interface PanelHost {
  app: App;
  item: MediaItem;
  prefs: Settings;
  /** Where the panels go (above the OSD). */
  overlay: HTMLElement;
  audioTracks(): Track[];
  selectAudio(id: string): void;
  /** The pipeline's subtitle tracks and the downloaded ones. */
  textTracks(): Track[];
  selectText(id: string | null): void;
  /** Subtitles → Timing. */
  timing: TimingHost;
  durationMs(): number;
  /** The player is gone (late downloads are dropped). */
  gone(): boolean;
  sleep(): SleepOption;
  setSleep(o: SleepOption): void;
  speed(): number;
  setSpeed(s: number): void;
  quality: { rows(): QualityRow[]; selected(): number; state(): string; choose(i: number): void };
  /** A panel took the focus (the OSD's slot loses it, the OSD stays up). */
  opened(): void;
  /** The last panel closed (the OSD comes back with its focus). */
  closed(): void;
  /** The demo's "download": subtitle [text] for result [r] added to this title and selected (no server). */
  demoAdded(r: OnlineSubtitle, text: string): void;
  /**
   * The subtitle search of the server that owns the playing version (null: it has none) and its
   * kind ("Jellyfin" on the sheet: serverSubtitles.searchVia).
   */
  serverSearch: ((languages: string[]) => Promise<OnlineSubtitle[]>) | null;
  serverKind: ServerKind;
  /** Have the server download [r] (a server result): resolves once the new stream is added and selected. */
  serverDownload(r: OnlineSubtitle): Promise<void>;
}

/** [pick] returning true keeps the panel open (it opened another). [list] scrolls (search results). */
interface Panel {
  el: HTMLElement; cols: Array<{ rows: HTMLElement[]; pick: (i: number) => boolean | void; selected?: number }>; col: number; row: number;
  onBack?: () => void; list?: HTMLElement | null; first?: number;
  /** Subtitles → Timing: it has its own keys and pointer. */
  timing?: TimingControl;
}

export interface PlayerPanels {
  isOpen(): boolean;
  openTracks(col: 0 | 1): void;
  openSleep(): void;
  /** Watch together: start / join / who's here / leave (playerTogether.ts); [again]: only repaint an open one. */
  openTogether(rows: TogetherRow[], again?: boolean): void;
  openSpeed(): void;
  openQuality(): void;
  /**
   * The resume prompt (Settings → Resume = Ask; Android ResumePrompt): [resumeLabel] ("Resume from
   * 37:57") or "Start from the beginning"; Back leaves the player.
   */
  openResume(title: string, resumeLabel: string, answer: (resume: boolean) => void, leave: () => void): void;
  /** "Still watching?" ([next]: the episode Continue starts); Stop and Back leave the player. */
  openStill(next: string, go: () => void, leave: () => void): void;
  action(a: Action, repeat?: boolean): void;
  /** Magic Remote over a row: focus it. */
  pointerMove(t: Element | null): void;
  pointerClick(t: Element): void;
  destroy(): void;
}

export function sheetRow(label: string, tag: string | null, selected: boolean | null): HTMLElement {
  const r = h("div", { class: "sheet-row" });
  if (selected !== null) r.appendChild(h("span", { class: `sr-check${selected ? " on" : ""}` }, icon(G.check, "sr-check-glyph")));
  r.appendChild(h("span", { class: "sr-label", text: label }));
  if (tag) r.appendChild(h("span", { class: "sr-tag", text: `  ${tag}` }));
  return r;
}

export function playerPanels(host: PanelHost): PlayerPanels {
  const { app, item, prefs } = host;
  let panel: Panel | null = null;

  function openTracks(col: 0 | 1, at?: "search" | "timing"): void {
    const audio = host.audioTracks();
    const text = host.textTracks();
    const audioRows: Array<[string, string | null, boolean]> = audio.length
      ? audio.map((t) => [t.label, t.tag ?? null, t.selected] as [string, string | null, boolean])
      : item.media?.audioLabel ? [[item.media.audioLabel, item.media.audioCodec ? audioCodecName(item.media.audioCodec) : null, true]] : [];
    const textSel = text.filter((t) => t.selected)[0];
    const subRows: Array<[string, string | null, boolean]> = [["Off", null, !textSel] as [string, string | null, boolean]]
      .concat(text.map((t) => [t.label, t.tag ?? null, t.selected] as [string, string | null, boolean]));
    const column = (title: string, rows: Array<[string, string | null, boolean]>, pick: (i: number) => void) => {
      const els = rows.map((r) => sheetRow(r[0], r[1], r[2]));
      const c = h("div", { class: "tp-col" }, h("div", { class: "tp-label", text: title }), ...(els.length ? els : [h("div", { class: "tp-none", text: "None in this file" })]));
      return { c, rows: els, pick };
    };
    const a = column("AUDIO", audioRows, (i) => { if (audio[i]) host.selectAudio(audio[i].id); });
    const s = column("SUBTITLES", subRows, (i) => {
      if (s.rows[i] === searchRow) { openSearch(); return true; } // "Search online…"
      if (s.rows[i] === timingRow) { openTiming(); return true; }
      host.selectText(i === 0 ? null : text[i - 1].id);
      return false;
    });
    // "Search online… Plex / Jellyfin / Emby" after the tracks: the playing version's server
    const searchRow = h("div", { class: "sheet-row", "data-row": "os-search" },
      h("span", { class: "sr-glyph" }, icon(G.search, "sr-search-glyph")),
      h("span", { class: "sr-label", text: "Search online…" }),
      h("span", { class: "sr-tag", text: `  ${searchVia(host.serverKind)}` }));
    // "Timing +0.5 s" before it, with a subtitle on (disabled with the reason when it can't be shifted)
    const timingRow = timingSheetRow(host.timing);
    if (timingRow) { s.c.appendChild(timingRow); s.rows.push(timingRow); }
    s.c.appendChild(searchRow);
    s.rows.push(searchRow);
    const none = s.c.querySelector(".tp-none");
    if (none && none.parentNode) none.parentNode.removeChild(none);
    const box = h("div", { class: "track-panel" }, a.c, h("div", { class: "tp-divider" }), s.c);
    const start = col === 0 && a.rows.length && !at ? 0 : 1;
    // each column's selected row: where its focus lands (opening it, Left / Right: Android's selectedRow)
    const audioSel = Math.max(0, audioRows.findIndex((r) => r[2]));
    const subSel = Math.max(0, subRows.findIndex((r) => r[2]));
    openPanel(box, [{ rows: a.rows, pick: a.pick, selected: audioSel }, { rows: s.rows, pick: s.pick, selected: subSel }], start,
      at === "search" ? s.rows.length - 1 : at === "timing" && timingRow ? s.rows.indexOf(timingRow) : start === 0 ? audioSel : subSel);
  }

  // ── Subtitles → "Search online…" (the playing version's server) ──────────────────────────
  let search: SearchState | null = null;
  let searchSeq = 0;
  /** The language picked on the search sheet: this title's searches only (null: Settings' languages). */
  let chosenLang: string | null = null;
  /** The user is on the language control (not just there while searching): results don't take the focus. */
  let onLang = false;
  /** The language list is up in the search sheet's place. */
  let langOpen = false;

  function searchLangs(): SearchLanguages {
    return searchLanguages(getLangs(prefs, P.SUB_LANGUAGES), host.audioTracks().map((t) => t.lang), host.textTracks().map((t) => t.lang), navigator.language, chosenLang);
  }

  /** The current panel slides away (another takes its place). */
  function dropPanel(): void {
    if (!panel) return;
    const old = panel.el;
    if (panel.timing) panel.timing.destroy();
    old.classList.remove("in");
    setTimeout(() => old.parentNode && old.parentNode.removeChild(old), 180);
    panel = null;
  }

  // ── Subtitles → "Timing" (playerTiming.ts) ─────────────────────────────────────────────────
  function openTiming(): void {
    if (host.timing.blocked() !== null) return; // disabled: the row says why
    dropPanel();
    const t = timingControl(host.timing);
    openPanel(t.el, [{ rows: [], pick: () => true }], 0, 0);
    const p = panel as Panel | null;
    if (p) { p.timing = t; p.el.querySelector(".pp-scrim")!.className = "pp-clear"; p.onBack = () => openTracks(1, "timing"); }
  }

  function openSearch(): void {
    const langs = searchLangs().searched;
    search = { languages: langs.map(langName).join(" · "), loading: true, results: [] };
    onLang = false;
    showSearch();
    runSearch(langs);
  }

  function showSearch(): void {
    langOpen = false;
    // the track sheet slides away, the search sheet takes its place
    dropPanel();
    const box = h("div", { class: "os-panel" });
    openPanel(box, [{ rows: [], pick: (i) => searchPick(i) }], 0, 0);
    const opened = panel as Panel | null;
    if (opened) opened.onBack = closeSearch;
    paintSearch();
  }

  /** The search sheet's language control: the list; a pick searches again at once, Back returns to the search. */
  function openLanguages(): void {
    const langs = searchLangs();
    dropPanel();
    langOpen = true;
    const s = languageSheet(langs, sheetRow);
    openPanel(s.box, [{ rows: s.rows, pick: (i) => { chosenLang = i > 0 ? langs.choices[i - 1] : null; openSearch(); return true; } }], 0, langs.selectedRow);
    const opened = panel as Panel | null;
    if (opened) opened.onBack = () => { onLang = true; showSearch(); };
    keepInView(s.list, s.rows[langs.selectedRow]);
  }

  function runSearch(langs: string[]): void {
    const seq = ++searchSeq;
    const done = (found: SubtitleSearchResult | null, e?: unknown) => {
      if (seq !== searchSeq || !search) return;
      if (found) search = { ...search, loading: false, source: found.label, results: found.results, error: found.results.length ? undefined : `Nothing found for this title in ${search.languages}.` };
      // nothing found (Jellyfin / Emby: a hint about the plugin), no permission, a failure: what the server said
      else search = { ...search, loading: false, source: searchVia(host.serverKind), error: e instanceof Error ? e.message : "Couldn't search for subtitles." };
      paintSearch();
    };
    if (app.demo) { setTimeout(() => done({ label: searchVia(host.serverKind), results: demoSearch(item, langs) }), 700); return; }
    const server = host.serverSearch;
    if (!server) { done(null, new Error("This server can't search for subtitles.")); return; }
    searchSubtitles(host.serverKind, server, langs).then((r) => done(r), (e) => done(null, e));
  }

  function paintSearch(): void {
    if (!panel || !search || langOpen) return;
    const box = panel.el.querySelector(".os-panel") as HTMLElement | null;
    if (!box) return;
    const r = renderSearch(box, search, (label) => sheetRow(label, null, null));
    panel.cols[0].rows = r.rows;
    panel.list = r.list;
    panel.first = 0;
    // row 0 = the language control: focused while there is nothing else, or when the user went there
    panel.row = onLang || r.rows.length === 1 ? 0 : Math.max(1, Math.min(panel.row, r.rows.length - 1));
    paintPanel();
  }

  function searchPick(i: number): boolean {
    const s = search;
    if (!s) return true;
    if (i === 0) { if (s.downloading === undefined) openLanguages(); return true; }
    if (s.loading) return true;
    if (!s.results.length) { search = { ...s, loading: true, error: undefined }; paintSearch(); runSearch(searchLangs().searched); return true; }
    const r = s.results[i - 1];
    if (r && s.downloading === undefined) download(r);
    return true;
  }

  /** Download [r] to the server (an external stream of the title from then on) and switch to it. */
  function download(r: OnlineSubtitle): void {
    if (!search) return;
    search = { ...search, downloading: resultKey(r), downloadError: undefined };
    paintSearch();
    const seq = searchSeq;
    const got = (text: string) => {
      if (seq !== searchSeq || host.gone()) return;
      search = null;
      searchSeq++;
      closePanel();
      host.demoAdded(r, text);
    };
    const failed = (e: unknown) => {
      if (seq !== searchSeq || !search) return;
      search = { ...search, downloading: undefined, downloadError: e instanceof Error ? e.message : "Download failed." };
      paintSearch();
    };
    if (app.demo) { setTimeout(() => got(demoSrt(host.durationMs())), 600); return; }
    host.serverDownload(r).then(() => {
      if (seq !== searchSeq || host.gone()) return;
      search = null;
      searchSeq++;
      closePanel();
    }, failed);
  }

  /** Back from the search: to the track sheet, on "Search online…". */
  function closeSearch(): void {
    search = null;
    searchSeq++;
    dropPanel();
    openTracks(1, "search");
  }

  function openSleep(): void {
    const sleep = host.sleep();
    const labels = SLEEP.map((o) => (o === "off" ? "Off" : o === "end" ? (item.type === "episode" ? "End of this episode" : "End of this movie") : `${o} minutes`));
    const rows = labels.map((l, i) => sheetRow(l, null, SLEEP[i] === sleep));
    const box = h("div", { class: "sleep-panel" }, h("div", { class: "tp-label", text: "SLEEP TIMER" }), ...rows);
    openPanel(box, [{ rows, pick: (i) => { host.setSleep(SLEEP[i]); } }], 0, Math.max(0, SLEEP.indexOf(sleep)));
  }

  // Watch together: people are plain rows (no focus), the actions under them
  let together: HTMLElement | null = null;
  function openTogether(rows: TogetherRow[], again = false): void {
    if (again && !(panel && together && panel.el.contains(together))) return;
    const els = rows.map((r) => sheetRow(r.label, r.tag ?? null, null));
    rows.forEach((r, i) => { if (r.info) els[i].classList.add("wt-person"); });
    const people = rows.filter((r) => r.info).length;
    const acts = rows.filter((r) => !r.info);
    const actEls = els.filter((_, i) => !rows[i].info);
    const box = h("div", { class: "sleep-panel wt-panel" }, h("div", { class: "tp-label", text: people ? `WATCHING TOGETHER · ${people}` : "WATCH TOGETHER" }),
      ...els, ...(people ? [] : [h("div", { class: "wt-hint", text: "Play, pause and seek for everyone in the group. Others join from LumenPlay or a Jellyfin app." })]));
    const cols = [{ rows: actEls, pick: (i: number) => { const p = acts[i] && acts[i].pick; if (p) p(); } }];
    if (again && panel) {
      panel.el.replaceChild(box, together as HTMLElement);
      together = box;
      panel.cols = cols;
      panel.row = Math.min(panel.row, Math.max(0, actEls.length - 1));
      paintPanel();
      return;
    }
    together = box;
    openPanel(box, cols, 0, 0);
  }
  /** OSD → Speed: the sleep timer's sheet with the speeds (Android SleepPanel). */
  function openSpeed(): void {
    const rows = SPEEDS.map((s) => sheetRow(speedRowLabel(s), null, s === host.speed()));
    const box = h("div", { class: "sleep-panel" }, h("div", { class: "tp-label", text: "PLAYBACK SPEED" }), ...rows);
    openPanel(box, [{ rows, pick: (i) => { host.setSpeed(SPEEDS[i]); } }], 0, Math.max(0, SPEEDS.indexOf(host.speed())));
  }

  /** OSD → Quality: what plays now, the file and the steps below it, and how long a pick counts. */
  function openQuality(): void {
    const q = host.quality;
    const at = q.selected();
    const rows = q.rows().map((r, i) => sheetRow(r.label, r.tag, i === at));
    const box = h("div", { class: "sleep-panel" }, h("div", { class: "tp-label", text: QUALITY_TITLE.toUpperCase() }), ...rows,
      h("div", { class: "wt-hint" }, h("div", { text: `Now: ${q.state()}` }), h("div", { text: QUALITY_NOTE })));
    openPanel(box, [{ rows, pick: (i) => { q.choose(i); } }], 0, at);
  }

  function openResume(title: string, resumeLabel: string, answer: (resume: boolean) => void, leave: () => void): void {
    openPrompt(title, "You were part-way through", [resumeLabel, "Start from the beginning"], (i) => { answer(i === 0); }, leave);
  }

  /** A question in the middle, the first answer focused; Back = [leave]. */
  function openPrompt(title: string, sub: string, answers: string[], pick: (i: number) => boolean | void, leave: () => void): void {
    const rows = answers.map((a) => sheetRow(a, null, null));
    const box = h("div", { class: "resume-panel" },
      h("div", { class: "rp-title", text: title }), h("div", { class: "rp-sub", text: sub }), ...rows);
    openPanel(box, [{ rows, pick }], 0, 0);
    const p = panel as Panel | null;
    if (p) p.onBack = () => { dropPanel(); leave(); };
  }

  function openPanel(box: HTMLElement, cols: Panel["cols"], col: number, row: number): void {
    const layer = h("div", { class: "pp-layer" }, h("div", { class: "pp-scrim" }), box);
    host.overlay.appendChild(layer);
    void layer.offsetWidth;
    layer.classList.add("in");
    panel = { el: layer, cols, col, row };
    host.opened(); // the panel has focus now
    paintPanel();
  }
  function paintPanel(): void {
    if (!panel) return;
    panel.cols.forEach((c, ci) => c.rows.forEach((r, ri) => r.classList.toggle("focused", ci === panel!.col && ri === panel!.row)));
    // a long track list: the column scrolls to keep the focused row in view (as Android's)
    const cur = panel.cols[panel.col].rows[panel.row], box = cur && (cur.closest(".tp-col") as HTMLElement | null);
    if (cur && box) {
      const a = box.getBoundingClientRect(), b = cur.getBoundingClientRect();
      const k = a.height > 0 && box.offsetHeight > 0 ? a.height / box.offsetHeight : 1; // the stage is scaled
      if (b.top < a.top) box.scrollTop -= (a.top - b.top) / k;
      else if (b.bottom > a.bottom) box.scrollTop += (b.bottom - a.bottom) / k;
    }
    if (panel.list) panel.first = scrollResults(panel.list, Math.max(0, panel.row - 1), panel.first ?? 0); // (row 0: the language control)
  }
  function closePanel(): void {
    if (!panel) return;
    dropPanel();
    host.closed();
  }
  function action(a: Action, repeat = false): void {
    const p = panel;
    if (!p) return;
    if (p.timing) {
      const r = p.timing.action(a, repeat);
      if (r === "done") closePanel();
      else if (r === "back") { dropPanel(); p.onBack!(); }
      return;
    }
    const rows = p.cols[p.col].rows;
    if (a === "up") p.row = Math.max(0, p.row - 1);
    else if (a === "down") p.row = Math.min(rows.length - 1, p.row + 1);
    else if ((a === "left" || a === "right") && p.cols.length > 1) {
      const nc = a === "left" ? 0 : 1;
      // to the other column's selected row (Android), not the same row number
      if (nc !== p.col && p.cols[nc].rows.length) { p.col = nc; p.row = Math.min(p.cols[nc].selected ?? p.row, p.cols[nc].rows.length - 1); }
    } else if (a === "ok") {
      if (search && p.onBack) { p.cols[0].pick(p.row); return; } // the search sheet decides itself
      if (rows.length && p.cols[p.col].pick(p.row) === true) return;
      closePanel();
      return;
    } else if (a === "back") { if (p.onBack) p.onBack(); else closePanel(); return; }
    if (langOpen) { const r = rows[p.row]; if (r.parentElement) keepInView(r.parentElement, r); } else if (a === "up" || a === "down") onLang = a === "up" && p.row === 0;
    paintPanel();
  }

  function hit(t: Element | null): [number, number] | null {
    if (!panel || !t) return null;
    for (let ci = 0; ci < panel.cols.length; ci++) {
      const rows = panel.cols[ci].rows;
      for (let ri = 0; ri < rows.length; ri++) if (rows[ri].contains(t)) return [ci, ri];
    }
    return null;
  }

  return {
    isOpen: () => panel !== null,
    openTracks: (col) => openTracks(col),
    openSleep,
    openTogether,
    openSpeed,
    openQuality,
    openResume,
    openStill(next, go, leave) {
      if (panel) dropPanel(); // (a sheet left open over the episodes)
      openPrompt(STILL_TITLE, next, [STILL_CONTINUE, STILL_STOP], (i) => { dropPanel(); if (i === 0) go(); else leave(); return true; }, leave);
    },
    action,
    pointerMove(t) {
      if (panel && panel.timing) { panel.timing.hover(t); return; }
      const at = hit(t);
      if (panel && at) { panel.col = at[0]; panel.row = at[1]; if (search && !langOpen) onLang = at[1] === 0; paintPanel(); }
    },
    pointerClick(t) {
      if (panel && panel.timing) { if (!panel.timing.click(t)) closePanel(); return; }
      const at = hit(t);
      if (panel && at) { panel.col = at[0]; panel.row = at[1]; action("ok"); } else if (t.closest(".pp-scrim")) action("back");
    },
    destroy() { searchSeq++; if (panel && panel.timing) panel.timing.destroy(); },
  };
}
