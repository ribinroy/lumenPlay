/** Port of core/…/playback/SeekGlide.kt (cases: spec/cases/seek-glide.json). */
export const GLIDE_MS = 180;
/** A smaller move is playback running on, not a seek. */
export const JUMP_MS = 750;
/** How long after a seek a jump still belongs to it (the video landing elsewhere). */
export const WINDOW_MS = 8_000;

/**
 * Where the player's bar is drawn while it catches up with a seek. A seek moves the real position
 * at once (the times and the server see that one); the bar glides there in [GLIDE_MS], easing out.
 * What is animated is the distance still to go, not the position: playback, a held key or the
 * next press move the target underneath and the bar stays one continuous movement. Only a seek
 * glides; opening, resuming or another title are shown at once.
 */
export class SeekGlide {
  private target = 0;
  private scale: number | null = null;
  private behind = 0;
  private since = 0;
  private seekedAt: number | null = null;

  /** The user (or the group, Skip intro …) moved the position, or is about to. */
  seeked(now: number): void { this.seekedAt = now; }

  /**
   * The position is [posMs] now. [scale]: what the bar stands for (the duration, a programme);
   * another one = at once. [follow]: a held key moves it every frame (no glide of its own; one
   * under way runs out on top). [still]: no animation (lightweight mode, reduced motion, a finger).
   */
  place(posMs: number, scale: number, now: number, follow = false, still = false): void {
    if (still || this.scale !== scale) this.behind = 0;
    else if (!follow && Math.abs(posMs - this.target) >= JUMP_MS) {
      const from = this.at(now);
      this.behind = this.seekedAt !== null && now - this.seekedAt <= WINDOW_MS ? posMs - from : 0;
      this.since = now;
    }
    this.target = posMs;
    this.scale = scale;
  }

  /** Where to draw the bar, in ms. */
  at(now: number): number {
    if (!this.moving(now)) return this.target;
    const left = 1 - Math.max(0, now - this.since) / GLIDE_MS;
    return this.target - this.behind * left * left * left;
  }

  moving(now: number): boolean { return this.behind !== 0 && now - this.since < GLIDE_MS; }

  /** The bar was away: the next [place] is shown at once. */
  reset(): void { this.scale = null; }
}
