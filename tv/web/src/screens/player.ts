/**
 * Player: the TV's own media pipeline — <video> on LG, AVPlay on Samsung (see engine.ts); the TV
 * decodes HEVC / HDR / Dolby audio natively. Direct play first; if the TV can't open the file,
 * the server's HLS transcode. Resumes, seeks with acceleration while the key repeats, and
 * reports progress to Jellyfin / Emby when Settings allow it (Plex stays read-only).
 *
 * The OSD is Android's (player/PlayerOsd.kt, PlayerOverlays.kt) at 2× the dp canvas: top +
 * bottom gradients, title block, clock · "ends at", and the dark-glass control panel rising
 * from the bottom edge — scrubber, times, audio / subtitle / sleep chips, transport (−10 ·
 * play / pause · +30) and the "Playing from …" tech line. Audio | Subtitles and the sleep
 * timer open Android's picker panels. Skip intro / credits / recap and the Up Next card with its
 * countdown follow PlayerViewModel (tickSkip / tickUpNext) and PlayerScreen's focus rules (skip.ts,
 * playerSkip.ts).
 */
import { VERSION, type App, type PointerAt, type Screen } from "../app";
import type { JellyfinApi } from "../api/jellyfin";
import type { PlexApi } from "../api/plex";
import { artUrl, demoNextEpisode } from "../demo";
import { avplayApi, avplayEngine, html5Engine, type Engine, type EngineEvents, type Track } from "../engine";
import { formatClock, KIND_LABEL, type MediaItem } from "../model";
import { platform, type Action } from "../platform";
import { conversionCaps, cueCss, effectiveLangs, formatTime, getBool, getLangs, getNum, getStr, isLanUrl, langName, normalizeLang, P, pickAudio, pickSubtitle, withCaps } from "../prefs";
import { h, serverGlyph } from "../ui/dom";
import type { Chapter } from "../chapters";
import { demoChapters, demoMarkers, demoSearch, demoSrt, demoThumbnails } from "../demoPlayer";
import { activeSkip, buttonVisible, SKIP_LABEL, skippedNotice, skipPrefs, skipTarget, startOfNext, UpNextClock, upNextAt, upNextLine, type Marker, type SkipPrompt } from "../skip";
import { skipButton, upNextCard } from "./playerSkip";
import { NO_KEY_MESSAGE, OpenSubtitlesClient, OpenSubtitlesError, openSubtitlesKey, queryOf, type OnlineSubtitle } from "../opensubtitles";
import { saveSubtitle, savedFor } from "../savedSubtitles";
import { parseCues, srtToVtt, type Cue } from "../subtitleText";
import { Thumbnails } from "../trickplay";
import { navChime } from "../navSound";
import { cueOverlay, noticeToast, previewBox, renderSearch, scrollResults, segmentedTrack, type SearchState } from "./playerExtras";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { playRoute } from "../routes";
import { isMobile } from "../mobile/kit";
import { mobileCueCss, playerTouch } from "../mobile/player"; // browser build only (calls behind BROWSER_BUILD)

/** The stage's on-screen rectangle in real pixels (AVPlay draws on the video plane, unscaled). */
function screenRect(): [number, number, number, number] {
  const stage = document.getElementById("stage");
  const r = stage ? stage.getBoundingClientRect() : { left: 0, top: 0, width: window.innerWidth, height: window.innerHeight };
  return [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)];
}

const OSD_MS = 4000;
const REPORT_EVERY_MS = 10_000;

/** Seek step for the n-th repeat of a held key: 10 s, then faster (as on Android). Pure: tested. */
export function seekStep(repeats: number): number {
  if (repeats < 3) return 10_000;
  if (repeats < 8) return 30_000;
  if (repeats < 16) return 60_000;
  return 120_000;
}

type Slot = "skip" | "upnext" | "scrub" | "audio" | "subs" | "sleep" | "back" | "play" | "fwd";
const ROW: Slot[] = ["audio", "subs", "sleep", "back", "play", "fwd"];

type SleepOption = "off" | "end" | 30 | 60 | 90;
const SLEEP: SleepOption[] = ["off", "end", 30, 60, 90];

// glyphs (PlayerIcons.kt, 24-unit paths)
const G = {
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

/** How long the preview stays at a committed seek (Android: ~1.2 s). */
const PREVIEW_HOLD_MS = 1200;

/** A subtitle downloaded from OpenSubtitles (or saved from an earlier download). */
interface OnlineTrack { id: string; label: string; lang: string; cues: Cue[]; vtt: string; hi: boolean; engineId?: string }
function glyph(inner: string, cls: string): SVGSVGElement {
  const s = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  s.setAttribute("viewBox", "0 0 24 24");
  s.setAttribute("class", cls);
  s.innerHTML = inner;
  return s;
}

export function playerScreen(app: App, item: MediaItem): Screen {
  // ── OSD ───────────────────────────────────────────────────────────────────────────────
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
  // Settings → Playback (skip lengths, direct play / conversion, quality caps) and subtitle look
  const prefs = app.store.settings();
  const SEEK_BACK_S = getNum(prefs, P.SEEK_BACK);
  const SEEK_FWD_S = getNum(prefs, P.SEEK_FORWARD);
  const back = roundIcon(G.back, String(SEEK_BACK_S), false, "back");
  const playBtn = roundIcon(G.pause, null, true, "play");
  const fwd = roundIcon(G.fwd, String(SEEK_FWD_S), false, "fwd");
  const tech = h("div", { class: "osd-tech" });
  const subtitleLine = item.type === "episode"
    ? [item.season != null && item.episode != null ? `S${item.season} · E${item.episode}` : null, item.title].filter(Boolean).join(" · ")
    : [item.year, item.rating].filter(Boolean).join(" · ");
  const osd = h("div", { class: "osd" },
    h("div", { class: "osd-grad-top" }), h("div", { class: "osd-grad-bottom" }),
    h("div", { class: "osd-title" },
      h("div", { class: "osd-src" }, serverGlyph(item.kind, "osd-src-mark"), h("span", { text: KIND_LABEL[item.kind].toUpperCase() })),
      h("div", { class: "osd-name", text: item.type === "episode" ? item.seriesTitle ?? item.title : item.title }),
      subtitleLine ? h("div", { class: "osd-sub", text: subtitleLine }) : null),
    h("div", { class: "osd-time" }, clock, ends),
    h("div", { class: "osd-bottom" },
      h("div", { class: "osd-panel" }),
      scrub,
      preview.el,
      h("div", { class: "osd-times" }, tPos, tLeft),
      h("div", { class: "osd-controls" },
        h("div", { class: "osd-chips" }, audioChip.el, subsChip.el, sleepChip.el),
        h("div", { class: "osd-transport" }, back, playBtn, fwd),
        h("div", { class: "osd-right" }, tech))));
  const msg = h("div", { class: "player-msg" });
  const overlay = h("div", { class: "player-overlay" });
  // Skip intro / credits / recap + Up Next (above the OSD, under the picker panels)
  const skipBtn = skipButton();
  const card = upNextCard();
  const el = h("div", { class: "screen player" }, cues.el, osd, skipBtn.el, card.el, msg, notice.el, overlay);
  const slots: Record<Slot, HTMLElement> = { skip: skipBtn.el, upnext: card.el, scrub, audio: audioChip.el, subs: subsChip.el, sleep: sleepChip.el, back, play: playBtn, fwd };
  let slot: Slot = "play";

  // ── playback state ────────────────────────────────────────────────────────────────────
  const api = app.demo ? undefined : app.apis().find((a) => a.kind === item.kind) as PlexApi | JellyfinApi | undefined;
  const playSession = Math.random().toString(36).slice(2);
  const sync = item.kind !== "plex" && app.store.settings().syncProgress && !!api;
  let method: "DirectPlay" | "Transcode" = "DirectPlay";
  let triedHls = false;
  let started = false;
  let lastReport = 0;
  let osdTimer: ReturnType<typeof setTimeout> | undefined;
  let repeats = 0;
  let lastSeekKey = 0;
  /** While seeking: the target (the video catches up when the key is released). */
  let pending: number | null = null;
  let commitTimer: ReturnType<typeof setTimeout> | undefined;
  let sleep: SleepOption = "off";
  let sleepAt = 0;
  // chapters + trick-play (loaded once playback opens; the demo has its own)
  let chapters: Chapter[] = [];
  let thumbs: Thumbnails | null = null;
  /** The last committed seek, shown in the preview for [PREVIEW_HOLD_MS]. */
  let committed: { pos: number; at: number } | null = null;
  /** Magic Remote over the scrubber: the position under the pointer. */
  let hoverMs: number | null = null;
  let previewTimer: ReturnType<typeof setTimeout> | undefined;
  let destroyed = false;
  // skip markers + Up Next (Settings → Playback → Episodes; loaded with the extras)
  const sp = skipPrefs(prefs);
  let markers: Marker[] = [];
  let nextEp: MediaItem | null = null;
  const upNext = new UpNextClock(sp.countdownSec * 1000, sp.autoPlayNext);
  let skipPrompt: SkipPrompt | null = null;
  let skipInWindow = false;
  /** Markers auto-skipped once already (Android's autoSkipped); the one OK just skipped. */
  const autoSkipped: Marker[] = [];
  let justSkipped: { m: Marker; at: number } | null = null;
  /** Magic Remote resting on the skip pill / Up Next card while the OSD is hidden. */
  let hoverOver: "skip" | "upnext" | null = null;
  /** Leaving (ended, next episode, closed): no further reports. */
  let stopped = false;
  /** The app is in the background (hidden → shown). */
  let away = false;
  let lastSkipTick = Date.now();
  // demo: no media — the backdrop stands in and a clock runs
  let demoPos = item.positionMs ?? 0;
  let demoPlaying = true;
  const demoTimer = app.demo ? setInterval(() => {
    if (!demoPlaying) return;
    demoPos += 500;
    const d = item.durationMs ?? 0;
    if (d > 0 && demoPos >= d) { demoPos = d; demoPlaying = false; ended(); return; }
    tick();
  }, 500) : undefined;
  const skipTimer = setInterval(skipTick, 250);
  const clockTimer = setInterval(() => { if (el.classList.contains("osd-on")) paintClock(); checkSleep(); }, 1000);

  const events: EngineEvents = {
    onPlaying() {
      msg.textContent = "";
      if (av) el.style.backgroundImage = "none"; // the video plane shows through from here
      if (!started) { started = true; report("start"); applyTrackPrefs(); }
      showOsd();
    },
    onPause() { showOsd(true); if (!away) report("progress"); },
    onTime() { tick(); },
    onEnded() { ended(); },
    onError(beforeStart) { if (beforeStart) fallback(); else msg.textContent = "Playback stopped: the stream failed."; },
    // browser build: the <video> track's cues are drawn in the app's own layer (moves above the controls)
    onCues() { if (!extSel && engine.activeCueText) cues.text(engine.activeCueText()); },
  };
  const poster = artUrl(item.backdrop ?? item.thumb, 1920, 1080);
  // Samsung: AVPlay (native player); LG / browsers: <video>. The backdrop shows while it opens.
  const av = !app.demo && platform === "tizen" ? avplayApi() : null;
  const engine: Engine = av ? avplayEngine(av, events, () => screenRect()) : html5Engine(events, poster);
  el.insertBefore(engine.el, cues.el);
  // downloaded subtitles: a <track> on <video>; AVPlay (local files only) and the demo draw the cues themselves
  const drawCues = app.demo || !engine.addSubtitle;
  /** Online tracks of this title; [extSel] = the one the app is drawing (drawCues mode). */
  const online: OnlineTrack[] = [];
  let extSel: string | null = null;
  el.appendChild(h("style", { text: cueCss(prefs, ".player .video") }));
  // the same look for the cues the app draws itself (AVPlay, demo)
  el.appendChild(h("style", { text: cueCss(prefs, ".player .sub-cues").replace("::cue", " .cue-line") }));
  // browser build, phones / tablets: touch OSD, scrubber drag, fullscreen (mobile/player.ts)
  const mp = BROWSER_BUILD ? playerTouch({
    el, osd, scrub, video: engine.el instanceof HTMLVideoElement ? engine.el : null, durationMs: () => durationMs(),
    scrubTo(ms, first) {
      if (commitTimer) clearTimeout(commitTimer);
      pending = ms;
      repeats = 1; // the preview follows the finger exactly
      if (first) setSlot("scrub", true);
      showOsd(true);
    },
    scrubEnd(ok) {
      if (ok) { commit(); return; }
      pending = null;
      repeats = 0;
      showOsd();
    },
  }) : null;
  if (BROWSER_BUILD) el.appendChild(h("style", { text: mobileCueCss(cueCss(prefs, ".player .video") + cueCss(prefs, ".player .sub-cues").replace("::cue", " .cue-line")) }));
  if (av) {
    // AVPlay renders on a plane BEHIND the page: everything above it must be transparent
    document.documentElement.classList.add("video-plane");
  }
  if ((av || app.demo) && poster) el.style.backgroundImage = `url("${poster}")`;

  const durationMs = () => (app.demo ? item.durationMs ?? 0 : engine.durationMs() || item.durationMs || 0);
  const realPos = () => (app.demo ? demoPos : engine.positionMs());
  const positionMs = () => pending ?? realPos();
  const paused = () => (app.demo ? !demoPlaying : engine.paused());

  function tick(): void {
    if (el.classList.contains("osd-on")) paint();
    if (extSel) cues.paint(realPos());
    if (started && Date.now() - lastReport > REPORT_EVERY_MS) report("progress");
    checkSleep();
  }

  function paintClock(): void {
    const fmt = (d: Date) => formatTime(d, getStr(prefs, P.CLOCK)); // Settings → Display → Clock format
    clock.textContent = fmt(new Date());
    const d = durationMs();
    ends.textContent = d > 0 ? `  · ends ${fmt(new Date(Date.now() + Math.max(0, d - realPos())))}` : "";
  }

  function paint(): void {
    const d = durationMs();
    const p = positionMs();
    const f = d > 0 ? Math.min(1, p / d) : 0;
    knobPos.style.transform = `translateX(${(f * 100).toFixed(3)}%)`;
    const b = app.demo ? Math.min(1, f + 0.04) : bufferedFraction();
    segs.setChapters(chapters, d);
    segs.paint(f, Math.max(f, b));
    tPos.textContent = formatClock(p);
    tLeft.textContent = d > 0 ? "−" + formatClock(Math.max(0, d - p)) : "";
    const isPaused = paused();
    playBtn.classList.toggle("paused", isPaused);
    paintClock();
    paintPreview();
  }

  /** Where the preview points: the scrub target, the committed seek for a moment, or the pointer. */
  function previewMs(): number | null {
    if (pending !== null) return pending;
    if (committed && Date.now() - committed.at < PREVIEW_HOLD_MS) return committed.pos;
    return hoverMs;
  }

  function paintPreview(): void {
    const p = previewMs();
    if (slot !== "scrub" || p === null || panel || !el.classList.contains("osd-on")) { preview.hide(); return; }
    // a held key moves every repeat: follow exactly; taps / the pointer glide
    preview.show(p, durationMs(), chapters, thumbs, pending !== null && repeats > 0);
    if (BROWSER_BUILD && mp && isMobile()) mp.placePreview(preview.el, durationMs() > 0 ? p / durationMs() : 0);
  }

  /** Chapters + previews: from the server (one GET), or the demo's fixtures. */
  function loadExtras(): void {
    if (app.demo) {
      chapters = demoChapters(item);
      thumbs = demoThumbnails(item);
      markers = demoMarkers(item);
      nextEp = demoNextEpisode(item);
    } else if (api) {
      const a = api as PlexApi | JellyfinApi;
      void a.playbackExtras(item).then((x) => {
        if (destroyed) return;
        chapters = x.chapters;
        markers = x.markers;
        lookUpNext((x as { seasonId?: string }).seasonId);
        thumbs = Thumbnails.create(a.thumbSource(), x.trickplay, x.chapters);
        if (thumbs) { thumbs.onLoad = () => paintPreview(); thumbs.request(positionMs()); }
        if (el.classList.contains("osd-on")) paint();
      }).catch(() => { if (!destroyed) lookUpNext(undefined); });
    }
    if (thumbs) { thumbs.onLoad = () => paintPreview(); thumbs.request(positionMs()); }
  }

  /** Episodes: the next one (GETs; Plex stays read-only). Movies have none. */
  function lookUpNext(seasonId: string | undefined): void {
    if (item.type !== "episode" || !api) return;
    const p = api.kind === "plex" ? (api as PlexApi).nextEpisode(item, seasonId) : (api as JellyfinApi).nextEpisode(item);
    p.then((n) => { if (!destroyed) nextEp = n; }, () => undefined);
  }

  function bufferedFraction(): number {
    const v = engine.el as HTMLVideoElement;
    const d = durationMs();
    try { if (v.buffered && v.buffered.length && d > 0) return Math.min(1, (v.buffered.end(v.buffered.length - 1) * 1000) / d); } catch { /* AVPlay */ }
    return 0;
  }

  let techFor: string | null = null;
  function paintChips(): void {
    const a = selectedTrack("audio");
    audioChip.set(a ? a.label : item.media?.audioLabel ?? "Audio", a ? a.tag ?? null : item.media?.audioCodec ?? null);
    const t = selectedTrack("text");
    // a downloaded track: just its language on the chip (the sheet says "Downloaded")
    subsChip.set(t ? t.label : "Off", t && t.tag !== "Downloaded" && t.tag !== "SDH · Downloaded" ? t.tag ?? null : null);
    sleepChip.set(sleep === "off" ? "Sleep" : sleepLabel(), null);
    sleepChip.el.classList.toggle("accent", sleep !== "off");
    // "Playing from Jellyfin · Direct Play · 720p H.264" (the title's media is fixed: rebuilt when the method changes)
    if (techFor === method) return;
    techFor = method;
    while (tech.firstChild) tech.removeChild(tech.firstChild);
    const m = item.media;
    tech.append(serverGlyph(item.kind, "osd-tech-mark"), h("span", { text: "Playing from " }), h("b", { text: KIND_LABEL[item.kind] }), h("span", { text: "  ·  " }),
      h("b", { class: method === "DirectPlay" ? "m-direct" : "m-transcode", text: method === "DirectPlay" ? "Direct Play" : "Transcode" }),
      ...[[m?.resolution, m?.videoCodec].filter(Boolean).join(" ") || null, m?.hdr ?? null].filter((x): x is string => !!x).map((x) => h("span", { text: ` · ${x}` })));
  }

  function selectedTrack(kind: "audio" | "text"): Track | undefined { return (kind === "text" ? textTracks() : engine.tracks(kind)).filter((t) => t.selected)[0]; }

  // ── subtitle tracks: the pipeline's + downloaded ones ───────────────────────────────────
  const onlineTag = (o: OnlineTrack) => (o.hi ? "SDH · Downloaded" : "Downloaded");

  function textTracks(): Track[] {
    const base = engine.tracks("text");
    if (!drawCues) {
      return base.map((t) => { const o = online.filter((x) => x.engineId === t.id)[0]; return o ? { ...t, label: o.label, tag: onlineTag(o), lang: o.lang } : t; });
    }
    return base.map((t) => (extSel ? { ...t, selected: false } : t))
      .concat(online.map((o) => ({ id: o.id, label: o.label, tag: onlineTag(o), lang: o.lang, selected: extSel === o.id })));
  }

  function selectText(id: string | null): void {
    if (drawCues) {
      const o = id ? online.filter((x) => x.id === id)[0] : undefined;
      extSel = o ? o.id : null;
      cues.set(o ? o.cues : null);
      if (o) { engine.selectTrack("text", null); cues.paint(realPos()); return; }
    }
    engine.selectTrack("text", id);
  }

  /** Add a downloaded / saved subtitle as a track of this title (not selected). */
  function addOnline(o: OnlineTrack): OnlineTrack {
    const same = online.filter((x) => x.id === o.id)[0];
    if (same) return same;
    if (!drawCues && engine.addSubtitle) o.engineId = engine.addSubtitle(o.vtt, o.label, o.lang) ?? undefined;
    online.push(o);
    return o;
  }

  /** The track id to select for [o] (the pipeline's id on <video>). */
  const trackIdOf = (o: OnlineTrack) => (drawCues ? o.id : o.engineId ?? null);

  /** Subtitles downloaded for this title before (kept on this TV). */
  function restoreSaved(): void {
    if (app.demo) return;
    for (const s of savedFor(item.key)) {
      addOnline({ id: `os:${s.id}`, label: langName(s.lang), lang: s.lang, cues: drawCues ? parseCues(s.text) : [], vtt: drawCues ? "" : srtToVtt(s.text), hi: s.hi });
    }
  }

  function setSlot(s: Slot, quiet = false): void {
    if (s !== slot && !quiet) navChime();
    slots[slot].classList.remove("focused");
    slot = s;
    slots[slot].classList.add("focused");
    if (s !== "scrub") hoverMs = null;
    paintPreview();
    paintSkip();
  }

  function showOsd(stay = false): void {
    el.classList.add("osd-on");
    if (!panel) slots[slot].classList.add("focused");
    paint();
    paintChips();
    if (osdTimer) clearTimeout(osdTimer);
    if (!stay && !panel) osdTimer = setTimeout(hideOsd, OSD_MS);
    paintSkip();
  }
  function hideOsd(): void { if (!paused() && !panel && pending === null) { el.classList.remove("osd-on"); setSlot("play"); } }

  function start(url: string): void { engine.load(url, item.positionMs ?? 0); }

  function open(): void {
    loadExtras();
    restoreSaved();
    if (app.demo) { started = true; showOsd(); return; }
    if (!api) { msg.textContent = "This server is no longer signed in."; return; }
    const direct = api.kind === "plex" ? (api as PlexApi).directUrl(item) : (api as JellyfinApi).directUrl(item);
    if (direct && getBool(prefs, P.DIRECT_PLAY)) start(direct); else fallback();
  }

  function fallback(): void {
    if (triedHls || !api) { msg.textContent = "This TV can't play this file."; return; }
    if (!getBool(prefs, P.TRANSCODE)) { msg.textContent = "This TV can't play this file, and conversion is off in Settings → Playback."; return; }
    triedHls = true;
    method = "Transcode";
    msg.textContent = "";
    const hls = api.kind === "plex" ? (api as PlexApi).hlsUrl(item, playSession) : (api as JellyfinApi).hlsUrl(item, playSession);
    start(withCaps(hls, api.kind, conversionCaps(prefs, isLanUrl(api.cfg.baseUrl))));
  }

  /** First frames: the audio / subtitle tracks Settings ask for (core TrackPicker). */
  function applyTrackPrefs(): void {
    const tv = navigator.language;
    const a = pickAudio(engine.tracks("audio"), prefs, tv);
    if (a && !a.selected) engine.selectTrack("audio", a.id);
    const sub = pickSubtitle(textTracks(), a ? a.lang ?? null : null, prefs, tv);
    if (sub === null) selectText(null);
    else if (sub && !sub.selected) selectText(sub.id);
    paintChips();
  }

  function report(event: "start" | "progress" | "stop", keepalive = event === "stop"): void {
    if (stopped || (destroyed && event !== "stop")) return; // a released engine reads 0
    if (event === "stop") stopped = true; // once per title: ended, next episode or closed
    if (!sync || !api || api.kind === "plex") return;
    lastReport = Date.now();
    void (api as JellyfinApi).report(event, item, positionMs(), paused(), playSession, method, keepalive);
  }

  function togglePlay(): void {
    if (app.demo) demoPlaying = !demoPlaying;
    else if (engine.paused()) engine.play();
    else engine.pause();
    showOsd(paused());
  }

  function seekBy(deltaMs: number): void {
    const d = durationMs();
    const target = Math.max(0, Math.min(d > 0 ? d - 1000 : Infinity, realPos() + deltaMs));
    if (app.demo) demoPos = target; else engine.seek(target);
    afterSeek(target);
    report("progress");
    showOsd();
  }

  function seek(deltaSign: number, repeat: boolean): void {
    const now = Date.now();
    repeats = repeat || now - lastSeekKey < 450 ? repeats + 1 : 0;
    lastSeekKey = now;
    const d = durationMs();
    pending = Math.max(0, Math.min(d > 0 ? d - 1000 : Infinity, positionMs() + deltaSign * seekStep(repeats)));
    setSlot("scrub");
    showOsd(true);
    if (commitTimer) clearTimeout(commitTimer);
    // one real seek once the key is released (a TV pipeline re-buffers on every seek)
    commitTimer = setTimeout(commit, 500);
  }

  function commit(): void {
    if (pending === null) return;
    if (app.demo) demoPos = pending; else engine.seek(pending);
    afterSeek(pending);
    committed = { pos: pending, at: Date.now() };
    if (previewTimer) clearTimeout(previewTimer);
    previewTimer = setTimeout(paintPreview, PREVIEW_HOLD_MS + 20);
    pending = null;
    repeats = 0;
    report("progress");
    showOsd();
  }

  // ── skip markers + Up Next (PlayerViewModel tickSkip / tickUpNext, PlayerScreen focus) ────
  const osdShown = () => el.classList.contains("osd-on");
  /** The pill shows during the first 15 s of its marker, and the whole marker with the OSD. */
  const skipVisible = () => !!skipPrompt && (skipInWindow || osdShown());
  const upNextVisible = () => upNext.shown && !!nextEp;
  const upNextAtMs = () => { const d = durationMs(); return d > 0 ? upNextAt(d, markers, sp.countdownSec) : Infinity; };

  /** Every 250 ms while playing: the marker under the position, auto-skip, the countdown. */
  function skipTick(): void {
    const now = Date.now();
    const dt = now - lastSkipTick;
    lastSkipTick = now;
    if (!started || destroyed || stopped) return;
    const pos = realPos();
    const d = durationMs() || undefined;
    let prompt = activeSkip(markers, pos, sp, !!nextEp, d);
    // the marker OK just skipped: not again while the pipeline catches up with the seek
    if (prompt && justSkipped && justSkipped.m === prompt.marker && now - justSkipped.at < 3000) prompt = null;
    if (prompt && prompt.auto) {
      if (autoSkipped.indexOf(prompt.marker) < 0) {
        autoSkipped.push(prompt.marker);
        seekTo(skipTarget(prompt.marker, d));
        notice.show(skippedNotice(prompt.marker));
      }
      prompt = null;
    }
    skipPrompt = prompt;
    skipInWindow = !!prompt && buttonVisible(prompt, pos);
    const ev = upNext.tick(pos, upNextAtMs(), !!nextEp, dt, !paused(), sleep === "end");
    if (ev === "play") { playNext(); return; }
    if (ev === "show" && nextEp) card.show(nextEp);
    else if (ev === "hide") card.hide();
    if (upNext.shown && nextEp) card.paint(upNextLine(nextEp, sp.autoPlayNext, upNext.secondsLeft()), upNext.fraction(), sp.autoPlayNext);
    paintSkip();
  }

  /** Which of the two OK acts on (PlayerScreen: `armed` / `focused`); focus can't stay on a gone one. */
  function paintSkip(): void {
    const shown = osdShown();
    const sv = skipVisible();
    const uv = upNextVisible();
    if (slot === "skip" && !sv) { setSlot("scrub", true); return; }
    if (slot === "upnext" && !uv) { setSlot("scrub", true); return; }
    if (!uv) card.hide();
    skipBtn.set(sv && skipPrompt ? SKIP_LABEL[skipPrompt.marker.kind] : null);
    const hover = shown ? null : hoverOver;
    skipBtn.arm(sv && (shown ? slot === "skip" : hover ? hover === "skip" : !uv));
    card.focus(uv && (shown ? slot === "upnext" : hover ? hover === "upnext" : !sv));
  }

  /** OK on the pill: to the marker's end (credits that run out: the end). */
  function doSkip(): void {
    const p = skipPrompt;
    if (!p) return;
    justSkipped = { m: p.marker, at: Date.now() };
    skipPrompt = null;
    skipInWindow = false;
    seekTo(skipTarget(p.marker, durationMs() || undefined));
    paintSkip();
  }

  /** A seek that isn't a scrub (skip, auto-skip): clamped, reported, Up Next re-armed before its point. */
  function seekTo(t: number): void {
    const d = durationMs();
    const target = Math.max(0, Math.min(d > 0 ? d - 1000 : Infinity, t));
    if (app.demo) demoPos = target; else engine.seek(target);
    afterSeek(target);
    report("progress");
    if (osdShown()) paint();
  }

  /** Any seek: back before the Up Next point → the card goes and may come back (dismissal too). */
  function afterSeek(t: number): void {
    if (upNext.seeked(t, upNextAtMs())) card.hide();
  }

  /** Back on the card: no countdown for this episode (unless the user seeks back before it). */
  function dismissUpNext(): void {
    upNext.dismiss();
    card.hide();
    paintSkip();
  }

  /** The end: the next episode if auto-play is on (and not dismissed), else back. */
  function ended(): void {
    if (stopped) return;
    if (nextEp && sp.autoPlayNext && !upNext.dismissed && sleep !== "end") { playNext(); return; }
    report("stop");
    app.pop();
  }

  /**
   * Up Next: report the finished episode stopped where it is, release this player (AVPlay is
   * one per app), then open the next one at its resume point or the start.
   */
  function playNext(): void {
    const n = nextEp;
    if (!n || destroyed) return;
    report("stop");
    screen.destroy!();
    app.replaceTop(playerScreen(app, startOfNext(n)));
  }

  // ── sleep timer (SleepTimer.kt) ─────────────────────────────────────────────────────────
  function sleepLabel(): string {
    if (sleep === "end") return "End";
    if (sleep === "off") return "Off";
    return `${Math.max(1, Math.ceil((sleepAt - Date.now()) / 60_000))} min`;
  }
  function checkSleep(): void {
    if (sleep === "off") return;
    const d = durationMs();
    const done = sleep === "end" ? d > 0 && realPos() >= d - 1500 : Date.now() >= sleepAt;
    if (done) { if (!paused()) togglePlay(); sleep = "off"; paintChips(); }
    else if (sleep !== "end" && el.classList.contains("osd-on")) sleepChip.set(sleepLabel(), null);
  }

  // ── picker panels (Audio | Subtitles, Sleep timer) ──────────────────────────────────────
  /** [pick] returning true keeps the panel open (it opened another). [list] scrolls (search results). */
  interface Panel {
    el: HTMLElement; cols: Array<{ rows: HTMLElement[]; pick: (i: number) => boolean | void }>; col: number; row: number;
    onBack?: () => void; list?: HTMLElement | null; first?: number;
  }
  let panel: Panel | null = null;

  function sheetRow(label: string, tag: string | null, selected: boolean | null): HTMLElement {
    const r = h("div", { class: "sheet-row" });
    if (selected !== null) r.appendChild(h("span", { class: `sr-check${selected ? " on" : ""}` }, glyph(G.check, "sr-check-glyph")));
    r.appendChild(h("span", { class: "sr-label", text: label }));
    if (tag) r.appendChild(h("span", { class: "sr-tag", text: `  ${tag}` }));
    return r;
  }

  function openTracks(col: 0 | 1, atSearch = false): void {
    const audio = engine.tracks("audio");
    const text = textTracks();
    const audioRows: Array<[string, string | null, boolean]> = audio.length
      ? audio.map((t) => [t.label, t.tag ?? null, t.selected] as [string, string | null, boolean])
      : item.media?.audioLabel ? [[item.media.audioLabel, item.media.audioCodec ?? null, true]] : [];
    const textSel = text.filter((t) => t.selected)[0];
    const subRows: Array<[string, string | null, boolean]> = [["Off", null, !textSel] as [string, string | null, boolean]]
      .concat(text.map((t) => [t.label, t.tag ?? null, t.selected] as [string, string | null, boolean]));
    const column = (title: string, rows: Array<[string, string | null, boolean]>, pick: (i: number) => void) => {
      const els = rows.map((r) => sheetRow(r[0], r[1], r[2]));
      const c = h("div", { class: "tp-col" }, h("div", { class: "tp-label", text: title }), ...(els.length ? els : [h("div", { class: "tp-none", text: "None in this file" })]));
      return { c, rows: els, pick };
    };
    const a = column("AUDIO", audioRows, (i) => { if (audio[i]) engine.selectTrack("audio", audio[i].id); });
    const s = column("SUBTITLES", subRows, (i) => {
      if (i === subRows.length) { openSearch(); return true; } // "Search online…"
      selectText(i === 0 ? null : text[i - 1].id);
      return false;
    });
    // "Search online… OpenSubtitles" after the tracks (without a key it says where to add one)
    const hasKey = app.demo || !!openSubtitlesKey(app.store.settings());
    const searchRow = h("div", { class: "sheet-row", "data-row": "os-search" },
      h("span", { class: "sr-glyph" }, glyph(G.search, "sr-search-glyph")),
      h("span", { class: "sr-label", text: "Search online…" }),
      h("span", { class: "sr-tag", text: hasKey ? "  OpenSubtitles" : "  Needs an API key" }));
    s.c.appendChild(searchRow);
    s.rows.push(searchRow);
    const none = s.c.querySelector(".tp-none");
    if (none && none.parentNode) none.parentNode.removeChild(none);
    const box = h("div", { class: "track-panel" }, a.c, h("div", { class: "tp-divider" }), s.c);
    const start = col === 0 && a.rows.length && !atSearch ? 0 : 1;
    openPanel(box, [{ rows: a.rows, pick: a.pick }, { rows: s.rows, pick: s.pick }], start,
      atSearch ? s.rows.length - 1 : start === 0 ? Math.max(0, audioRows.findIndex((r) => r[2])) : Math.max(0, subRows.findIndex((r) => r[2])));
  }

  // ── Subtitles → "Search online…" (OpenSubtitles) ───────────────────────────────────────
  let search: SearchState | null = null;
  let searchSeq = 0;
  let osClient: OpenSubtitlesClient | null = null;

  function searchLangs(): string[] {
    const l = effectiveLangs(getLangs(prefs, P.SUB_LANGUAGES), navigator.language);
    return l.length ? l : ["eng"];
  }

  function client(): OpenSubtitlesClient | null {
    const s = app.store.settings();
    const key = openSubtitlesKey(s);
    if (!key) return null;
    if (!osClient) {
      osClient = new OpenSubtitlesClient({ ...(s.osAccount ?? {}), apiKey: key }, `LumenPlay v${VERSION}`);
      // the stored sign-in ran out: forget it (Settings asks for the password again)
      osClient.onExpired = () => {
        const cur = app.store.settings();
        if (cur.osAccount) app.store.setSettings({ ...cur, osAccount: { ...cur.osAccount, token: undefined, apiBase: undefined } });
        notice.show("OpenSubtitles sign-in expired — sign in again in Settings");
      };
    }
    return osClient;
  }

  function openSearch(): void {
    const langs = searchLangs();
    search = { languages: langs.map(langName).join(" · "), loading: true, results: [] };
    // the track sheet slides away, the search sheet takes its place
    if (panel) { const old = panel.el; old.classList.remove("in"); setTimeout(() => old.parentNode && old.parentNode.removeChild(old), 180); panel = null; }
    const box = h("div", { class: "os-panel" });
    openPanel(box, [{ rows: [], pick: (i) => searchPick(i) }], 0, 0);
    const opened = panel as Panel | null;
    if (opened) opened.onBack = closeSearch;
    paintSearch();
    runSearch(langs);
  }

  function runSearch(langs: string[]): void {
    const seq = ++searchSeq;
    const done = (found: OnlineSubtitle[] | null, e?: unknown) => {
      if (seq !== searchSeq || !search) return;
      if (found) search = { ...search, loading: false, results: found, error: found.length ? undefined : `Nothing found for this title in ${search.languages}.` };
      else {
        const noKey = e instanceof OpenSubtitlesError && e.kind === "NO_KEY";
        search = { ...search, loading: false, needsKey: noKey, error: e instanceof Error ? e.message : "Couldn't search for subtitles." };
      }
      paintSearch();
    };
    if (app.demo) { setTimeout(() => done(demoSearch(item)), 700); return; }
    const c = client();
    if (!c) { done(null, new OpenSubtitlesError(NO_KEY_MESSAGE, "NO_KEY")); return; } // no key built in, none entered: point to Settings
    c.search(queryOf(item), langs).then((r) => done(r), (e) => done(null, e));
  }

  function paintSearch(): void {
    if (!panel || !search) return;
    const box = panel.el.querySelector(".os-panel") as HTMLElement | null;
    if (!box) return;
    const r = renderSearch(box, search, (label) => sheetRow(label, null, null));
    panel.cols[0].rows = r.rows;
    panel.list = r.list;
    panel.first = 0;
    panel.row = Math.min(panel.row, Math.max(0, r.rows.length - 1));
    if (r.list) panel.first = scrollResults(r.list, panel.row, 0);
    paintPanel();
  }

  function searchPick(i: number): boolean {
    const s = search;
    if (!s || s.loading) return true;
    if (!s.results.length) {
      if (s.needsKey) closeSearch();
      else { search = { ...s, loading: true, error: undefined }; paintSearch(); runSearch(searchLangs()); }
      return true;
    }
    const r = s.results[i];
    if (r && s.downloading === undefined) download(r);
    return true;
  }

  /** Download [r], keep it on this TV, add it to the title's subtitles and switch to it. */
  function download(r: OnlineSubtitle): void {
    if (!search) return;
    search = { ...search, downloading: r.fileId, downloadError: undefined };
    paintSearch();
    const seq = searchSeq;
    const got = (text: string) => {
      if (seq !== searchSeq || destroyed) return;
      const lang = r.language ?? normalizeLang(r.languageCode) ?? r.languageCode;
      const o = addOnline({ id: `os:${r.fileId}`, label: langName(lang), lang, cues: drawCues ? parseCues(text) : [], vtt: drawCues ? "" : srtToVtt(text), hi: r.hearingImpaired });
      if (!app.demo) saveSubtitle({ id: String(r.fileId), itemKey: item.key, lang, release: r.release, hi: r.hearingImpaired, text, at: Date.now() });
      search = null;
      searchSeq++;
      closePanel();
      selectText(trackIdOf(o));
      paintChips();
      notice.show(`Subtitles added — ${o.label}`);
    };
    const failed = (e: unknown) => {
      if (seq !== searchSeq || !search) return;
      search = { ...search, downloading: undefined, downloadError: e instanceof Error ? e.message : "Download failed." };
      paintSearch();
    };
    if (app.demo) { setTimeout(() => got(demoSrt(durationMs())), 600); return; }
    const c = client();
    if (!c) { failed(new OpenSubtitlesError(NO_KEY_MESSAGE, "NO_KEY")); return; }
    c.download(r.fileId).then((d) => got(d.text), failed);
  }

  /** Back from the search: to the track sheet, on "Search online…". */
  function closeSearch(): void {
    search = null;
    searchSeq++;
    if (panel) { const old = panel.el; old.classList.remove("in"); setTimeout(() => old.parentNode && old.parentNode.removeChild(old), 180); panel = null; }
    openTracks(1, true);
  }

  function openSleep(): void {
    const labels = SLEEP.map((o) => (o === "off" ? "Off" : o === "end" ? (item.type === "episode" ? "End of this episode" : "End of this movie") : `${o} minutes`));
    const rows = labels.map((l, i) => sheetRow(l, null, SLEEP[i] === sleep));
    const box = h("div", { class: "sleep-panel" }, h("div", { class: "tp-label", text: "SLEEP TIMER" }), ...rows);
    openPanel(box, [{ rows, pick: (i) => { sleep = SLEEP[i]; sleepAt = typeof sleep === "number" ? Date.now() + sleep * 60_000 : 0; } }], 0, Math.max(0, SLEEP.indexOf(sleep)));
  }

  function openPanel(box: HTMLElement, cols: Panel["cols"], col: number, row: number): void {
    const layer = h("div", { class: "pp-layer" }, h("div", { class: "pp-scrim" }), box);
    overlay.appendChild(layer);
    void layer.offsetWidth;
    layer.classList.add("in");
    panel = { el: layer, cols, col, row };
    slots[slot].classList.remove("focused"); // the panel has focus now
    paintPanel();
    if (osdTimer) clearTimeout(osdTimer);
  }
  function paintPanel(): void {
    if (!panel) return;
    panel.cols.forEach((c, ci) => c.rows.forEach((r, ri) => r.classList.toggle("focused", ci === panel!.col && ri === panel!.row)));
    if (panel.list) panel.first = scrollResults(panel.list, panel.row, panel.first ?? 0);
  }
  function closePanel(): void {
    if (!panel) return;
    const layer = panel.el;
    layer.classList.remove("in");
    setTimeout(() => layer.parentNode && layer.parentNode.removeChild(layer), 180);
    panel = null;
    showOsd();
  }
  function panelAction(a: Action): void {
    const p = panel!;
    const rows = p.cols[p.col].rows;
    if (a === "up") p.row = Math.max(0, p.row - 1);
    else if (a === "down") p.row = Math.min(rows.length - 1, p.row + 1);
    else if ((a === "left" || a === "right") && p.cols.length > 1) {
      const nc = a === "left" ? 0 : 1;
      if (nc !== p.col && p.cols[nc].rows.length) { p.col = nc; p.row = Math.min(p.row, p.cols[nc].rows.length - 1); }
    } else if (a === "ok") {
      if (search && p.onBack) { p.cols[0].pick(p.row); return; } // the search sheet decides itself
      if (rows.length && p.cols[p.col].pick(p.row) === true) return;
      closePanel();
      return;
    } else if (a === "back") { if (p.onBack) p.onBack(); else closePanel(); return; }
    paintPanel();
  }

  function slotAt(t: Element | null): Slot | null {
    const e = t ? t.closest("[data-slot]") : null;
    const s = e ? (e.getAttribute("data-slot") as Slot) : null;
    return s && slots[s] === e ? s : null;
  }
  function panelHit(t: Element | null): [number, number] | null {
    if (!panel || !t) return null;
    for (let ci = 0; ci < panel.cols.length; ci++) {
      const rows = panel.cols[ci].rows;
      for (let ri = 0; ri < rows.length; ri++) if (rows[ri].contains(t)) return [ci, ri];
    }
    return null;
  }

  function activate(s: Slot): void {
    if (s === "play") togglePlay();
    else if (s === "back") seekBy(-SEEK_BACK_S * 1000);
    else if (s === "fwd") seekBy(SEEK_FWD_S * 1000);
    else if (s === "audio") openTracks(0);
    else if (s === "subs") openTracks(1);
    else if (s === "sleep") openSleep();
    else if (s === "skip") { doSkip(); setSlot("scrub", true); }
    else if (s === "upnext") playNext();
  }

  open();
  paintChips();

  const screen: Screen = {
    el,
    action(a: Action, repeat: boolean) {
      if (panel) { panelAction(a); return true; }
      const shown = el.classList.contains("osd-on");
      hoverOver = null;
      switch (a) {
        case "playpause": if (!repeat) togglePlay(); return true;
        case "play": if (paused()) togglePlay(); return true;
        case "pause": if (!paused()) togglePlay(); return true;
        case "rw": seek(-1, repeat); return true;
        case "ff": seek(1, repeat); return true;
        case "stop": app.pop(); return true;
        case "ok":
          if (!shown) {
            // OSD hidden: OK acts on the visible Skip pill / Up Next card (the armed one), else shows the OSD
            if (!repeat && skipVisible() && !upNextVisible()) { doSkip(); return true; }
            if (!repeat && upNextVisible()) { playNext(); return true; }
            showOsd();
            return true;
          }
          if (!repeat) activate(slot);
          if (!destroyed) showOsd(paused());
          return true;
        case "left": case "right":
          // hidden OSD or the scrubber focused: seek; else move along the controls (not from Skip / Up Next)
          if (!shown || slot === "scrub") { seek(a === "left" ? -1 : 1, repeat); return true; }
          if (slot !== "skip" && slot !== "upnext") setSlot(ROW[Math.max(0, Math.min(ROW.length - 1, ROW.indexOf(slot) + (a === "left" ? -1 : 1)))]);
          showOsd(paused());
          return true;
        case "up":
          // scrubber → Skip → Up Next (Android's column above the panel)
          if (shown) {
            if (slot === "scrub") { if (skipVisible()) setSlot("skip"); else if (upNextVisible()) setSlot("upnext"); }
            else if (slot === "skip") { if (upNextVisible()) setSlot("upnext"); }
            else if (slot !== "upnext") setSlot("scrub");
          }
          showOsd(paused());
          return true;
        case "down":
          if (shown) {
            if (slot === "upnext") setSlot(skipVisible() ? "skip" : "scrub");
            else if (slot === "skip") setSlot("scrub");
            else if (slot === "scrub") setSlot("play");
          }
          showOsd(paused());
          return true;
        case "back":
          if (pending !== null) { pending = null; if (commitTimer) clearTimeout(commitTimer); showOsd(); return true; }
          if (shown && !paused()) { el.classList.remove("osd-on"); setSlot("play"); return true; }
          if (upNextVisible()) { dismissUpNext(); return true; } // Back cancels Up Next before it leaves
          return false;
        default: return false;
      }
    },
    // Magic Remote: the panel's slots (data-slot) and the track picker's rows have their own
    // focus, so hover / click are mapped here; a click on the bare picture plays / pauses.
    pointerMove(t: Element | null, at?: PointerAt) {
      if (BROWSER_BUILD && mp && mp.touchRecent()) return; // a touch's emulated hover (taps are clicks)
      if (panel) { const hit = panelHit(t); if (hit) { panel.col = hit[0]; panel.row = hit[1]; paintPanel(); } return; }
      const s = slotAt(t);
      // resting on the Skip pill / Up Next card with the OSD hidden: arm it without raising the
      // OSD (which would lift the pill away from under the pointer)
      if ((s === "skip" || s === "upnext") && !el.classList.contains("osd-on")) { hoverOver = s; paintSkip(); return; }
      hoverOver = null;
      // over the scrubber: the preview follows the pointer
      const r = s === "scrub" && at ? scrub.getBoundingClientRect() : null;
      hoverMs = r && at && r.width > 0 ? Math.max(0, Math.min(1, (at.clientX - r.left) / r.width)) * durationMs() : null;
      if (s && s !== slot) setSlot(s);
      showOsd();
    },
    pointerClick(t: Element, at?: PointerAt) {
      if (panel) {
        const hit = panelHit(t);
        if (hit) { panel.col = hit[0]; panel.row = hit[1]; panelAction("ok"); } else if (t.closest(".pp-scrim")) panelAction("back");
        return true;
      }
      // mobile mode: Back / fullscreen buttons; the scrubber is dragged (pointer events); a tap on
      // the picture toggles the controls (the TV / desktop: a click there plays / pauses)
      if (BROWSER_BUILD && mp && isMobile()) {
        const m = mp.hit(t);
        if (m === "exit") { app.pop(); return true; }
        if (m === "fullscreen") { mp.toggleFullscreen(); showOsd(paused()); return true; }
        const at = slotAt(t);
        if (at === "scrub") return true;
        if (!at && osdShown()) {
          if (!t.closest(".osd-times, .osd-tech")) { el.classList.remove("osd-on"); setSlot("play", true); }
          return true;
        }
      }
      const s = slotAt(t);
      // the Skip pill / Up Next card take a click whether or not the OSD shows
      if (s === "skip") { doSkip(); if (slot === "skip") setSlot("scrub", true); if (osdShown()) showOsd(paused()); return true; }
      if (s === "upnext") { playNext(); return true; }
      if (!el.classList.contains("osd-on")) { showOsd(); return true; }
      if (s === "scrub") {
        // jump to where the scrubber was clicked
        const r = scrub.getBoundingClientRect();
        if (at && r.width > 0) seekBy(Math.max(0, Math.min(1, (at.clientX - r.left) / r.width)) * durationMs() - realPos());
        setSlot("scrub");
      } else if (s) { setSlot(s); activate(s); }
      else togglePlay();
      showOsd(paused());
      return true;
    },
    // the app goes to the background / closes: pause, say where it stopped (a request that
    // outlives the page), give Samsung's decoder back; back in front: take it again, paused
    hidden() {
      if (destroyed || away) return;
      away = true;
      // a TV app in the background shows nothing: pause (a browser tab plays on, e.g. for its sound)
      if (platform !== "browser") { if (app.demo) demoPlaying = false; else if (!engine.paused()) engine.pause(); }
      if (started) report("progress", true);
      engine.suspend?.();
    },
    shown() {
      if (destroyed || !away) return;
      away = false;
      engine.restore?.();
      showOsd(true);
    },
    destroy() {
      if (destroyed) return; // (Up Next releases the player before the stack swaps it out)
      destroyed = true;
      searchSeq++;
      if (started) report("stop"); // while the engine still has the real position
      stopped = true; // never started: no stop, and nothing after it either
      // the server's transcode ends with the player, whether or not progress is synced
      if (triedHls && api) void api.stopTranscode(playSession);
      clearInterval(skipTimer);
      if (osdTimer) clearTimeout(osdTimer);
      if (commitTimer) clearTimeout(commitTimer);
      if (previewTimer) clearTimeout(previewTimer);
      notice.destroy();
      if (thumbs) thumbs.close();
      if (demoTimer) clearInterval(demoTimer);
      clearInterval(clockTimer);
      engine.destroy(); // release the decoder
      document.documentElement.classList.remove("video-plane");
      if (BROWSER_BUILD && mp) mp.destroy();
    },
  };
  if (BROWSER_OR_TEST) screen.route = playRoute(item) ?? undefined;
  return screen;
}

/** Audio / subtitle / sleep chip (`.pc`). */
function chip(icon: string, slot: string): { el: HTMLElement; set(label: string, tag: string | null): void } {
  const label = h("span", { class: "pc-label" });
  const tag = h("span", { class: "pc-tag" });
  tag.style.display = "none";
  const el = h("div", { class: "pchip", "data-slot": slot }, glyph(icon, "pc-glyph"), label, tag);
  return {
    el,
    set(l, t) {
      if (label.textContent !== l) label.textContent = l;
      if (tag.textContent !== (t ?? "")) { tag.textContent = t ?? ""; tag.style.display = t ? "" : "none"; }
    },
  };
}

/** Transport button (`.ib` / `.ib.big`); the big one morphs play ↔ pause. */
function roundIcon(icon: string, num: string | null, big: boolean, slot: string): HTMLElement {
  const el = h("div", { class: `ib${big ? " big" : ""}`, "data-slot": slot });
  if (big) { el.appendChild(glyph(G.pause, "ib-glyph ib-pause")); el.appendChild(glyph(G.play, "ib-glyph ib-play")); }
  else { el.appendChild(glyph(icon, "ib-glyph")); if (num) el.appendChild(h("span", { class: "ib-num", text: num })); }
  return el;
}
