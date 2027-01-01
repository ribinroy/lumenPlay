/**
 * Playback engines. LG webOS (and browsers): the HTML5 <video> element on the TV's media
 * pipeline. Samsung Tizen: AVPlay (`webapis.avplay`) — Samsung's native player, which opens MKV,
 * multi-audio files and HEVC / HDR far more reliably than Tizen's <video>. The player screen
 * only talks to [Engine].
 */
import { BROWSER_BUILD } from "./buildTarget";
import { hlsSession, type HlsSession } from "./hls";

import { plainCue } from "./subtitleText";

export interface EngineEvents {
  onPlaying(): void;
  onPause(): void;
  onTime(): void;
  onEnded(): void;
  /** [beforeStart] = the stream never played (the player then tries the HLS fallback). */
  onError(beforeStart: boolean): void;
  /** The shown subtitle text changed (HTML5: the app draws the cues, see activeCueText). */
  onCues?(): void;
  /** Waiting for data (true) / playing again (false): the player's spinner. */
  onBuffering?(on: boolean): void;
}

export interface Engine {
  readonly el: HTMLElement;
  readonly name: "html5" | "avplay";
  /** [live]: a TV channel ([liveEndMs] tells how far it can be played). */
  load(url: string, startMs: number, live?: boolean): void;
  /** Let go of the stream; the engine stays for the next [load] (Live TV between two channels). */
  stop(): void;
  /** A live stream's newest playable moment, on [positionMs]'s scale; 0 = not known yet. */
  liveEndMs(): number;
  play(): void;
  pause(): void;
  seek(ms: number): void;
  positionMs(): number;
  /** 0 when unknown yet. */
  durationMs(): number;
  paused(): boolean;
  /** Audio / subtitle tracks the TV's pipeline exposes (may be empty: then no switching). */
  tracks(kind: "audio" | "text"): Track[];
  /** The pipeline can switch audio inside a file (Chrome and Firefox can't: the server sends the track). */
  readonly switchesAudio: boolean;
  /** Select a track ([id] null = subtitles off). */
  selectTrack(kind: "audio" | "text", id: string | null): void;
  /**
   * A downloaded subtitle (WebVTT) as a sidecar track; returns its text-track id. Only the
   * HTML5 engine has it (a `<track>`): Samsung AVPlay takes external subtitles only from a
   * local file path, so the player draws those cues itself.
   */
  addSubtitle?(vtt: string, label: string, lang: string): string | null;
  /**
   * HTML5 <video> (browser, LG / Tizen web engine): the selected subtitle track's current cues' text.
   * The browser doesn't draw it (track mode "hidden"); the player draws it in its own cue layer,
   * styled like Android's and moved above the controls while they're up. Undefined for AVPlay
   * (the player draws those cues from the text it loads itself).
   */
  activeCueText?(): string[];
  /** Watch together's catching up: this much faster / slower for a moment (1 = normal; not the user's speed, which is [setSpeed]). Unset: this pipeline can't by a few percent (AVPlay). */
  setRate?(r: number): void;
  /** Frames are there: opened, no seek running, not waiting for data. */
  ready(): boolean;
  /** The pipeline's own subtitle tracks can be shifted (Subtitles → Timing). */
  readonly shiftsSubtitles: boolean;
  /** Show the pipeline's subtitle [ms] later (negative = earlier): <video> through [activeCueText], AVPlay by itself. */
  setSubtitleOffset(ms: number): void;
  /** The player's own volume 0…1 (the sleep timer's fade-out). AVPlay has none: the TV's volume is the user's. */
  setVolume?(v: number): void;
  /**
   * Play at [rate] (1 = normal), the pitch kept, from now on and for every [load] after it. False
   * when the pipeline refuses it. Absent: the engine has no playback speed (Samsung AVPlay's
   * setSpeed is trick play: whole factors only; playbackSpeed.ts speedOffered).
   */
  setSpeed?(rate: number): boolean;
  /** The app went to the background: give the TV's decoder back (Samsung AVPlay); [restore] takes it again. */
  suspend?(): void;
  restore?(): void;
  destroy(): void;
}

export interface Track {
  id: string; label: string; tag?: string; selected: boolean;
  /** Language tag, when the pipeline gives one (Settings language preferences). */ lang?: string;
  /** Subtitle flags, when known (the server's stream list): the initial pick reads them. */
  isDefault?: boolean; isForced?: boolean; isHearingImpaired?: boolean; isImage?: boolean;
  /** The server's own name for it ("Signs & Songs"), when [label] is its language. */
  name?: string;
}

type VideoWithTracks = HTMLVideoElement & { audioTracks?: { length: number; [i: number]: { id: string; label: string; language: string; enabled: boolean } } };

const LANG: Record<string, string> = { en: "English", eng: "English", de: "German", deu: "German", ger: "German", fr: "French", fra: "French", fre: "French", es: "Spanish", spa: "Spanish", it: "Italian", ita: "Italian", ja: "Japanese", jpn: "Japanese", hi: "Hindi", hin: "Hindi", ta: "Tamil", tam: "Tamil", ml: "Malayalam", mal: "Malayalam", te: "Telugu", tel: "Telugu", nl: "Dutch", nld: "Dutch", pt: "Portuguese", por: "Portuguese", ru: "Russian", rus: "Russian", ko: "Korean", kor: "Korean", zh: "Chinese", zho: "Chinese", chi: "Chinese" };
/** "eng" → "English" (unknown codes upper-cased). Pure. */
export function languageName(code: string | undefined): string {
  if (!code) return "Unknown";
  return LANG[code.toLowerCase()] ?? (code.length <= 3 ? code.toUpperCase() : code);
}

// ── HTML5 <video> ───────────────────────────────────────────────────────────────────────────

/**
 * [ev] until [destroy]: a released pipeline still fires queued events (the `pause` its own
 * `v.pause()` queues, AVPlay callbacks in flight), which must not reach a closed player.
 */
function guarded(ev: EngineEvents): { ev: EngineEvents; kill(): void; dead(): boolean } {
  let dead = false;
  const g: EngineEvents = {
    onPlaying: () => { if (!dead) ev.onPlaying(); },
    onPause: () => { if (!dead) ev.onPause(); },
    onTime: () => { if (!dead) ev.onTime(); },
    onEnded: () => { if (!dead) ev.onEnded(); },
    onError: (b) => { if (!dead) ev.onError(b); },
    onCues: () => { if (!dead) ev.onCues?.(); },
    onBuffering: (on) => { if (!dead) ev.onBuffering?.(on); },
  };
  return { ev: g, kill: () => { dead = true; }, dead: () => dead };
}

export function html5Engine(events: EngineEvents): Engine {
  const { ev, kill } = guarded(events);
  const v = document.createElement("video");
  v.className = "video";
  v.preload = "auto";
  let started = false;
  let startAt = 0;
  let stopped = false; // [stop]: what the emptied element still reports is nobody's error
  const sidecars: string[] = [];
  let subOffset = 0; // ms, + = later
  let hls: HlsSession | null = null; // browser build: hls.js for HLS the browser can't play itself
  v.addEventListener("loadedmetadata", () => {
    const d = v.duration * 1000;
    if (startAt > 0 && (!isFinite(d) || startAt < d - 30_000) && v.currentTime < 1) v.currentTime = startAt / 1000;
  });
  v.addEventListener("playing", () => { started = true; ev.onBuffering!(false); ev.onPlaying(); });
  v.addEventListener("waiting", () => ev.onBuffering!(true));
  v.addEventListener("seeked", () => { if (v.readyState >= 3) ev.onBuffering!(false); });
  v.addEventListener("pause", () => ev.onPause());
  v.addEventListener("timeupdate", () => ev.onTime());
  v.addEventListener("ended", () => ev.onEnded());
  v.addEventListener("error", () => { if (!stopped) ev.onError(!started); });
  return {
    el: v,
    name: "html5",
    shiftsSubtitles: true,
    setSubtitleOffset(ms) { subOffset = ms; ev.onCues?.(); },
    switchesAudio: "audioTracks" in v,
    load(url, startMs, live) {
      startAt = startMs; started = false; stopped = false;
      if (BROWSER_BUILD) {
        if (hls) hls.destroy();
        hls = hlsSession(v, url, () => ev.onError(!started), live);
        if (hls) return void v.play().catch(() => undefined);
      }
      v.src = url; v.load(); void v.play().catch(() => undefined);
    },
    stop() {
      stopped = true;
      if (BROWSER_BUILD && hls) { hls.destroy(); hls = null; }
      v.pause(); v.removeAttribute("src"); v.load();
    },
    liveEndMs() {
      const s = v.seekable;
      const end = s && s.length ? s.end(s.length - 1) : NaN;
      return isFinite(end) ? end * 1000 : isFinite(v.duration) ? v.duration * 1000 : 0;
    },
    play() { void v.play().catch(() => undefined); },
    pause() { v.pause(); },
    seek(ms) { v.currentTime = ms / 1000; },
    setSpeed(rate) {
      const p = v as HTMLVideoElement & { preservesPitch?: boolean; webkitPreservesPitch?: boolean; mozPreservesPitch?: boolean };
      p.preservesPitch = p.webkitPreservesPitch = p.mozPreservesPitch = true;
      // the default too: a new source (another stream, a reconnect) starts at it
      try { v.defaultPlaybackRate = rate; v.playbackRate = rate; } catch { return false; /* NotSupportedError */ }
      return Math.abs(v.playbackRate - rate) < 0.01;
    },
    setVolume(x) { v.volume = Math.max(0, Math.min(1, x)); },
    setRate(r) { v.playbackRate = r; },
    ready() { return !v.seeking && v.readyState >= 3; },
    positionMs() { return v.currentTime * 1000; },
    durationMs() { return isFinite(v.duration) ? v.duration * 1000 : 0; },
    paused() { return v.paused; },
    tracks(kind) {
      const out: Track[] = [];
      if (kind === "audio") {
        const at = (v as VideoWithTracks).audioTracks;
        if (at) for (let i = 0; i < at.length; i++) out.push({ id: String(i), label: at[i].label || languageName(at[i].language), selected: at[i].enabled, lang: at[i].language || undefined });
      } else {
        for (let i = 0; i < v.textTracks.length; i++) {
          const t = v.textTracks[i];
          if (t.kind === "subtitles" || t.kind === "captions") out.push({ id: String(i), label: t.label || languageName(t.language), selected: t.mode === "showing" || t.mode === "hidden", lang: t.language || undefined });
        }
      }
      return out;
    },
    selectTrack(kind, id) {
      if (kind === "audio") {
        const at = (v as VideoWithTracks).audioTracks;
        if (at) for (let i = 0; i < at.length; i++) at[i].enabled = String(i) === id;
      } else for (let i = 0; i < v.textTracks.length; i++) {
        const t = v.textTracks[i];
        // "hidden" = cues load and fire cuechange, but the app draws them (activeCueText): the
        // same look as Android on every build, and they rise above the controls (a TV-drawn ::cue can't)
        t.mode = String(i) === id ? "hidden" : "disabled";
        t.oncuechange = String(i) === id ? () => ev.onCues?.() : null;
      }
      ev.onCues?.();
    },
    activeCueText() {
      for (let i = 0; i < v.textTracks.length; i++) {
        const t = v.textTracks[i];
        if (t.mode !== "hidden" || !t.activeCues) continue;
        const out: string[] = [];
        // shifted: the browser's active cues are the unshifted ones, so look the due ones up (the
        // track's cues are in start order)
        const list = (subOffset && t.cues) || t.activeCues;
        const at = v.currentTime - subOffset / 1000;
        for (let j = 0; j < list.length; j++) {
          const c = list[j] as TextTrackCue & { text?: string };
          if (subOffset) { if (c.startTime > at) break; if (c.endTime <= at) continue; }
          if (c.text) out.push(plainCue(c.text));
        }
        return out;
      }
      return [];
    },
    addSubtitle(vtt, label, lang) {
      try {
        const t = document.createElement("track");
        t.kind = "subtitles";
        t.label = label;
        t.srclang = lang;
        t.src = URL.createObjectURL(new Blob([vtt], { type: "text/vtt" }));
        sidecars.push(t.src);
        v.appendChild(t);
        for (let i = 0; i < v.textTracks.length; i++) if (v.textTracks[i] === t.track) return String(i);
      } catch { /* no sidecars on this TV */ }
      return null;
    },
    destroy() { kill(); if (BROWSER_BUILD && hls) { hls.destroy(); hls = null; } v.pause(); v.removeAttribute("src"); v.load(); sidecars.forEach((u) => { try { URL.revokeObjectURL(u); } catch { /* */ } }); },
  };
}

// ── Samsung AVPlay ──────────────────────────────────────────────────────────────────────────

/** The subset of `webapis.avplay` used here (Samsung TV Web API). */
export interface AvPlay {
  open(url: string): void;
  close(): void;
  prepareAsync(ok: () => void, fail: (e: unknown) => void): void;
  play(): void;
  pause(): void;
  stop(): void;
  seekTo(ms: number, ok?: () => void, fail?: (e: unknown) => void): void;
  getCurrentTime(): number;
  getDuration(): number;
  getState(): "NONE" | "IDLE" | "READY" | "PLAYING" | "PAUSED";
  setDisplayRect(x: number, y: number, w: number, h: number): void;
  setDisplayMethod?(m: string): void;
  setListener(l: Record<string, (...a: unknown[]) => void>): void;
  getTotalTrackInfo?(): Array<{ type: string; index: number; extra_info: string }>;
  setSelectTrack?(type: string, index: number): void;
  setSilentSubtitle?(on: boolean): void;
  /** The subtitle's delay in ms (+ = later, − = sooner); while playing or paused. */
  setSubtitlePosition?(ms: number): void;
  /** Multitasking (Tizen 2.4+): release the player while the app is in the background … */
  suspend?(): void;
  /** … and take it back at [resumeTime] ([prepare]: ready to play). */
  restore?(url: string, resumeTime?: number, prepare?: boolean): void;
  /** "GET_LIVE_DURATION": "start|end", what a live stream lets one seek in (Tizen 2.4+). */
  getStreamingProperty?(name: string): string;
}

export function avplayApi(win: unknown = window): AvPlay | null {
  const w = win as { webapis?: { avplay?: AvPlay } };
  return w.webapis?.avplay ?? null;
}

/**
 * AVPlay draws on a hardware plane behind the page; the <object type="application/avplayer">
 * marks where. [rect] maps the 1920×1080 stage to the screen's real pixels.
 */
export function avplayEngine(av: AvPlay, events: EngineEvents, rect: () => [number, number, number, number]): Engine {
  const { ev, kill, dead } = guarded(events);
  const obj = document.createElement("object");
  obj.setAttribute("type", "application/avplayer");
  obj.className = "video avplayer";
  let started = false;
  let isPaused = false;
  let pos = 0;
  let ticker: ReturnType<typeof setInterval> | undefined;
  let audioSel = -1;
  let textSel: string | null = null;
  let url = "";
  let suspended = false;
  let waiting = false; // for data
  let seeks = 0; // running
  let subOffset = 0; // ms, + = later
  /** What this stream was last told (a new one starts in sync). */
  let subApplied = 0;
  function syncSubtitle(): void {
    if (subOffset === subApplied || !started || !av.setSubtitlePosition) return;
    try { av.setSubtitlePosition(subOffset); subApplied = subOffset; } catch { /* not now: again when it plays */ }
  }

  const listener = {
    onbufferingstart: () => { waiting = true; ev.onBuffering!(true); },
    onbufferingcomplete: () => { waiting = false; seeks = 0; ev.onBuffering!(false); },
    oncurrentplaytime: (t: unknown) => { pos = Number(t) || pos; ev.onTime(); },
    onstreamcompleted: () => { try { av.stop(); } catch { /* */ } ev.onEnded(); },
    onerror: () => ev.onError(!started),
    onevent: () => undefined,
  };

  /**
   * Bumped by every [load]: a reload (e.g. a burn-in subtitle pick) closes and reopens the
   * player, but the old prepareAsync / seekTo callbacks can still arrive afterwards. Those belong
   * to a stream that's gone — they must not seek/play the new one or report its error (which
   * would wrongly switch to the HLS fallback).
   */
  let generation = 0;

  function start(startMs: number): void {
    const gen = generation;
    const stale = () => dead() || gen !== generation;
    av.prepareAsync(() => {
      if (stale()) return; // closed or reloaded while it prepared: don't start a released player
      try {
        const [x, y, w, h] = rect();
        av.setDisplayRect(x, y, w, h);
        av.setDisplayMethod?.("PLAYER_DISPLAY_MODE_LETTER_BOX");
        const go = () => { if (stale()) return; av.play(); started = true; isPaused = false; syncSubtitle(); ev.onPlaying(); };
        if (startMs > 0) av.seekTo(startMs, go, go); else go();
        if (ticker) clearInterval(ticker);
        ticker = setInterval(() => ev.onTime(), 500);
      } catch { if (!stale()) ev.onError(!started); }
    }, () => { if (!stale()) ev.onError(true); });
  }

  return {
    el: obj,
    name: "avplay",
    shiftsSubtitles: !!av.setSubtitlePosition,
    setSubtitleOffset(ms) { if (ms !== subOffset) { subOffset = ms; syncSubtitle(); } },
    switchesAudio: true,
    load(u, startMs) {
      generation++;
      started = false;
      waiting = false;
      seeks = 0;
      subApplied = 0;
      pos = startMs;
      url = u;
      try { av.stop(); av.close(); } catch { /* fresh player */ }
      try { av.open(u); av.setListener(listener); start(startMs); } catch { ev.onError(true); }
    },
    stop() {
      generation++; // (callbacks of the stream that goes are stale from here on)
      started = false;
      pos = 0;
      url = "";
      if (ticker) { clearInterval(ticker); ticker = undefined; }
      try { av.stop(); av.close(); } catch { /* nothing open */ }
    },
    liveEndMs() {
      try {
        const end = Number((av.getStreamingProperty?.("GET_LIVE_DURATION") || "").split("|")[1]);
        if (end > 0) return end;
      } catch { /* not a live stream to this model */ }
      try { return av.getDuration() || 0; } catch { return 0; }
    },
    play() { try { av.play(); isPaused = false; syncSubtitle(); ev.onPlaying(); } catch { /* */ } },
    pause() { try { av.pause(); isPaused = true; ev.onPause(); } catch { /* */ } },
    seek(ms) {
      pos = ms;
      const gen = generation;
      seeks++;
      const done = () => { if (gen === generation && seeks > 0) seeks--; };
      try { av.seekTo(Math.max(0, Math.round(ms)), done, done); } catch { done(); }
    },
    ready() { return started && !waiting && seeks === 0; },
    positionMs() { try { return av.getCurrentTime() || pos; } catch { return pos; } },
    durationMs() { try { return av.getDuration() || 0; } catch { return 0; } },
    paused() { return isPaused; },
    tracks(kind) {
      const want = kind === "audio" ? "AUDIO" : "TEXT";
      try {
        return (av.getTotalTrackInfo?.() ?? []).filter((t) => t.type === want).map((t, i) => {
          let info: Record<string, string> = {};
          try { info = JSON.parse(t.extra_info) as Record<string, string>; } catch { /* plain */ }
          const lang = languageName(info.language || info.track_lang);
          return { id: String(t.index), label: lang, lang: info.language || info.track_lang || undefined, tag: info.fourCC ? String(info.fourCC).toUpperCase() : undefined, selected: kind === "audio" ? (audioSel < 0 ? i === 0 : t.index === audioSel) : String(t.index) === textSel };
        });
      } catch { return []; }
    },
    selectTrack(kind, id) {
      try {
        if (kind === "audio" && id != null) { av.setSelectTrack?.("AUDIO", Number(id)); audioSel = Number(id); }
        else if (kind === "text") {
          if (id == null) { av.setSilentSubtitle?.(true); textSel = null; } else { av.setSilentSubtitle?.(false); av.setSelectTrack?.("TEXT", Number(id)); textSel = id; }
        }
      } catch { /* not on this model */ }
    },
    suspend() {
      if (suspended || !av.suspend || !url) return;
      try { pos = av.getCurrentTime() || pos; } catch { /* */ }
      try { av.suspend(); suspended = true; } catch { return; /* not on this model */ }
      if (ticker) { clearInterval(ticker); ticker = undefined; }
    },
    restore() {
      if (!suspended || !av.restore) return;
      suspended = false;
      try {
        av.restore(url, Math.round(pos), true);
        subApplied = 0; // (reopened: told again when it plays)
        const [x, y, w, h] = rect();
        av.setDisplayRect(x, y, w, h);
        if (!ticker) ticker = setInterval(() => ev.onTime(), 500);
      } catch { ev.onError(!started); }
    },
    destroy() {
      kill();
      if (ticker) clearInterval(ticker);
      try { av.stop(); } catch { /* */ }
      try { av.close(); } catch { /* */ }
    },
  };
}
