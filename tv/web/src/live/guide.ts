/**
 * Live TV's rules without any UI (Android core livetv/LiveGuide.kt, LiveBuffer; shared cases:
 * spec/cases/live-guide.json). Everything is computed on instants (epoch ms): a DST change only
 * shows in the labels, never as a missing or doubled hour in the grid.
 */
import { zoneOffset } from "../timeZone";
import type { MediaItem, ServerKind } from "../model";

/** One programme in the guide. */
export interface LiveProgram {
  id: string; channelId: string; title: string; startMs: number; endMs: number;
  episodeTitle?: string; overview?: string;
}

/** A Live TV channel of a Jellyfin / Emby server; [key] has the same shape as MediaItem.key. */
export interface LiveChannel {
  key: string; kind: ServerKind; serverId: string; serverName: string; id: string; name: string;
  /** As the server sends it: "5", "12.1" … */
  number?: string;
  logo?: string;
  favorite: boolean;
  /** Only where the listing asked for it (Home's "On now" row). */
  now?: LiveProgram;
}

/** A stretch of one channel's row; [program] null = nothing known (a gap, or not loaded yet). */
export interface GuideCell { startMs: number; endMs: number; program: LiveProgram | null }
/** One guide request: PAGE_ROWS channels × BLOCK_MS. */
export interface GuideWindow { page: number; block: number }
/** The guide's focus: a channel row, a moment in it, and the time at the left edge of the view. */
export interface GuideFocus { row: number; anchorMs: number; viewMs: number }
export type GuideMove = "left" | "right" | "up" | "down";

export const STEP_MS = 30 * 60_000;
/** How far the view moves when the focus runs out of it. */
export const PAGE_MS = 3 * STEP_MS;
export const BLOCK_MS = 6 * STEP_MS;
export const PAGE_ROWS = 20;

/** "HO" for "Harbour One", and for its label "5  Harbour One". */
export function channelInitials(label: string): string {
  return label.split("  ").pop()!.split(" ").filter(Boolean).slice(0, 2).map((w) => w.charAt(0)).join("").toUpperCase();
}
/** "5  Harbour One". */
export function channelLabel(c: LiveChannel): string { return [c.number, c.name].filter(Boolean).join("  "); }

/** Home's card: the programme over the channel's name, its progress as the card's bar. */
export function channelItem(c: LiveChannel, nowMs: number): MediaItem {
  const p = c.now;
  return {
    key: c.key, kind: c.kind, serverId: c.serverId, serverName: c.serverName, id: c.id, type: "channel",
    title: p ? p.title : c.name, seriesTitle: channelLabel(c), overview: p ? p.overview : undefined, thumb: c.logo, providerIds: {},
    durationMs: p ? p.endMs - p.startMs : undefined,
    positionMs: p ? Math.max(0, Math.min(p.endMs - p.startMs, nowMs - p.startMs)) : undefined,
  };
}

const parts = (n: string | undefined): number[] => (n || "").split(/[^0-9]+/).filter(Boolean).map(Number);

function compareNumbers(a: string | undefined, b: string | undefined): number {
  const x = parts(a), y = parts(b);
  if (!x.length || !y.length) return Math.min(1, y.length) - Math.min(1, x.length);
  for (let i = 0; i < Math.max(x.length, y.length); i++) {
    const c = (i < x.length ? x[i] : -1) - (i < y.length ? y[i] : -1);
    if (c) return c;
  }
  return 0;
}

/** Favourites first, then by number ("2" < "12" < "12.1"), then by name. */
export function sortChannels(channels: LiveChannel[]): LiveChannel[] {
  // (Chrome 63's sort isn't stable for longer lists: the index decides ties)
  return channels.map((c, i) => ({ c, i, n: c.name.toLowerCase() })).sort((a, b) =>
    Number(b.c.favorite) - Number(a.c.favorite) || compareNumbers(a.c.number, b.c.number) || (a.n < b.n ? -1 : a.n > b.n ? 1 : a.i - b.i)).map((x) => x.c);
}

/** In order, without empty entries; where two overlap the later one starts on time and cuts the earlier. */
export function clean(programs: LiveProgram[]): LiveProgram[] {
  const sorted = programs.filter((p) => p.endMs > p.startMs).map((p, i) => ({ p, i })).sort((a, b) => a.p.startMs - b.p.startMs || a.p.endMs - b.p.endMs || a.i - b.i).map((x) => x.p);
  const out: LiveProgram[] = [];
  sorted.forEach((p, i) => {
    const end = Math.min(p.endMs, i + 1 < sorted.length ? sorted[i + 1].startMs : Infinity);
    if (end > p.startMs) out.push(end === p.endMs ? p : { ...p, endMs: end });
  });
  return out;
}

export interface NowNext { now: LiveProgram | null; next: LiveProgram | null }

/** What's on at [nowMs] and what follows it. */
export function nowNext(programs: LiveProgram[], nowMs: number): NowNext {
  const list = clean(programs);
  return { now: list.filter((p) => nowMs >= p.startMs && nowMs < p.endMs)[0] || null, next: list.filter((p) => p.startMs > nowMs)[0] || null };
}

const unit = (x: number): number => Math.max(0, Math.min(1, x));

export function progress(p: LiveProgram, nowMs: number): number {
  return p.endMs <= p.startMs ? 0 : unit((nowMs - p.startMs) / (p.endMs - p.startMs));
}

/** A row from [fromMs] to [toMs] without holes: programmes clipped to it, gaps as empty cells. */
export function cells(programs: LiveProgram[], fromMs: number, toMs: number): GuideCell[] {
  const out: GuideCell[] = [];
  let at = fromMs;
  for (const p of clean(programs)) {
    if (p.endMs <= at) continue;
    if (p.startMs >= toMs) break;
    const start = Math.max(p.startMs, at);
    if (start > at) out.push({ startMs: at, endMs: start, program: null });
    at = Math.min(p.endMs, toMs);
    out.push({ startMs: start, endMs: at, program: p });
  }
  if (at < toMs) out.push({ startMs: at, endMs: toMs, program: null });
  return out;
}

export function cellAt(list: GuideCell[], ms: number): GuideCell | null {
  return list.filter((c) => ms >= c.startMs && ms < c.endMs)[0] || null;
}

/** The half hour [ms] is in, on the local clock ([offsetMs] = the zone's offset then: +5:45 counts too). */
export function floorStep(ms: number, offsetMs: number): number {
  return Math.floor((ms + offsetMs) / STEP_MS) * STEP_MS - offsetMs;
}

/** The half hour the guide starts with at [nowMs], on the viewer's clock. */
export function guideStart(nowMs: number): number {
  return floorStep(nowMs, zoneOffset(nowMs) * 60_000);
}

/** The requests a view needs: what it shows first, then the channels and the hours next to it. [toMs] is exclusive. */
export function windows(firstRow: number, lastRow: number, fromMs: number, toMs: number, rows: number): GuideWindow[] {
  if (rows <= 0 || toMs <= fromMs) return [];
  const pageOf = (r: number) => Math.floor(Math.max(0, Math.min(rows - 1, r)) / PAGE_ROWS);
  const p0 = pageOf(firstRow), p1 = pageOf(lastRow), last = Math.floor((rows - 1) / PAGE_ROWS);
  const b0 = Math.floor(fromMs / BLOCK_MS), b1 = Math.floor((toMs - 1) / BLOCK_MS);
  const out: GuideWindow[] = [];
  const add = (page: number, block: number) => { if (!out.some((w) => w.page === page && w.block === block)) out.push({ page, block }); };
  for (let p = p0; p <= p1; p++) for (let b = b0; b <= b1; b++) add(p, b);
  for (let p = p0; p <= p1; p++) add(p, b1 + 1);
  if (p1 < last) for (let b = b0; b <= b1; b++) add(p1 + 1, b);
  if (p0 > 0) for (let b = b0; b <= b1; b++) add(p0 - 1, b);
  return out;
}

/**
 * Where [m] takes the focus; null = it runs into the edge of the guide. Left / Right go from
 * programme to programme and move the view when the next one isn't in it (a programme longer than
 * the view is scrolled through); Up / Down keep the moment. The guide runs from [minMs] (now, on
 * the half hour) to [maxMs], [spanMs] of it are visible.
 */
export function moveFocus(m: GuideMove, f: GuideFocus, cellsOf: (row: number) => GuideCell[], rows: number, minMs: number, maxMs: number, spanMs: number): GuideFocus | null {
  const at = (anchorMs: number, viewMs = f.viewMs, row = f.row): GuideFocus => ({ row, anchorMs, viewMs });
  if (m === "up") return f.row <= 0 ? null : at(f.anchorMs, f.viewMs, f.row - 1);
  if (m === "down") return f.row >= rows - 1 ? null : at(f.anchorMs, f.viewMs, f.row + 1);
  const list = cellsOf(f.row);
  const cell = cellAt(list, f.anchorMs);
  if (!cell) return null;
  if (m === "right") {
    if (cell.endMs + STEP_MS <= f.viewMs + spanMs && cell.endMs < maxMs) return at(cell.endMs);
    const view = Math.max(f.viewMs, Math.min(f.viewMs + PAGE_MS, Math.max(minMs, maxMs - spanMs)));
    const anchor = cell.endMs < view + spanMs && cell.endMs < maxMs ? cell.endMs : Math.max(f.anchorMs, view);
    return anchor === f.anchorMs && view === f.viewMs ? null : at(anchor, view);
  }
  const before = cellAt(list, cell.startMs - 1);
  if (cell.startMs > f.viewMs && before) return at(Math.max(before.startMs, f.viewMs));
  if (f.viewMs <= minMs) return null;
  const view = Math.max(minMs, f.viewMs - PAGE_MS);
  return at(cell.startMs > view && before ? Math.max(before.startMs, view) : view, view);
}

/** The first row shown so that [row] is in view with one row to spare on either side. */
export function topRow(row: number, top: number, visible: number, rows: number): number {
  const t = row < top + 1 ? row - 1 : row > top + visible - 2 ? row - visible + 2 : top;
  return Math.max(0, Math.min(Math.max(0, rows - visible), t));
}

/** The channel [step] places from [index], around the ends (CH + / CH −); −1 with no channels. */
export function zap(index: number, step: number, rows: number): number {
  return rows <= 0 ? -1 : (((Math.max(index, 0) + step) % rows) + rows) % rows;
}

// ── pause and rewind: 0 = tuned in, endMs = the newest second the server has (LiveBuffer) ─────

/** Playing starts / returns this far behind the newest second (three HLS segments). */
export const EDGE_MS = 9_000;
/** Within this of the newest second counts as live. */
export const LIVE_MS = 25_000;

export function isLive(positionMs: number, endMs: number): boolean { return endMs - positionMs <= LIVE_MS; }

export function clampSeek(targetMs: number, endMs: number): number { return Math.max(0, Math.min(Math.max(0, endMs - EDGE_MS), targetMs)); }

/** Where a seek by [deltaMs] lands: never before tuning in, never past the live edge. */
export function seekLive(positionMs: number, deltaMs: number, endMs: number): number { return clampSeek(positionMs + deltaMs, endMs); }

/** The moment [positionMs] was on air (for "what am I watching" after a pause). */
export function airedAt(positionMs: number, endMs: number, nowMs: number): number {
  const behind = Math.max(0, endMs - positionMs);
  return nowMs - (behind <= LIVE_MS ? 0 : behind);
}

/** Fractions of the player's bar: where the kept stream begins, the position, and the live edge. */
export interface LiveBar { from: number; position: number; live: number }

const timed = (p: LiveProgram | null): p is LiveProgram => !!p && p.endMs > p.startMs;

/** The player's bar: the programme on air from its start to its end, or, with nothing in the guide, everything since tuning in. */
export function liveBar(p: LiveProgram | null, positionMs: number, endMs: number, nowMs: number): LiveBar {
  if (!timed(p)) return { from: 0, position: unit(positionMs / Math.max(endMs, 1)), live: 1 };
  const at = (ms: number) => unit((ms - p.startMs) / (p.endMs - p.startMs));
  return { from: at(nowMs - endMs), position: at(airedAt(positionMs, endMs, nowMs)), live: at(nowMs) };
}

/** Where a touch at [fraction] of the bar seeks to. */
export function barTarget(p: LiveProgram | null, fraction: number, endMs: number, nowMs: number): number {
  if (!timed(p)) return clampSeek(Math.trunc(fraction * endMs), endMs);
  return clampSeek(endMs - (nowMs - (p.startMs + Math.trunc(fraction * (p.endMs - p.startMs)))), endMs);
}
