/**
 * Playback speed (OSD → Speed), pure: the port of :core's PlaybackSpeed.kt
 * (spec/cases/playback-speed.json binds both), and where the web player can offer it.
 * Positions and durations are always media time; at 2× a minute of media takes 30 s on the clock.
 */
import type { MediaItem } from "./model";
import type { Platform } from "./platform";
import { sameName, sameTitle } from "./titleIdentity";

export const SPEEDS: number[] = [0.75, 1, 1.25, 1.5, 1.75, 2];

/** "1×", "1.5×", "0.75×" (the chip). */
export function speedLabel(speed: number): string { return `${speed}×`; }

/** The sheet's row: "1× (Normal)", "1.5×". */
export function speedRowLabel(speed: number): string { return speed === 1 ? `${speedLabel(speed)} (Normal)` : speedLabel(speed); }

/** One choice slower ([dir] < 0) or faster; stays at the ends. */
export function speedStep(speed: number, dir: number): number {
  if (dir < 0) { const slower = SPEEDS.filter((s) => s < speed); return slower.length ? slower[slower.length - 1] : SPEEDS[0]; }
  const faster = SPEEDS.filter((s) => s > speed);
  return faster.length ? faster[0] : SPEEDS[SPEEDS.length - 1];
}

/** How long [mediaMs] of media takes on the clock at [speed]. */
export function wallMs(mediaMs: number, speed: number): number { return speed === 1 ? mediaMs : Math.trunc(mediaMs / speed); }

/** How much media passes in [wall] ms on the clock at [speed]. */
export function mediaMs(wall: number, speed: number): number { return speed === 1 ? wall : Math.trunc(wall * speed); }

/** The speed [next] starts at after [current] played at [speed]: kept for the same title and within a show; else 1×. */
export function carrySpeed(speed: number, current: MediaItem | null, next: MediaItem): number {
  return goesOn(current, next) ? speed : 1;
}

/** [next] is the same title or another episode of the show: what was set in the player (speed, quality) stays. */
export function goesOn(current: MediaItem | null, next: MediaItem): boolean {
  return !!current && (current.key === next.key || sameTitle(current, next) || sameShow(current, next));
}

function sameShow(a: MediaItem, b: MediaItem): boolean {
  if (a.type !== "episode" || b.type !== "episode") return false;
  if (a.kind === b.kind && a.serverId === b.serverId && a.seriesId && b.seriesId) return a.seriesId === b.seriesId;
  return sameName(a.seriesTitle, b.seriesTitle);
}

// ── web only: where the control can work ────────────────────────────────────────────────────

/**
 * Whether to offer the control for this engine at all:
 * - Samsung AVPlay: no. `setSpeed` takes whole trick-play factors only (±1, 2, 4, 8, 16) and is a
 *   "repeated seek" for plain http files (Samsung's AVPlay API reference): fast-forward, not playback.
 * - a <video> in a browser (a TV's too) and in the LG webOS package: yes where the element has
 *   `playbackRate`; [RateCheck] takes it back where a TV ignores it.
 * - in the LG package only below 4K. LG's specification lists "Playback speed other than 1.0: Not
 *   supported"; a webOS 6 TV drops its buffer and loads again on every change: about 2 s at 1080p,
 *   but 4K stands still for 3 – 10 s and may never come back. [SpeedStall] is the way out.
 * - trailers: never (always 1×).
 */
export function speedOffered(e: { engine: "html5" | "avplay"; platform: Platform; browserBuild: boolean; hasRate: boolean; trailer: boolean; media?: { resolution?: string; height?: number } }): boolean {
  if (e.trailer || e.engine === "avplay" || !e.hasRate) return false;
  if (e.platform === "browser" || e.browserBuild) return true;
  if (e.platform !== "webos") return false;
  const m = e.media;
  if (m?.resolution === "4K") return false;
  const height = m?.height ?? (m?.resolution ? parseInt(m.resolution, 10) || undefined : undefined);
  return height !== undefined && height <= 1080; // not known: not offered
}

/**
 * A TV that stands still at another speed: [MS] of waiting without a break = play on at 1×
 * (which revives the pipeline). A change of speed alone may take a couple of seconds.
 */
export class SpeedStall {
  static readonly MS = 6000;
  private timer: ReturnType<typeof setTimeout> | undefined;

  waiting(on: boolean, speed: number, giveUp: () => void): void {
    if (this.timer) { clearTimeout(this.timer); this.timer = undefined; }
    if (on && speed !== 1) this.timer = setTimeout(() => { this.timer = undefined; giveUp(); }, SpeedStall.MS);
  }
}

/**
 * Does the picture really run at the rate it was given? Some TV pipelines take `playbackRate` and
 * play on at 1×. Fed with every position update while playing, it answers once [WINDOW_MS] went
 * by without a pause, stall or seek (each starts the window again): false = the rate is ignored,
 * said only after two such windows in a row (an LG TV loses a second or two when the speed changes).
 */
export class RateCheck {
  static readonly WINDOW_MS = 3000;
  private from: { pos: number; at: number } | null = null;
  private misses = 0;

  reset(): void { this.from = null; this.misses = 0; }

  tick(posMs: number, nowMs: number, speed: number, steady: boolean): boolean | null {
    if (speed === 1 || !steady) { this.reset(); return null; }
    if (!this.from || posMs < this.from.pos) { this.from = { pos: posMs, at: nowMs }; return null; }
    const wall = nowMs - this.from.at;
    if (wall < RateCheck.WINDOW_MS) return null;
    const rate = (posMs - this.from.pos) / wall;
    this.from = null;
    // nearer to 1× than to what was asked for
    if (Math.abs(rate - 1) >= Math.abs(rate - speed)) { this.misses = 0; return true; }
    return ++this.misses >= 2 ? false : null;
  }
}
