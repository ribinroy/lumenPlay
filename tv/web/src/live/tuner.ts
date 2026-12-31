/**
 * Holds at most one live stream, and always gives it back (Android core livetv/LiveTuner.kt;
 * shared cases: spec/cases/live-tuner.json).
 *
 *  - An open is never cancelled: a server that got the request tunes anyway, and only its answer
 *    says what to close. An open nobody wants any more is closed as soon as it answers.
 *  - One thing at a time, the latest wish wins: the old channel is closed before the next opens
 *    (one tuner is enough), and channels passed over meanwhile are never opened.
 *  - Every stream that opened is closed exactly once: servers share one tuner between viewers and
 *    count the closes.
 */
export type TunerState<W, S> =
  | { at: "idle" } | { at: "tuning"; want: W } | { at: "open"; want: W; stream: S } | { at: "failed"; want: W; error: unknown };

export class LiveTuner<W, S> {
  state: TunerState<W, S> = { at: "idle" };
  private wanted: W | null = null;
  private held: S | null = null;
  private turn = 0;
  private running = false;

  /** [close]: never throws. [changed]: after every new [state]. */
  constructor(private open: (w: W) => Promise<S>, private close: (s: S) => Promise<void>, private changed: () => void = () => undefined) {}

  /** Tune to [w], also when it is the channel already on (a fresh stream); null = give the tuner back. */
  want(w: W | null): void {
    if (w === null && this.wanted === null) return;
    this.wanted = w;
    this.turn++;
    this.set(w === null ? { at: "idle" } : { at: "tuning", want: w });
    if (this.running) return;
    this.running = true;
    void this.settle();
  }

  /** The open stream changed (another audio track: the same tuner, a new playlist). */
  replace(stream: S): void {
    const now = this.state;
    if (this.held === null || now.at !== "open") return;
    this.held = stream;
    this.set({ at: "open", want: now.want, stream });
  }

  /** The page is going (pagehide): the stream to close with a request that outlives it; no other close follows. */
  drop(): S | null {
    const s = this.held;
    this.held = null;
    this.wanted = null;
    this.turn++;
    this.set({ at: "idle" });
    return s;
  }

  private set(s: TunerState<W, S>): void { this.state = s; this.changed(); }

  private async settle(): Promise<void> {
    let done = -1;
    while (done !== this.turn) {
      const mine = this.turn;
      const old = this.held;
      if (old !== null) { this.held = null; await this.close(old); }
      if (mine !== this.turn) continue;
      const w = this.wanted;
      if (w !== null) {
        let s: S | null = null;
        let error: unknown;
        try { s = await this.open(w); } catch (e) { error = e; }
        this.held = s;
        if (mine !== this.turn) continue;
        this.set(s !== null ? { at: "open", want: w, stream: s } : { at: "failed", want: w, error });
      }
      done = mine;
    }
    this.running = false; // (at once: a want right after must start a new round)
  }
}
