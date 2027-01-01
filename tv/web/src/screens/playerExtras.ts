/**
 * The player's extras as DOM pieces (styles/player-extras.css; Android PlayerOsd.kt Scrubber +
 * Thumbnail, PlayerOverlays.kt SubtitleSearchPanel / NoticeToast): the chaptered scrubber, the
 * trick-play preview, the "Find subtitles" sheet body, the notice toast and the app-drawn cues.
 * Everything per-frame is a transform / opacity / text change.
 */
import { stageW } from "../ui/stage";
import { chapterLabel, segments, type Chapter } from "../chapters";
import { formatClock } from "../model";
import { langName } from "../prefs";
import { resultKey, resultTags, type OnlineSubtitle } from "../serverSubtitles";
import { cuesAt, plainCue, type Cue } from "../subtitleText";
import type { Frame, Thumbnails } from "../trickplay";
import { h } from "../ui/dom";
import { BROWSER_BUILD } from "../buildTarget";
import { languageChip } from "./playerSearchLanguage";

export const TRACK_X = 96;
export const TRACK_W = 1728;
const GAP = 4; // 2 dp each side of a chapter boundary

/** Segments of the scrubber track (one per chapter, a single one without). */
export function segmentedTrack(track: HTMLElement): { setChapters(c: Chapter[], durationMs: number): void; paint(played: number, buffered: number): void } {
  track.classList.add("segmented");
  let segs: Array<{ x0: number; x1: number; buf: HTMLElement; play: HTMLElement; lb: number; lp: number }> = [];
  let key = "";
  let lastC: Chapter[] | null = null;
  let lastD = NaN;
  function setChapters(c: Chapter[], durationMs: number): void {
    // called on every time update: the same (never mutated) list + duration = nothing to rebuild
    if (c === lastC && durationMs === lastD) return;
    lastC = c;
    lastD = durationMs;
    const parts = segments(c, durationMs);
    const k = parts.map((p) => p.join(",")).join(";");
    if (k === key) return;
    key = k;
    while (track.firstChild) track.removeChild(track.firstChild);
    segs = [];
    parts.forEach(([a, b], i) => {
      const x0 = a * TRACK_W + (i > 0 ? GAP : 0);
      const x1 = b * TRACK_W - (i < parts.length - 1 ? GAP : 0);
      if (x1 <= x0) return;
      const buf = h("b", { class: "seg-buf" });
      const play = h("b", { class: "seg-play" });
      // browser build: in % of the track (mobile mode's scrubber isn't 1728 px wide), gaps in px
      const style = BROWSER_BUILD
        ? `left:calc(${(a * 100).toFixed(3)}% + ${i > 0 ? GAP : 0}px);width:calc(${((b - a) * 100).toFixed(3)}% - ${(i > 0 ? GAP : 0) + (i < parts.length - 1 ? GAP : 0)}px)`
        : `left:${x0.toFixed(1)}px;width:${(x1 - x0).toFixed(1)}px`;
      track.appendChild(h("i", { class: "seg", style }, buf, play));
      segs.push({ x0, x1, buf, play, lb: -1, lp: -1 });
    });
  }
  function paint(played: number, buffered: number): void {
    const px = played * TRACK_W, bx = buffered * TRACK_W;
    for (const s of segs) {
      const w = s.x1 - s.x0;
      const fp = Math.max(0, Math.min(1, (px - s.x0) / w));
      const fb = Math.max(0, Math.min(1, (bx - s.x0) / w));
      if (fp !== s.lp) { s.lp = fp; s.play.style.transform = `translateX(${((fp - 1) * 100).toFixed(3)}%)`; }
      if (fb !== s.lb) { s.lb = fb; s.buf.style.transform = `translateX(${((fb - 1) * 100).toFixed(3)}%)`; }
    }
  }
  return { setChapters, paint };
}

/** Trick-play preview above the knob: picture (when the source has previews), time, chapter. */
export function previewBox(): {
  el: HTMLElement;
  /** [live]: it sits on the knob (no glide of its own), [at] 0..1 along the bar; else it glides to [posMs]. */
  show(posMs: number, durationMs: number, chapters: Chapter[], thumbs: Thumbnails | null, live: boolean, at?: number): void;
  /** The bar moved: the preview with it. */
  place(at: number): void;
  hide(): void;
} {
  const img = h("div", { class: "sp-img" });
  const time = h("div", { class: "sp-time" });
  const chap = h("div", { class: "sp-chap" });
  const el = h("div", { class: "sp-preview" }, h("div", { class: "sp-box" }, img), time, chap);
  let shownUrl = "";
  let lastX = -1;
  let on = false;
  function frame(f: Frame | null): void {
    if (!f) return;
    const key = f.url + (f.tile ? `#${f.tile.col},${f.tile.row}` : "");
    if (key === shownUrl) return;
    shownUrl = key;
    img.style.backgroundImage = `url("${f.url}")`;
    if (f.tile) {
      // one tile of the sprite sheet, scaled to cover the 294×162 box (ContentScale.Crop)
      const t = f.tile;
      const s = Math.max(294 / t.w, 162 / t.h);
      const w = t.w * s, hh = t.h * s;
      img.style.backgroundSize = `${(t.cols * w).toFixed(1)}px auto`;
      img.style.backgroundPosition = `${(-t.col * w + (294 - w) / 2).toFixed(1)}px ${(-t.row * hh + (162 - hh) / 2).toFixed(1)}px`;
    } else {
      img.style.backgroundSize = "cover";
      img.style.backgroundPosition = "center";
    }
  }
  function place(f: number): void {
    // browser build: the canvas may be wider (ui/stage.ts), the track with it
    const trackW = BROWSER_BUILD ? stageW() - 2 * TRACK_X : TRACK_W;
    const x = Math.max(48, Math.min(stageW() - 48 - 300, TRACK_X + trackW * f - 150));
    if (x !== lastX) { lastX = x; el.style.transform = `translate3d(${x.toFixed(1)}px,0,0)`; }
  }
  return {
    el,
    place,
    show(posMs, durationMs, chapters, thumbs, live, at) {
      el.classList.toggle("no-thumbs", !thumbs);
      el.classList.toggle("live", live || !on);
      place(at ?? (durationMs > 0 ? Math.max(0, Math.min(1, posMs / durationMs)) : 0));
      time.textContent = formatClock(posMs);
      chap.textContent = chapterLabel(chapters, posMs) ?? "";
      if (thumbs) {
        thumbs.request(posMs);
        frame(thumbs.nearest(posMs));
      }
      if (!on) { on = true; void el.offsetWidth; el.classList.add("on"); }
    },
    hide() { if (on) { on = false; el.classList.remove("on"); } },
  };
}

/** One-line transient message, top-centre, 2.4 s (NoticeToast). */
export function noticeToast(): { el: HTMLElement; show(text: string): void; destroy(): void } {
  const span = h("span");
  const el = h("div", { class: "p-notice" }, span);
  let t: ReturnType<typeof setTimeout> | undefined;
  return {
    el,
    show(text) {
      span.textContent = text;
      el.classList.add("on");
      if (t) clearTimeout(t);
      t = setTimeout(() => el.classList.remove("on"), 2580);
    },
    destroy() { if (t) clearTimeout(t); },
  };
}

/** Cues drawn by the app (AVPlay can't load a sidecar; the demo has no media). */
export function cueOverlay(): { el: HTMLElement; set(cues: Cue[] | null): void; paint(posMs: number): void; text(t: string[]): void } {
  const el = h("div", { class: "sub-cues" });
  let cues: Cue[] | null = null;
  let shown = "";
  return {
    el,
    set(c) { cues = c; this.paint(-1); },
    paint(posMs) {
      this.text(cues && posMs >= 0 ? cuesAt(cues, posMs).map((c) => plainCue(c.text)) : []);
    },
    /** Show these cues as they are, one block each (browser build: the <video> track's, drawn here). */
    text(lines) {
      const texts = lines.filter((t) => t.trim() !== "");
      const key = texts.join("\u0000");
      if (key === shown) return;
      shown = key;
      while (el.firstChild) el.removeChild(el.firstChild);
      for (const text of texts) el.appendChild(h("div", { class: "cue" }, h("span", { class: "cue-line", text })));
    },
  };
}

// ── Find subtitles (the playing version's server) ─────────────────────────────────────────
export interface SearchState {
  /** "English · German" — the languages searched. */
  languages: string;
  /** Where the results come from ("Plex", "Jellyfin", "Emby"); absent while searching. */
  source?: string;
  loading: boolean;
  results: OnlineSubtitle[];
  error?: string;
  downloadError?: string;
  /** The result being downloaded (resultKey). */
  downloading?: string;
}

/** The sheet's body for [s]; returns the focusable rows: the language control, then the results (or the one action row). */
export function renderSearch(box: HTMLElement, s: SearchState, sheetRow: (label: string) => HTMLElement): { rows: HTMLElement[]; list: HTMLElement | null } {
  while (box.firstChild) box.removeChild(box.firstChild);
  const chip = languageChip(s.languages);
  box.appendChild(h("div", { class: "os-head" }, h("div", { class: "tp-label", text: "FIND SUBTITLES" }), h("div", { class: "os-source", text: s.source ?? "" }), chip));
  if (s.downloadError) box.appendChild(h("div", { class: "os-error", text: s.downloadError }));
  if (s.loading) {
    box.appendChild(h("div", { class: "os-loading" }, h("i", { class: "os-spin" }), h("span", { text: "Searching…" })));
    return { rows: [chip], list: null };
  }
  if (!s.results.length) {
    box.appendChild(h("div", { class: "os-msg", text: s.error ?? "Nothing found." }));
    const r = sheetRow("Search again");
    box.appendChild(r);
    return { rows: [chip, r], list: null };
  }
  const rows = s.results.map((r, i) => {
    const lang = r.language ? langName(r.language) : r.languageCode;
    return h("div", { class: "os-row", "data-row": `os${i}` },
      h("div", { class: "os-l1" }, h("span", { class: "os-lang", text: lang }), h("span", { class: "os-tags", text: `  ${s.downloading === resultKey(r) ? "Downloading…" : resultTags(r)}` })),
      h("div", { class: "os-rel", text: r.release }));
  });
  const list = h("div", { class: "os-list" }, ...rows);
  box.appendChild(h("div", { class: "os-viewport" }, list));
  return { rows: [chip].concat(rows), list };
}

/** Keep [row] of the results visible (5 per view, 92 px rows + 4 px gaps): returns the new first row. */
export function scrollResults(list: HTMLElement, row: number, first: number, visible = 5): number {
  let f = first;
  if (row < f) f = row;
  else if (row >= f + visible) f = row - visible + 1;
  if (f !== first) list.style.transform = `translate3d(0,${-f * 96}px,0)`;
  return f;
}
