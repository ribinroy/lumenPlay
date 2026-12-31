/**
 * The guide in memory (Android core livetv/GuideStore.kt): loaded in windows as the view moves,
 * the last MAX_WINDOWS kept. A new [need] replaces what was still waiting, so racing through 500
 * channels loads only where the view stops.
 */
import { BLOCK_MS, PAGE_ROWS, type GuideWindow, type LiveChannel, type LiveProgram } from "./guide";

export type Programs = Record<string, LiveProgram[]>;

export const MAX_WINDOWS = 24;
const PARALLEL = 2;
const FRESH_MS = 15 * 60_000;
const RETRY_MS = 30_000;

const id = (w: GuideWindow): string => `${w.page}/${w.block}`;

export class GuideStore {
  channels: LiveChannel[] = [];
  /** Counts up whenever [programs] may answer differently. */
  version = 0;
  /** Oldest use first (a Map keeps its order). */
  private cache = new Map<string, { page: number; byChannel: Programs; at: number }>();
  private failedAt = new Map<string, number>();
  private queue: GuideWindow[] = [];
  private loading = new Set<string>();
  private generation = 0;

  /** [load]: programmes of these channels between two moments, by channel key; null = no answer. */
  constructor(private clock: () => number, private load: (rows: LiveChannel[], fromMs: number, toMs: number) => Promise<Programs | null>, private changed: () => void = () => undefined) {}

  private bump(): void { this.version++; this.changed(); }

  /** The rows changed: everything keyed by row starts over. */
  setChannels(list: LiveChannel[]): void {
    const same = list.length === this.channels.length && list.every((c, i) => c.key === this.channels[i].key);
    this.channels = list;
    if (same) return;
    this.generation++;
    this.cache.clear(); this.failedAt.clear(); this.queue = []; this.loading.clear();
    this.bump();
  }

  /** Load what is missing or old of [windows], in this order. */
  need(windows: GuideWindow[]): void {
    const now = this.clock();
    this.queue = windows.filter((w) => {
      const e = this.cache.get(id(w));
      if (e) { this.cache.delete(id(w)); this.cache.set(id(w), e); } // used now: dropped last
      const f = this.failedAt.get(id(w));
      return !this.loading.has(id(w)) && (!e || now - e.at > FRESH_MS) && (f === undefined || now - f > RETRY_MS);
    });
    this.pump();
  }

  private pump(): void {
    while (this.loading.size < PARALLEL && this.queue.length) {
      const w = this.queue.shift()!;
      const rows = this.channels.slice(w.page * PAGE_ROWS, (w.page + 1) * PAGE_ROWS);
      if (!rows.length) continue;
      this.loading.add(id(w));
      const mine = this.generation;
      const done = (got: Programs | null) => {
        if (mine !== this.generation) return;
        this.loading.delete(id(w));
        if (!got) this.failedAt.set(id(w), this.clock());
        else {
          this.failedAt.delete(id(w));
          this.cache.delete(id(w));
          this.cache.set(id(w), { page: w.page, byChannel: got, at: this.clock() });
          while (this.cache.size > MAX_WINDOWS) this.cache.delete(this.cache.keys().next().value as string);
        }
        this.bump();
        this.pump();
      };
      this.load(rows, w.block * BLOCK_MS, (w.block + 1) * BLOCK_MS).then(done, () => done(null));
    }
  }

  /** What is loaded of row [row], in no particular order. */
  programs(row: number): LiveProgram[] {
    const c = this.channels[row];
    if (!c) return [];
    const page = Math.floor(row / PAGE_ROWS);
    const out: LiveProgram[] = [];
    // a programme across two blocks came with both
    const seen: Record<string, true> = Object.create(null);
    this.cache.forEach((e) => {
      if (e.page !== page) return;
      for (const p of e.byChannel[c.key] || []) {
        const k = `${p.id}@${p.startMs}`;
        if (!seen[k]) { seen[k] = true; out.push(p); }
      }
    });
    return out;
  }

  /** Is row [row] known at [ms]? (No: the grid shows it as loading, not as "no information".) */
  loaded(row: number, ms: number): boolean {
    const k = id({ page: Math.floor(row / PAGE_ROWS), block: Math.floor(ms / BLOCK_MS) });
    return this.cache.has(k) || this.failedAt.has(k);
  }
}
