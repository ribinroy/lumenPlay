/**
 * Hold OK = long press (components/Keys.kt SelectKeyState): a short press runs `onClick` on
 * key-up; held ≥ 450 ms runs `onLongPress` while still held (a timer, as Android's repeat
 * check). TVs auto-repeat keydown while a key is held, and don't always set `e.repeat`: a
 * keydown with no key-up since the last one IS a repeat, and repeats are ignored. After a long
 * press fires, OK keydowns are swallowed until the key comes up, so the held key can't also
 * press the menu row that just took focus (Android: a row whose down didn't land there ignores
 * the up). The Magic Remote's long click (mousedown → 450 ms → mouseup) goes through the same
 * gate, and the click that ends it is dropped (ui/pointer.ts).
 *
 * One process-wide instance ([holdOk]); main.ts feeds it raw OK key events, screens call
 * [HoldOk.press] from their "ok" action. Time and timers are injectable (unit tests).
 */
export const LONG_PRESS_MS = 450;
/** Enter; Samsung's remote OK on some models; Tizen IME "Done". */
export const OK_KEY_CODES = [13, 29443, 65376];
/** A key "held" this long without any keydown is a lost key-up, not a hold. */
export const STALE_MS = 1000;
/** A click this soon after a long press's release is that press's click (dropped). */
export const CLICK_AFTER_LONG_MS = 400;

export interface HoldClock {
  now(): number;
  set(fn: () => void, ms: number): unknown;
  clear(t: unknown): void;
}

const realClock: HoldClock = {
  now: () => Date.now(),
  set: (fn, ms) => setTimeout(fn, ms),
  clear: (t) => clearTimeout(t as ReturnType<typeof setTimeout>),
};

/** What a raw OK keydown is: a fresh press, an auto-repeat, or one to drop (after a long press). */
export type OkDown = "fresh" | "repeat" | "drop";

export class HoldOk {
  private timer: unknown = null;
  private onClick: (() => void) | null = null;
  private down = false;
  private lastDownAt = 0;
  private swallowing = false;
  private releasedAt = -Infinity;

  constructor(private clock: HoldClock = realClock, readonly ms = LONG_PRESS_MS) {}

  /** A raw OK keydown (main.ts, before dispatching "ok"). */
  keyDown(): OkDown {
    const now = this.clock.now();
    const stale = now - this.lastDownAt > STALE_MS;
    this.lastDownAt = now;
    if (this.swallowing) {
      if (!stale) return "drop";
      this.swallowing = false; // the key-up got lost: don't lock OK up
    }
    if (this.down && !stale) return "repeat";
    if (this.down) this.cancel(); // lost key-up: forget the old press
    this.down = true;
    return "fresh";
  }

  /** A raw OK key-up: ends a short press (→ its click) or a long press's swallowing. */
  keyUp(): void {
    this.down = false;
    if (this.swallowing) { this.swallowing = false; this.releasedAt = this.clock.now(); }
    if (this.timer !== null) {
      this.clock.clear(this.timer);
      this.timer = null;
      const c = this.onClick;
      this.onClick = null;
      if (c) c();
    }
  }

  /**
   * A screen's "ok" on an element that has a long-press action. Repeats are ignored; without a
   * held key (a pointer click, `?keys=` replay) it is a short press at once.
   */
  press(onClick: () => void, onLongPress: () => void, repeat = false): void {
    if (repeat) return;
    if (!this.down) { onClick(); return; }
    this.cancel();
    this.onClick = onClick;
    this.timer = this.clock.set(() => {
      this.timer = null;
      this.onClick = null;
      this.swallowing = true;
      this.lastDownAt = this.clock.now();
      onLongPress();
    }, this.ms);
  }

  /** A press is being timed, or a long press's key is still down (a pointer long press waits). */
  get busy(): boolean { return this.timer !== null || this.swallowing; }

  /** A pointer long press was released (mouseup): the click that follows is dropped. */
  pointerReleased(): void { this.releasedAt = this.clock.now(); }

  /** Whether a pointer click is the end of a long press (key still held, or just released). */
  swallowClick(): boolean {
    return this.swallowing || this.clock.now() - this.releasedAt < CLICK_AFTER_LONG_MS;
  }

  /** Drop a pending press (screen left, menu opened by other means). */
  cancel(): void {
    if (this.timer !== null) this.clock.clear(this.timer);
    this.timer = null;
    this.onClick = null;
  }
}

export const holdOk = new HoldOk();

export function isOkKey(code: number): boolean { return OK_KEY_CODES.indexOf(code) >= 0; }
