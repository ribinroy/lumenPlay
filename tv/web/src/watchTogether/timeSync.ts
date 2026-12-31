/**
 * The server's clock (Android core watch/TimeSync.kt; jellyfin-web's TimeSync.js): NTP's four
 * timestamps per GET /GetUtcTime, the best (shortest round trip) of the last 8 wins. Pure.
 */
export const TRACKED = 8;
export const EAGER_MS = 1000;
export const EAGER_PINGS = 3;
export const RELAXED_MS = 60_000;

export class TimeSync {
  private all: Array<{ offset: number; delay: number }> = [];
  private pings = 0;

  /** A round trip: sent and answered on our clock, received and transmitted on the server's. */
  add(sent: number, received: number, transmitted: number, answered: number): void {
    this.all.push({ offset: (received - sent + (transmitted - answered)) / 2, delay: Math.max(0, answered - sent - (transmitted - received)) });
    if (this.all.length > TRACKED) this.all.shift();
    this.pings++;
  }

  private best(): { offset: number; delay: number } | null {
    return this.all.reduce<{ offset: number; delay: number } | null>((b, m) => (b === null || m.delay < b.delay ? m : b), null);
  }

  get ready(): boolean { return this.all.length > 0; }
  /** Server clock − our clock. */
  get offset(): number { const b = this.best(); return b ? b.offset : 0; }
  /** One way, ms: what the server is told (it starts everyone after twice the slowest). */
  get ping(): number { const b = this.best(); return b ? Math.round(b.delay / 2) : 0; }
  /** Until the next round trip: a few quick ones, then one a minute. */
  get nextMs(): number { return this.pings <= EAGER_PINGS ? EAGER_MS : RELAXED_MS; }
  /** The connection is new: measure quickly again (the old measurements still count). */
  restart(): void { this.pings = 0; }
}
