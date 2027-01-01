/**
 * The play queue: what plays, what follows, shuffle and repeat. Pure and immutable: every change
 * gives a new queue, so a page can tell whether it changed.
 */
import type { MusicRef, Track } from "./model";

export type Repeat = "off" | "all" | "one";
/** [id] tells the same song queued twice apart. */
export interface QueueEntry {
  id: number;
  track: Track;
  /** Put there by the queue's [Feed], not by someone: its place in the list, -1 = a random one. */
  fed?: number;
}
export type SongOrder = "title" | "artist" | "album" | "added";
/** A queue without an end: more songs follow as it plays (feed.ts), from the long list of songs or at random. */
export interface Feed {
  /** Random songs of all libraries; else [shelf] in [order]. */
  mix: boolean;
  shelf?: MusicRef;
  order: SongOrder;
  /** The place in the list to go on from; -1 = behind the playing song, wherever that is. */
  next: number;
  /** Shuffle was switched: what follows is still of the other kind. */
  stale?: boolean;
}
export interface Queue {
  /** In play order. */
  entries: QueueEntry[];
  /** The playing one; -1 = nothing. */
  at: number;
  shuffle: boolean;
  repeat: Repeat;
  /** The order before shuffling, by entry id. */
  order: number[];
  /** What was started, where no song tells: a playlist, or the favorites. */
  from?: MusicRef | "favorites";
  feed?: Feed;
}

export const EMPTY: Queue = { entries: [], at: -1, shuffle: false, repeat: "off", order: [] };
let nextId = 1;
export const newEntryId = (): number => nextId++;

/** Fisher–Yates with [rnd] (0 ≤ x < 1). */
export function shuffled<T>(list: T[], rnd: () => number = Math.random): T[] {
  const out = list.slice();
  for (let i = out.length - 1; i > 0; i--) { const j = Math.floor(rnd() * (i + 1)); const t = out[i]; out[i] = out[j]; out[j] = t; }
  return out;
}

/** Play [tracks] from [start]. With [shuffle] on, [start] plays first and the rest follow mixed; null = any first. */
export function load(q: Queue, tracks: Track[], start: number | null, shuffle: boolean = q.shuffle, rnd: () => number = Math.random, from?: Queue["from"]): Queue {
  const entries = tracks.map((track): QueueEntry => ({ id: nextId++, track }));
  const order = entries.map((e) => e.id);
  if (!entries.length) return { ...EMPTY, shuffle, repeat: q.repeat };
  if (!shuffle) return { entries, at: Math.max(0, Math.min(start || 0, entries.length - 1)), shuffle, repeat: q.repeat, order, from };
  const first = start === null ? Math.floor(rnd() * entries.length) : Math.max(0, Math.min(start, entries.length - 1));
  const rest = shuffled(entries.filter((_, i) => i !== first), rnd);
  return { entries: [entries[first]].concat(rest), at: 0, shuffle, repeat: q.repeat, order, from };
}

export const current = (q: Queue): QueueEntry | null => q.entries[q.at] || null;

/** Shuffle on: what follows is mixed, what played stays. Off: back to the album's own order, same song playing. */
export function setShuffle(q: Queue, on: boolean, rnd: () => number = Math.random): Queue {
  if (q.shuffle === on) return q;
  if (q.feed) {
    const last = q.feed.mix ? undefined : q.entries.slice(0, q.at + 1).filter((e) => e.fed !== undefined && e.fed >= 0).pop();
    return { ...q, shuffle: on, feed: { ...q.feed, mix: on, next: last ? (last.fed as number) + 1 : q.feed.next, stale: true } };
  }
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
  let i = next ? q.at + 1 : q.entries.length;
  // an endless queue has no end to add to: behind what was added before
  if (q.feed && !next) for (i = q.at + 1; i < q.entries.length && q.entries[i].fed === undefined;) i++;
  const entries = q.entries.slice(0, i).concat(add, q.entries.slice(i));
  const now = (current(q) as QueueEntry).id;
  const o = next ? q.order.indexOf(now) + 1 : q.order.length;
  return { ...q, entries, order: q.order.slice(0, o).concat(add.map((e) => e.id), q.order.slice(o)) };
}

/**
 * The entry at [from] moved to place [to] (its place afterwards); the same song keeps playing, also when
 * it is the one that moves. Shuffled: only the mixed order changes, so shuffle off still gives back the
 * list's own order, where songs added meanwhile stand behind the song they were put behind, else at the end.
 */
export function move(q: Queue, from: number, to: number): Queue {
  const e = q.entries[from];
  const t = Math.max(0, Math.min(to, q.entries.length - 1));
  if (!e || t === from) return q;
  const now = current(q);
  const entries = q.entries.filter((x) => x !== e);
  entries.splice(t, 0, q.feed ? { id: e.id, track: e.track } : e); // someone wants it there
  return { ...q, entries, at: now ? entries.map((x) => x.id).indexOf(now.id) : -1, order: q.shuffle ? q.order : entries.map((x) => x.id) };
}
/** Only the copies [ok] lets through; songs without one go. Null = nothing left; [moved]: the playing song went too. */
export function keepOnly(q: Queue, ok: (t: Track["refs"][number]) => boolean): { queue: Queue; moved: boolean } | null {
  if (q.entries.every((e) => e.track.refs.every(ok))) return { queue: q, moved: false };
  const now = current(q);
  const entries = q.entries.map((e): QueueEntry => (e.track.refs.every(ok) ? e : { ...e, track: { ...e.track, refs: e.track.refs.filter(ok) } })).filter((e) => e.track.refs.length > 0);
  if (!entries.length) return null;
  const ids = entries.map((e) => e.id);
  const next = now ? q.entries.slice(q.at).filter((e) => ids.indexOf(e.id) >= 0)[0] : undefined;
  return { queue: { ...q, entries, at: now ? Math.max(0, next ? ids.indexOf(next.id) : 0) : -1, order: q.order.filter((id) => ids.indexOf(id) >= 0) }, moved: !!now && (!next || next.id !== now.id) };
}
/** Where the entry at [i] has to go to play next. */
export const afterCurrent = (q: Queue, i: number): number => (i < q.at ? q.at : q.at + 1);

/** Drop the entry at [i]; the playing one stays (false). */
export function remove(q: Queue, i: number): Queue {
  if (i === q.at || !q.entries[i]) return q;
  const id = q.entries[i].id;
  return { ...q, entries: q.entries.filter((_, j) => j !== i), at: i < q.at ? q.at - 1 : q.at, order: q.order.filter((x) => x !== id) };
}

/** Already played songs an endless queue keeps. */
export const BEHIND = 50;
/** An endless queue: [tracks] from [start], the first one standing at [place] of the list (-1: random songs). */
export function loadFed(q: Queue, tracks: Track[], start: number, feed: Feed, place = -1): Queue {
  const entries = tracks.map((track, i): QueueEntry => ({ id: nextId++, track, fed: place < 0 ? -1 : place + i }));
  return { entries, at: start, shuffle: feed.mix, repeat: q.repeat, order: entries.map((e) => e.id), feed };
}
/** [tracks] follow. After a switch of shuffle they stand in for what was there, except what someone put there. */
export function topUp(q: Queue, tracks: Track[], feed: Feed, place = -1): Queue {
  const stale = !!q.feed && !!q.feed.stale, cut = Math.max(0, q.at - BEHIND);
  const add = tracks.map((track, i): QueueEntry => ({ id: nextId++, track, fed: place < 0 ? -1 : place + i }));
  const entries = q.entries.filter((e, i) => i >= cut && (i <= q.at || !stale || e.fed === undefined)).concat(add);
  return { ...q, entries, at: q.at - cut, order: entries.map((e) => e.id), feed: { ...feed, stale: undefined } };
}
