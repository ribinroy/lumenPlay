/**
 * The design canvas's width in stage px. 1920 on the TVs (one 1920×1080 canvas, scaled to fit).
 * The browser build's TV / desktop layout widens it when the window is wider than 16:9 (a
 * browser's tab / address bars over a 16:9 screen; main.ts fit()), up to [MAX_STAGE_ASPECT]: rows,
 * backdrops and the video run on to the window's edges instead of leaving bars. CSS reads the same
 * width as `--s-canvas-w` (styles/tokens.css).
 */
export const BASE_STAGE_W = 1920;
export const STAGE_H = 1080;
/** Wider windows than this (ultrawide monitors) keep side bars: the layout isn't made for them. */
export const MAX_STAGE_ASPECT = 2.2;

let width = BASE_STAGE_W;

/** The canvas width now (stage px). */
export function stageW(): number { return width; }

/** main.ts fit(): the width for this window. */
export function setStageW(w: number): void { width = w; }

/** The canvas width for a [vw]×[vh] window: 1920 up to 16:9, then the window's shape up to the cap. Pure. */
export function stageWidthFor(vw: number, vh: number): number {
  if (!(vw > 0 && vh > 0)) return BASE_STAGE_W;
  const aspect = Math.min(vw / vh, MAX_STAGE_ASPECT);
  return Math.max(BASE_STAGE_W, Math.round(STAGE_H * aspect));
}
