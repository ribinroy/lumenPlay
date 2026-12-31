/**
 * Keeping this player on the group's timeline (Android core watch/Drift.kt, the same
 * spec/cases/watch-together.json). A sample is how far behind (+) or ahead (−) of the group we
 * are, ms. The middle of the last five decides, so one odd reading never moves the picture:
 * up to 50 ms is in sync; more is made up by playing up to 8 % faster / slower; from 600 ms a
 * seek, which also learns how long a seek takes here. Where the speed can't change (Android's
 * audio passthrough, Samsung's AVPlay — or a TV that ignores it, found out by trying) only a
 * seek helps, from 400 ms.
 * On some devices every speed change itself throws the position back a little: that cost is learnt
 * and made up along with the gap (and up to 100 ms is let be there, as each try costs again). Two
 * tries that didn't help: no speed changes for five minutes, not for good.
 * A TV's own player may only land on keyframes, up to seconds before the asked position (measured
 * on webOS 6; Android's doesn't): there a jump aims ahead of the group, further after each one that
 * fell short, and a picture that is ahead waits for the group. Pure.
 */
export const IN_SYNC_MS = 50;
export const SPEED_MAX_MS = 600;
export const SKIP_MS = 400;
export const RATE_MAX = 0.08;
const SPEED_OVER_MS = 3000;
const SAMPLES = 5;
const LEAD_MAX_MS = 4000;
/** Where seeks land on keyframes: these are up to ~10 s apart. */
const SNAP_LEAD_MAX_MS = 12_000;
const SNAP_MARGIN_MS = 500;
/** … and ahead by this much waits (starting again is this exact). */
export const WAIT_MS = 300;
const START_LEAD_MAX_MS = 500;
const SEEK_TRIES = 3;
const SEEK_REST_MS = 30_000;
const RATE_MIN = 0.005;
const RATE_COST_MAX_MS = 300;
const RATE_COST_SYNC_MS = 100;
export const RATE_REST_MS = 5 * 60_000;
/** After any correction / start: let the player settle before measuring. */
export const SETTLE_MS = 1000;

export type Correction = { kind: "rate"; rate: number } | { kind: "seek"; leadMs: number } | { kind: "wait" };

export class DriftMonitor {
  private samples: number[] = [];
  private holdUntil = 0;
  /** A speed change runs until then. */
  rateUntil: number | null = null;
  private rateFrom: number | null = null;
  private rateFailures = 0;
  /** How far behind a speed change throws this device (learnt; 0 = it doesn't). */
  rateCostMs = 0;
  private rateRestUntil = 0;
  private seekMeasured = true;
  private seeks = 0;
  private lastSeek = 0;
  /** How long this device takes to play on after a seek (learnt): seeks aim that much ahead. */
  leadMs = 0;
  /** How late play() really starts here (learnt): a scheduled start calls it that much earlier. */
  startLeadMs = 0;
  private startMeasured = true;

  /** A new start / command: old samples mean nothing; nothing is measured for [holdMs]. */
  restart(now: number, holdMs: number = SETTLE_MS): void {
    this.samples = [];
    this.holdUntil = now + holdMs;
    this.rateUntil = null;
    this.rateFrom = null;
  }

  /** The speed didn't help here (tried twice, the gap stayed): left alone for a while. */
  rateResting(now: number): boolean { return now < this.rateRestUntil; }

  /** The speed change ran its time: back to normal. */
  rateOver(now: number): boolean {
    if (this.rateUntil === null || now < this.rateUntil) return false;
    const from = this.rateFrom;
    this.restart(now, 500);
    this.rateFrom = from;
    return true;
  }

  /** [snaps]: seeks land on the keyframe before the asked position. */
  sample(now: number, behindMs: number, canRate: boolean, snaps = false): Correction | null {
    if (now < this.holdUntil || this.rateUntil !== null) return null;
    this.samples.push(behindMs);
    if (this.samples.length > SAMPLES) this.samples.shift();
    if (this.samples.length < SAMPLES) return null;
    const mid = this.samples.slice().sort((a, b) => a - b)[2];
    const gap = Math.abs(mid);
    if (!this.seekMeasured) {
      this.seekMeasured = true;
      if (!snaps) this.leadMs = Math.max(0, Math.min(LEAD_MAX_MS, Math.round(this.leadMs + mid)));
      else if (mid > IN_SYNC_MS) this.leadMs = Math.min(SNAP_LEAD_MAX_MS, Math.round(this.leadMs + mid + SNAP_MARGIN_MS));
    }
    if (!this.startMeasured) {
      this.startMeasured = true;
      this.startLeadMs = Math.max(0, Math.min(START_LEAD_MAX_MS, Math.round(this.startLeadMs + mid)));
    }
    if (this.rateFrom !== null) {
      this.rateFailures = gap > Math.abs(this.rateFrom) * 0.7 ? this.rateFailures + 1 : 0;
      this.rateFrom = null;
      if (this.rateFailures >= 2) {
        this.rateFailures = 0;
        this.rateCostMs = 0;
        this.rateRestUntil = now + RATE_REST_MS;
      } else if (gap > IN_SYNC_MS) this.rateCostMs = Math.max(0, Math.min(RATE_COST_MAX_MS, Math.round(this.rateCostMs + mid)));
    }
    const rate = canRate && !this.rateResting(now);
    if (gap <= (rate && this.rateCostMs > 0 ? RATE_COST_SYNC_MS : IN_SYNC_MS)) { this.seeks = 0; return null; }
    if (snaps && mid < 0) {
      if (gap < WAIT_MS) return null;
      this.restart(now);
      return { kind: "wait" };
    }
    if (gap >= (rate ? SPEED_MAX_MS : SKIP_MS)) {
      if (this.seeks >= SEEK_TRIES) {
        if (now - this.lastSeek < SEEK_REST_MS) return null; // it doesn't help here: leave the picture alone for a while
        this.seeks = 0;
      }
      this.seeks++;
      this.lastSeek = now;
      this.restart(now);
      this.seekMeasured = false;
      return { kind: "seek", leadMs: this.leadMs };
    }
    if (!rate) return null;
    const aim = mid + this.rateCostMs;
    const by = Math.max(RATE_MIN, Math.min(RATE_MAX, Math.abs(aim) / SPEED_OVER_MS));
    const r = Math.round((1 + (aim < 0 ? -by : by)) * 1000) / 1000;
    this.restart(now, 0);
    this.rateFrom = mid;
    this.rateUntil = now + Math.round(Math.abs(aim) / Math.abs(r - 1));
    return { kind: "rate", rate: r };
  }

  /** We seeked for the group itself (joined late): its cost counts as measured by the next samples. */
  seeked(): void { this.seekMeasured = false; this.startMeasured = true; }
  /** We started from a standstill, in time: the next samples say how late play() is here. */
  started(): void { this.startMeasured = false; this.seekMeasured = true; }
}
