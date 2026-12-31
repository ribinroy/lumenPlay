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
  return current && (current.key === next.key || sameTitle(current, next) || sameShow(current, next)) ? speed : 1;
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
 * - the LG webOS package: no. LG's specification lists "Playback speed other than 1.0: Not
 *   supported" for apps (the TV's own browser is another matter: it honours the rate).
 * - a <video> in a browser (a TV's too): yes where the element has `playbackRate`; [RateCheck]
 *   takes it back where a TV ignores it.
 * - trailers: never (always 1×).
 */
export function speedOffered(e: { engine: "html5" | "avplay"; platform: Platform; browserBuild: boolean; hasRate: boolean; trailer: boolean }): boolean {
  if (e.trailer || e.engine === "avplay" || !e.hasRate) return false;
  return e.platform === "browser" || e.browserBuild;
}

/**
 * Does the picture really run at the rate it was given? Some TV pipelines take `playbackRate` and
 * play on at 1×. Fed with every position update while playing, it answers once [WINDOW_MS] went
 * by without a pause, stall or seek (each starts the window again): false = the rate is ignored.
 */
export class RateCheck {
  static readonly WINDOW_MS = 3000;
  private from: { pos: number; at: number } | null = null;

  reset(): void { this.from = null; }

  tick(posMs: number, nowMs: number, speed: number, steady: boolean): boolean | null {
    if (speed === 1 || !steady) { this.from = null; return null; }
    if (!this.from || posMs < this.from.pos) { this.from = { pos: posMs, at: nowMs }; return null; }
    const wall = nowMs - this.from.at;
    if (wall < RateCheck.WINDOW_MS) return null;
    const rate = (posMs - this.from.pos) / wall;
    this.from = null;
    // nearer to 1× than to what was asked for
    return Math.abs(rate - 1) >= Math.abs(rate - speed);
  }
}
