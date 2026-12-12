/**
 * The player's OSD (Android player/PlayerOsd.kt at 2× the dp canvas): top + bottom gradients,
 * title block, clock · "ends at", and the dark-glass control panel rising from the bottom edge —
 * scrubber, times, audio / subtitle / sleep chips, transport (−10 · play / pause · +30) and the
 * tech line (server mark · method · video). Only builds and paints: the player screen decides what it shows.
 */
import { serverMarks } from "../serverMarks";
import type { Chapter } from "../chapters";
import type { PlayMethod } from "../api/server";
import { formatClock, type MediaItem } from "../model";
import { h, icon, serverGlyph } from "../ui/dom";
import { BROWSER_BUILD } from "../buildTarget";
import { isMobile } from "../mobile/kit";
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
  check: '<path d="M4.5 12.5L9 17L19.5 6.5" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/>',
  search: '<g fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"><circle cx="10.5" cy="10.5" r="6.5"/><path d="M15.5 15.5L20 20"/></g>',
};

export interface Chip { el: HTMLElement; set(label: string, tag: string | null): void }

export type OsdView = ReturnType<typeof playerOsd>;

export function playerOsd(item: MediaItem, seekBackS: number, seekFwdS: number) {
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
  const back = roundIcon(G.back, String(seekBackS), false, "back");
  const playBtn = roundIcon(G.pause, null, true, "play");
  const fwd = roundIcon(G.fwd, String(seekFwdS), false, "fwd");
  const tech = h("div", { class: "osd-tech" });
  const subtitleLine = item.type === "episode"
    ? [item.season != null && item.episode != null ? `S${item.season} · E${item.episode}` : null, item.title].filter(Boolean).join(" · ")
    : [item.year, item.rating].filter(Boolean).join(" · ");
  const osd = h("div", { class: "osd" },
    h("div", { class: "osd-grad-top" }), h("div", { class: "osd-grad-bottom" }),
    h("div", { class: "osd-title" },
      // no server label: the controls' tech line carries the server mark (Android PlayerOsd)
      h("div", { class: "osd-name", text: item.type === "episode" ? item.seriesTitle ?? item.title : item.title }),
      subtitleLine ? h("div", { class: "osd-sub", text: subtitleLine }) : null),
    h("div", { class: "osd-time" }, clock, ends),
    h("div", { class: "osd-bottom" },
      h("div", { class: "osd-panel" }),
      scrub,
      preview.el,
      h("div", { class: "osd-times" }, tPos, tLeft),
      // TV: Sleep + tech | transport | Audio + Subtitles (Android PlayerOsd); the remote's
      // Left / Right walk them in that order (player.ts ROW). Phones keep one chip row at the
      // bottom (Android PhonePlayer) with the tech line on the right (tablets).
      BROWSER_BUILD && isMobile()
        ? h("div", { class: "osd-controls" },
          h("div", { class: "osd-chips" }, audioChip.el, subsChip.el, sleepChip.el),
          h("div", { class: "osd-transport" }, back, playBtn, fwd),
          h("div", { class: "osd-right" }, tech))
        : h("div", { class: "osd-controls" },
          h("div", { class: "osd-left" }, sleepChip.el, tech),
          h("div", { class: "osd-transport" }, back, playBtn, fwd),
          h("div", { class: "osd-chips osd-chips-r" }, audioChip.el, subsChip.el))));

  let techFor: string | null = null;

  return {
    osd, scrub, preview, notice, cues, audioChip, subsChip, sleepChip, back, playBtn, fwd,

    /** Scrubber, chapters, buffered, times, play / pause. */
    paintTimes(pos: number, dur: number, buffered: number, chapters: Chapter[], paused: boolean): void {
      const f = dur > 0 ? Math.min(1, pos / dur) : 0;
      knobPos.style.transform = `translateX(${(f * 100).toFixed(3)}%)`;
      segs.setChapters(chapters, dur);
      segs.paint(f, Math.max(f, buffered));
      tPos.textContent = formatClock(pos);
      tLeft.textContent = dur > 0 ? "−" + formatClock(Math.max(0, dur - pos)) : "";
      playBtn.classList.toggle("paused", paused);
    },

    /** "21:40  · ends 23:12" ([endsAt] null = duration unknown). */
    paintClock(now: string, endsAt: string | null): void {
      clock.textContent = now;
      ends.textContent = endsAt !== null ? `  · ends ${endsAt}` : "";
    },

    /** "[server mark] Direct Play · 720p H.264": the server only as its mark, the top names it (rebuilt when the method changes). */
    paintTech(method: PlayMethod, stats: string | null = null): void {
      const key = `${method}|${stats ?? ""}`;
      if (techFor === key) return;
      techFor = key;
      while (tech.firstChild) tech.removeChild(tech.firstChild);
      const m = item.media;
      if (serverMarks()) tech.append(serverGlyph(item.kind, "osd-tech-mark")); // one server: no mark
      tech.append(
        h("b", { class: method === "DirectPlay" ? "m-direct" : "m-transcode", text: method === "DirectPlay" ? "Direct Play" : "Transcode" }),
        ...[[m?.resolution, m?.videoCodec].filter(Boolean).join(" ") || null, m?.hdr ?? null].filter((x): x is string => !!x).map((x) => h("span", { text: ` · ${x}` })));
      // Settings → Playback info overlay
      if (stats) tech.append(h("span", { class: "osd-stats", text: stats }));
    },
  };
}

/** Audio / subtitle / sleep chip (`.pc`). */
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

/** Transport button (`.ib` / `.ib.big`); the big one morphs play ↔ pause. */
function roundIcon(glyph: string, num: string | null, big: boolean, slot: string): HTMLElement {
  const el = h("div", { class: `ib${big ? " big" : ""}`, "data-slot": slot });
  if (big) { el.appendChild(icon(G.pause, "ib-glyph ib-pause")); el.appendChild(icon(G.play, "ib-glyph ib-play")); }
  else { el.appendChild(icon(glyph, "ib-glyph")); if (num) el.appendChild(h("span", { class: "ib-num", text: num })); }
  return el;
}
