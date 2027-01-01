/**
 * The design canvas's width in stage px. 1920 on the TVs (one 1920×1080 canvas, scaled to fit).
 * The browser build's TV / desktop layout widens it when the window is wider than 16:9 (a
 * browser's tab / address bars over a 16:9 screen; main.ts fit()), up to [MAX_STAGE_ASPECT]: rows,
 * backdrops and the video run on to the window's edges instead of leaving bars. CSS reads the same
 * width as `--s-canvas-w` (styles/tokens.css). A window narrower than 16:9 makes it taller the same
 * way (`--s-canvas-h`, down to square): what sits at the bottom (the player's controls) moves down with
 * it by `--s-dy`.
 */
export const BASE_STAGE_W = 1920;
export const STAGE_H = 1080;
/** Wider windows than this (ultrawide monitors) keep side bars: the layout isn't made for them. */
export const MAX_STAGE_ASPECT = 2.2;
/** Taller windows than this (narrower than square) keep bars above and below; phones / tablets
 *  get mobile mode before that (src/mobile/mode.ts). */
export const MIN_STAGE_ASPECT = 1;

let width = BASE_STAGE_W;
let height = STAGE_H;

/** The page margin, left and right (stage px): 5% on the TVs, whose picture may be cut at the edges. */
export const TV_EDGE = 96;
/** In a desktop browser: as far from the sides as the logo is from the top. */
export const DESKTOP_EDGE = 52;
/** The page margin now (CSS: `--s-edge-x`). */
export let EDGE = TV_EDGE;

/** The canvas width now (stage px). */
export function stageW(): number { return width; }

/** The canvas height now (stage px): 1080, taller in a window narrower than 16:9 (`--s-canvas-h`). */
export function stageH(): number { return height; }

/** main.ts fit(): the size for this window. */
export function setStageSize(w: number, h: number, edge = TV_EDGE): void { width = w; height = h; EDGE = edge; }

/** The canvas height for a [vw]×[vh] window: 1080 from 16:9 on, taller for narrower windows down to square. Pure. */
export function stageHeightFor(vw: number, vh: number): number {
  if (!(vw > 0 && vh > 0)) return STAGE_H;
  const aspect = Math.max(vw / vh, MIN_STAGE_ASPECT);
  return Math.max(STAGE_H, Math.round(BASE_STAGE_W / aspect));
}

/** The canvas width for a [vw]×[vh] window: 1920 up to 16:9, then the window's shape up to the cap. Pure. */
export function stageWidthFor(vw: number, vh: number): number {
  if (!(vw > 0 && vh > 0)) return BASE_STAGE_W;
  const aspect = Math.min(vw / vh, MAX_STAGE_ASPECT);
  return Math.max(BASE_STAGE_W, Math.round(STAGE_H * aspect));
}

/** How much of the stage's foot the now-playing bar covers (src/music/bar.ts): pages scroll their end above it. */
export function barRoom(): number { return document.documentElement.classList.contains("mu-on") ? 150 : 0; }
