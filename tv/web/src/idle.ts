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

// ── the app-wide input clock (Home's lazy load: Android Idle.lastInputAt) ────────────────

let lastInputAt = Date.now();
let watching = false;

/** Input happened (Home also notes its own key actions: tests dispatch actions, not key events). */
export function noteInput(at: number = Date.now()): void { lastInputAt = at; }

/** When the last key, wheel step, pointer press / real move or touch happened. */
export function lastInput(): number { return lastInputAt; }

/** Every key, wheel step, pointer press / real move and touch counts as input (installed once). */
export function watchInput(): void {
  if (watching || typeof window === "undefined") return;
  watching = true;
  const note = (): void => noteInput();
  const opts = { capture: true, passive: true } as AddEventListenerOptions;
  for (const t of ["keydown", "wheel", "mousedown", "touchstart", "touchmove"]) window.addEventListener(t, note, opts);
  // a real move only: Chrome re-fires mousemove when the page changes under a still pointer
  let lx = -1, ly = -1;
  window.addEventListener("mousemove", (e) => {
    if (e.clientX === lx && e.clientY === ly) return;
    lx = e.clientX; ly = e.clientY;
    note();
  }, opts);
}
