/**
 * The player's OSD (Android player/PlayerOsd.kt at 2× the dp canvas): top + bottom gradients,
 * title block, clock · "ends at", and the dark-glass control panel rising from the bottom edge —
 * scrubber, times, audio / subtitle / sleep chips, transport (−10 · play / pause · +30) and the
 * tech line (server mark · method · video). Only builds and paints: the player screen decides what it shows.
 */
import { playPause, showPlaying } from "../ui/playPause";
import { serverMarks } from "../serverMarks";
import type { Chapter } from "../chapters";
import type { PlayMethod } from "../api/server";
import { formatClock, type MediaItem } from "../model";
import { h, icon, serverGlyph } from "../ui/dom";
import { BROWSER_BUILD } from "../buildTarget";
import { isMobile } from "../mobile/kit";
import { BarGlide } from "./barGlide";
import { cueOverlay, noticeToast, previewBox, segmentedTrack } from "./playerExtras";

// glyphs (PlayerIcons.kt, 24-unit paths)
export const G = {
  play: '<path d="M7.5 4.5V19.5L19.5 12Z" fill="currentColor"/>',
  pause: '<rect x="6" y="4.5" width="4" height="15" rx="1.2" fill="currentColor"/><rect x="14" y="4.5" width="4" height="15" rx="1.2" fill="currentColor"/>',
  back: '<path d="M6.34 6.34A8 8 0 1 1 4 12" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/><path d="M4 4.5V9H8.5" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>',
  fwd: '<path d="M17.66 6.34A8 8 0 1 0 20 12" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/><path d="M20 4.5V9H15.5" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>',
  audio: '<g stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><path d="M4 10v4M8 7v10M12 4v16M16 8v8M20 11v2"/></g>',
  subs: '<g fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><rect x="3" y="5" width="18" height="14" rx="3"/><path d="M7 11h4M13 11h4M7 15h7"/></g>',
  moon: '<path d="M12 4A8.5 8.5 0 1 0 20.4 13.6 7 7 0 0 1 12 4Z" fill="currentColor"/>',
  // Watch together: two people
  people: '<g fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><circle cx="9" cy="8.5" r="3.5"/><path d="M2.8 19.5a6.2 6.2 0 0 1 12.4 0"/><path d="M15.6 5.4a3.5 3.5 0 0 1 0 6.2M18 14.2a6.2 6.2 0 0 1 3.2 5.3"/></g>',
  check: '<path d="M4.5 12.5L9 17L19.5 6.5" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/>',
  // fullscreen enter / leave (browser build: the TV / desktop controls row, mobile/player.ts's button)
  fsIn: '<path d="M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/>',
  fsOut: '<path d="M9 4v5H4M20 9h-5V4M15 20v-5h5M4 15h5v5" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/>',
  /** Playback speed: a dial with its needle. */
  speed: '<g fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M5.99 18.01A8.5 8.5 0 1 1 18.01 18.01"/><path d="M12 12L15.5 8.5"/></g>',
  /** Quality: two sliders. */
  quality: '<g fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><path d="M3.5 7.5H11M17 7.5H20.5M3.5 16.5H7M13 16.5H20.5"/><circle cx="14" cy="7.5" r="3"/><circle cx="10" cy="16.5" r="3"/></g>',
  search: '<g fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"><circle cx="10.5" cy="10.5" r="6.5"/><path d="M15.5 15.5L20 20"/></g>',
};

export interface Chip { el: HTMLElement; set(label: string, tag: string | null): void }

export type OsdView = ReturnType<typeof playerOsd>;

export function playerOsd(item: MediaItem, seekBackS: number, seekFwdS: number, barMoved: () => void = () => undefined) {
  const clock = h("span", { class: "osd-clock" });
  const ends = h("span", { class: "osd-ends" });
  const knob = h("b", { class: "scrub-knob" });
  // the knob rides on a full-width layer moved by transform (no layout per tick); the knob's own
  // transform is its focus scale
  const knobPos = h("i", { class: "scrub-knob-pos" }, knob);
  const track = h("div", { class: "scrub-track" });
  const scrub = h("div", { class: "scrub", "data-slot": "scrub" }, track, knobPos);
  // chapters segment the track (one segment until they load); the preview rides above the knob
  const segs = segmentedTrack(track);
  const preview = previewBox();
  const notice = noticeToast();
  const cues = cueOverlay();
  const tPos = h("span", { class: "t-pos" });
  const tLeft = h("span", { class: "t-left" });
  const audioChip = chip(G.audio, "audio");
  const subsChip = chip(G.subs, "subs");
  const sleepChip = chip(G.moon, "sleep");
  const speedChip = chip(G.speed, "speed");
  const qualityChip = chip(G.quality, "quality");
  const togetherChip = chip(G.people, "together");
  togetherChip.el.style.display = "none";
  const back = roundIcon(G.back, String(seekBackS), false, "back");
  const playBtn = roundIcon(G.pause, null, true, "play");
  const fwd = roundIcon(G.fwd, String(seekFwdS), false, "fwd");
  const tech = h("div", { class: "osd-tech" });
  // browser build, TV / desktop layout: a Fullscreen button after Subtitles — a TV's browser
  // (Samsung, LG) has no F key, so the remote needs one in the controls row. Phones: mobile/player.ts.
  // (built in every browser-build player: a window resized across the mobile threshold re-arranges)
  const fsBtn = BROWSER_BUILD ? fullscreenButton() : null;
  // Settings → Playback info: under the title block (Android PlayerOsd), up to two lines
  const stats = h("div", { class: "osd-stats" });
  const subtitleLine = item.type === "episode"
    ? [item.season != null && item.episode != null ? `S${item.season} · E${item.episode}` : null, item.title].filter(Boolean).join(" · ")
    : [item.year, item.rating].filter(Boolean).join(" · ");
  // TV: Sleep + Speed + Quality + tech | transport | Audio + Subtitles (Android PlayerOsd); the remote's
  // Left / Right walk them in that order (player.ts ROW). Phones keep one chip row at the
  // bottom (Android PhonePlayer) with the tech line on the right (tablets): [arrange].
  const controls = h("div", { class: "osd-controls" });
  const osd = h("div", { class: "osd" },
    h("div", { class: "osd-grad-top" }), h("div", { class: "osd-grad-bottom" }),
    h("div", { class: "osd-title" },
      // no server label: the tech line under the clock carries the server mark (Android PlayerOsd)
      h("div", { class: "osd-name", text: item.type === "episode" ? item.seriesTitle ?? item.title : item.title }),
      subtitleLine ? h("div", { class: "osd-sub", text: subtitleLine }) : null,
      stats),
    h("div", { class: "osd-time" }, clock, ends),
    tech,
    h("div", { class: "osd-bottom" },
      h("div", { class: "osd-panel" }),
      scrub,
      preview.el,
      h("div", { class: "osd-times" }, tPos, tLeft),
      controls));
  /** Lay the controls row out for the phone ([mobile]) or the TV / desktop layout. */
  function arrange(mobile: boolean): void {
    while (controls.firstChild) controls.removeChild(controls.firstChild);
    if (mobile) {
      controls.append(
        h("div", { class: "osd-chips" }, audioChip.el, subsChip.el, sleepChip.el, speedChip.el, qualityChip.el, togetherChip.el),
        h("div", { class: "osd-transport" }, back, playBtn, fwd));
    } else {
      controls.append(
        h("div", { class: "osd-left" }, sleepChip.el, speedChip.el, qualityChip.el, togetherChip.el),
        h("div", { class: "osd-transport" }, back, playBtn, fwd),
        h("div", { class: "osd-chips osd-chips-r" }, audioChip.el, subsChip.el, ...(fsBtn ? [fsBtn.el] : [])));
    }
  }
  let arrangedMobile = BROWSER_BUILD && isMobile();
  arrange(arrangedMobile);

  let techFor: string | null = null;

  let barF = 0;
  let barDur = 0;
  let barBuffered = 0;
  const bar = new BarGlide((ms) => {
    barF = barDur > 0 ? Math.max(0, Math.min(1, ms / barDur)) : 0;
    knobPos.style.transform = `translateX(${(barF * 100).toFixed(3)}%)`;
    segs.paint(barF, Math.max(barF, barBuffered));
    barMoved();
  });

  return {
    osd, scrub, preview, notice, cues, audioChip, subsChip, sleepChip, speedChip, qualityChip, togetherChip, back, playBtn, fwd,
    /** The Fullscreen button (browser build, TV / desktop layout; else null). */
    fsBtn: fsBtn ? fsBtn.el : null,
    /** Browser build: the window crossed the mobile threshold (html.m flipped): re-arrange the controls. */
    syncLayout(): void {
      if (!BROWSER_BUILD) return;
      const m = isMobile();
      if (m !== arrangedMobile) { arrangedMobile = m; arrange(m); }
    },
    /** The Fullscreen button's glyph: enter, or leave while the page is fullscreen. */
    paintFullscreen(on: boolean): void { if (fsBtn) fsBtn.set(on); },

    /** The bar's movement after a seek (barGlide.ts). */
    bar,
    /** Where the bar is drawn now (0..1): the preview above it goes along. */
    barAt: () => barF,

    /** A held seek key's glide between label refreshes: only the bar and the knob (Android: the knob every frame). */
    paintBar(pos: number, dur: number): void {
      barDur = dur;
      bar.place(pos, dur, true);
    },

    /**
     * Scrubber, chapters, buffered, times, play / pause. The times show [pos] at once; after a seek
     * the bar glides there. [follow]: a held key moves it; [exact]: a finger does.
     */
    paintTimes(pos: number, dur: number, buffered: number, chapters: Chapter[], paused: boolean, follow = false, exact = false): void {
      segs.setChapters(chapters, dur);
      barDur = dur;
      barBuffered = buffered;
      bar.place(pos, dur, follow, exact);
      tPos.textContent = formatClock(pos);
      tLeft.textContent = dur > 0 ? "−" + formatClock(Math.max(0, dur - pos)) : "";
      showPlaying(playBtn, !paused);
    },

    /** "21:40  · ends 23:12" ([endsAt] null = duration unknown). */
    paintClock(now: string, endsAt: string | null): void {
      clock.textContent = now;
      ends.textContent = endsAt !== null ? `  · ends ${endsAt}` : "";
    },

    /**
     * "[server mark] Direct Play · 720p H.264": the server only as its mark, the top names it
     * (rebuilt when it changes). [video] = what plays (a conversion's target, Android TechLines).
     * The playback-info line sits on its own row under it (Android PlayerOsd).
     */
    paintTech(method: PlayMethod, video: string[], statsLine: string | null = null): void {
      const key = `${method}|${video.join("|")}|${statsLine ?? ""}`;
      if (techFor === key) return;
      techFor = key;
      while (tech.firstChild) tech.removeChild(tech.firstChild);
      if (serverMarks()) tech.append(serverGlyph(item.kind, "osd-tech-mark")); // one server: no mark
      tech.append(
        h("b", { class: method === "Transcode" ? "m-transcode" : "m-direct", text: METHOD_LABEL[method] }),
        ...video.map((x) => h("span", { text: ` · ${x}` })));
      // Settings → Playback info overlay (the title block)
      stats.textContent = statsLine ?? "";
      tech.classList.toggle("has-stats", !!statsLine); // (phones: no room for both)
    },
  };
}

/**
 * What plays over the picture besides the OSD (Android PlayerOverlays): the buffering spinner
 * (after 350 ms), the play / pause pulse when OK toggles with the OSD hidden, the "Reconnecting…"
 * pill and the error card ("Can't play this" · the reason · Back).
 */
export function playerStatus() {
  const spinner = h("div", { class: "p-spinner" }, h("i"));
  const pulseGlyph = h("div", { class: "p-pulse" });
  const pill = h("div", { class: "p-reconnect" }, h("i"), h("span", { text: "Reconnecting…" }));
  const errText = h("div", { class: "pe-text" });
  const errCard = h("div", { class: "p-error" }, h("div", { class: "pe-title", text: "Can't play this" }), errText,
    h("div", { class: "sheet-row focused" }, h("span", { class: "sr-label", text: "Back" })));
  const el = h("div", { class: "p-status" }, spinner, pulseGlyph, pill, errCard);
  return {
    el,
    spinner(on: boolean): void { spinner.classList.toggle("on", on); },
    /** Pulse once: the glyph of what now happens ([playing]: ▶, else ❚❚). */
    pulse(playing: boolean): void {
      while (pulseGlyph.firstChild) pulseGlyph.removeChild(pulseGlyph.firstChild);
      pulseGlyph.appendChild(icon(playing ? G.play : G.pause, "pp-glyph"));
      pulseGlyph.classList.remove("go");
      void pulseGlyph.offsetWidth; // restart the animation
      pulseGlyph.classList.add("go");
    },
    reconnecting(on: boolean): void { pill.classList.toggle("on", on); },
    /** The error card ([text] null / "": none). */
    error(text: string | null): void {
      if (text) errText.textContent = text;
      errCard.classList.toggle("on", !!text);
    },
    errorShown(): boolean { return errCard.classList.contains("on"); },
  };
}

/** The tech line's method (Android PlayMethod.label; Direct Play / Stream green, Transcode amber). */
export const METHOD_LABEL: Record<PlayMethod, string> = { DirectPlay: "Direct Play", DirectStream: "Direct Stream", Transcode: "Transcode" };

/** Android MediaLabels.resolution: "4K", "1080p", "720p", "SD". */
export function resolutionLabel(height: number | undefined): string {
  const x = height ?? 0;
  return x >= 1600 ? "4K" : x >= 800 ? "1080p" : x >= 600 ? "720p" : x > 0 ? "SD" : "";
}

/** Audio / subtitle / sleep / speed chip (`.pc`). */
function chip(glyph: string, slot: string): Chip {
  const label = h("span", { class: "pc-label" });
  const tag = h("span", { class: "pc-tag" });
  tag.style.display = "none";
  const el = h("div", { class: "pchip", "data-slot": slot }, icon(glyph, "pc-glyph"), label, tag);
  return {
    el,
    set(l, t) {
      if (label.textContent !== l) label.textContent = l;
      if (tag.textContent !== (t ?? "")) { tag.textContent = t ?? ""; tag.style.display = t ? "" : "none"; }
    },
  };
}

/** The Fullscreen button: an icon-only chip (`.pchip.pc-icon`) that swaps enter ↔ leave. */
function fullscreenButton(): { el: HTMLElement; set(on: boolean): void } {
  const enter = icon(G.fsIn, "pc-glyph pc-fs-in");
  const leave = icon(G.fsOut, "pc-glyph pc-fs-out");
  const el = h("div", { class: "pchip pc-icon", "data-slot": "fs", role: "button", "aria-label": "Fullscreen" }, enter, leave);
  let shown: boolean | null = null;
  const set = (on: boolean) => {
    if (shown === on) return;
    shown = on;
    el.classList.toggle("fs-on", on);
    el.setAttribute("aria-label", on ? "Exit fullscreen" : "Fullscreen");
  };
  set(false);
  return { el, set };
}

/**
 * Transport button (`.ib` / `.ib.big`); the big one morphs play ↔ pause. [slot] = its `data-slot`,
 * or the attributes to set (the YouTube trailer view's own `data-yc`, role and label).
 */
export function roundIcon(glyph: string, num: string | null, big: boolean, slot: string | Record<string, string>): HTMLElement {
  const el = h("div", { class: `ib${big ? " big" : ""}`, ...(typeof slot === "string" ? { "data-slot": slot } : slot) });
  if (big) playPause(G.play, G.pause, true, "ib-glyph", el);
  else { el.appendChild(icon(glyph, "ib-glyph")); if (num) el.appendChild(h("span", { class: "ib-num", text: num })); }
  return el;
}
