/**
 * The play queue: what plays, what follows, shuffle and repeat. Pure and immutable: every change
 * gives a new queue, so a page can tell whether it changed.
 */
import type { Track } from "./model";

export type Repeat = "off" | "all" | "one";
/** [id] tells the same song queued twice apart. */
export interface QueueEntry { id: number; track: Track }
export interface Queue {
  /** In play order. */
  entries: QueueEntry[];
  /** The playing one; -1 = nothing. */
  at: number;
  shuffle: boolean;
  repeat: Repeat;
  /** The order before shuffling, by entry id. */
  order: number[];
}

export const EMPTY: Queue = { entries: [], at: -1, shuffle: false, repeat: "off", order: [] };
let nextId = 1;

/** Fisher–Yates with [rnd] (0 ≤ x < 1). */
export function shuffled<T>(list: T[], rnd: () => number = Math.random): T[] {
  const out = list.slice();
  for (let i = out.length - 1; i > 0; i--) { const j = Math.floor(rnd() * (i + 1)); const t = out[i]; out[i] = out[j]; out[j] = t; }
  return out;
}

/** Play [tracks] from [start]. With [shuffle] on, [start] plays first and the rest follow mixed; null = any first. */
export function load(q: Queue, tracks: Track[], start: number | null, shuffle: boolean = q.shuffle, rnd: () => number = Math.random): Queue {
  const entries = tracks.map((track): QueueEntry => ({ id: nextId++, track }));
  const order = entries.map((e) => e.id);
  if (!entries.length) return { ...EMPTY, shuffle, repeat: q.repeat };
  if (!shuffle) return { entries, at: Math.max(0, Math.min(start || 0, entries.length - 1)), shuffle, repeat: q.repeat, order };
  const first = start === null ? Math.floor(rnd() * entries.length) : Math.max(0, Math.min(start, entries.length - 1));
  const rest = shuffled(entries.filter((_, i) => i !== first), rnd);
  return { entries: [entries[first]].concat(rest), at: 0, shuffle, repeat: q.repeat, order };
}

export const current = (q: Queue): QueueEntry | null => q.entries[q.at] || null;

/** Shuffle on: what follows is mixed, what played stays. Off: back to the album's own order, same song playing. */
export function setShuffle(q: Queue, on: boolean, rnd: () => number = Math.random): Queue {
  if (q.shuffle === on) return q;
  const now = current(q);
  if (!now) return { ...q, shuffle: on };
  if (on) {
    const rest = shuffled(q.entries.filter((e) => e !== now), rnd);
    return { ...q, entries: [now].concat(rest), at: 0, shuffle: true };
  }
  const entries = q.entries.slice().sort((a, b) => q.order.indexOf(a.id) - q.order.indexOf(b.id));
  return { ...q, entries, at: entries.indexOf(now), shuffle: false };
}

export const cycleRepeat = (q: Queue): Queue => ({ ...q, repeat: q.repeat === "off" ? "all" : q.repeat === "all" ? "one" : "off" });

/** Where the queue goes next. [ended]: by itself (repeat one plays it again); else the user asked. Null = it ends. */
export function nextAt(q: Queue, ended: boolean): number | null {
  if (q.at < 0) return null;
  if (ended && q.repeat === "one") return q.at;
  if (q.at + 1 < q.entries.length) return q.at + 1;
  return q.repeat !== "off" ? 0 : null;
}
export function prevAt(q: Queue): number | null {
  if (q.at < 0) return null;
  if (q.at > 0) return q.at - 1;
  return q.repeat !== "off" ? q.entries.length - 1 : null;
}

/** [tracks] right after the playing one ("Play next"), or at the end ("Add to queue"). */
export function insert(q: Queue, tracks: Track[], next: boolean): Queue {
  if (q.at < 0) return load(q, tracks, 0, false);
  const add = tracks.map((track): QueueEntry => ({ id: nextId++, track }));
  const i = next ? q.at + 1 : q.entries.length;
  const entries = q.entries.slice(0, i).concat(add, q.entries.slice(i));
  const now = (current(q) as QueueEntry).id;
  const o = next ? q.order.indexOf(now) + 1 : q.order.length;
  return { ...q, entries, order: q.order.slice(0, o).concat(add.map((e) => e.id), q.order.slice(o)) };
}

/** Drop the entry at [i]; the playing one stays (false). */
export function remove(q: Queue, i: number): Queue {
  if (i === q.at || !q.entries[i]) return q;
  const id = q.entries[i].id;
  return { ...q, entries: q.entries.filter((_, j) => j !== i), at: i < q.at ? q.at - 1 : q.at, order: q.order.filter((x) => x !== id) };
}
