/**
 * Browser build only (Details opens it behind BROWSER_BUILD, so the TV packages drop it; YouTube
 * embeds often fail inside packaged webOS / Tizen apps): a title's YouTube trailers when its
 * server has no local one (src/youtubeTrailer.ts picks and orders them from Jellyfin / Emby
 * RemoteTrailers). Styles: styles/youtube-trailer.css.
 *
 * The video is YouTube's own embedded player, driven through the official IFrame Player API
 * (src/youtubeApi.ts, loaded the first time this view opens) with YouTube's controls off
 * (`controls=0`) and ours instead — the movie player's look (glass panel, scrubber with played +
 * buffered, times, −10 · play / pause · +10, a "YouTube" chip that opens the video there).
 * YouTube's API Services policies come first, so the layout keeps the player's rectangle free:
 * nothing of ours is ever drawn over it (no OSD, gradient, spinner or shelf in front of it) and
 * its own clicks, links and attribution stay as YouTube shows them. Header (Back, title, clock)
 * above the video, our panel and the trailer shelf below; the video box (16:9, never under
 * 200 × 200 px on screen) shrinks to make room when the shelf opens. Because the controls no
 * longer cover the picture they stay up (no auto-hide).
 *
 * Remote / keyboard: the focus starts on play / pause. OK = that control; ←/→ walk the controls
 * row, or seek ±10 s on the scrubber (↑ from the row); ↓ from the row opens the shelf (several
 * trailers): ←/→ / OK pick one ("PLAYING" marks the current), ↑ / Back / [SHELF_IDLE_MS] idle
 * close it; Back otherwise closes the view (so do the browser's Back and the "‹ Back" pill).
 * Space / K, J / L, M (platform.ts playerKeyAction) work anywhere. Mouse / touch: every control is
 * clickable, a click on the scrubber seeks there; clicks on the picture are YouTube's own.
 *
 * A trailer that ends plays the next one in the list. An error (e.g. 101 / 150: the owner
 * doesn't allow embedding) replaces the player with our "Can't play this" card — "Watch on
 * YouTube" opens it in a new tab, the shelf offers the others. No progress reports, no resume,
 * no theme music (playsVideo).
 */
import type { App, PointerAt, Screen } from "../app";
import type { MediaItem } from "../model";
import { formatClock } from "../model";
import { navChime } from "../navSound";
import type { Action } from "../platform";
import { formatTime, getStr, P } from "../prefs";
import { isMobile } from "../mobile/kit";
import { h, icon, revealArt } from "../ui/dom";
import { stageH, stageW } from "../ui/stage";
import { G } from "./playerOsd";
import { segmentedTrack } from "./playerExtras";
import { loadYouTubeApi, YT_STATE, type YTPlayer } from "../youtubeApi";
import { youTubeThumb, type YouTubeTrailer } from "../youtubeTrailer";

/** The open shelf closes after this long without a key / the pointer on it. */
export const SHELF_IDLE_MS = 8000;
/** ←/→ on the scrubber, −10 / +10. */
export const SEEK_S = 10;
/** How often the times / bar follow the player. */
const POLL_MS = 250;
/** The embedded player's smallest on-screen size (YouTube: a viewport of at least 200 × 200 px). */
const MIN_PX = 200;

const CARD_W = 256;
const CARD_H = 144;
const PITCH = CARD_W + 24;
const VISIBLE = Math.floor((1824 - 96 + 24) / PITCH);

// stage geometry (1920 × 1080 canvas px; the canvas may be wider / taller in a browser window)
const HEAD = 128;
const GAP = 24;
const PANEL_H = 196;
const HINT_H = 48;
const SHELF_H = 212;
const FOOT = 24;
/** Desktop: playing this long without input, the header and controls fade and the video fills the width. */
export const FULL_AFTER_MS = 3500;
/** In that full view a band this tall stays ours under the video: the pointer there brings the controls back. */
const WAKE_BAND = 40;
// mobile mode (real px)
const M_GAP = 12;
const M_PANEL_H = 150;
const M_SHELF_H = 156;

const CHEVRON = '<path d="M6 9.5L12 15.5L18 9.5" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>';
const STACK = '<g fill="none" stroke="currentColor" stroke-width="2.2" stroke-linejoin="round"><rect x="3" y="8" width="14" height="11" rx="2.2"/><path d="M7 5H19.5A1.5 1.5 0 0 1 21 6.5V15"/></g>';
const EXTERNAL = '<g fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M14 4h6v6M20 4l-9 9"/><path d="M18 14v4.5A1.5 1.5 0 0 1 16.5 20h-11A1.5 1.5 0 0 1 4 18.5v-11A1.5 1.5 0 0 1 5.5 6H10"/></g>';

/** The page on youtube.com of [id] (the error card / the "YouTube" chip). */
export function youTubeWatchUrl(id: string): string { return `https://www.youtube.com/watch?v=${encodeURIComponent(id)}`; }

/** Our words for a player error code (YouTube IFrame API onError). */
export function youTubeErrorText(code: number | null): string {
  if (code === 101 || code === 150) return "Its owner doesn't allow this video to play outside YouTube.";
  if (code === 100) return "This video isn't on YouTube any more, or it's private.";
  if (code === 2) return "This isn't a valid YouTube video.";
  if (code === -1) return "Couldn't reach YouTube. Check the connection and try again.";
  return "YouTube couldn't play this video here.";
}

type Slot = "scrub" | "rw" | "play" | "ff" | "yt";
const ROW: Slot[] = ["rw", "play", "ff", "yt"];

export function youtubeTrailerScreen(app: App, title: MediaItem, trailers: YouTubeTrailer[]): Screen {
  const list = trailers.slice();
  const many = list.length > 1;
  const prefs = app.store.settings();
  let playing = 0;
  let index = 0;
  let first = 0;
  let open = false;
  /** Desktop: the controls are hidden and the video fills the canvas (never over our UI: they're gone). */
  let full = false;
  let fullTimer: ReturnType<typeof setTimeout> | null = null;
  let slot: Slot = "play";
  let inShelf = false;
  let idle: ReturnType<typeof setTimeout> | null = null;
  let gone = false;
  let player: YTPlayer | null = null;
  let ready = false;
  let state: number = YT_STATE.UNSTARTED;
  /** The current trailer's error (null = none; -1 = the API didn't load). */
  let failed: number | null = null;

  const name = title.type === "episode" && title.seriesTitle ? title.seriesTitle : title.title;

  // ── header: kicker + title (after the Back pill), the clock on the right ──
  const kicker = h("span", { class: "yt-kicker" });
  const clock = h("span", { class: "yt-clock" });
  const head = h("div", { class: "yt-head" }, h("div", { class: "yt-titles" }, kicker, h("b", { class: "yt-title", text: name })), clock);

  // ── the video box: YouTube's player (the API swaps [host] for its iframe), or our error card ──
  const host = h("div", { class: "yt-host" });
  const failText = h("div", { class: "pe-text" });
  const failWatch = h("div", { class: "yt-fail-btn", "data-yc": "yt", role: "button" }, icon(EXTERNAL, "pc-glyph"), h("span", { text: "Watch on YouTube" }));
  const failOthers = many ? h("div", { class: "yt-fail-btn", "data-yc": "shelf", role: "button" }, icon(STACK, "pc-glyph"), h("span", { text: "Other trailers" })) : null;
  const failCard = h("div", { class: "yt-fail" }, h("div", { class: "pe-title", text: "Can't play this" }), failText, h("div", { class: "yt-fail-row" }, failWatch, failOthers));
  const video = h("div", { class: "yt-video" }, host, failCard);

  // ── our controls, below the video ──
  const segTrack = h("div", { class: "scrub-track" });
  const segs = segmentedTrack(segTrack);
  segs.setChapters([], 0);
  const knob = h("b", { class: "scrub-knob" });
  const knobPos = h("i", { class: "scrub-knob-pos" }, knob);
  const scrub = h("div", { class: "yc-scrub", "data-yc": "scrub" }, segTrack, knobPos);
  const tPos = h("span", { class: "t-pos" });
  const tLeft = h("span", { class: "t-left" });
  const buffering = h("span", { class: "yc-buf" }, h("i"), h("span", { text: "Loading" }));
  const btn = (glyph: string, num: string | null, big: boolean, s: Slot, label: string): HTMLElement => {
    const e = h("div", { class: `ib${big ? " big" : ""}`, "data-yc": s, role: "button", "aria-label": label });
    if (big) { e.appendChild(icon(G.pause, "ib-glyph ib-pause")); e.appendChild(icon(G.play, "ib-glyph ib-play")); }
    else { e.appendChild(icon(glyph, "ib-glyph")); if (num) e.appendChild(h("span", { class: "ib-num", text: num })); }
    return e;
  };
  const rw = btn(G.back, String(SEEK_S), false, "rw", `Back ${SEEK_S} seconds`);
  const playBtn = btn(G.pause, null, true, "play", "Play / pause");
  const ff = btn(G.fwd, String(SEEK_S), false, "ff", `Forward ${SEEK_S} seconds`);
  playBtn.classList.add("paused");
  const ytChip = h("div", { class: "pchip yc-yt", "data-yc": "yt", role: "button", "aria-label": "Watch on YouTube", title: "Watch on YouTube" },
    icon(EXTERNAL, "pc-glyph"), h("span", { class: "pc-label", text: "YouTube" }));
  const trailersChip = many ? h("div", { class: "pchip yc-trailers", "data-yc": "shelf", role: "button", "aria-label": "Trailers", title: "Trailers" },
    icon(STACK, "pc-glyph"), h("span", { class: "pc-label", text: "Trailers" })) : null;
  const panel = h("div", { class: "yt-panel" },
    scrub,
    h("div", { class: "yc-times" }, tPos, buffering, tLeft),
    h("div", { class: "yc-row" },
      h("div", { class: "yc-side" }, trailersChip),
      h("div", { class: "osd-transport" }, rw, playBtn, ff),
      h("div", { class: "yc-side yc-right" }, ytChip)));
  const slotEl: Record<Slot, HTMLElement> = { scrub, rw, play: playBtn, ff, yt: ytChip };

  // ── the shelf (several trailers), under the panel ──
  const track = h("div", { class: "yt-track" });
  const cells: HTMLElement[] = [];
  const shelf = many ? h("div", { class: "ytshelf" }, h("div", { class: "yt-shelf-glass" }),
    h("div", { class: "es-label yt-shelf-label", text: `TRAILERS · ${list.length}` }), h("div", { class: "yt-clip" }, track)) : null;
  const hint = many ? h("div", { class: "yt-hint", "data-yc": "shelf", role: "button" },
    icon(CHEVRON, "yt-hint-glyph"), h("span", { text: `${list.length} TRAILERS` })) : null;
  if (shelf) {
    list.forEach((t, i) => {
      const art = h("div", { class: "pc-art" });
      const c = h("div", { class: "pcard", style: `width:${CARD_W}px;height:${CARD_H}px` }, art, h("div", { class: "pc-scrim" }),
        h("div", { class: "pc-text" }, h("b", { text: t.name || "Trailer" }), h("span", { text: "YouTube" })));
      const cell = h("div", { class: "yt-cell", "data-yc-card": String(i), title: t.name || "Trailer" }, c);
      track.appendChild(cell);
      cells.push(cell);
      revealArt(art, youTubeThumb(t.id));
    });
  }

  const el = h("div", { class: "screen yt-screen" + (many ? " yt-many" : "") }, head, video, panel, hint, shelf);

  // ── layout: the video box first, everything else below it ──
  function layout(): void {
    if (gone) return;
    const mobile = isMobile();
    if (mobile) {
      for (const e of [video, panel, hint, shelf]) if (e) e.removeAttribute("style");
      const W = el.clientWidth || window.innerWidth;
      const H = el.clientHeight || window.innerHeight;
      const top = head.getBoundingClientRect().bottom - el.getBoundingClientRect().top + el.scrollTop || 56;
      const avail = H - top - M_GAP - M_PANEL_H - (open ? M_SHELF_H : 0) - M_GAP;
      let vw = Math.min(W, Math.max(avail, MIN_PX) * 16 / 9);
      vw = Math.max(vw, Math.min(W, MIN_PX));
      const vh = Math.max(MIN_PX, Math.round(vw * 9 / 16));
      place(video, (W - vw) / 2, top, vw, vh);
      place(panel, 0, top + vh + M_GAP, W, M_PANEL_H);
      if (shelf) place(shelf, 0, top + vh + M_GAP + M_PANEL_H, W, M_SHELF_H);
      return;
    }
    const W = stageW(), H = stageH();
    if (full) { place(video, 0, 0, W, H - WAKE_BAND); return; }
    const r = el.getBoundingClientRect();
    const scale = r.width > 0 ? r.width / W : 1;
    const minStage = Math.ceil(MIN_PX / scale);
    const below = PANEL_H + (open ? GAP + SHELF_H : many ? HINT_H : 0);
    const avail = H - HEAD - GAP - below - FOOT;
    let vw = Math.min(W - 192, Math.max(0, avail) * 16 / 9);
    let vh = vw * 9 / 16;
    if (vh < minStage) { vh = minStage; vw = Math.max(vw, Math.min(W - 192, vh * 16 / 9)); }
    if (vw < minStage) vw = minStage;
    // the stack sits in the middle of what's left under the header
    const stack = vh + GAP + below;
    const y = HEAD + Math.max(0, (H - HEAD - FOOT - stack) / 2);
    place(video, (W - vw) / 2, y, vw, vh);
    const pw = Math.min(W - 192, Math.max(vw, 1200));
    const py = y + vh + GAP;
    place(panel, (W - pw) / 2, py, pw, PANEL_H);
    if (hint) place(hint, (W - pw) / 2, py + PANEL_H, pw, HINT_H);
    if (shelf) place(shelf, (W - 1824) / 2, py + PANEL_H + GAP, 1824, SHELF_H);
  }
  function place(e: HTMLElement, x: number, y: number, w: number, ht: number): void {
    e.style.left = `${Math.round(x)}px`;
    e.style.top = `${Math.round(y)}px`;
    e.style.width = `${Math.round(w)}px`;
    e.style.height = `${Math.round(ht)}px`;
  }
  const onResize = () => layout();

  // ── desktop: controls fade while playing, the video takes the whole width ──
  function setFull(on: boolean): void {
    if (on === full) return;
    full = on;
    el.classList.toggle("yt-full", on);
    document.documentElement.classList.toggle("yt-full", on); // the page's "‹ Back" pill hides too
    layout();
  }
  /** Input / a pause: the controls come back; while playing they fade again after [FULL_AFTER_MS]. */
  function wake(): void {
    if (fullTimer) { clearTimeout(fullTimer); fullTimer = null; }
    setFull(false);
    if (gone || isMobile() || open || !isPlaying()) return;
    fullTimer = setTimeout(() => { fullTimer = null; if (!gone && !open && isPlaying() && !isMobile()) setFull(true); }, FULL_AFTER_MS);
  }

  // ── the player ──
  function start(): void {
    void loadYouTubeApi().then((YT) => {
      if (gone) return;
      player = new YT.Player(host, {
        host: "https://www.youtube-nocookie.com",
        videoId: list[playing].id,
        width: "100%",
        height: "100%",
        playerVars: {
          autoplay: 1, controls: 0, disablekb: 1, enablejsapi: 1, fs: 0, iv_load_policy: 3, playsinline: 1, rel: 0,
          origin: location.origin,
        },
        events: {
          onReady: () => {
            if (gone) return;
            ready = true;
            const f = player && player.getIframe ? player.getIframe() : null;
            if (f) {
              f.setAttribute("tabindex", "-1"); // keys stay ours (the user may still click into it)
              f.setAttribute("allow", "autoplay; encrypted-media; fullscreen; picture-in-picture");
              f.setAttribute("title", `${name}: ${list[playing].name || "Trailer"}`);
            }
            paint();
          },
          onStateChange: (e) => {
            if (gone) return;
            state = e.data;
            if (state === YT_STATE.PLAYING) setFailed(null);
            if (state === YT_STATE.ENDED && playing + 1 < list.length) show(playing + 1);
            wake(); // playing: fade the controls later; paused / ended (e.g. a click on the video): show them
            paint();
          },
          onError: (e) => { if (!gone) { setFailed(e.data); paint(); } },
        },
      });
    }, () => { if (!gone) { setFailed(-1); paint(); } });
  }

  function setFailed(code: number | null): void {
    failed = code;
    el.classList.toggle("yt-failed", code !== null);
    if (code !== null) failText.textContent = youTubeErrorText(code);
  }

  function show(i: number): void {
    if (!list[i]) return;
    playing = i;
    kicker.textContent = `Trailer · ${list[i].name || "YouTube"}`;
    cells.forEach((cell, k) => {
      const c = cell.firstChild as HTMLElement;
      const tag = c.querySelector(".yt-playing");
      if (k === i && !tag) c.appendChild(h("div", { class: "pc-new yt-playing", text: "PLAYING" }));
      if (k !== i && tag) c.removeChild(tag);
    });
    if (failed === -1) return; // no API: the card stays
    setFailed(null);
    state = YT_STATE.UNSTARTED;
    if (player && ready) {
      player.loadVideoById(list[i].id);
      const f = player.getIframe ? player.getIframe() : null;
      if (f) f.setAttribute("title", `${name}: ${list[i].name || "Trailer"}`);
    }
    paint();
  }

  const isPlaying = () => state === YT_STATE.PLAYING || state === YT_STATE.BUFFERING;
  function playPause(): void {
    if (!player || !ready || failed !== null) return;
    if (isPlaying()) player.pauseVideo(); else player.playVideo();
  }
  function seekBy(s: number): void {
    if (!player || !ready || failed !== null) return;
    const d = player.getDuration() || 0;
    const t = Math.max(0, (player.getCurrentTime() || 0) + s);
    player.seekTo(d > 0 ? Math.min(t, Math.max(0, d - 0.5)) : t, true);
    paint();
  }
  function seekTo(f: number): void {
    if (!player || !ready || failed !== null) return;
    const d = player.getDuration() || 0;
    if (d > 0) player.seekTo(Math.max(0, Math.min(1, f)) * d, true);
    paint();
  }
  function watchOnYouTube(): void {
    const w = window.open(youTubeWatchUrl(list[playing].id), "_blank", "noopener");
    if (w) try { w.opener = null; } catch { /* cross-origin */ }
    if (player && ready && isPlaying()) player.pauseVideo();
  }

  function paint(): void {
    if (gone) return;
    const live = !!player && ready && failed === null;
    const pos = live ? (player as YTPlayer).getCurrentTime() || 0 : 0;
    const dur = live ? (player as YTPlayer).getDuration() || 0 : 0;
    const buf = live ? (player as YTPlayer).getVideoLoadedFraction() || 0 : 0;
    const f = dur > 0 ? Math.min(1, pos / dur) : 0;
    knobPos.style.transform = `translateX(${(f * 100).toFixed(3)}%)`;
    segs.paint(f, Math.max(f, buf));
    const p = formatClock(pos * 1000), l = dur > 0 ? "−" + formatClock(Math.max(0, dur - pos) * 1000) : "";
    if (tPos.textContent !== p) tPos.textContent = p;
    if (tLeft.textContent !== l) tLeft.textContent = l;
    playBtn.classList.toggle("paused", !isPlaying());
    buffering.classList.toggle("on", failed === null && (!ready || state === YT_STATE.BUFFERING));
    const c = formatTime(new Date(), getStr(prefs, P.CLOCK));
    if (clock.textContent !== c) clock.textContent = c;
  }
  const poll = setInterval(paint, POLL_MS);

  // ── focus ──
  function paintFocus(): void {
    for (const s of Object.keys(slotEl) as Slot[]) slotEl[s].classList.toggle("focused", !inShelf && s === slot);
    cells.forEach((cell, k) => (cell.firstChild as HTMLElement).classList.toggle("focused", inShelf && k === index));
    if (!inShelf || isMobile()) { if (isMobile()) track.style.transform = ""; return; }
    if (index < first) first = index;
    if (index > first + VISIBLE - 1) first = index - VISIBLE + 1;
    track.style.transform = `translate3d(${-first * PITCH}px,0,0)`;
  }
  function focusSlot(s: Slot): void {
    if (inShelf) closeShelf(false);
    if (s !== slot) navChime();
    slot = s;
    paintFocus();
  }

  function arm(): void {
    if (idle) clearTimeout(idle);
    idle = setTimeout(() => {
      idle = null;
      if (gone || !open) return;
      if (shelf && hovered(shelf)) { arm(); return; } // the pointer resting on it keeps it up
      closeShelf(true);
    }, SHELF_IDLE_MS);
  }

  function openShelf(focusIt: boolean): boolean {
    if (!shelf || gone) return false;
    if (!open) {
      open = true;
      el.classList.add("shelf-on");
      layout();
      if (isMobile()) track.scrollLeft = cells[playing] && cells[0] ? cells[playing].offsetLeft - cells[0].offsetLeft : 0;
    }
    if (focusIt) { inShelf = true; index = playing; navChime(); }
    paintFocus();
    arm();
    return true;
  }
  function closeShelf(refocus: boolean): void {
    if (!open) return;
    open = false;
    inShelf = false;
    if (idle) { clearTimeout(idle); idle = null; }
    el.classList.remove("shelf-on");
    layout();
    if (refocus) slot = "play";
    paintFocus();
    wake(); // playing again without the shelf: the controls fade later
  }
  function setIndex(i: number): void {
    const n = Math.max(0, Math.min(list.length - 1, i));
    arm();
    if (n === index && inShelf) return;
    index = n;
    inShelf = true;
    navChime();
    paintFocus();
  }
  function choose(i: number): void {
    if (!list[i]) return;
    closeShelf(true);
    if (i !== playing || failed !== null) show(i);
  }

  function activate(s: Slot | "shelf"): void {
    switch (s) {
      case "rw": seekBy(-SEEK_S); break;
      case "ff": seekBy(SEEK_S); break;
      case "play": case "scrub": playPause(); break;
      case "yt": watchOnYouTube(); break;
      case "shelf": if (open) closeShelf(true); else openShelf(true); break;
    }
  }

  show(0);
  start();
  paintFocus();

  const screen: Screen = {
    el,
    playsVideo: true, // no theme music over the trailer (src/themeMusic.ts); the browser's player keys
    tabName: name,
    enter() { layout(); paint(); },
    action(a: Action) {
      // the controls hidden: the first key (but Back) only brings them back
      const wasFull = full;
      wake();
      if (wasFull && a !== "back" && a !== "playpause" && a !== "mute") return true;
      // the browser player's shortcuts (platform.ts playerKeyAction): anywhere
      switch (a) {
        case "playpause": playPause(); return true;
        case "play": if (!isPlaying()) playPause(); return true;
        case "pause": if (isPlaying()) playPause(); return true;
        case "rw": seekBy(-SEEK_S); return true;
        case "ff": seekBy(SEEK_S); return true;
        case "mute": if (player && ready) { if (player.isMuted()) player.unMute(); else player.mute(); } return true;
        default: break;
      }
      if (inShelf) {
        switch (a) {
          case "left": setIndex(index - 1); return true;
          case "right": setIndex(index + 1); return true;
          case "ok": choose(index); return true;
          case "up": case "back": closeShelf(true); return true;
          default: arm(); return true;
        }
      }
      if (a === "back") {
        if (open) { closeShelf(true); return true; }
        return false; // the app pops this screen
      }
      if (slot === "scrub") {
        switch (a) {
          case "left": seekBy(-SEEK_S); return true;
          case "right": seekBy(SEEK_S); return true;
          case "ok": playPause(); return true;
          case "down": focusSlot("play"); return true;
          default: return true;
        }
      }
      const i = ROW.indexOf(slot);
      switch (a) {
        case "left": if (i > 0) focusSlot(ROW[i - 1]); return true;
        case "right": if (i < ROW.length - 1) focusSlot(ROW[i + 1]); return true;
        case "up": focusSlot("scrub"); return true;
        case "down": openShelf(true); return true;
        case "ok": activate(slot); return true;
        default: return true;
      }
    },
    // the browser's Back / the "‹ Back" pill: leave, even with the shelf open
    pageBack() {
      if (!gone && app.top === screen) app.pop();
      return true;
    },
    pointerMove(t: Element | null) {
      wake();
      if (!t) return;
      const card = t.closest("[data-yc-card]");
      if (card && open) { setIndex(Number(card.getAttribute("data-yc-card"))); return; }
      if (open && t.closest(".ytshelf")) arm();
    },
    pointerClick(t: Element, at?: PointerAt) {
      if (full) { wake(); return true; }
      wake();
      const card = t.closest("[data-yc-card]");
      if (card) { const i = Number(card.getAttribute("data-yc-card")); index = i; choose(i); return true; }
      const c = t.closest("[data-yc]");
      const s = c ? c.getAttribute("data-yc") as Slot | "shelf" : null;
      if (s === "scrub" && at) {
        const r = segTrack.getBoundingClientRect();
        if (r.width > 0) seekTo((at.clientX - r.left) / r.width);
        slot = "scrub"; inShelf = false; paintFocus();
        return true;
      }
      if (s) {
        if (s !== "shelf") { if (inShelf) closeShelf(false); slot = s; paintFocus(); }
        activate(s);
        return true;
      }
      if (open && t.closest(".ytshelf")) { arm(); return true; }
      return true;
    },
    hidden() { if (player && ready && isPlaying()) player.pauseVideo(); },
    destroy() {
      gone = true;
      clearInterval(poll);
      if (idle) clearTimeout(idle);
      if (fullTimer) clearTimeout(fullTimer);
      document.documentElement.classList.remove("yt-full");
      window.removeEventListener("resize", onResize);
      if (player) { try { player.destroy(); } catch { /* already gone */ } player = null; }
    },
  };
  window.addEventListener("resize", onResize);
  layout();
  return screen;
}

function hovered(e: Element): boolean {
  try { return e.matches(":hover"); } catch { return false; }
}
