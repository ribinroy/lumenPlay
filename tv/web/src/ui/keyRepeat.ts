/**
 * Raw key auto-repeat (main.ts, for every key it dispatches). TV remotes and keyboards repeat
 * keydown while a key is held, but webOS doesn't always set `e.repeat`: a keydown of a key that
 * has had no key-up since its last keydown IS a repeat too. The time between separate presses is
 * never used — two quick presses always have a key-up between them, so each is a fresh press
 * (Android: `KeyEvent.repeatCount`). A key "down" with no keydown for [STALE_MS] is a lost key-up,
 * not a hold. Time is injectable (unit tests).
 */
import { STALE_MS } from "./hold";

export class KeyRepeat {
  private downAt = new Map<number, number>();

  constructor(private now: () => number = () => Date.now()) {}

  /** A raw keydown of [code] ([flag] = `e.repeat`): true when it is an auto-repeat of a held key. */
  keyDown(code: number, flag: boolean): boolean {
    const t = this.now();
    const last = this.downAt.get(code);
    this.downAt.set(code, t);
    return flag || (last !== undefined && t - last <= STALE_MS);
  }

  /** A raw key-up: the next keydown of [code] is a fresh press. */
  keyUp(code: number): void { this.downAt.delete(code); }

  /** The app lost the keyboard (hidden, blurred): no key counts as held any more. */
  clear(): void { this.downAt.clear(); }
}

export const keyRepeat = new KeyRepeat();

/**
 * Keys whose hold matters (seek glide, scrolling, long-press OK): for these a keydown with no
 * key-up since counts as a repeat. Every other key (Back above all) is a repeat only when the
 * TV says so (`e.repeat`): webOS sends no key-up for Back, so two quick Backs looked like one
 * held Back and the second never left the player.
 */
const HOLDABLE = ["left", "right", "up", "down", "ok", "ff", "rw"];
export function holdable(action: string): boolean { return HOLDABLE.indexOf(action) >= 0; }
