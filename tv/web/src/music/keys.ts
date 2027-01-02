/** Music by keyboard, remote and the system's own media controls, whatever page is open. */
import { musicBar } from "./bar";
import type { App } from "../app";
import { BROWSER_BUILD } from "../buildTarget";
import { KB, KEY } from "../platform";
import { artLost, artSrc, noCoverSrc, onArtLost } from "./parts";
import { music } from "./store";

const PREV_KEYS = [177, 10232, 424]; // keyboard, Tizen, webOS
const STEP_MS = 10_000;

/**
 * A key while something is queued and no video is up: the remote's / keyboard's media keys; on a
 * computer also Space (play / pause), M (mute), Shift + ← → (10 s), Shift + ↑ ↓ (volume), Shift + N / P
 * (next / previous). True = it was one of them. Plain arrows always move the focus.
 */
export function musicKey(app: App, e: KeyboardEvent): boolean {
  const p = music(app).player;
  if (p.queue.at < 0 || e.ctrlKey || e.metaKey || e.altKey) return false;
  const k = e.keyCode;
  const held = e.repeat;
  if (PREV_KEYS.indexOf(k) >= 0) { if (!held) p.prev(); return true; }
  switch (k) {
    case KEY.PLAY_PAUSE: if (!held) p.toggle(); return true;
    case KEY.PLAY: p.resume(); return true;
    case KEY.PAUSE: p.pause(); return true;
    case KEY.STOP: if (!held) stopMusic(app); return true;
    case KEY.NEXT_TIZEN: case KEY.NEXT_WEBOS: case KEY.NEXT_KEYBOARD: if (!held) p.next(); return true;
    case KEY.FF: p.seek(p.positionMs + STEP_MS); return true;
    case KEY.RW: p.seek(p.positionMs - STEP_MS); return true;
  }
  if (!BROWSER_BUILD) return false;
  if (k === KB.SPACE) { if (!held) p.toggle(); return true; }
  if (k === KB.M) { if (!held) p.setVolume(p.volume || 0.5, !p.muted && p.volume > 0); return true; }
  if (!e.shiftKey) return false;
  switch (k) {
    case 37: p.seek(p.positionMs - STEP_MS); return true;
    case 39: p.seek(p.positionMs + STEP_MS); return true;
    case 38: p.setVolume(p.volume + 0.05); return true;
    case 40: p.setVolume(p.volume - 0.05); return true;
    case KB.N: if (!held) p.next(); return true;
    case 80: if (!held) p.prev(); return true;
    default: return false;
  }
}

/** Stop, wherever it is asked for: with the bar's Undo. */
function stopMusic(app: App): void { const b = musicBar(app); if (b) b.stop(); else music(app).player.stop(); }

/** The song on the lock screen, in the browser's media hub, and the keys of a headset. */
export function installMediaSession(app: App): void {
  const ms = (navigator as { mediaSession?: MediaSession }).mediaSession;
  if (!BROWSER_BUILD || !ms || typeof MediaMetadata === "undefined") return;
  const p = music(app).player;
  const on = (a: MediaSessionAction, fn: ((d: MediaSessionActionDetails) => void) | null): void => { try { ms.setActionHandler(a, fn); } catch { /* not known here */ } };
  let ours = false, art = "";
  const claim = (): void => {
    if (ours) return;
    ours = true;
    on("play", () => p.resume());
    on("pause", () => p.pause());
    on("nexttrack", () => p.next());
    on("previoustrack", () => p.prev());
    on("stop", () => stopMusic(app));
    on("seekto", (d) => { if (d.seekTime !== undefined) p.seek(d.seekTime * 1000); });
  };
  /** A video is up, or nothing is queued: the controls are the page's other media's again. */
  const yieldIt = (): void => {
    if (!ours) return;
    ours = false;
    (["play", "pause", "nexttrack", "previoustrack", "seekto", "stop"] as MediaSessionAction[]).forEach((a) => on(a, null));
    ms.metadata = null;
    ms.playbackState = "none";
  };
  const sync = (): void => {
    const t = p.track;
    if (!t || app.top && app.top.playsVideo) { yieldIt(); return; }
    claim();
    const src = (artLost(t.art) ? undefined : artSrc(t.art, 480)) || noCoverSrc();
    if (!ms.metadata || ms.metadata.title !== t.title || ms.metadata.album !== t.album || src !== art) ms.metadata = new MediaMetadata({ title: t.title, artist: t.artist, album: t.album, artwork: src ? [{ src, sizes: "480x480" }] : [] });
    art = src;
    ms.playbackState = p.on ? "playing" : "paused";
  };
  p.listen((e) => { if (e === "track" || e === "state") sync(); });
  app.watch((e) => { if (e === "stack") sync(); });
  onArtLost((a) => { if (p.track && p.track.art === a) sync(); }); // the bar asked for it too: no picture there, the note here
}
