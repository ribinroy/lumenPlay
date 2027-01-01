/**
 * Player: the TV's own media pipeline — <video> on LG, AVPlay on Samsung (see engine.ts); the TV
 * decodes HEVC / HDR / Dolby audio natively. The session (playback.ts: direct play, the HLS
 * fallback, resume, progress reports to Jellyfin / Emby, the transcode's end) has no DOM; this
 * screen wires it to the OSD (playerOsd.ts), the picker panels (playerPanels.ts) and the remote:
 * presses add up and land after the key-up, a hold glides (ramping after 3 s), the sleep timer;
 * the subtitles (server streams, downloads, the saved pick) are playerSubtitles.ts.
 *
 * The OSD is Android's (player/PlayerOsd.kt, PlayerOverlays.kt) at 2× the dp canvas. Skip intro /
 * credits / recap and the Up Next card with its countdown follow PlayerViewModel (tickSkip /
 * tickUpNext) and PlayerScreen's focus rules (skip.ts, playerSkip.ts).
 */
import { kidsGate } from "../kidsState";
import { kidsBlockedScreen } from "./kids";
import type { App, PointerAt, Screen } from "../app";
import type { MediaServerApi } from "../api/server";
import { artUrl } from "../artUrl";
import { demoNextEpisode } from "../demo";
import { avplayApi, avplayEngine, html5Engine, type Engine, type EngineEvents, type Track } from "../engine";
import { formatClock, type MediaItem } from "../model";
import { sleepEndLeft, sleepExpired, sleepVolume, startDecision } from "../policies";
import { desktopKeys, platform, type Action } from "../platform";
import { bestEpisodeFile, choiceKnown, listEntry, nextEpisodeFile, ownFile, twinEpisodes } from "../titleFiles";
import { pairEpisodes, shownEpisode } from "../playableFiles";
import { cueCss, cueLayerCss, formatTime, getBool, getNum, getStr, P, allowDirectStream, preferHevc, resumeMode, showPlaybackStats, subtitlePosition, withCaps } from "../prefs";
import { h } from "../ui/dom";
import type { Chapter } from "../chapters";
import { demoChapters, demoMarkers, demoThumbnails } from "../demoPlayer";
import { activeSkip, buttonVisible, SKIP_LABEL, skippedNotice, skipPrefs, skipTarget, startOfNext, UpNextClock, upNextAt, upNextLine, type Marker, type SkipPrompt } from "../skip";
import { skipButton, upNextCard } from "./playerSkip";
import { Thumbnails } from "../trickplay";
import { navChime, setNavChimeQuiet } from "../navSound";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { itemTabName, playRoute } from "../routes";
import { isMobile } from "../mobile/kit";
import { audioCodecName } from "../audioTracks";
import { playerAudio } from "./playerAudio";
import { mobileCueCss, playerTouch } from "../mobile/player"; // browser build only (calls behind BROWSER_BUILD)
import { castConnect, castState, castTitle, onCastChange, type CastState } from "../cast"; // browser build only (calls behind BROWSER_BUILD)
import { castIcon } from "../ui/castUi";
import { PlaybackSession } from "../playback";
import { METHOD_LABEL, playerOsd, playerStatus, resolutionLabel } from "./playerOsd";
import { playerPanels, type SleepOption } from "./playerPanels";
import { playerSpeed } from "./playerSpeed";
import { playerQuality } from "./playerQuality";
import { carrySpeed, goesOn, wallMs } from "../playbackSpeed";
import { lastInput, noteInput, watchInput } from "../idle";
import { STILL_CLOSE_MS, stillWatchingNext } from "../stillWatching";
import { episodeShelf } from "./playerShelf";
import { episodeGrid, episodeGridWanted } from "./playerEpisodeGrid";
import { playerSubtitles } from "./playerSubtitles";
import { playerTogether } from "./playerTogether";
import { setPlayerFactory } from "../watchTogether/appHub";
import { SeekLanding } from "./barGlide";
import { PlayerSeek, PREVIEW_HOLD_MS } from "./playerSeek";
import { demoShowEpisodes } from "../demo";

/** The stage's on-screen rectangle in real pixels (AVPlay draws on the video plane, unscaled). */
export function screenRect(): [number, number, number, number] {
  const stage = document.getElementById("stage");
  const r = stage ? stage.getBoundingClientRect() : { left: 0, top: 0, width: window.innerWidth, height: window.innerHeight };
  return [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)];
}

const OSD_MS = 4000;

setPlayerFactory((app, item, startMs) => playerScreen(app, item, startMs));

/** playerScreen's start: apply Settings → Resume to the saved position (ResumePolicy.AUTO). */
export const START_AUTO = -1;

type Slot = "skip" | "upnext" | "scrub" | "audio" | "subs" | "sleep" | "speed" | "quality" | "together" | "back" | "play" | "fwd" | "fs";
/** Left / Right order on the TV controls row (playerOsd: Sleep · Speed · Quality · Watch together · ⏪ ▶ ⏩ · Audio · Subtitles, Android PlayerScreen);
 *  the browser build's TV / desktop layout adds Fullscreen at the end ([row]). */
const ROW: Slot[] = ["sleep", "speed", "quality", "together", "back", "play", "fwd", "audio", "subs"];

/** Sleep timer ran out: the OSD fades, then Home (Android PlayerScreen: 400 ms). */
const SLEEP_HOME_MS = 400;

/**
 * The player for [item], starting at [startMs]: an explicit position (Details' Resume / Play from
 * start, the card menu), or [START_AUTO] — Settings → Resume decides (Ask: "Resume from X" /
 * "Start from the beginning" first, as Android's ResumePrompt). [startSpeed]: the playback speed
 * carried over from the episode before, as [opts].quality.
 */
export function playerScreen(app: App, item: MediaItem, startMs: number = START_AUTO, startSpeed = 1, opts: { together?: boolean; /** The file is settled: no other entry is looked for. */ final?: boolean; quality?: string | null; /** Episodes that started by themselves in a row, this one included ("Still watching?"). */ run?: number } = {}): Screen {
  const kids = kidsGate();
  if (kids && !kids.allows(item)) return kidsBlockedScreen(app);
  item = ownFile(app, item); // several files and none chosen on the way here
  // ── OSD ───────────────────────────────────────────────────────────────────────────────
  // Settings → Playback (skip lengths, direct play / conversion, quality caps) and subtitle look
  const prefs = app.store.settings();
  const SEEK_BACK_S = getNum(prefs, P.SEEK_BACK);
  const SEEK_FWD_S = getNum(prefs, P.SEEK_FORWARD);
  const view = playerOsd(item, SEEK_BACK_S, SEEK_FWD_S, () => barMoved());
  const { osd, scrub, preview, notice, cues, audioChip, subsChip, sleepChip, speedChip, qualityChip, togetherChip, back, playBtn, fwd } = view;
  /** Spinner, pulse glyph, "Reconnecting…", the error card (Android PlayerOverlays). */
  const status = playerStatus();
  const msg = status.el;
  const overlay = h("div", { class: "player-overlay" });
  // Skip intro / credits / recap + Up Next (above the OSD, under the picker panels)
  const skipBtn = skipButton();
  const card = upNextCard();
  const el = h("div", { class: "screen player" }, cues.el, osd, skipBtn.el, card.el, msg, notice.el, overlay);
  const slots: Record<Slot, HTMLElement> = { skip: skipBtn.el, upnext: card.el, scrub, audio: audioChip.el, subs: subsChip.el, sleep: sleepChip.el, speed: speedChip.el, quality: qualityChip.el, together: togetherChip.el, back, play: playBtn, fwd, fs: view.fsBtn ?? h("div") };
  let slot: Slot = "play";
  /** A computer keyboard (browser): ↑ / ↓ moved into the controls since the OSD came up, so
   *  ← / → walk them again (as on a TV) instead of seeking. */
  let kbNav = false;
  let muted = false; // M (browser)

  // ── playback state ────────────────────────────────────────────────────────────────────
  const api: MediaServerApi | undefined = app.demo ? undefined : app.apis().find((a) => a.kind === item.kind);
  let osdTimer: ReturnType<typeof setTimeout> | undefined;
  /** The seek keys, ⏪ / ⏩ and the scrub target (playerSeek.ts). */
  const seeker = new PlayerSeek({
    backMs: () => SEEK_BACK_S * 1000,
    fwdMs: () => SEEK_FWD_S * 1000,
    durationMs: () => durationMs(),
    jumps: () => barJumps(),
    realPos: () => realPos(),
    seekVideo: (ms) => seekVideo(ms),
    afterSeek: (ms) => afterSeek(ms),
    report: () => session.report("progress"),
    focusScrub: () => setSlot("scrub"),
    showOsd: (stay) => showOsd(stay),
    paint: () => paint(),
    paintBar: (ms, d) => view.paintBar(ms, d),
    paintPreview: () => paintPreview(),
    gone: () => destroyed,
  });
  let sleep: SleepOption = "off";
  let sleepAt = 0;
  // chapters + trick-play (loaded once playback opens; the demo has its own)
  let chapters: Chapter[] = [];
  let thumbs: Thumbnails | null = null;
  /** Magic Remote over the scrubber: the position under the pointer. */
  let hoverMs: number | null = null;
  let destroyed = false;
  setNavChimeQuiet(true); // moving between the controls stays quiet over the film (until destroy)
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
  /** Leaving (ended, next episode, closed): no Up Next, no skips. */
  let leaving = false;
  /** The app is in the background (hidden → shown). */
  let away = false;
  let lastSkipTick = Date.now();
  // "Still watching?" (stillWatching.ts): input since this episode started, the question on screen
  watchInput();
  const openedAt = Date.now();
  let asking = false;
  let askTimer: ReturnType<typeof setTimeout> | undefined;
  // demo: no media — the backdrop stands in and a clock runs
  let demoPos = item.positionMs ?? 0;
  let demoPlaying = true;
  const demoTimer = app.demo ? setInterval(() => {
    if (!demoPlaying) return;
    demoPos += 500 * speed.now();
    const d = item.durationMs ?? 0;
    if (d > 0 && demoPos >= d) { demoPos = d; demoPlaying = false; ended(); return; }
    tick();
  }, 500) : undefined;
  const skipTimer = setInterval(skipTick, 250);
  const cueTimer = setInterval(paintCues, 100);
  const clockTimer = setInterval(() => { if (el.classList.contains("osd-on")) paintClock(); checkSleep(); }, 1000);

  const events: EngineEvents = {
    onPlaying() {
      // played from outside (a headset, the browser's media keys) while it asks: that's a yes
      if (asking) { if (nextEp) playEpisode(nextEp); return; }
      // the first frames: the opening backdrop goes (AVPlay: the video plane shows through from here)
      el.style.backgroundImage = "none";
      el.classList.add("p-started");
      // first frames: the tracks first, so the start report already names the subtitle shown
      if (!session.started && !destroyed) applyTrackPrefs();
      else if (!destroyed) { audio.apply(); subs.reopened(); paintChips(); } // reopened: the file starts on its own default track
      session.playing();
      quality.playing();
      speed.playing();
      buffering(false);
      showOsd();
    },
    onPause() { if (!asking) showOsd(true); if (!away) session.report("progress"); },
    onTime() { tick(); },
    onEnded() { ended(); },
    onError(beforeStart) { if (!asking) session.error(beforeStart); },
    onBuffering(on) { buffering(on); },
    // browser build: the <video> track's cues are drawn in the app's own layer (moves above the controls)
    onCues() { if (!subs.drawing() && engine.activeCueText) cues.text(engine.activeCueText()); },
  };
  const poster = artUrl(item.backdrop ?? item.thumb, 1920, 1080);
  // Samsung: AVPlay (native player); LG / browsers: <video>. The backdrop shows while it opens — as the
  // player's own cover background (edge to edge), not as the <video>'s poster (letterboxed, like a frame).
  const av = !app.demo && platform === "tizen" ? avplayApi() : null;
  const engine: Engine = av ? avplayEngine(av, events, () => screenRect()) : html5Engine(events);
  el.insertBefore(engine.el, cues.el);
  // OSD → Speed (playerSpeed.ts): this title's, carried to the show's next episode; trailers always 1×
  let speedReady = false;
  const speed = playerSpeed({ item, demo: app.demo, engine, chip: speedChip, start: startSpeed, notice: (t) => notice.show(t), changed() { if (speedReady) { paintChips(); paintClock(); if (!speed.offered() && slot === "speed") setSlot("play", true); } } });
  speedReady = true;
  // OSD → Quality (playerQuality.ts): a limit under Settings', carried like the speed
  const quality = playerQuality({
    item, api, demo: app.demo, prefs, chip: qualityChip, start: opts.quality ?? null,
    session: () => session, realPos: () => realPos(), paused: () => paused(),
    pause: () => { if (!wt.active()) engine.pause(); }, // (a group says itself who is paused)
    keepTracks: (toFile) => { audio.keepForReopen(toFile); return subs.keepForReopen(toFile); },
    opening: () => status.spinner(true),
    notice: (t) => notice.show(t),
    changed: () => paintChips(),
  });
  const session = new PlaybackSession({
    item, api, engine,
    sync: app.store.settings().syncProgress,
    directPlay: getBool(prefs, P.DIRECT_PLAY),
    transcode: getBool(prefs, P.TRANSCODE),
    withCaps: (url, a) => withCaps(url, a.kind, quality.caps()),
    stream: { directStream: allowDirectStream(prefs), preferHevc: preferHevc(prefs) },
    // the quality caps apply to direct play too (PlaybackDecider.capProblems): over a cap, the server converts
    capReasons: api ? quality.problems() : [],
    position: () => positionMs(),
    paused: () => paused(),
    subtitleIndex: () => subs.subtitleIndex(),
    say: (text) => { status.error(text || null); if (text) { wt.leave(); status.spinner(false); status.reconnecting(false); el.classList.remove("osd-on"); } },
  });
  // subtitles: the server's streams, the pipeline's, downloaded ones; picks remembered (playerSubtitles.ts)
  // Watch together: the group drives this player, and what the user does here goes to the group
  const wt = playerTogether({
    app, item, startAt: () => (session.started ? realPos() : Math.max(0, openAt)), changed: () => togetherChanged(),
    port: {
      item,
      view: () => ({ posMs: realPos(), durationMs: durationMs(), playing: !paused(), ready: session.started && !leaving && (app.demo || engine.ready()), canRate: app.demo || speed.canTrim, snaps: !app.demo && !speed.canTrim }),
      play: () => { if (app.demo) { demoPlaying = true; paint(); } else engine.play(); },
      pause: () => { if (app.demo) { demoPlaying = false; paint(); } else engine.pause(); },
      seek: (ms) => { barJumps(); if (app.demo) demoPos = ms; else engine.seek(ms); afterSeek(ms); if (osdShown()) paint(); },
      rate: (r) => speed.trim(r),
      notice: (t) => notice.show(t),
      open: (i, ms) => replaceWith(i, ms),
      close: () => { if (destroyed) return; leaving = true; session.stop(); app.pop(); },
    },
  });
  const audio = playerAudio({ item, api, engine, prefs, session, remembers: !app.demo && item.type !== "other", realPos: () => realPos(), notice: (t) => notice.show(t), paintChips: () => paintChips() });
  const subs = playerSubtitles({ app, item, api, engine, prefs, session, cues, notice, gotAudio: (s) => audio.setStreams(s), realPos: () => realPos(), paintChips: () => paintChips(), gone: () => destroyed });
  el.appendChild(h("style", { text: cueCss(prefs, ".player .video") }));
  // Subtitles → Position: the cues the app draws sit at the bottom, raised or at the top (Android VideoHost)
  el.classList.add(`sub-${subtitlePosition(prefs)}`);
  // the same look for the cues the app draws itself (AVPlay, demo)
  el.appendChild(h("style", { text: cueLayerCss(prefs) }));
  // browser build, phones / tablets: touch OSD, scrubber drag, fullscreen (mobile/player.ts)
  const mp = BROWSER_BUILD ? playerTouch({
    el, osd, scrub, video: engine.el instanceof HTMLVideoElement ? engine.el : null, durationMs: () => durationMs(),
    scrubTo(ms, first) {
      seeker.scrubTo(ms, first);
      if (first) setSlot("scrub", true);
      showOsd(true);
    },
    scrubEnd(ok) {
      if (ok) { seeker.commit(); return; }
      seeker.dropScrub();
      showOsd();
    },
    fsChanged(on) { if (!destroyed) view.paintFullscreen(on); },
  }) : null;
  // browser: a resize across the mobile threshold re-arranges the controls (mobile/index.ts flips html.m first)
  const onResize = () => { if (!destroyed) view.syncLayout(); };
  if (BROWSER_BUILD) window.addEventListener("resize", onResize);
  // a browser that can't put the page in fullscreen: no Fullscreen button
  if (BROWSER_BUILD && view.fsBtn && !(mp && mp.pageFullscreen)) view.fsBtn.style.display = "none";
  if (BROWSER_BUILD) el.appendChild(h("style", { text: mobileCueCss(cueCss(prefs, ".player .video") + cueLayerCss(prefs)) }));
  if (av) {
    // AVPlay renders on a plane BEHIND the page: everything above it must be transparent
    document.documentElement.classList.add("video-plane");
  }
  if (poster) el.style.backgroundImage = `url("${poster}")`;

  const durationMs = () => (app.demo ? item.durationMs ?? 0 : engine.durationMs() || item.durationMs || 0);
  const realPos = () => (app.demo ? demoPos : session.reopeningAt ?? engine.positionMs());

  // ── Google Cast (browser build, Chrome, a Cast device found: src/cast.ts): top right ──
  // A device picked here takes the title over where it is (the subtitle shown goes along); the
  // player then closes (its stop report first; the receiver's reports follow).
  const castBtn = BROWSER_BUILD && item.type !== "other" ? h("div", { class: "mp-cast", role: "button", "aria-label": "Cast to a device" }) : null;
  const paintCast = (c: CastState) => {
    if (!castBtn) return;
    el.classList.toggle("has-cast", c.visible);
    castBtn.classList.toggle("on", !!c.connectedTo);
    castBtn.innerHTML = `<svg viewBox="0 0 24 24">${castIcon(!!c.connectedTo)}</svg>`;
  };
  if (castBtn) { view.osd.appendChild(castBtn); paintCast(castState()); }
  const offCast = castBtn ? onCastChange((c) => paintCast(c)) : () => undefined;
  async function castHere(): Promise<void> {
    if (!(await castConnect()) || destroyed) return;
    void castTitle(item, realPos(), api, app.store.settings().syncProgress !== false, subs.serverShown());
    app.pop();
  }
  const positionMs = () => seeker.positionMs();
  const landing = new SeekLanding();
  /** What the bar and the times show: the scrub target, a seek under way, else the video. */
  const shownMs = () => seeker.pending ?? landing.position(realPos(), () => app.demo || engine.ready());

  /** Any seek of the user's; false = the group does it, a moment later. */
  function seekVideo(ms: number): boolean {
    const group = wt.seek(ms);
    if (!group) { if (app.demo) demoPos = ms; else engine.seek(ms); }
    landing.start(ms, group);
    return !group;
  }
  /** The position is about to jump: the bar glides from where it is (hidden: from where the video is). */
  function barJumps(): void {
    if (!osdShown()) { view.bar.reset(); view.paintBar(shownMs(), durationMs()); }
    view.bar.seeked();
  }
  const paused = () => (app.demo ? !demoPlaying : engine.paused());

  function tick(): void {
    if (el.classList.contains("osd-on")) paint();
    if (subs.drawing()) cues.paint(subs.cuePos());
    session.tick();
    speed.tick(realPos(), !paused() && !waiting && seeker.pending === null);
    checkSleep();
  }

  /** Between time updates (4 a second at best): the cues the app times itself, to a tenth of a second. */
  function paintCues(): void {
    if (subs.drawing()) cues.paint(subs.cuePos());
    else if (subs.offset() !== 0) events.onCues!();
  }

  function paintClock(): void {
    const fmt = (d: Date) => formatTime(d, getStr(prefs, P.CLOCK)); // Settings → Display → Clock format
    const d = durationMs();
    view.paintClock(fmt(new Date()), d > 0 ? fmt(new Date(Date.now() + wallMs(Math.max(0, d - realPos()), speed.now()))) : null);
  }

  function paint(): void {
    const d = durationMs();
    const p = shownMs();
    const f = d > 0 ? Math.min(1, p / d) : 0;
    view.paintTimes(p, d, app.demo ? Math.min(1, f + 0.04) : bufferedFraction(), chapters, paused(),
      seeker.pending !== null && seeker.repeats > 0, el.classList.contains("mp-scrubbing") && seeker.repeats > 0);
    paintClock();
    paintPreview();
  }

  /** Where the preview points: the scrub target, the committed seek for a moment, or the pointer. */
  function previewMs(): number | null {
    const committed = seeker.committed;
    if (seeker.pending !== null) return seeker.pending;
    if (committed && Date.now() - committed.at < PREVIEW_HOLD_MS) return committed.pos;
    return hoverMs;
  }

  const previewOnKnob = () => seeker.pending !== null || (!!seeker.committed && Date.now() - seeker.committed.at < PREVIEW_HOLD_MS);
  /** The bar was drawn (every frame of a glide): the preview goes along. */
  function barMoved(): void {
    if (!el.classList.contains("previewing") || !previewOnKnob()) return;
    if (BROWSER_BUILD && mp && isMobile()) mp.placePreview(preview.el, view.barAt()); else preview.place(view.barAt());
  }

  function paintPreview(): void {
    const p = previewMs();
    const on = slot === "scrub" && p !== null && !panels.isOpen() && el.classList.contains("osd-on");
    el.classList.toggle("previewing", on); // the subtitles make room for it (player-extras.css)
    if (!on || p === null) { preview.hide(); return; }
    // a seek: it sits on the knob and moves with it; a pointer resting on the bar: it glides there by itself
    const at = previewOnKnob() ? view.barAt() : durationMs() > 0 ? p / durationMs() : 0;
    preview.show(p, durationMs(), chapters, thumbs, previewOnKnob(), at);
    if (BROWSER_BUILD && mp && isMobile()) mp.placePreview(preview.el, at);
  }

  /** Chapters + previews: from the server (one GET), or the demo's fixtures. */
  function loadExtras(): void {
    if (app.demo) {
      chapters = demoChapters(item);
      thumbs = demoThumbnails(item);
      markers = demoMarkers(item);
      nextEp = demoNextEpisode(item);
    } else if (api) {
      void api.playbackExtras(item).then((x) => {
        if (destroyed) return;
        chapters = x.chapters;
        markers = x.markers;
        lookUpNext(x.seasonId);
        thumbs = Thumbnails.create(api.thumbSource(), x.trickplay, x.chapters);
        if (thumbs) { thumbs.onLoad = () => paintPreview(); thumbs.request(positionMs()); }
        if (el.classList.contains("osd-on")) paint();
      }).catch(() => { if (!destroyed) lookUpNext(undefined); });
    }
    if (thumbs) { thumbs.onLoad = () => paintPreview(); thumbs.request(positionMs()); }
  }

  /** Episodes: the next one (GETs). Movies have none. */
  function lookUpNext(seasonId: string | undefined): void {
    if (item.type !== "episode" || !api) return;
    nextEpisodeFile(app, api, item, seasonId).then((n) => { if (!destroyed) nextEp = n; }, () => undefined);
  }

  function bufferedFraction(): number {
    const v = engine.el as HTMLVideoElement;
    const d = durationMs();
    try { if (v.buffered && v.buffered.length && d > 0) return Math.min(1, (v.buffered.end(v.buffered.length - 1) * 1000) / d); } catch { /* AVPlay */ }
    return 0;
  }

  /** The server / pipeline lists audio (Android hides the Audio chip without tracks). */
  function hasAudio(): boolean {
    return audio.tracks().length > 0 || !!(item.media && (item.media.audioLabel || item.media.audioCodec));
  }
  /** The controls row, Left to Right (Audio only with tracks). */
  function row(): Slot[] {
    const r = ROW.filter((x) => (x !== "audio" || hasAudio()) && (x !== "speed" || speed.offered()) && (x !== "quality" || quality.offered()) && (x !== "together" || wt.offered()));
    return BROWSER_BUILD && fsButton() ? r.concat("fs") : r;
  }
  /** The Fullscreen button is in the controls row (browser build, TV / desktop layout, a page that can go fullscreen). */
  function fsButton(): boolean { return BROWSER_BUILD && !!view.fsBtn && !!mp && mp.pageFullscreen && !isMobile(); }

  function paintChips(): void {
    const audioOn = hasAudio();
    audioChip.el.style.display = audioOn ? "" : "none";
    if (!audioOn && slot === "audio") setSlot("subs", true);
    const a = selectedTrack("audio");
    audioChip.set(a ? a.label : item.media?.audioLabel ?? "Audio", a ? a.tag ?? null : item.media?.audioCodec ? audioCodecName(item.media.audioCodec) : null);
    const t = selectedTrack("text");
    // the chip keeps only meaningful tags, Forced / SDH (Android); format, "Downloaded", where: in the sheet
    const keep = t && t.tag ? t.tag.split(" · ").filter((x) => x === "Forced" || x === "SDH").join(" · ") : "";
    subsChip.set(t ? t.label : "Off", keep || null);
    sleepChip.set(sleep === "off" ? "Sleep" : sleepLabel(), null);
    sleepChip.el.classList.toggle("accent", sleep !== "off");
    const wtOn = wt.offered();
    togetherChip.el.style.display = wtOn ? "" : "none";
    if (!wtOn && slot === "together") setSlot("play", true);
    togetherChip.set(wt.chip(), null);
    togetherChip.el.classList.toggle("accent", wt.active());
    speed.paintChip();
    quality.paintChip();
    if (BROWSER_BUILD) view.syncLayout(); // a resize across the mobile threshold
    view.paintTech(app.demo && quality.converted() ? "Transcode" : session.method, techVideo(), stats());
    if (BROWSER_BUILD && mp) view.paintFullscreen(mp.fullscreen());
  }

  /**
   * The tech line's picture (Android TechLines.describe): the file's resolution, codec and HDR when
   * its video plays as it is (direct play / stream); a conversion's target otherwise — the caps'
   * height (never above the file's) and the codec asked for, SDR.
   */
  function techVideo(): string[] {
    const m = item.media;
    if (!quality.converted()) return [[m?.resolution, m?.videoCodec].filter(Boolean).join(" "), m?.hdr ?? ""].filter((x) => !!x);
    const cap = quality.caps().maxHeight;
    const src = m?.height ?? (m?.resolution === "4K" ? 2160 : m?.resolution ? parseInt(m.resolution, 10) || undefined : undefined);
    const hgt = cap && src ? Math.min(cap, src) : cap ?? src;
    return [[resolutionLabel(hgt), preferHevc(prefs) ? "HEVC" : "H.264"].filter(Boolean).join(" ")];
  }

  /** Playback → Playback info overlay: method · container · picture · bitrate · why (PlayerViewModel.statsLine). */
  function stats(): string | null {
    if (!showPlaybackStats(prefs)) return null;
    const m = item.media;
    const video = [m?.height ? `${m.height}p` : m?.resolution, m?.videoCodec].filter(Boolean).join(" ") || null;
    const br = m?.bitrateKbps ? `${(m.bitrateKbps / 1000).toFixed(1)} Mbps` : null;
    const parts = [METHOD_LABEL[session.method], m?.container ? m.container.toUpperCase() : null, video, m?.audioCodec ? audioCodecName(m.audioCodec) : null, br, session.reasons.join(", ") || null];
    return parts.filter((x): x is string => !!x).join(" · ");
  }

  function selectedTrack(kind: "audio" | "text"): Track | undefined { return (kind === "text" ? subs.textTracks() : audio.tracks()).filter((t) => t.selected)[0]; }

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
    if (!osdShown() && seeker.pending === null) view.bar.reset(); // it was away: no sliding in
    el.classList.add("osd-on");
    const open = panels.isOpen() || shelfOpen();
    if (!open) slots[slot].classList.add("focused");
    paint();
    paintChips();
    if (osdTimer) clearTimeout(osdTimer);
    if (!stay && !open) osdTimer = setTimeout(hideOsd, OSD_MS);
    paintSkip();
  }
  /** Up with nothing above / Back (Android hide()): the OSD fades now, paused or not; a pending scrub still lands. */
  function dropOsd(): void {
    seeker.committed = null;
    kbNav = false;
    if (osdTimer) clearTimeout(osdTimer);
    el.classList.remove("osd-on");
    setSlot("play", true);
  }
  function hideOsd(): void { if (!paused() && !panels.isOpen() && !shelfOpen() && seeker.pending === null) { el.classList.remove("osd-on"); setSlot("play"); kbNav = false; } }

  // ── a computer keyboard (browser): ← / → seek until ↑ / ↓ move into the controls; M mutes ──
  function toggleMute(): void {
    muted = !muted;
    if (engine.el instanceof HTMLVideoElement) engine.el.muted = muted;
    notice.show(muted ? "Muted" : "Sound on");
  }

  // ── buffering: the spinner after 350 ms (CSS), "Reconnecting…" when it lasts (Android PlayerOverlays) ──
  let stallTimer: ReturnType<typeof setTimeout> | undefined;
  /** A stall this long while playing reads as a lost connection (the pill; Android: a network retry). */
  const STALL_MS = 4000;
  let waiting = false;
  function buffering(on: boolean): void {
    if (destroyed) return;
    waiting = on;
    speed.unsteady();
    speed.waiting(on && session.started);
    status.spinner(on && !status.errorShown());
    if (stallTimer) { clearTimeout(stallTimer); stallTimer = undefined; }
    if (!on) { status.reconnecting(false); return; }
    if (!session.started || session.reopeningAt !== null) return; // opening: the spinner only
    if (typeof navigator !== "undefined" && navigator.onLine === false) status.reconnecting(true);
    else stallTimer = setTimeout(() => { if (!destroyed) status.reconnecting(true); }, STALL_MS);
  }

  /**
   * An episode nobody picked a file of (a Home card, the shelf) whose show has a choice: its
   * matching file may be another library entry. One in progress goes on in the file it was started in.
   */
  function redirect(): boolean {
    if (app.demo || opts.together || item.type !== "episode" || item.fileId !== undefined || opts.final || (item.positionMs ?? 0) > 0 || startMs > 0 || !api || !api.following || !choiceKnown(app, item)) return false;
    status.spinner(true);
    void bestEpisodeFile(app, item).catch(() => item).then((best) => {
      if (destroyed) return;
      if (best.key === item.key) { begin(0); return; }
      leaving = true;
      screen.destroy!();
      app.replaceTop(playerScreen(app, best, 0, startSpeed, { final: true, quality: opts.quality, run: opts.run }));
    });
    return true;
  }

  /** Settings → Resume on the saved position (core ResumePolicy), then the media opens. */
  function open(): void {
    if (redirect()) return;
    const d = startDecision(startMs, item.positionMs ?? 0, item.durationMs, resumeMode(prefs));
    if ("ask" in d) {
      const at = d.ask;
      if (app.demo) demoPlaying = false;
      panels.openResume(item.title, `Resume from ${formatClock(at)}`, (resume) => begin(resume ? at : 0), () => app.pop());
      return;
    }
    begin(d.at);
  }

  let openAt = Math.max(0, startMs);
  function begin(at: number): void {
    if (destroyed) return;
    openAt = at;
    if (opts.together) wt.start();
    loadExtras();
    subs.restoreSaved();
    if (shelf) shelf.prefetch();
    if (app.demo) { demoPos = at; demoPlaying = true; session.markStarted(); showOsd(); return; }
    status.spinner(true); // until the first frames
    // the server's subtitle list first (Plex listings have none): whether one must be burned in
    void subs.loadServerSubs().then(() => {
      if (destroyed) return;
      audio.prepare();
      session.setBurnSubtitle(subs.burnTarget());
      session.open(at);
      subs.refreshServerSubs();
    });
  }

  /** First frames: the subtitle saved for this title, else the tracks Settings ask for (core TrackPicker). */
  function applyTrackPrefs(): void {
    subs.applyPrefs(audio.apply());
    paintChips();
  }

  /**
   * Play / pause (Android KeyHandler.toggle): pausing shows the OSD (and keeps it up); resuming
   * with the OSD hidden leaves it hidden and pulses the play glyph in the middle.
   */
  function togglePlay(): void {
    const shown = osdShown();
    if (wt.toggle()) { showOsd(paused()); return; } // everyone's
    if (app.demo) demoPlaying = !demoPlaying;
    else if (engine.paused()) engine.play();
    else engine.pause();
    if (!shown) status.pulse(!paused());
    if (paused()) showOsd(true);
    else if (shown) showOsd();
  }

  /** A jump (a click on the scrubber): at once. */
  function seekBy(deltaMs: number): void {
    const target = seeker.clamp(realPos() + deltaMs);
    barJumps();
    if (!seekVideo(target)) { showOsd(); return; }
    afterSeek(target);
    session.report("progress");
    showOsd();
  }

  // ── skip markers + Up Next (PlayerViewModel tickSkip / tickUpNext, PlayerScreen focus) ────
  const osdShown = () => el.classList.contains("osd-on");
  /** The pill shows during the first 15 s of its marker, and the whole marker with the OSD. */
  const skipVisible = () => !!skipPrompt && (skipInWindow || osdShown());
  const upNextVisible = () => upNext.shown && !!nextEp;
  const upNextAtMs = () => { const d = durationMs(); return d > 0 ? upNextAt(d, markers, sp.countdownSec, speed.now()) : Infinity; };

  /** Every 250 ms while playing: the marker under the position, auto-skip, the countdown. */
  function skipTick(): void {
    const now = Date.now();
    const dt = now - lastSkipTick;
    lastSkipTick = now;
    if (!session.started || destroyed || leaving) return;
    const pos = realPos();
    const d = durationMs() || undefined;
    if (wt.active()) nextEp = wt.upNext(nextEp); // the group's queue says what's next
    let prompt = activeSkip(markers, pos, sp, !!nextEp, d);
    // the marker OK just skipped: not again while the pipeline catches up with the seek
    if (prompt && justSkipped && justSkipped.m === prompt.marker && now - justSkipped.at < 3000) prompt = null;
    // in a group nobody is skipped by a setting of one of them: the button, for everyone
    if (prompt && prompt.auto && wt.active()) prompt = { ...prompt, auto: false };
    if (prompt && prompt.auto) {
      if (autoSkipped.indexOf(prompt.marker) < 0) {
        autoSkipped.push(prompt.marker);
        seekTo(skipTarget(prompt.marker, d));
        notice.show(skippedNotice(prompt.marker));
      }
      prompt = null;
    }
    skipPrompt = prompt;
    skipInWindow = !!prompt && buttonVisible(prompt, pos, speed.now());
    const ev = upNext.tick(pos, upNextAtMs(), !!nextEp, dt, !paused(), sleep === "end");
    if (ev === "play") { nextByItself(); return; }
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
    barJumps();
    if (!seekVideo(target)) return;
    afterSeek(target);
    session.report("progress");
    if (osdShown()) paint();
  }

  /** Any seek: back before the Up Next point → the card goes and may come back (dismissal too). */
  function afterSeek(t: number): void {
    session.seeked(t);
    speed.unsteady();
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
    if (leaving) return;
    if (nextEp && sp.autoPlayNext && !upNext.dismissed && sleep !== "end") { nextByItself(); return; }
    leaving = true;
    session.stop();
    app.pop();
  }

  /**
   * Up Next: report the finished episode stopped where it is, release this player (AVPlay is
   * one per app), then open the next one at its resume point or the start.
   */
  function playNext(run = 0): void { if (nextEp && !(wt.active() && wt.next())) playEpisode(nextEp, run); }

  /** The next episode is due and nobody asked for it: it starts, or "Still watching?" comes first. */
  function nextByItself(): void {
    const n = stillWatchingNext({ limit: getNum(prefs, P.STILL_WATCHING), run: opts.run ?? 0, touched: lastInput() > openedAt, together: wt.active(), timer: sleep !== "off" });
    if (n.ask && nextEp) askStill(nextEp); else playNext(n.run);
  }

  /** Paused, this episode reported as over (as if the next one had started): Continue, or the player closes. */
  function askStill(next: MediaItem): void {
    asking = leaving = true;
    if (app.demo) demoPlaying = false; else if (!engine.paused()) engine.pause();
    session.stop();
    card.hide();
    skipBtn.set(null);
    if (osdTimer) clearTimeout(osdTimer);
    el.classList.remove("osd-on");
    const leave = () => { if (!destroyed) app.pop(); };
    askTimer = setTimeout(leave, STILL_CLOSE_MS);
    panels.openStill(`Next: ${[next.season != null ? `S${next.season}` : null, next.episode != null ? `E${next.episode}` : null, next.title].filter(Boolean).join(" · ")}`, () => playEpisode(next), leave);
  }

  /** Up Next and the episode shelf: [n] at its resume point (or the start), this one reported and saved first. */
  function playEpisode(n: MediaItem, run = 0): void {
    if (destroyed) return;
    const next = startOfNext(n);
    if (wt.playItem(next)) return; // the group opens it
    replaceWith(next, next.positionMs ?? 0, run);
  }
  function replaceWith(next: MediaItem, at: number, run = 0): void {
    if (destroyed) return;
    leaving = true;
    session.stop();
    screen.destroy!();
    app.replaceTop(playerScreen(app, next, at, wt.active() ? 1 : carrySpeed(speed.now(), item, next), { quality: goesOn(item, next) ? quality.pick() : null, run }));
  }

  /** Someone joined / left, the group waits: the chip and an open sheet follow. */
  function togetherChanged(): void {
    if (destroyed) return;
    speed.inGroup(wt.active());
    paintChips();
    if (panels.isOpen()) panels.openTogether(wt.rows(), true);
  }

  // ── sleep timer (SleepTimer.kt) ─────────────────────────────────────────────────────────
  function sleepLabel(): string {
    if (sleep === "end") return "End";
    if (sleep === "off") return "Off";
    return `${Math.max(1, Math.ceil((sleepAt - Date.now()) / 60_000))} min`;
  }
  /** Time left on the sleep timer (null: off, or the end of a title whose length is unknown). */
  function sleepLeft(): number | null {
    if (sleep === "off") return null;
    if (sleep === "end") return sleepEndLeft(realPos(), durationMs(), speed.now());
    return Math.max(0, sleepAt - Date.now());
  }
  /**
   * Sleep timer (Android SleepController / PlaybackTimeline): the volume fades over the last
   * 10 s; once it runs out (end of the title: within its last 300 ms) playback pauses, the spot is
   * reported, the OSD fades and the app goes Home, where the TV can idle.
   */
  function checkSleep(): void {
    if (sleep === "off" || leaving) return;
    const left = sleepLeft();
    if (engine.setVolume) engine.setVolume(sleepVolume(left));
    if (sleepExpired(sleep === "end", left)) { sleepEnd(); return; }
    if (sleep !== "end" && el.classList.contains("osd-on")) sleepChip.set(sleepLabel(), null);
  }
  function sleepEnd(): void {
    leaving = true;
    wt.leave(); // asleep: the others watch on
    sleep = "off";
    if (app.demo) demoPlaying = false; else if (!engine.paused()) engine.pause();
    session.stop();
    card.hide();
    el.classList.remove("osd-on");
    setTimeout(() => { if (!destroyed) app.popToRoot(); }, SLEEP_HOME_MS);
  }

  // ── picker panels (Audio | Subtitles + the server's subtitle search, Sleep timer) ────────
  const panels = playerPanels({
    app, item, prefs, overlay,
    audioTracks: () => audio.tracks(),
    selectAudio: (id) => audio.select(id),
    timing: { offset: subs.offset, setOffset: subs.setOffset, blocked: subs.timing, showing: (on) => el.classList.toggle("timing-on", on) },
    textTracks: subs.textTracks, selectText: subs.choose,
    durationMs: () => durationMs(),
    gone: () => destroyed,
    sleep: () => sleep,
    setSleep(o) {
      sleep = o;
      sleepAt = typeof o === "number" ? Date.now() + o * 60_000 : 0;
      if (o === "off" && engine.setVolume) engine.setVolume(1); // (turned off inside the fade)
    },
    speed: () => speed.now(),
    setSpeed: (s) => speed.set(s),
    quality,
    opened() { slots[slot].classList.remove("focused"); if (osdTimer) clearTimeout(osdTimer); },
    closed() { showOsd(); },
    demoAdded: subs.demoAdded,
    serverSearch: api && api.remoteSubtitles ? (langs) => api.remoteSubtitles!(item, langs) : null,
    serverKind: item.kind,
    serverDownload: subs.serverDownload,
  });

  // episodes: Down from the controls opens the shelf (playerShelf.ts; the browser build: a
  // vertically scrolling grid, playerEpisodeGrid.ts); movies have none
  const shelfFiles: Record<string, MediaItem[]> = {};
  const shelf = (BROWSER_OR_TEST && episodeGridWanted() ? episodeGrid : episodeShelf)({
    item, osd,
    load() {
      if (app.demo) return Promise.resolve(demoShowEpisodes(item));
      const a = app.apis().filter((x) => x.kind === item.kind)[0];
      // a window around the playing one (shelfEpisodes), never the whole show: a long-running one is over the body cap
      // (one card per episode: a file listed as an episode of its own is another version of it; episodes only the show's other copy has are in too)
      return a && item.seriesId ? Promise.all([a.shelfEpisodes(item), twinEpisodes(app, item.seriesId, item).catch(() => [])]).then(([l, twins]) => pairEpisodes([l.some((e) => e.key === item.key) ? l : [item].concat(l)].concat(twins)).map((g) => { if (g.length > 1) shelfFiles[g[0].key] = g; return shownEpisode(g); })) : Promise.resolve([]);
    },
    positionMs: () => realPos(),
    durationMs: () => durationMs(),
    play: (e) => playEpisode(listEntry(app, e, shelfFiles[e.key])),
    changed(on) {
      if (on) { slots[slot].classList.remove("focused"); showOsd(true); } else showOsd(paused());
    },
  });
  function shelfOpen(): boolean { return !!shelf && shelf.isOpen(); }

  function slotAt(t: Element | null): Slot | null {
    const e = t ? t.closest("[data-slot]") : null;
    const s = e ? (e.getAttribute("data-slot") as Slot) : null;
    return s && slots[s] === e ? s : null;
  }

  function activate(s: Slot): void {
    if (s === "play") togglePlay();
    else if (s === "back") seeker.stepBy(-SEEK_BACK_S * 1000);
    else if (s === "fwd") seeker.stepBy(SEEK_FWD_S * 1000);
    else if (s === "audio") panels.openTracks(0);
    else if (s === "subs") panels.openTracks(1);
    else if (s === "sleep") panels.openSleep();
    else if (s === "together") { panels.openTogether(wt.rows()); void wt.refresh(); }
    else if (s === "speed") { if (!speed.refused()) panels.openSpeed(); }
    else if (s === "quality") panels.openQuality();
    else if (s === "fs") { if (BROWSER_BUILD && mp) mp.toggleFullscreen(); }
    else if (s === "skip") { doSkip(); setSlot("scrub", true); }
    else if (s === "upnext") playNext();
  }

  open();
  wt.attach();
  speed.inGroup(wt.active());
  paintChips();

  const screen: Screen = {
    el,
    playsVideo: true, // no Details theme music over the video (src/themeMusic.ts)
    action(a: Action, repeat: boolean) {
      noteInput();
      // any key but a seek key ends a rapid-tap streak (Left / Right along the controls row too:
      // seeking again needs Up first)
      if (a !== "left" && a !== "right" && a !== "rw" && a !== "ff") seeker.endStreak();
      // the error card: OK / Back leave (Android ErrorCard)
      if (status.errorShown()) { if ((a === "ok" || a === "back") && !repeat) app.pop(); return true; }
      // "Still watching?": the remote's Play / Next go on, Stop leaves
      if (asking && (a === "play" || a === "playpause" || a === "next")) { if (!repeat && nextEp) playEpisode(nextEp); return true; }
      if (asking && a === "stop") { app.pop(); return true; }
      if (panels.isOpen()) { panels.action(a, repeat); return true; }
      if (shelf && shelf.action(a, repeat)) return true; // the episode shelf has focus
      const shown = el.classList.contains("osd-on");
      hoverOver = null;
      switch (a) {
        case "playpause": if (!repeat) togglePlay(); return true;
        case "play": if (paused()) togglePlay(); return true;
        case "pause": if (!paused()) togglePlay(); return true;
        case "rw": seeker.seek(-1, repeat); return true;
        case "ff": seeker.seek(1, repeat); return true;
        case "next": if (!repeat) playNext(); return true; // the remote's Next key: the next episode (Android MEDIA_NEXT)
        // computer keyboard (browser, platform.ts playerKeyAction): M / F
        case "mute": if (!repeat) toggleMute(); return true;
        case "fullscreen": if (!repeat && BROWSER_BUILD && mp) mp.toggleFullscreen(); return true;
        case "slower": if (!repeat) speed.step(-1); return true;
        case "faster": if (!repeat) speed.step(1); return true;
        case "stop": app.pop(); return true;
        case "ok":
          if (!shown) {
            // OSD hidden (Android): OK acts on the visible Skip pill / Up Next card (the armed one),
            // else plays / pauses (pausing shows the OSD; resuming pulses the glyph)
            if (repeat) return true;
            if (skipVisible() && !upNextVisible()) { doSkip(); return true; }
            if (upNextVisible()) { playNext(); return true; }
            togglePlay();
            return true;
          }
          // the scrubber: OK lands a pending scrub at once, else plays / pauses
          if (!repeat) { if (slot === "scrub" && seeker.pending !== null) seeker.commit(); else activate(slot); }
          if (!destroyed && !leaving && osdShown()) showOsd(paused() || seeker.pending !== null);
          return true;
        case "left": case "right": {
          // hidden OSD or the scrubber focused: seek; else move along the controls (not from Skip / Up Next).
          // A computer keyboard seeks with the controls up too, until ↑ / ↓ moved into them.
          if (!shown || slot === "scrub" || (desktopKeys && !kbNav)) { seeker.seek(a === "left" ? -1 : 1, repeat); return true; }
          const r = row();
          const i = Math.max(0, r.indexOf(slot));
          if (slot !== "skip" && slot !== "upnext") setSlot(r[Math.max(0, Math.min(r.length - 1, i + (a === "left" ? -1 : 1)))]);
          showOsd(paused());
          return true;
        }
        case "up":
          if (!shown) { showOsd(paused()); return true; }
          kbNav = true;
          // scrubber → Skip → Up Next (Android's column above the panel); nothing further up: the OSD hides
          if (slot === "scrub") { if (skipVisible()) setSlot("skip"); else if (upNextVisible()) setSlot("upnext"); else { dropOsd(); return true; } }
          else if (slot === "skip") { if (upNextVisible()) setSlot("upnext"); else { dropOsd(); return true; } }
          else if (slot === "upnext") { dropOsd(); return true; }
          else setSlot("scrub");
          showOsd(paused());
          return true;
        case "down":
          if (shown) {
            kbNav = true;
            if (slot === "upnext") setSlot(skipVisible() ? "skip" : "scrub");
            else if (slot === "skip") setSlot("scrub");
            else if (slot === "scrub") setSlot("play");
            else if (shelf && shelf.open()) return true; // the controls row → the episode shelf
          }
          showOsd(paused());
          return true;
        case "back":
          if (seeker.pending !== null) { seeker.cancel(); showOsd(paused()); return true; }
          // Back cancels Up Next first, even with the OSD up: no auto-play into the next episode (Android)
          if (upNextVisible()) { dismissUpNext(); return true; }
          // the OSD shown (playing or paused, Android): it hides; the next Back leaves
          if (shown) { dropOsd(); return true; }
          return false;
        default: return false;
      }
    },
    // browser: the browser's Back button / the on-screen "‹ Back" leave the player (with its
    // controls up too: unlike the Back key, they never just hide them); an open panel (its own
    // history entry, src/router.ts) closes first
    pageBack() {
      if (!status.errorShown() && panels.isOpen()) { panels.action("back"); return true; }
      if (!destroyed && app.top === screen) app.pop();
      return true;
    },
    // a seek key came up: the hold ends and the scrub lands (Android: TAP / RELEASE commit)
    keyUp(a: Action) {
      if (a === "left" || a === "right" || a === "rw" || a === "ff") seeker.keyUp();
    },
    // Magic Remote: the panel's slots (data-slot) and the track picker's rows have their own
    // focus, so hover / click are mapped here; a click on the bare picture plays / pauses.
    pointerMove(t: Element | null, at?: PointerAt) {
      if (BROWSER_BUILD && mp && mp.touchRecent()) return; // a touch's emulated hover (taps are clicks)
      if (panels.isOpen()) { panels.pointerMove(t); return; }
      if (shelf && shelf.pointerMove(t)) return;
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
      if (panels.isOpen()) { panels.pointerClick(t); return true; }
      if (shelf && osdShown() && shelf.pointerClick(t)) return true;
      // mobile mode: Back / fullscreen buttons; the scrubber is dragged (pointer events); a tap on
      // the picture toggles the controls (the TV / desktop: a click there plays / pauses)
      if (BROWSER_BUILD && castBtn && t.closest(".mp-cast")) { void castHere(); return true; }
      if (BROWSER_BUILD && mp && isMobile()) {
        const m = mp.hit(t);
        if (m === "exit") { app.pop(); return true; }
        if (m === "fullscreen") { mp.toggleFullscreen(); showOsd(paused()); return true; }
        const hit = slotAt(t);
        if (hit === "scrub") return true;
        if (!hit && osdShown()) {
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
      if (session.started) session.report("progress", true);
      engine.suspend?.();
    },
    // the page itself is going (the TV closed the app, the tab closed): the stop report (where it
    // is) and the server's transcode ended, as Android's onStop — not just a progress report
    closing() {
      if (destroyed) return;
      session.closing();
    },
    shown() {
      if (destroyed || !away) return;
      away = false;
      engine.restore?.();
      if (!asking) showOsd(true);
    },
    destroy() {
      if (destroyed) return; // (Up Next releases the player before the stack swaps it out)
      destroyed = true;
      view.bar.destroy();
      setNavChimeQuiet(false);
      wt.destroy();
      panels.destroy();
      subs.flushOffset();
      clearInterval(cueTimer);
      if (shelf) shelf.destroy();
      clearInterval(skipTimer);
      if (osdTimer) clearTimeout(osdTimer);
      seeker.destroy();
      notice.destroy();
      if (thumbs) thumbs.close();
      if (demoTimer) clearInterval(demoTimer);
      clearInterval(clockTimer);
      if (stallTimer) clearTimeout(stallTimer);
      if (askTimer) clearTimeout(askTimer);
      speed.waiting(false);
      // the stop report (where it is), the server's transcode ended, the decoder released
      session.destroy();
      document.documentElement.classList.remove("video-plane");
      if (BROWSER_BUILD && mp) mp.destroy();
      if (BROWSER_BUILD) window.removeEventListener("resize", onResize);
      offCast();
    },
  };
  if (BROWSER_OR_TEST) { screen.route = playRoute(item) ?? undefined; screen.tabName = itemTabName(item); }
  // browser: the wheel / trackpad opens the episode grid from the controls and scrolls it
  if (BROWSER_OR_TEST && shelf && shelf.wheel) screen.wheel = (_dx, dy, t) => !panels.isOpen() && shelf.wheel!(dy, t);
  return screen;
}
