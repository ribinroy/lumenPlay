/**
 * The player's seek keys and ⏪ / ⏩ (Android KeyHandler.step + the scrub motor): presses move a
 * scrub target ([pending]) and land as one seek after the key-up; rapid taps go further (core
 * TapStreak); a hold glides the target every frame (core SeekHold / SeekRamp). The screen
 * (player.ts) paints the OSD and seeks the video through [SeekHost].
 */
import { SeekHold, seekSpeed, TapStreak } from "../policies";

/** How long the preview stays at a committed seek (Android: ~1.2 s). */
export const PREVIEW_HOLD_MS = 1200;
/**
 * After a seek-key press is released, the video seeks this late (another press meanwhile adds its
 * step to the same target and waits again: quick presses land as one seek). Android TAP_COMMIT_MS.
 */
const TAP_COMMIT_MS = 700;
/** After a real (key-repeat) hold is released, the video seeks this soon (Android RELEASE_COMMIT_MS). */
const RELEASE_COMMIT_MS = 120;
/** While gliding, the time labels / preview refresh at most this often (the bar every frame). */
const LABEL_EVERY_MS = 50;

/** What the seek keys need from the player screen. */
export interface SeekHost {
  /** The user's seek steps (Settings → Playback), ms. */
  backMs(): number;
  fwdMs(): number;
  durationMs(): number;
  /** The target is about to jump (a press, a tap, back to the video): the bar glides. */
  jumps(): void;
  /** Where the video is now. */
  realPos(): number;
  /** Seek the video (the demo: its clock) to [ms]. */
  seekVideo(ms: number): void;
  /** After any seek ([ms]): Up Next re-armed or hidden. */
  afterSeek(ms: number): void;
  /** Report the position to the server. */
  report(): void;
  /** The scrubber takes focus. */
  focusScrub(): void;
  showOsd(stay?: boolean): void;
  /** The whole OSD (times, labels, preview). */
  paint(): void;
  /** Only the bar (every frame of a glide). */
  paintBar(ms: number, durationMs: number): void;
  paintPreview(): void;
  /** The screen is gone. */
  gone(): boolean;
}

const frame = (f: () => void): number => (typeof requestAnimationFrame === "function" ? requestAnimationFrame(f) : setTimeout(f, 16) as unknown as number);
const cancelFrame = (id: number) => { if (typeof cancelAnimationFrame === "function") cancelAnimationFrame(id); clearTimeout(id); };

export class PlayerSeek {
  /** While seeking: the target (the video catches up when the key is released). */
  pending: number | null = null;
  /** > 0: the target moves with every repeat / the finger — the preview follows it exactly. */
  repeats = 0;
  /** The last committed seek, shown in the preview for [PREVIEW_HOLD_MS]. */
  committed: { pos: number; at: number } | null = null;
  /** Press vs hold of the seek keys (core SeekHold: one step per press; a hold glides, ramping after 3 s). */
  private seekHold = new SeekHold();
  /** Rapid taps of a seek key seek further (core TapStreak / TapSeek). */
  private tapStreak = new TapStreak();
  /** A held seek key: the per-frame glide (Android's scrub motor); its direction, last frame time. */
  private motor: { dir: number; last: number; labelAt: number; frame: number } | null = null;
  private lastSeekDownAt = 0;
  private lastSeekUpAt = 0;
  private commitTimer: ReturnType<typeof setTimeout> | undefined;
  private previewTimer: ReturnType<typeof setTimeout> | undefined;

  constructor(private host: SeekHost) {}

  /** Where the player is, as the OSD shows it: the scrub target while seeking. */
  positionMs(): number { return this.pending ?? this.host.realPos(); }

  /** [ms] kept inside the title (never its last second). */
  clamp(ms: number): number {
    const d = this.host.durationMs();
    return Math.max(0, Math.min(d > 0 ? d - 1000 : Infinity, ms));
  }

  /** Any key but a seek key ends a rapid-tap streak. */
  endStreak(): void { this.tapStreak.reset(); }

  /** ⏪ / ⏩ on the controls: their step added to the scrub target, one seek once the presses stop (Android). */
  stepBy(deltaMs: number): void {
    this.host.jumps();
    this.pending = this.clamp(this.positionMs() + deltaMs);
    this.repeats = 0;
    this.host.showOsd(true);
    this.scheduleCommit(TAP_COMMIT_MS);
  }

  /**
   * Seek keys (Android KeyHandler.step): every press moves the scrub target by the user's step;
   * rapid taps go further (core TapStreak: the step doubles every 4 presses — 5–8 twice it,
   * 9–12 four times, … up to 5 min — while presses come ≤ 600 ms apart); a hold (key repeats, core SeekHold) glides
   * it every frame at SeekRamp.speed — steady for 3 s, then ramping. The video seeks once the
   * key is released ([keyUp]): [TAP_COMMIT_MS] after a press, [RELEASE_COMMIT_MS] after a hold.
   */
  seek(dir: number, repeat: boolean): void {
    const now = Date.now();
    const holding = this.seekHold.keyDown(dir, repeat, now);
    this.lastSeekDownAt = now;
    this.committed = null;
    this.host.focusScrub();
    if (!holding) {
      this.stopMotor();
      this.repeats = 0;
      this.host.jumps();
      this.pending = this.clamp(this.positionMs() + dir * this.tapStreak.step(dir, now, dir > 0 ? this.host.fwdMs() : this.host.backMs()));
    } else {
      this.tapStreak.reset(); // a hold is not a tap: the next press starts a new streak
      if (!this.motor) this.startMotor(dir, now);
    }
    this.host.showOsd(true);
    // the commit waits for the key-up; if that never comes (a lost key-up, replayed keys) the
    // target still lands, as after a tap (each repeat pushes it back)
    this.scheduleCommit(TAP_COMMIT_MS);
  }

  /** A seek key came up: the hold ends; land soon after a hold, a moment later after a tap. */
  keyUp(): void {
    this.seekHold.keyUp();
    this.lastSeekUpAt = Date.now();
    if (this.pending === null) return;
    this.scheduleCommit(this.motor ? RELEASE_COMMIT_MS : TAP_COMMIT_MS);
  }

  /**
   * A finger on the scrubber (phones): the target follows it exactly; nothing lands until [commit].
   * [down]: it was just put there (the bar glides under it).
   */
  scrubTo(ms: number, down = false): void {
    if (this.commitTimer) clearTimeout(this.commitTimer);
    if (down) this.host.jumps();
    this.pending = ms;
    this.repeats = down ? 0 : 1;
  }

  /** The finger left without a scrub to land. */
  dropScrub(): void {
    this.host.jumps();
    this.pending = null;
    this.repeats = 0;
  }

  /** Back while seeking: the target is dropped, the video stays where it is. */
  cancel(): void {
    this.stopMotor();
    if (this.pending !== null) this.host.jumps();
    this.pending = null;
    this.repeats = 0;
    if (this.commitTimer) clearTimeout(this.commitTimer);
  }

  /** The held key's glide: the bar every frame, the labels / preview at most every [LABEL_EVERY_MS]. */
  private startMotor(dir: number, now: number): void {
    const host = this.host;
    this.repeats = 1; // the preview follows the target exactly (no glide animation of its own)
    if (this.pending === null) this.pending = this.clamp(this.positionMs());
    this.motor = { dir, last: now, labelAt: 0, frame: 0 };
    const run = () => {
      const m = this.motor;
      if (!m || host.gone()) return;
      const t = Date.now();
      if (this.lastSeekUpAt > this.lastSeekDownAt) { this.stopMotor(); host.paint(); return; } // released: stop at once
      const dt = Math.max(0, Math.min(50, t - m.last)); // a dropped frame never leaps
      m.last = t;
      const base = m.dir > 0 ? host.fwdMs() : host.backMs();
      this.pending = this.clamp((this.pending === null ? host.realPos() : this.pending) + m.dir * seekSpeed(base, this.seekHold.heldMs(t), host.durationMs()) * dt);
      if (t - m.labelAt >= LABEL_EVERY_MS) { m.labelAt = t; host.paint(); } else host.paintBar(this.pending, host.durationMs());
      m.frame = frame(run);
    };
    this.motor.frame = frame(run);
  }

  private stopMotor(): void {
    if (this.motor) cancelFrame(this.motor.frame);
    this.motor = null;
  }

  private scheduleCommit(ms: number): void {
    if (this.commitTimer) clearTimeout(this.commitTimer);
    this.commitTimer = setTimeout(() => this.commit(), ms);
  }

  /** The scrub target lands: the video seeks there, the preview holds it a moment. */
  commit(): void {
    this.stopMotor();
    if (this.commitTimer) { clearTimeout(this.commitTimer); this.commitTimer = undefined; }
    const at = this.pending;
    if (at === null) return;
    this.host.jumps(); // (landing elsewhere, e.g. on a keyframe, glides too)
    this.host.seekVideo(at);
    this.host.afterSeek(at);
    this.committed = { pos: at, at: Date.now() };
    if (this.previewTimer) clearTimeout(this.previewTimer);
    this.previewTimer = setTimeout(() => this.host.paintPreview(), PREVIEW_HOLD_MS + 20);
    this.pending = null;
    this.repeats = 0;
    this.host.report();
    this.host.showOsd();
  }

  destroy(): void {
    if (this.commitTimer) clearTimeout(this.commitTimer);
    this.stopMotor();
    if (this.previewTimer) clearTimeout(this.previewTimer);
  }
}
