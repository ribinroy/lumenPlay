import { SeekGlide } from "../seekGlide";

/** A seek the video hasn't caught up with after this long is given up (Android settleSince). */
const LANDING_MS = 8_000;
const NEAR_MS = 1_500;

/** Lightweight mode or the system's "reduce motion": the bar jumps. */
function calm(): boolean {
  return document.documentElement.classList.contains("lite") ||
    (typeof window.matchMedia === "function" && window.matchMedia("(prefers-reduced-motion: reduce)").matches);
}

/** Drives [SeekGlide] on the page: [draw] gets the ms to draw, per frame only while a seek glides. */
export class BarGlide {
  private glide = new SeekGlide();
  private raf = 0;
  constructor(private draw: (ms: number) => void) {}

  /** The position is about to jump (a key, a click, Skip intro): glide there. */
  seeked(): void { this.glide.seeked(Date.now()); }

  /** [exact]: a finger holds the bar. Others: [SeekGlide.place]. */
  place(posMs: number, scale: number, follow = false, exact = false): void {
    const now = Date.now();
    this.glide.place(posMs, scale, now, follow, exact || calm());
    this.draw(this.glide.at(now));
    if (!this.raf && this.glide.moving(now)) this.raf = requestAnimationFrame(this.frame);
  }

  /** The bar was hidden: it comes back where the video is. */
  reset(): void { this.glide.reset(); }

  destroy(): void { if (this.raf) cancelAnimationFrame(this.raf); this.raf = 0; }

  private frame = (): void => {
    const now = Date.now();
    this.raf = this.glide.moving(now) ? requestAnimationFrame(this.frame) : 0;
    this.draw(this.glide.at(now));
  };
}

/**
 * The seek under way, for what the OSD shows: some engines name the old position until they have
 * landed (Samsung AVPlay), a group answers a moment later. Meanwhile the target shows, so the bar
 * never goes back first.
 */
export class SeekLanding {
  private to: { ms: number; at: number; group: boolean } | null = null;

  start(ms: number, group = false): void { this.to = { ms, at: Date.now(), group }; }

  /** The position to show: [real], or the target while the video isn't there ([ready]: no seek running). */
  position(real: number, ready: () => boolean): number {
    const t = this.to;
    if (!t) return real;
    if (Date.now() - t.at < LANDING_MS && (t.group ? Math.abs(real - t.ms) >= NEAR_MS : !ready())) return t.ms;
    this.to = null;
    return real;
  }
}
