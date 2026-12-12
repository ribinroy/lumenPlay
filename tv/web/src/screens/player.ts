/**
 * Player: the TV's own media pipeline — <video> on LG, AVPlay on Samsung (see engine.ts); the TV
 * decodes HEVC / HDR / Dolby audio natively. The session (playback.ts: direct play, the HLS
 * fallback, resume, progress reports to Jellyfin / Emby, the transcode's end) has no DOM; this
 * screen wires it to the OSD (playerOsd.ts), the picker panels (playerPanels.ts) and the remote:
 * one seek step per press and acceleration only after a 3 s hold, the sleep timer, subtitles drawn by the app.
 *
 * The OSD is Android's (player/PlayerOsd.kt, PlayerOverlays.kt) at 2× the dp canvas. Skip intro /
 * credits / recap and the Up Next card with its countdown follow PlayerViewModel (tickSkip /
 * tickUpNext) and PlayerScreen's focus rules (skip.ts, playerSkip.ts).
 */
import { VERSION, type App, type PointerAt, type Screen } from "../app";
import type { MediaServerApi } from "../api/server";
import { artUrl, demoNextEpisode } from "../demo";
import { avplayApi, avplayEngine, html5Engine, type Engine, type EngineEvents, type Track } from "../engine";
import { formatClock, type MediaItem, type ServerSubtitle } from "../model";
import { capProblems, needsBurn, SeekHold, seekSpeed, sleepExpired, sleepVolume, startDecision } from "../policies";
import { initialSubtitleTrack, isImageCodec, type SubtitleMode } from "../trackPicker";
import { platform, type Action } from "../platform";
import { choiceOf, restoreSubtitleOn, conversionCaps, cueCss, formatTime, getBool, getNum, getStr, isLanUrl, langName, normalizeLang, P, pickAudio, pickSubtitle, allowDirectStream, burnInPolicy, getLangs, preferHevc, resumeMode, showPlaybackStats, subtitlePosition, withCaps } from "../prefs";
import { h } from "../ui/dom";
import type { Chapter } from "../chapters";
import { demoChapters, demoMarkers, demoThumbnails } from "../demoPlayer";
import { activeSkip, buttonVisible, SKIP_LABEL, skippedNotice, skipPrefs, skipTarget, startOfNext, UpNextClock, upNextAt, upNextLine, type Marker, type SkipPrompt } from "../skip";
import { skipButton, upNextCard } from "./playerSkip";
import { OpenSubtitlesClient, openSubtitlesKey, type OnlineSubtitle } from "../opensubtitles";
import { rememberChoice, saveSubtitle, savedChoice, savedFor } from "../savedSubtitles";
import { awaitNewServerSubtitle, loadCues, OPENSUBTITLES, SERVER_TRACK_PREFIX, serverTrackLabel, textUrl } from "../serverSubtitles";
import { parseCues, srtToVtt, type Cue } from "../subtitleText";
import { Thumbnails } from "../trickplay";
import { navChime, setNavChimeQuiet } from "../navSound";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { playRoute } from "../routes";
import { isMobile } from "../mobile/kit";
import { mobileCueCss, playerTouch } from "../mobile/player"; // browser build only (calls behind BROWSER_BUILD)
import { PlaybackSession } from "../playback";
import { METHOD_LABEL, playerOsd, playerStatus, resolutionLabel } from "./playerOsd";
import { playerPanels, type SleepOption } from "./playerPanels";
import { episodeShelf } from "./playerShelf";
import { demoShowEpisodes } from "../demo";

/** The stage's on-screen rectangle in real pixels (AVPlay draws on the video plane, unscaled). */
function screenRect(): [number, number, number, number] {
  const stage = document.getElementById("stage");
  const r = stage ? stage.getBoundingClientRect() : { left: 0, top: 0, width: window.innerWidth, height: window.innerHeight };
  return [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)];
}

const OSD_MS = 4000;

/** playerScreen's start: apply Settings → Resume to the saved position (ResumePolicy.AUTO). */
export const START_AUTO = -1;

type Slot = "skip" | "upnext" | "scrub" | "audio" | "subs" | "sleep" | "back" | "play" | "fwd";
/** Left / Right order on the TV controls row (playerOsd: Sleep · ⏪ ▶ ⏩ · Audio · Subtitles, Android PlayerScreen). */
const ROW: Slot[] = ["sleep", "back", "play", "fwd", "audio", "subs"];

/** How long the preview stays at a committed seek (Android: ~1.2 s). */
const PREVIEW_HOLD_MS = 1200;

/**
 * After a seek-key press is released, the video seeks this late (another press meanwhile adds its
 * step to the same target and waits again: quick presses land as one seek). Android TAP_COMMIT_MS.
 */
const TAP_COMMIT_MS = 700;
/** After a real (key-repeat) hold is released, the video seeks this soon (Android RELEASE_COMMIT_MS). */
const RELEASE_COMMIT_MS = 120;
/** While gliding, the time labels / preview refresh at most this often (the bar every frame). */
const LABEL_EVERY_MS = 50;
/** Sleep timer ran out: the OSD fades, then Home (Android PlayerScreen: 400 ms). */
const SLEEP_HOME_MS = 400;

/** A subtitle downloaded from OpenSubtitles (or saved from an earlier download). The server's own streams: serverTracks. */
interface OnlineTrack { id: string; label: string; lang: string; cues: Cue[]; vtt: string; hi: boolean; engineId?: string }

/**
 * The player for [item], starting at [startMs]: an explicit position (Details' Resume / Play from
 * start, the card menu), or [START_AUTO] — Settings → Resume decides (Ask: "Resume from X" /
 * "Start from the beginning" first, as Android's ResumePrompt).
 */
export function playerScreen(app: App, item: MediaItem, startMs: number = START_AUTO): Screen {
  // ── OSD ───────────────────────────────────────────────────────────────────────────────
  // Settings → Playback (skip lengths, direct play / conversion, quality caps) and subtitle look
  const prefs = app.store.settings();
  const SEEK_BACK_S = getNum(prefs, P.SEEK_BACK);
  const SEEK_FWD_S = getNum(prefs, P.SEEK_FORWARD);
  const view = playerOsd(item, SEEK_BACK_S, SEEK_FWD_S);
  const { osd, scrub, preview, notice, cues, audioChip, subsChip, sleepChip, back, playBtn, fwd } = view;
  /** Spinner, pulse glyph, "Reconnecting…", the error card (Android PlayerOverlays). */
  const status = playerStatus();
  const msg = status.el;
  const overlay = h("div", { class: "player-overlay" });
  // Skip intro / credits / recap + Up Next (above the OSD, under the picker panels)
  const skipBtn = skipButton();
  const card = upNextCard();
  const el = h("div", { class: "screen player" }, cues.el, osd, skipBtn.el, card.el, msg, notice.el, overlay);
  const slots: Record<Slot, HTMLElement> = { skip: skipBtn.el, upnext: card.el, scrub, audio: audioChip.el, subs: subsChip.el, sleep: sleepChip.el, back, play: playBtn, fwd };
  let slot: Slot = "play";

  // ── playback state ────────────────────────────────────────────────────────────────────
  const api: MediaServerApi | undefined = app.demo ? undefined : app.apis().find((a) => a.kind === item.kind);
  let osdTimer: ReturnType<typeof setTimeout> | undefined;
  let repeats = 0;
  /** Press vs hold of the seek keys (core SeekHold: one step per press; a hold glides, ramping after 3 s). */
  const seekHold = new SeekHold();
  /** A held seek key: the per-frame glide (Android's scrub motor); its direction, last frame time. */
  let motor: { dir: number; last: number; labelAt: number; frame: number } | null = null;
  let lastSeekDownAt = 0;
  let lastSeekUpAt = 0;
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
      if (av) el.style.backgroundImage = "none"; // the video plane shows through from here
      // first frames: the tracks first, so the start report already names the subtitle shown
      if (!session.started && !destroyed) applyTrackPrefs();
      session.playing();
      buffering(false);
      showOsd();
    },
    onPause() { showOsd(true); if (!away) session.report("progress"); },
    onTime() { tick(); },
    onEnded() { ended(); },
    onError(beforeStart) { session.error(beforeStart); },
    onBuffering(on) { buffering(on); },
    // browser build: the <video> track's cues are drawn in the app's own layer (moves above the controls)
    onCues() { if (!extSel && !srvSel && engine.activeCueText) cues.text(engine.activeCueText()); },
  };
  const poster = artUrl(item.backdrop ?? item.thumb, 1920, 1080);
  // Samsung: AVPlay (native player); LG / browsers: <video>. The backdrop shows while it opens.
  const av = !app.demo && platform === "tizen" ? avplayApi() : null;
  const engine: Engine = av ? avplayEngine(av, events, () => screenRect()) : html5Engine(events, poster);
  el.insertBefore(engine.el, cues.el);
  // the subtitle picked for this title last time (off included): restored before Settings decide
  const choiceSource = item.mediaSourceId ?? item.partKey ?? null;
  const savedSub = app.demo ? null : savedChoice(item.key, choiceSource);
  /** The user picked a subtitle in this session (a late restore never overrides it). */
  let userPicked = false;
  /** The track prefs ran (first frames) but the saved track wasn't there yet (server sidecars still loading). */
  let restorePending = false;
  const session = new PlaybackSession({
    item, api, engine,
    sync: app.store.settings().syncProgress,
    directPlay: getBool(prefs, P.DIRECT_PLAY),
    transcode: getBool(prefs, P.TRANSCODE),
    withCaps: (url, a) => withCaps(url, a.kind, conversionCaps(prefs, isLanUrl(a.cfg.baseUrl))),
    stream: { directStream: allowDirectStream(prefs), preferHevc: preferHevc(prefs) },
    // the quality caps apply to direct play too (PlaybackDecider.capProblems): over a cap, the server converts
    capReasons: api ? capProblems(item.media, conversionCaps(prefs, isLanUrl(api.cfg.baseUrl))) : [],
    position: () => positionMs(),
    paused: () => paused(),
    subtitleIndex: () => subtitleIndex(),
    say: (text) => { status.error(text || null); if (text) { status.spinner(false); status.reconnecting(false); el.classList.remove("osd-on"); } },
  });
  // downloaded subtitles: a <track> on <video>; AVPlay (local files only) and the demo draw the cues themselves
  const drawCues = app.demo || !engine.addSubtitle;
  /** Online tracks of this title; [extSel] = the one the app is drawing (drawCues mode). */
  const online: OnlineTrack[] = [];
  let extSel: string | null = null;
  el.appendChild(h("style", { text: cueCss(prefs, ".player .video") }));
  // Subtitles → Position: the cues the app draws sit at the bottom, raised or at the top (Android VideoHost)
  el.classList.add(`sub-${subtitlePosition(prefs)}`);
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

  // ── the server's subtitle streams (serverSubtitles.ts) ────────────────────────────────
  /**
   * <video> never exposes the subtitles inside the file (webOS, browsers): the server's stream
   * list stands in — text the server hands out is fetched and drawn by the app, the rest is
   * burned in. Samsung AVPlay lists the file's own tracks; of the server's streams it gets only
   * the text files next to the video (sidecars, e.g. one the server downloaded), drawn by the app.
   * The demo has none. Every server stream is one row, "srv:<index>" (saved choices, reports);
   * no subtitle is listed twice: where the pipeline does list the file's own text subtitles, those
   * rows stand for the server's embedded text streams.
   */
  const useServerSubs = !app.demo && !!api && engine.name === "html5";
  /** The pipeline lists subtitles of the file itself (not only the app's downloads). */
  const pipelineHasOwn = () => engine.tracks("text").some((t) => !online.some((o) => o.engineId === t.id));
  /**
   * Whether [s] is a row of the picker: sidecar files the app can draw always (AVPlay: only
   * those); on <video> every stream, except embedded text ones the pipeline already lists.
   */
  const listed = (s: ServerSubtitle, pipelineOwn: boolean) => {
    if (app.demo) return false;
    if (s.external) return useServerSubs || drawable(s);
    return useServerSubs && (!pipelineOwn || isImageCodec(s.codec));
  };
  /** The server's subtitle streams of the playing file (a GET first when the item came from a listing). */
  let serverSubs: ServerSubtitle[] = (item.media && item.media.subtitles) || [];
  let audioLanguage = item.media?.audioLanguage;
  /** The server subtitle the app draws (its id), or null. */
  let srvSel: string | null = null;
  const srvCues: Record<string, Cue[]> = {};

  /** Whether the app can draw [s] itself (the server hands it out as text). */
  const drawable = (s: ServerSubtitle) => !!textUrl(api, item, s);

  /**
   * The subtitle the server must draw (PlaybackDecider.needsBurn): the initial pick from the
   * server's own stream list (the title's saved choice, else TrackPicker), when Settings → Burn
   * in or the format asks for it. (The saved ids are the player's: matched by language / flags.)
   */
  function burnTarget(): string | undefined {
    const subs = serverSubs;
    if (!subs.length) return undefined;
    // the same ids and labels as the picker rows (srv:<id>), so a saved choice matches exactly
    const pick = initialSubtitleTrack(subs.map((s) => ({ ...s, id: SERVER_TRACK_PREFIX + s.id, s, title: serverTrackLabel(s).label, isImage: isImageCodec(s.codec) })), audioLanguage,
      getStr(prefs, P.SUB_MODE) as SubtitleMode, getLangs(prefs, P.SUB_LANGUAGES), navigator.language, savedSub);
    if (!pick) return undefined;
    return needsBurn(pick.s, burnInPolicy(prefs), useServerSubs ? drawable(pick.s) : !isImageCodec(pick.s.codec)) ? pick.s.id : undefined;
  }

  /** The server's subtitle streams as picker rows ("srv:<id>"). */
  function serverTracks(): Track[] {
    const burned = session.burnedSubtitle;
    const own = pipelineHasOwn();
    return serverSubs.filter((s) => listed(s, own)).map((s) => {
      const { label, tag } = serverTrackLabel(s);
      const canDraw = drawable(s);
      // drawn by the server: said on the row ("Burned in"; conversion off: it can't be shown)
      const how = canDraw ? null : getBool(prefs, P.TRANSCODE) ? "Burned in" : "Needs conversion";
      return {
        id: SERVER_TRACK_PREFIX + s.id, label, tag: [tag, how].filter(Boolean).join(" · "), lang: s.language,
        selected: canDraw ? srvSel === s.id : burned === s.id,
        isDefault: !!s.isDefault, isForced: !!s.isForced, isHearingImpaired: !!s.isHearingImpaired, isImage: isImageCodec(s.codec),
      };
    });
  }

  /**
   * Show server subtitle [id]: fetched and drawn by the app, or burned in by a new conversion.
   * False when it couldn't be applied (unknown, or burn-in with conversion off / [auto]): the
   * caller then mustn't remember it as the user's pick.
   */
  function selectServer(id: string, auto: boolean): boolean {
    const s = serverSubs.filter((x) => x.id === id)[0];
    if (!s) return false;
    const url = textUrl(api, item, s);
    if (!url) {
      if (session.burnedSubtitle === id) return true; // already in the picture
      if (auto) return false; // never convert unasked
      if (!getBool(prefs, P.TRANSCODE)) { notice.show("This subtitle needs the server's conversion — it's off in Settings → Playback"); return false; }
      clearOwnSubs();
      session.reopen(realPos(), id);
      paintChips();
      return true;
    }
    clearOwnSubs();
    if (session.burnedSubtitle !== undefined && !auto) session.reopen(realPos(), undefined); // the file again, without the burned one
    srvSel = id;
    const show = (c: Cue[]) => { if (srvSel === id && !destroyed) { cues.set(c); cues.paint(realPos()); paintChips(); } };
    if (srvCues[id]) { show(srvCues[id]); return true; }
    paintChips();
    loadCues(url, undefined, api && api.subtitleHeaders ? api.subtitleHeaders() : undefined).then((c) => { srvCues[id] = c; show(c); }, () => {
      if (srvSel !== id || destroyed) return;
      srvSel = null;
      cues.set(null);
      paintChips();
      notice.show("Couldn't load these subtitles from the server");
    });
    return true;
  }

  /** No subtitle of the app's own (pipeline tracks off, drawn cues gone). */
  function clearOwnSubs(): void {
    srvSel = null;
    extSel = null;
    cues.set(null);
    engine.selectTrack("text", null);
  }

  /** [loadServerSubs] got the server's list just now (no refresh needed). */
  let freshList = false;

  /** A listing's item has no stream list (Plex): one GET for it, at most a few seconds. */
  function loadServerSubs(): Promise<void> {
    if (!useServerSubs || !api || !api.item || (item.media && item.media.subtitles !== undefined)) return Promise.resolve();
    const get = api.item(item.id).then((full) => {
      const m = full && full.media;
      if (!full || !m) return;
      // the same file: Jellyfin / Emby list per media source (Plex: the item's first part)
      if (item.mediaSourceId && full.mediaSourceId && full.mediaSourceId !== item.mediaSourceId) return;
      serverSubs = m.subtitles || [];
      freshList = true;
      if (m.audioLanguage) audioLanguage = m.audioLanguage;
    }, () => undefined);
    return Promise.race([get, new Promise<void>((r) => setTimeout(r, 4000))]);
  }

  const durationMs = () => (app.demo ? item.durationMs ?? 0 : engine.durationMs() || item.durationMs || 0);
  const realPos = () => (app.demo ? demoPos : engine.positionMs());
  const positionMs = () => pending ?? realPos();
  const paused = () => (app.demo ? !demoPlaying : engine.paused());

  function tick(): void {
    if (el.classList.contains("osd-on")) paint();
    if (extSel || srvSel) cues.paint(realPos());
    session.tick();
    checkSleep();
  }

  function paintClock(): void {
    const fmt = (d: Date) => formatTime(d, getStr(prefs, P.CLOCK)); // Settings → Display → Clock format
    const d = durationMs();
    view.paintClock(fmt(new Date()), d > 0 ? fmt(new Date(Date.now() + Math.max(0, d - realPos()))) : null);
  }

  function paint(): void {
    const d = durationMs();
    const p = positionMs();
    const f = d > 0 ? Math.min(1, p / d) : 0;
    view.paintTimes(p, d, app.demo ? Math.min(1, f + 0.04) : bufferedFraction(), chapters, paused());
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
    if (slot !== "scrub" || p === null || panels.isOpen() || !el.classList.contains("osd-on")) { preview.hide(); return; }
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
    api.nextEpisode(item, seasonId).then((n) => { if (!destroyed) nextEp = n; }, () => undefined);
  }

  function bufferedFraction(): number {
    const v = engine.el as HTMLVideoElement;
    const d = durationMs();
    try { if (v.buffered && v.buffered.length && d > 0) return Math.min(1, (v.buffered.end(v.buffered.length - 1) * 1000) / d); } catch { /* AVPlay */ }
    return 0;
  }

  /** The server / pipeline lists audio (Android hides the Audio chip without tracks). */
  function hasAudio(): boolean {
    return engine.tracks("audio").length > 0 || !!(item.media && (item.media.audioLabel || item.media.audioCodec));
  }
  /** The controls row, Left to Right (Audio only with tracks). */
  function row(): Slot[] { return hasAudio() ? ROW : ROW.filter((x) => x !== "audio"); }

  function paintChips(): void {
    const audioOn = hasAudio();
    audioChip.el.style.display = audioOn ? "" : "none";
    if (!audioOn && slot === "audio") setSlot("subs", true);
    const a = selectedTrack("audio");
    audioChip.set(a ? a.label : item.media?.audioLabel ?? "Audio", a ? a.tag ?? null : item.media?.audioCodec ?? null);
    const t = selectedTrack("text");
    // the chip keeps only meaningful tags, Forced / SDH (Android); format, "Downloaded", where: in the sheet
    const keep = t && t.tag ? t.tag.split(" · ").filter((x) => x === "Forced" || x === "SDH").join(" · ") : "";
    subsChip.set(t ? t.label : "Off", keep || null);
    sleepChip.set(sleep === "off" ? "Sleep" : sleepLabel(), null);
    sleepChip.el.classList.toggle("accent", sleep !== "off");
    view.paintTech(session.method, techVideo(), stats());
  }

  /**
   * The tech line's picture (Android TechLines.describe): the file's resolution, codec and HDR when
   * its video plays as it is (direct play / stream); a conversion's target otherwise — the caps'
   * height (never above the file's) and the codec asked for, SDR.
   */
  function techVideo(): string[] {
    const m = item.media;
    if (session.method !== "Transcode") return [[m?.resolution, m?.videoCodec].filter(Boolean).join(" "), m?.hdr ?? ""].filter((x) => !!x);
    const cap = api ? conversionCaps(prefs, isLanUrl(api.cfg.baseUrl)).maxHeight : null;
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
    const parts = [METHOD_LABEL[session.method], m?.container ? m.container.toUpperCase() : null, video, m?.audioCodec ?? null, br, session.reasons.join(", ") || null];
    return parts.filter((x): x is string => !!x).join(" · ");
  }

  function selectedTrack(kind: "audio" | "text"): Track | undefined { return (kind === "text" ? textTracks() : engine.tracks(kind)).filter((t) => t.selected)[0]; }

  // ── subtitle tracks: the pipeline's + downloaded ones ───────────────────────────────────
  const onlineTag = (o: OnlineTrack) => (o.hi ? "SDH · Downloaded" : "Downloaded");

  function textTracks(): Track[] {
    const base = engine.tracks("text");
    // the server's streams first (the file's own), then the pipeline's / downloaded ones
    const own = serverTracks();
    const serverShown = own.some((t) => t.selected);
    if (!drawCues) {
      return own.concat(base.map((t) => {
        const o = online.filter((x) => x.engineId === t.id)[0];
        const u = o ? { ...t, label: o.label, tag: onlineTag(o), lang: o.lang } : t;
        return serverShown ? { ...u, selected: false } : u;
      }));
    }
    return own.concat(base.map((t) => (extSel || serverShown ? { ...t, selected: false } : t)))
      .concat(online.map((o) => ({ id: o.id, label: o.label, tag: onlineTag(o), lang: o.lang, selected: extSel === o.id })));
  }

  /** [auto]: the initial pick (Settings), which never starts a new conversion. False: [id] couldn't be shown. */
  function selectText(id: string | null, auto = false): boolean {
    if (id !== null && id.indexOf(SERVER_TRACK_PREFIX) === 0) return selectServer(id.slice(SERVER_TRACK_PREFIX.length), auto);
    if (srvSel !== null) { srvSel = null; cues.set(null); }
    // leaving a burned-in subtitle: the file again (without it), where it is
    if (session.burnedSubtitle !== undefined && !auto) session.reopen(realPos(), undefined);
    if (drawCues) {
      const o = id ? online.filter((x) => x.id === id)[0] : undefined;
      extSel = o ? o.id : null;
      cues.set(o ? o.cues : null);
      if (o) { engine.selectTrack("text", null); cues.paint(realPos()); return true; }
    }
    engine.selectTrack("text", id);
    return true;
  }

  /**
   * The same tracks with ids that survive a reopen (saved choices): an app-loaded track by its own
   * id ("os:…" / "srv:…") rather than the <video> pipeline's position.
   */
  function choiceTracks(): Track[] {
    if (drawCues) return textTracks();
    return textTracks().map((t) => { const o = online.filter((x) => x.engineId === t.id)[0]; return o ? { ...t, id: o.id } : t; });
  }
  /** A [choiceTracks] id → the id to select. */
  function selectIdOf(id: string): string | null { const o = online.filter((x) => x.id === id)[0]; return o ? trackIdOf(o) : id; }

  /**
   * The user picked subtitle [id] (a [textTracks] id; null = off): shown, remembered for this
   * title (restored when it opens again) and reported to the server.
   */
  function choose(id: string | null): void {
    // not applied (a subtitle that needs the conversion, which is off): nothing changed, nothing remembered
    if (!selectText(id)) { paintChips(); return; }
    userPicked = true;
    restorePending = false;
    const ids = textTracks().map((t) => t.id);
    const t = id === null ? null : choiceTracks()[ids.indexOf(id)] ?? null;
    if (!app.demo) rememberChoice(item.key, choiceSource, choiceOf(t, Date.now()));
    if (session.started) session.report("progress");
  }

  /** A track just added for the user (a download): chosen — unless the pipeline couldn't take it (never remembered as "off"). */
  function chooseAdded(o: OnlineTrack): void {
    const id = trackIdOf(o);
    if (id !== null) choose(id);
    else selectText(null);
  }

  /** The server's index of the subtitle shown (Jellyfin / Emby reports): -1 = none / a file of this TV; undefined = unknown. */
  function subtitleIndex(): number | undefined {
    if (session.burned) { const b = session.burnedSubtitle; return b !== undefined && !isNaN(Number(b)) ? Number(b) : undefined; }
    const all = choiceTracks();
    const sel = all.filter((t) => t.selected)[0];
    if (!sel) return -1;
    if (sel.id.indexOf("srv:") === 0) return Number(sel.id.slice(4));
    if (sel.id.indexOf("os:") === 0) return -1;
    // a track of the file: its server index when the pipeline lists the same embedded streams
    const embedded = serverSubs.filter((s) => !s.external);
    const own = all.filter((t) => t.id.indexOf("srv:") !== 0 && t.id.indexOf("os:") !== 0);
    const at = own.indexOf(sel);
    return own.length === embedded.length && at >= 0 && !isNaN(Number(embedded[at].id)) ? Number(embedded[at].id) : undefined;
  }

  /** The saved choice once late tracks arrived (server sidecars): if the user hasn't picked one meanwhile. */
  function retryRestore(): void {
    if (!restorePending || userPicked || session.burned) return;
    const r = restoreSubtitleOn(choiceTracks(), savedSub);
    if (!r || !("track" in r)) return;
    restorePending = false;
    // not [auto]: a saved subtitle the server must burn in may start that conversion
    if (!r.track.selected) selectText(selectIdOf(r.track.id));
    paintChips();
    if (session.started) session.report("progress");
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

  /** A subtitle just downloaded from OpenSubtitles: kept on this TV, added and switched to. */
  function downloaded(r: OnlineSubtitle, text: string): void {
    const lang = r.language ?? normalizeLang(r.languageCode) ?? r.languageCode;
    const o = addOnline({ id: `os:${r.fileId}`, label: langName(lang), lang, cues: drawCues ? parseCues(text) : [], vtt: drawCues ? "" : srtToVtt(text), hi: r.hearingImpaired });
    if (!app.demo) saveSubtitle({ id: String(r.fileId), itemKey: item.key, lang, release: r.release, hi: r.hearingImpaired, text, at: Date.now() });
    chooseAdded(o);
    paintChips();
    notice.show(`Subtitles added — ${o.label}`);
  }

  // ── the server's stream list, fresh (Jellyfin / Emby; serverSubtitles.ts) ───────────────
  const serverName = api && api.kind !== "plex" ? (api as { cfg: { serverName?: string } }).cfg.serverName || null : null;

  /**
   * On open: the server's current stream list (a subtitle downloaded since Home loaded is listed
   * too, as a row of [serverTracks]); a saved choice that only it has is restored then.
   */
  function refreshServerSubs(): void {
    const a = api;
    if (app.demo || !a || !a.subtitleStreams || freshList) return;
    a.subtitleStreams(item).then((subs) => {
      if (destroyed) return;
      serverSubs = subs;
      retryRestore();
      paintChips();
    }, () => undefined);
  }

  /** Subtitles → Search online → a server result: the server downloads it, the new stream is listed and selected. */
  function serverDownload(r: OnlineSubtitle): Promise<void> {
    const a = api;
    if (!a || !a.downloadRemoteSubtitle || !a.subtitleStreams || r.serverId === undefined) return Promise.reject(new Error("This server can't download subtitles."));
    const before = serverSubs;
    return a.downloadRemoteSubtitle(item, r.serverId)
      .then(() => awaitNewServerSubtitle(before, r.language ?? r.languageCode, () => a.subtitleStreams!(item)))
      .then((found) => {
        if (!found) throw new Error(`${serverName ?? "The server"} saved the subtitle but doesn't list it yet. Play the title again in a moment.`);
        if (destroyed) return;
        serverSubs = found.all;
        // one row per server stream: the new one is a [serverTracks] row, fetched and drawn when chosen
        choose(SERVER_TRACK_PREFIX + found.added.id);
        paintChips();
        notice.show(`Subtitles saved on ${serverName ?? "the server"} — ${serverTrackLabel(found.added).label}`);
      });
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
    committed = null;
    if (osdTimer) clearTimeout(osdTimer);
    el.classList.remove("osd-on");
    setSlot("play", true);
  }
  function hideOsd(): void { if (!paused() && !panels.isOpen() && !shelfOpen() && pending === null) { el.classList.remove("osd-on"); setSlot("play"); } }

  // ── buffering: the spinner after 350 ms (CSS), "Reconnecting…" when it lasts (Android PlayerOverlays) ──
  let stallTimer: ReturnType<typeof setTimeout> | undefined;
  /** A stall this long while playing reads as a lost connection (the pill; Android: a network retry). */
  const STALL_MS = 4000;
  function buffering(on: boolean): void {
    if (destroyed) return;
    status.spinner(on && !status.errorShown());
    if (stallTimer) { clearTimeout(stallTimer); stallTimer = undefined; }
    if (!on) { status.reconnecting(false); return; }
    if (!session.started) return; // opening: the spinner only
    if (typeof navigator !== "undefined" && navigator.onLine === false) status.reconnecting(true);
    else stallTimer = setTimeout(() => { if (!destroyed) status.reconnecting(true); }, STALL_MS);
  }

  /** Settings → Resume on the saved position (core ResumePolicy), then the media opens. */
  function open(): void {
    const d = startDecision(startMs, item.positionMs ?? 0, item.durationMs, resumeMode(prefs));
    if ("ask" in d) {
      const at = d.ask;
      if (app.demo) demoPlaying = false;
      panels.openResume(item.title, `Resume from ${formatClock(at)}`, (resume) => begin(resume ? at : 0), () => app.pop());
      return;
    }
    begin(d.at);
  }

  function begin(at: number): void {
    if (destroyed) return;
    loadExtras();
    restoreSaved();
    if (shelf) shelf.prefetch();
    if (app.demo) { demoPos = at; demoPlaying = true; session.markStarted(); showOsd(); return; }
    status.spinner(true); // until the first frames
    // the server's subtitle list first (Plex listings have none): whether one must be burned in
    void loadServerSubs().then(() => {
      if (destroyed) return;
      session.setBurnSubtitle(burnTarget());
      session.open(at);
      refreshServerSubs();
    });
  }

  /** First frames: the subtitle saved for this title, else the tracks Settings ask for (core TrackPicker). */
  function applyTrackPrefs(): void {
    const tv = navigator.language;
    const a = pickAudio(engine.tracks("audio"), prefs, tv);
    if (a && !a.selected) engine.selectTrack("audio", a.id);
    const list = choiceTracks();
    // a saved track that isn't listed yet (a stream the server lists only now) is tried again when it comes
    restorePending = !userPicked && !!savedSub && !savedSub.choice.off && restoreSubtitleOn(list, savedSub) === null;
    // saved choice > Settings ("Show subtitles automatically") > none; [auto]: never a new conversion
    // (a subtitle the server must burn in was decided before opening: burnTarget)
    const sub = userPicked ? null : pickSubtitle(list, a ? a.lang ?? null : null, prefs, tv, savedSub);
    if (userPicked) { /* picked before the first frames: keep it */ }
    else if (session.burned) { if (engine.tracks("text").some((t) => t.selected)) engine.selectTrack("text", null); } // burned in: already in the picture
    else if (sub === null) { if (textTracks().some((t) => t.selected)) selectText(null, true); }
    else if (!sub.selected) selectText(selectIdOf(sub.id), true);
    paintChips();
  }

  /**
   * Play / pause (Android KeyHandler.toggle): pausing shows the OSD (and keeps it up); resuming
   * with the OSD hidden leaves it hidden and pulses the play glyph in the middle.
   */
  function togglePlay(): void {
    const shown = osdShown();
    if (app.demo) demoPlaying = !demoPlaying;
    else if (engine.paused()) engine.play();
    else engine.pause();
    if (!shown) status.pulse(!paused());
    if (paused()) showOsd(true);
    else if (shown) showOsd();
  }

  /** A jump (a click on the scrubber): at once. */
  function seekBy(deltaMs: number): void {
    const target = clampScrub(realPos() + deltaMs);
    if (app.demo) demoPos = target; else engine.seek(target);
    afterSeek(target);
    session.report("progress");
    showOsd();
  }

  /** [ms] kept inside the title (never its last second). */
  function clampScrub(ms: number): number {
    const d = durationMs();
    return Math.max(0, Math.min(d > 0 ? d - 1000 : Infinity, ms));
  }

  /** ⏪ / ⏩ on the controls: their step added to the scrub target, one seek once the presses stop (Android). */
  function stepBy(deltaMs: number): void {
    pending = clampScrub(positionMs() + deltaMs);
    repeats = 0;
    showOsd(true);
    scheduleCommit(TAP_COMMIT_MS);
  }

  /**
   * Seek keys (Android KeyHandler.step): every press moves the scrub target by exactly the user's
   * step, however quickly presses follow each other; a hold (key repeats, core SeekHold) glides
   * it every frame at SeekRamp.speed — steady for 3 s, then ramping. The video seeks once the
   * key is released ([seekKeyUp]): [TAP_COMMIT_MS] after a press, [RELEASE_COMMIT_MS] after a hold.
   */
  function seek(dir: number, repeat: boolean): void {
    const now = Date.now();
    const holding = seekHold.keyDown(dir, repeat, now);
    lastSeekDownAt = now;
    committed = null;
    setSlot("scrub");
    if (!holding) {
      stopMotor();
      repeats = 0;
      pending = clampScrub(positionMs() + dir * 1000 * (dir > 0 ? SEEK_FWD_S : SEEK_BACK_S));
    } else if (!motor) startMotor(dir, now);
    showOsd(true);
    // the commit waits for the key-up; if that never comes (a lost key-up, replayed keys) the
    // target still lands, as after a tap (each repeat pushes it back)
    scheduleCommit(TAP_COMMIT_MS);
  }

  /** A seek key came up: the hold ends; land soon after a hold, a moment later after a tap. */
  function seekKeyUp(): void {
    seekHold.keyUp();
    lastSeekUpAt = Date.now();
    if (pending === null) return;
    scheduleCommit(motor ? RELEASE_COMMIT_MS : TAP_COMMIT_MS);
  }

  const frame: (f: () => void) => number = typeof requestAnimationFrame === "function"
    ? (f) => requestAnimationFrame(f) : (f) => setTimeout(f, 16) as unknown as number;
  const cancelFrame = (id: number) => { if (typeof cancelAnimationFrame === "function") cancelAnimationFrame(id); clearTimeout(id); };

  /** The held key's glide: the bar every frame, the labels / preview at most every [LABEL_EVERY_MS]. */
  function startMotor(dir: number, now: number): void {
    repeats = 1; // the preview follows the target exactly (no glide animation of its own)
    if (pending === null) pending = clampScrub(positionMs());
    motor = { dir, last: now, labelAt: 0, frame: 0 };
    const run = () => {
      const m = motor;
      if (!m || destroyed) return;
      const t = Date.now();
      if (lastSeekUpAt > lastSeekDownAt) { stopMotor(); paint(); return; } // released: stop at once
      const dt = Math.max(0, Math.min(50, t - m.last)); // a dropped frame never leaps
      m.last = t;
      const base = 1000 * (m.dir > 0 ? SEEK_FWD_S : SEEK_BACK_S);
      pending = clampScrub((pending === null ? realPos() : pending) + m.dir * seekSpeed(base, seekHold.heldMs(t), durationMs()) * dt);
      if (t - m.labelAt >= LABEL_EVERY_MS) { m.labelAt = t; paint(); } else view.paintBar(pending, durationMs());
      m.frame = frame(run);
    };
    motor.frame = frame(run);
  }

  function stopMotor(): void {
    if (motor) cancelFrame(motor.frame);
    motor = null;
  }

  function scheduleCommit(ms: number): void {
    if (commitTimer) clearTimeout(commitTimer);
    commitTimer = setTimeout(commit, ms);
  }

  function commit(): void {
    stopMotor();
    if (commitTimer) { clearTimeout(commitTimer); commitTimer = undefined; }
    if (pending === null) return;
    if (app.demo) demoPos = pending; else engine.seek(pending);
    afterSeek(pending);
    committed = { pos: pending, at: Date.now() };
    if (previewTimer) clearTimeout(previewTimer);
    previewTimer = setTimeout(paintPreview, PREVIEW_HOLD_MS + 20);
    pending = null;
    repeats = 0;
    session.report("progress");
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
    if (!session.started || destroyed || leaving) return;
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
    session.report("progress");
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
    if (leaving) return;
    if (nextEp && sp.autoPlayNext && !upNext.dismissed && sleep !== "end") { playNext(); return; }
    leaving = true;
    session.stop();
    app.pop();
  }

  /**
   * Up Next: report the finished episode stopped where it is, release this player (AVPlay is
   * one per app), then open the next one at its resume point or the start.
   */
  function playNext(): void { if (nextEp) playEpisode(nextEp); }

  /** Up Next and the episode shelf: [n] at its resume point (or the start), this one reported and saved first. */
  function playEpisode(n: MediaItem): void {
    if (destroyed) return;
    leaving = true;
    session.stop();
    screen.destroy!();
    const next = startOfNext(n);
    app.replaceTop(playerScreen(app, next, next.positionMs ?? 0));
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
    if (sleep === "end") { const d = durationMs(); return d > 0 ? Math.max(0, d - realPos()) : null; }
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
    sleep = "off";
    if (app.demo) demoPlaying = false; else if (!engine.paused()) engine.pause();
    session.stop();
    card.hide();
    el.classList.remove("osd-on");
    setTimeout(() => { if (!destroyed) app.popToRoot(); }, SLEEP_HOME_MS);
  }

  // ── picker panels (Audio | Subtitles + OpenSubtitles search, Sleep timer) ───────────────
  let osClient: OpenSubtitlesClient | null = null;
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

  const panels = playerPanels({
    app, item, prefs, overlay,
    audioTracks: () => engine.tracks("audio"),
    selectAudio: (id) => engine.selectTrack("audio", id),
    textTracks, selectText: choose,
    durationMs: () => durationMs(),
    gone: () => destroyed,
    client,
    sleep: () => sleep,
    setSleep(o) {
      sleep = o;
      sleepAt = typeof o === "number" ? Date.now() + o * 60_000 : 0;
      if (o === "off" && engine.setVolume) engine.setVolume(1); // (turned off inside the fade)
    },
    opened() { slots[slot].classList.remove("focused"); if (osdTimer) clearTimeout(osdTimer); },
    closed() { showOsd(); },
    downloaded,
    serverSearch: api && api.remoteSubtitles ? (langs) => api.remoteSubtitles!(item, langs) : null,
    serverLabel: api ? (api.kind === "emby" ? "Emby" : api.kind === "jellyfin" ? "Jellyfin" : "Plex") : OPENSUBTITLES,
    serverDownload,
  });

  // episodes: Down from the controls opens the shelf (playerShelf.ts); movies have none
  const shelf = episodeShelf({
    item, osd,
    load() {
      if (app.demo) return Promise.resolve(demoShowEpisodes(item));
      const a = app.apis().filter((x) => x.kind === item.kind)[0];
      return a && item.seriesId ? a.episodes({ ...item, id: item.seriesId, type: "show" }) : Promise.resolve([]);
    },
    positionMs: () => realPos(),
    durationMs: () => durationMs(),
    play: (e) => playEpisode(e),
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
    else if (s === "back") stepBy(-SEEK_BACK_S * 1000);
    else if (s === "fwd") stepBy(SEEK_FWD_S * 1000);
    else if (s === "audio") panels.openTracks(0);
    else if (s === "subs") panels.openTracks(1);
    else if (s === "sleep") panels.openSleep();
    else if (s === "skip") { doSkip(); setSlot("scrub", true); }
    else if (s === "upnext") playNext();
  }

  open();
  paintChips();

  const screen: Screen = {
    el,
    playsVideo: true, // no Details theme music over the video (src/themeMusic.ts)
    action(a: Action, repeat: boolean) {
      // the error card: OK / Back leave (Android ErrorCard)
      if (status.errorShown()) { if ((a === "ok" || a === "back") && !repeat) app.pop(); return true; }
      if (panels.isOpen()) { panels.action(a); return true; }
      if (shelf && shelf.action(a, repeat)) return true; // the episode shelf has focus
      const shown = el.classList.contains("osd-on");
      hoverOver = null;
      switch (a) {
        case "playpause": if (!repeat) togglePlay(); return true;
        case "play": if (paused()) togglePlay(); return true;
        case "pause": if (!paused()) togglePlay(); return true;
        case "rw": seek(-1, repeat); return true;
        case "ff": seek(1, repeat); return true;
        case "next": if (!repeat) playNext(); return true; // the remote's Next key: the next episode (Android MEDIA_NEXT)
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
          if (!repeat) { if (slot === "scrub" && pending !== null) commit(); else activate(slot); }
          if (!destroyed && !leaving && osdShown()) showOsd(paused() || pending !== null);
          return true;
        case "left": case "right": {
          // hidden OSD or the scrubber focused: seek; else move along the controls (not from Skip / Up Next)
          if (!shown || slot === "scrub") { seek(a === "left" ? -1 : 1, repeat); return true; }
          const r = row();
          const i = Math.max(0, r.indexOf(slot));
          if (slot !== "skip" && slot !== "upnext") setSlot(r[Math.max(0, Math.min(r.length - 1, i + (a === "left" ? -1 : 1)))]);
          showOsd(paused());
          return true;
        }
        case "up":
          if (!shown) { showOsd(paused()); return true; }
          // scrubber → Skip → Up Next (Android's column above the panel); nothing further up: the OSD hides
          if (slot === "scrub") { if (skipVisible()) setSlot("skip"); else if (upNextVisible()) setSlot("upnext"); else { dropOsd(); return true; } }
          else if (slot === "skip") { if (upNextVisible()) setSlot("upnext"); else { dropOsd(); return true; } }
          else if (slot === "upnext") { dropOsd(); return true; }
          else setSlot("scrub");
          showOsd(paused());
          return true;
        case "down":
          if (shown) {
            if (slot === "upnext") setSlot(skipVisible() ? "skip" : "scrub");
            else if (slot === "skip") setSlot("scrub");
            else if (slot === "scrub") setSlot("play");
            else if (shelf && shelf.open()) return true; // the controls row → the episode shelf
          }
          showOsd(paused());
          return true;
        case "back":
          if (pending !== null) { stopMotor(); pending = null; repeats = 0; if (commitTimer) clearTimeout(commitTimer); showOsd(paused()); return true; }
          // the OSD shown (playing or paused, Android): it hides; the next Back leaves
          if (shown) { dropOsd(); return true; }
          if (upNextVisible()) { dismissUpNext(); return true; } // Back cancels Up Next before it leaves
          return false;
        default: return false;
      }
    },
    // a seek key came up: the hold ends and the scrub lands (Android: TAP / RELEASE commit)
    keyUp(a: Action) {
      if (a === "left" || a === "right" || a === "rw" || a === "ff") seekKeyUp();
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
    shown() {
      if (destroyed || !away) return;
      away = false;
      engine.restore?.();
      showOsd(true);
    },
    destroy() {
      if (destroyed) return; // (Up Next releases the player before the stack swaps it out)
      destroyed = true;
      setNavChimeQuiet(false);
      panels.destroy();
      if (shelf) shelf.destroy();
      clearInterval(skipTimer);
      if (osdTimer) clearTimeout(osdTimer);
      if (commitTimer) clearTimeout(commitTimer);
      stopMotor();
      if (previewTimer) clearTimeout(previewTimer);
      notice.destroy();
      if (thumbs) thumbs.close();
      if (demoTimer) clearInterval(demoTimer);
      clearInterval(clockTimer);
      if (stallTimer) clearTimeout(stallTimer);
      // the stop report (where it is), the server's transcode ended, the decoder released
      session.destroy();
      document.documentElement.classList.remove("video-plane");
      if (BROWSER_BUILD && mp) mp.destroy();
    },
  };
  if (BROWSER_OR_TEST) screen.route = playRoute(item) ?? undefined;
  return screen;
}
