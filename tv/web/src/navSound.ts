/**
 * The navigation chime, as on Android (ui/components/NavSound.kt): LumenTV's 1.0 s "beam" on
 * every focus move — but only for real remote moves (an arrow pressed within 400 ms; never on
 * launch, data loads or programmatic focus), at most every 90 ms while a key repeats, and quick
 * moves overlap their tails instead of cutting off. Web Audio: the sound (Android's own
 * nav_move.flac) is decoded once; each play is
 * a tiny buffer source through a gain node. Settings → Sound: on / off and Low / Medium / High.
 * The file ships next to app.js (Vite emits it); XHR loads it, which works from file:// in the
 * TV packages (fetch() doesn't there).
 * It sounds only while the device's sound output is known to run at the right speed (soundClock.ts):
 * measured from the first arrow press on, so the first second is quiet, and while the user moves.
 */
import chimeUrl from "./assets/nav_move.flac";
import { BROWSER_BUILD } from "./buildTarget";
import type { MusicPlayer, PlayState } from "./music/player";
import { measure, UNMEASURED, type SoundClock } from "./soundClock";

export const VOLUMES: Record<string, number> = { low: 0.3, medium: 0.55, high: 0.85 };

type Ctx = AudioContext;
type Win = Window & { webkitAudioContext?: new () => Ctx };

let ctx: Ctx | null = null;
let buffer: AudioBuffer | null = null;
let loading = false;
let lastMoveAt = 0;
let lastPlayAt = 0;
let enabled = true;
let gain = VOLUMES.medium;
let quiet = false;
/** Music sounds: no chime. */
let music = false;
/** Chimes started and not over (with the context suspended: still to come). */
let live: AudioBufferSourceNode[] = [];
let clock: SoundClock = UNMEASURED;
let ticking: ReturnType<typeof setInterval> | undefined;
let stirredAt = 0;
/** The context was sent to sleep (its state says so only later). */
let asleep = false;
/** The volume to play a sample of once the speed is known. */
let sample: string | null = null;
const TICK_MS = 250;
/** Without a move for this long the context sleeps, and nothing is measured. */
const REST_MS = 10_000;

/** Pure gate (unit-tested): play when on, a user move was within 400 ms and 90 ms passed since the last chime. */
export function shouldChime(on: boolean, now: number, lastMove: number, lastPlay: number): boolean {
  return on && now - lastMove <= 400 && now - lastPlay >= 90;
}

/** Settings changed (read live, as Android does). */
export function configureNavSound(on: boolean, volume: string): void {
  enabled = on;
  gain = VOLUMES[volume] ?? VOLUMES.medium;
}

/** Load the chime as bytes (XHR: works from the TV package's file:// origin). */
function loadBytes(url: string, done: (b: ArrayBuffer) => void): void {
  const x = new XMLHttpRequest();
  x.open("GET", url);
  x.responseType = "arraybuffer";
  x.onload = () => { if (x.response && (x.status === 200 || x.status === 0)) done(x.response as ArrayBuffer); };
  x.send();
}

/** End what sounds, or waits to. */
function hush(): void { for (const s of live) try { s.stop(); } catch { /* over */ } live = []; }

/** Sound may be wanted soon: the context awake, its clock watched. */
function stir(): void {
  stirredAt = Date.now();
  ensure();
  if (!ctx) return;
  if (asleep || ctx.state === "suspended") { asleep = false; void ctx.resume(); }
  if (ticking === undefined) ticking = setInterval(tick, TICK_MS);
}
function tick(): void {
  if (!ctx) return;
  if (Date.now() - stirredAt > REST_MS) { rest(); return; }
  const before = clock.speed;
  clock = measure(clock, { wallMs: performance.now(), audioS: ctx.currentTime, running: ctx.state === "running", shown: !document.hidden });
  if (clock.speed === "wrong") { hush(); sample = null; }
  if (sample && buffer && clock.speed === "right") { const v = sample; sample = null; playSample(v); }
  if (clock.speed !== before && told) told();
}
function rest(): void {
  clearInterval(ticking);
  ticking = undefined;
  sample = null;
  clock = { ...clock, from: null, last: null };
  if (ctx && !asleep) { asleep = true; void ctx.suspend(); }
}
/** Away: who knows how the output runs when the page is back. */
function hidden(): void { if (!document.hidden) return; hush(); rest(); clock = UNMEASURED; if (told) told(); }

let told: (() => void) | null = null;
/** Settings → Sound: why there is no chime, or null; [changed] is told when that may be another answer. */
export function soundTrouble(changed?: () => void): string | null {
  if (changed) told = changed;
  const it = BROWSER_BUILD ? "device" : "TV";
  return clock.speed === "wrong" ? `This ${it}'s sound output is running slow right now. Restarting the ${it} usually helps.` : null;
}

/** Create the audio context + decode the chime (first arrow press: a user gesture, so autoplay rules allow it). */
function ensure(): void {
  if (ctx || loading) return;
  const C = window.AudioContext || (window as Win).webkitAudioContext;
  if (!C) return;
  loading = true;
  try {
    ctx = new C();
    document.addEventListener("visibilitychange", hidden);
    // callback form: Chrome 63 / 79's decodeAudioData promise support is patchy
    const c = ctx;
    loadBytes(chimeUrl, (bytes) => c.decodeAudioData(bytes, (b) => { buffer = b; }, () => { /* no chime on this TV */ }));
  } catch { ctx = null; }
}

function sound(volume: number): void {
  if (!ctx || !buffer) return;
  const src = ctx.createBufferSource();
  const g = ctx.createGain();
  g.gain.value = volume;
  src.buffer = buffer;
  src.connect(g);
  g.connect(ctx.destination);
  src.onended = () => { live = live.filter((x) => x !== src); };
  live.push(src);
  src.start(0);
}

/**
 * No chime over music: none while it plays or is about to go on (buffering, the next song), as Settings →
 * Sound says while it is paused, stopped or muted. Theme music is not meant. Android: core NavSoundRule.kt;
 * spec/cases/nav-sound.json.
 */
export function musicSilences(state: PlayState, muted: boolean): boolean {
  return !muted && (state === "playing" || state === "loading");
}

/**
 * Keep to [musicSilences] for [p]; a chime that still sounds, or waits to, when the music starts ends.
 * Told, not asked: between two songs the player's state is "paused" for a moment, and it doesn't say so.
 */
export function followMusic(p: MusicPlayer): void {
  const look = (): void => {
    const on = musicSilences(p.state, p.muted || p.volume <= 0);
    if (on && !music) hush();
    music = on;
  };
  p.listen((e) => { if (e === "state" || e === "volume") look(); });
  look();
}

/** An arrow key was pressed (main.ts): the next focus move within 400 ms may chime. */
export function markUserMove(): void {
  lastMoveAt = Date.now();
  if (!quiet && !music) stir(); // (no chime to come over a film or music: the context may sleep)
}

/** The player is open: no chime over the film (Android provides a silent NavSound to the player). */
export function setNavChimeQuiet(on: boolean): void { quiet = on; }

/** Focus moved (ui/focus.ts, the player's slots): chime if it was the user's doing. */
export function navChime(): void {
  if (quiet || music || clock.speed !== "right") return;
  const now = Date.now();
  if (!shouldChime(enabled, now, lastMoveAt, lastPlayAt)) return;
  lastPlayAt = now;
  try { sound(gain); } catch { /* ignore */ }
}

function playSample(volume: string): void { try { sound(VOLUMES[volume] ?? VOLUMES.medium); } catch { /* ignore */ } }
/** Settings → Sound: hear a volume while choosing it (also over music, as Android's PreviewChime), as soon as the output is known to run right. */
export function previewChime(volume: string): void {
  stir();
  if (buffer && clock.speed === "right") playSample(volume);
  else if (clock.speed !== "wrong") sample = volume;
}
