/**
 * Player: the TV's own media pipeline — <video> on LG, AVPlay on Samsung (see engine.ts); the TV
 * decodes HEVC / HDR / Dolby audio natively. Direct
 * play first; if the TV can't open the file, the server's HLS transcode. Resumes, seeks with
 * acceleration while the key repeats, and reports progress to Jellyfin / Emby when Settings
 * allow it (Plex stays read-only, like the Android app).
 */
import type { App, Screen } from "../app";
import type { JellyfinApi } from "../api/jellyfin";
import type { PlexApi } from "../api/plex";
import { formatClock, subtitleOf, type MediaItem } from "../model";
import type { Action } from "../platform";
import { h, serverMark } from "../ui/dom";
import { avplayApi, avplayEngine, html5Engine, type Engine, type EngineEvents } from "../engine";
import { platform } from "../platform";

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

export function playerScreen(app: App, item: MediaItem): Screen {
  const fill = h("i");
  const knob = h("b");
  const pos = h("span", { class: "t-pos" });
  const dur = h("span", { class: "t-dur" });
  const state = h("div", { class: "osd-state" });
  const msg = h("div", { class: "player-msg" });
  const osd = h("div", { class: "osd" },
    h("div", { class: "osd-top" }, serverMark(item.kind, "mark small"), h("div", { class: "osd-title" },
      h("b", { text: item.type === "episode" ? item.seriesTitle ?? item.title : item.title }),
      h("span", { text: subtitleOf(item) }))),
    h("div", { class: "osd-panel" }, state, h("div", { class: "track-bar" }, fill, knob), h("div", { class: "times" }, pos, dur)),
  );
  const el = h("div", { class: "screen player" }, osd, msg);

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
  // demo: no media — a clock runs instead
  let demoPos = item.positionMs ?? 0;
  let demoPlaying = true;
  const demoTimer = app.demo ? setInterval(() => { if (demoPlaying) { demoPos += 500; paint(); } }, 500) : undefined;

  const events: EngineEvents = {
    onPlaying() {
      msg.textContent = "";
      if (av) el.style.backgroundImage = "none"; // the video plane shows through from here
      if (!started) { started = true; report("start"); showOsd(); }
      else showOsd();
    },
    onPause() { showOsd(true); report("progress"); },
    onTime() {
      if (el.classList.contains("osd-on")) paint();
      if (started && Date.now() - lastReport > REPORT_EVERY_MS) report("progress");
    },
    onEnded() { report("stop"); app.pop(); },
    onError(beforeStart) { if (beforeStart) fallback(); else msg.textContent = "Playback stopped: the stream failed."; },
  };
  // Samsung: AVPlay (native player); LG / browsers: <video>. The backdrop shows while it opens.
  const av = platform === "tizen" ? avplayApi() : null;
  const engine: Engine = av
    ? avplayEngine(av, events, () => screenRect())
    : html5Engine(events, item.backdrop ?? item.thumb);
  el.insertBefore(engine.el, osd);
  if (av) {
    // AVPlay renders on a plane BEHIND the page: everything above it must be transparent
    document.documentElement.classList.add("video-plane");
    if (item.backdrop || item.thumb) el.style.backgroundImage = `url("${item.backdrop ?? item.thumb}")`;
  }

  const durationMs = () => (app.demo ? item.durationMs ?? 0 : engine.durationMs() || item.durationMs || 0);
  const positionMs = () => (pending ?? (app.demo ? demoPos : engine.positionMs()));
  const paused = () => (app.demo ? !demoPlaying : engine.paused());

  function paint(): void {
    const d = durationMs();
    const p = positionMs();
    const f = d > 0 ? Math.min(1, p / d) : 0;
    fill.style.width = (f * 100).toFixed(2) + "%";
    knob.style.left = (f * 100).toFixed(2) + "%";
    pos.textContent = formatClock(p);
    dur.textContent = d > 0 ? "-" + formatClock(d - p) : "";
    state.textContent = pending !== null ? (pending > (app.demo ? demoPos : engine.positionMs()) ? "▶▶" : "◀◀") : paused() ? "Paused" : "";
  }

  function showOsd(stay = false): void {
    el.classList.add("osd-on");
    paint();
    if (osdTimer) clearTimeout(osdTimer);
    if (!stay) osdTimer = setTimeout(() => { if (!paused()) el.classList.remove("osd-on"); }, OSD_MS);
  }

  function start(url: string): void {
    engine.load(url, item.positionMs ?? 0);
  }

  function open(): void {
    if (app.demo) { showOsd(); return; }
    if (!api) { msg.textContent = "This server is no longer signed in."; return; }
    const direct = api.kind === "plex" ? (api as PlexApi).directUrl(item) : (api as JellyfinApi).directUrl(item);
    if (direct) start(direct); else fallback();
  }

  function fallback(): void {
    if (triedHls || !api) { msg.textContent = "This TV can't play this file."; return; }
    triedHls = true;
    method = "Transcode";
    msg.textContent = "";
    start(api.kind === "plex" ? (api as PlexApi).hlsUrl(item, playSession) : (api as JellyfinApi).hlsUrl(item, playSession));
  }

  function report(event: "start" | "progress" | "stop"): void {
    if (!sync || !api || api.kind === "plex") return;
    lastReport = Date.now();
    void (api as JellyfinApi).report(event, item, positionMs(), paused(), playSession, method);
  }

  function togglePlay(): void {
    if (app.demo) demoPlaying = !demoPlaying;
    else if (engine.paused()) engine.play();
    else engine.pause();
    showOsd(paused());
  }

  function seek(deltaSign: number, repeat: boolean): void {
    const now = Date.now();
    repeats = repeat || now - lastSeekKey < 450 ? repeats + 1 : 0;
    lastSeekKey = now;
    const base = positionMs();
    const d = durationMs();
    pending = Math.max(0, Math.min(d > 0 ? d - 1000 : Infinity, base + deltaSign * seekStep(repeats)));
    showOsd(true);
    if (commitTimer) clearTimeout(commitTimer);
    // one real seek once the key is released (a TV pipeline re-buffers on every seek)
    commitTimer = setTimeout(commit, 500);
  }

  function commit(): void {
    if (pending === null) return;
    if (app.demo) demoPos = pending; else engine.seek(pending);
    pending = null;
    repeats = 0;
    report("progress");
    showOsd();
  }

  open();

  return {
    el,
    action(a: Action, repeat: boolean) {
      switch (a) {
        case "ok": case "playpause": if (!repeat) togglePlay(); return true;
        case "play": if (paused()) togglePlay(); return true;
        case "pause": if (!paused()) togglePlay(); return true;
        case "left": case "rw": seek(-1, repeat); return true;
        case "right": case "ff": seek(1, repeat); return true;
        case "up": case "down": showOsd(); return true;
        case "stop": app.pop(); return true;
        case "back":
          if (pending !== null) { pending = null; if (commitTimer) clearTimeout(commitTimer); showOsd(); return true; }
          return false;
        default: return false;
      }
    },
    pointerMove() { showOsd(); },
    destroy() {
      if (started) report("stop");
      if (osdTimer) clearTimeout(osdTimer);
      if (commitTimer) clearTimeout(commitTimer);
      if (demoTimer) clearInterval(demoTimer);
      engine.destroy(); // release the decoder
      document.documentElement.classList.remove("video-plane");
    },
  };
}
