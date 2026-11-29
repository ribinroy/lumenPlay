/**
 * Idle tracking for the screensaver (Android ui/screensaver Idle + core ScreensaverTiming):
 * every key, wheel step or real pointer move resets the clock. Pure (clock injected): unit-tested.
 */

/** Idle time before the screensaver for Settings → Display → Screensaver, or null when off. */
export function idleMs(delayId: string, debugSeconds = 0): number | null {
  if (delayId === "off") return null;
  if (debugSeconds > 0) return debugSeconds * 1000;
  const min = parseInt(delayId, 10);
  return isNaN(min) || min <= 0 ? null : min * 60_000;
}

export class IdleTimer {
  private last: number;
  constructor(private now: () => number = Date.now) { this.last = now(); }

  /** Input happened (a key, the wheel, a pointer move). */
  input(): void { this.last = this.now(); }

  idleFor(): number { return Math.max(0, this.now() - this.last); }

  /** True once [delay] ms of no input have passed (never when [delay] is null). */
  due(delay: number | null): boolean { return delay !== null && this.idleFor() >= delay; }

  /** Milliseconds until [delay] is reached (0 = due now; null = never). */
  remaining(delay: number | null): number | null { return delay === null ? null : Math.max(0, delay - this.idleFor()); }
}
