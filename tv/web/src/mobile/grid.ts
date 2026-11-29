/**
 * Poster grid geometry in mobile mode (browser build): the Movies / Shows grid (screens/browse.ts)
 * sizes its columns and cells from the viewport instead of the TV's fixed 1920 px canvas. Pure
 * (unit-tested); the screen feeds it the grid's measured width and the CSS card size / gap.
 */

export interface MobileGrid {
  cols: number;
  cellW: number;
  cellH: number;
  gapX: number;
  gapY: number;
  /** Row to row distance (px). */
  pitch: number;
}

/** Fewest columns on a phone held upright. */
export const MIN_COLS = 3;
/** A cell may shrink to this share of the CSS poster width (--m-pw) before a column is dropped. */
export const SHRINK = 0.9;

/**
 * [width] = the grid's inner width (viewport minus gutters), [gap] = the card gap (--m-card-gap),
 * [poster] = the preferred poster width (--m-pw). As many columns as fit cells of at least
 * poster × SHRINK, never fewer than MIN_COLS; cells share the width exactly (2:3 posters).
 */
export function mobileGrid(width: number, gap: number, poster: number): MobileGrid {
  const w = Math.max(0, width), g = Math.max(0, gap), min = Math.max(1, poster * SHRINK);
  const cols = Math.max(MIN_COLS, Math.floor((w + g) / (min + g)));
  const cellW = Math.max(1, (w - g * (cols - 1)) / cols);
  const cellH = cellW * 1.5;
  const gapY = g + 4;
  return { cols, cellW, cellH, gapX: g, gapY, pitch: cellH + gapY };
}

/** Grid geometry changed enough to lay the cells out again. */
export function gridChanged(a: MobileGrid | null, b: MobileGrid | null): boolean {
  if (!a || !b) return a !== b;
  return a.cols !== b.cols || Math.abs(a.cellW - b.cellW) > 0.5 || Math.abs(a.pitch - b.pitch) > 0.5;
}

/**
 * The rows to keep in the DOM for a page scrolled [scroll] px into the grid (negative = the grid
 * starts below the top) with a [view] px tall viewport: the visible rows plus [buffer] rows on
 * each side, clamped to [0, rows - 1]. lo > hi when there are no rows.
 */
export function visibleRows(scroll: number, view: number, pitch: number, rows: number, buffer = 3): { first: number; lo: number; hi: number } {
  if (rows <= 0 || pitch <= 0) return { first: 0, lo: 0, hi: -1 };
  const first = Math.max(0, Math.min(rows - 1, Math.floor(Math.max(0, scroll) / pitch)));
  const last = Math.max(first, Math.min(rows - 1, Math.floor(Math.max(0, scroll + view) / pitch)));
  return { first, lo: Math.max(0, first - buffer), hi: Math.min(rows - 1, last + buffer) };
}

/**
 * Keyboard focus under a sticky bar (the Movies / Shows chips, the Search field): scroll
 * [scroller] at once so [el] starts [pad] px below [bar]. Runs before src/mobile's own reveal,
 * which then finds the element in view and leaves it. DOM, browser build only.
 */
export function clearOfBar(scroller: HTMLElement, el: Element, bar: Element, pad = 8): void {
  const over = bar.getBoundingClientRect().bottom + pad - el.getBoundingClientRect().top;
  if (over > 0) scroller.scrollTop -= over;
}
