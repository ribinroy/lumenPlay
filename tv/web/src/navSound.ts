/**
 * The navigation chime, as on Android (ui/components/NavSound.kt): LumenTV's 1.0 s "beam" on
 * every focus move — but only for real remote moves (an arrow pressed within 400 ms; never on
 * launch, data loads or programmatic focus), at most every 90 ms while a key repeats, and quick
 * moves overlap their tails instead of cutting off. Web Audio: the sound (Android's own
 * nav_move.flac, inlined so it needs no file:// fetch on the TVs) is decoded once; each play is
 * a tiny buffer source through a gain node. Settings → Sound: on / off and Low / Medium / High.
 */
import chime from "./assets/nav_move.flac?inline";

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

/** Pure gate (unit-tested): play when on, a user move was within 400 ms and 90 ms passed since the last chime. */
export function shouldChime(on: boolean, now: number, lastMove: number, lastPlay: number): boolean {
  return on && now - lastMove <= 400 && now - lastPlay >= 90;
}

/** Settings changed (read live, as Android does). */
export function configureNavSound(on: boolean, volume: string): void {
  enabled = on;
  gain = VOLUMES[volume] ?? VOLUMES.medium;
}

function base64ToBuffer(dataUrl: string): ArrayBuffer {
  const bin = atob(dataUrl.slice(dataUrl.indexOf(",") + 1));
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out.buffer;
}

/** Create the audio context + decode the chime (first arrow press: a user gesture, so autoplay rules allow it). */
function ensure(): void {
  if (ctx || loading) return;
  const C = window.AudioContext || (window as Win).webkitAudioContext;
  if (!C) return;
  loading = true;
  try {
    ctx = new C();
    // callback form: Chrome 63 / 79's decodeAudioData promise support is patchy
    ctx.decodeAudioData(base64ToBuffer(chime), (b) => { buffer = b; }, () => { /* no chime on this TV */ });
  } catch { ctx = null; }
}

function sound(volume: number): void {
  if (!ctx || !buffer) return;
  if (ctx.state === "suspended") void ctx.resume();
  const src = ctx.createBufferSource();
  const g = ctx.createGain();
  g.gain.value = volume;
  src.buffer = buffer;
  src.connect(g);
  g.connect(ctx.destination);
  src.start(0);
}

/** An arrow key was pressed (main.ts): the next focus move within 400 ms may chime. */
export function markUserMove(): void {
  lastMoveAt = Date.now();
  ensure();
}

/** Focus moved (ui/focus.ts, the player's slots): chime if it was the user's doing. */
export function navChime(): void {
  const now = Date.now();
  if (!shouldChime(enabled, now, lastMoveAt, lastPlayAt)) return;
  lastPlayAt = now;
  try { sound(gain); } catch { /* ignore */ }
}

/** Settings → Sound: hear a volume while choosing it (ignores the gate, as Android's PreviewChime). */
export function previewChime(volume: string): void {
  ensure();
  const play = () => { try { sound(VOLUMES[volume] ?? VOLUMES.medium); } catch { /* ignore */ } };
  if (buffer) play(); else setTimeout(play, 250);
}
