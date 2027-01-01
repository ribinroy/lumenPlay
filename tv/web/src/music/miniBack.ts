/**
 * The remote's Back and the mini player (spec/cases/mini-player.json; Android: core MiniPlayerBack.kt): on the
 * menu's own pages it is the quick way there, and from there it does what it does without music. On the Music page
 * the "Now playing" row (nowRowRule.ts) is that place while it is on screen. Pure.
 */
export interface BackAt {
  /** One of the menu's own pages, not one opened from there. */
  tab: boolean;
  /** A menu or a sheet is open on it. */
  open?: boolean;
  /** The mini player is there, and has the focus. */
  shown: boolean;
  held: boolean;
  /** The row is on screen, and has the focus. */
  row?: boolean;
  inRow?: boolean;
}
/** "player", "row": it gets the focus; "return": the page gets it back; "page": the page's own Back. */
export type BackTo = "player" | "row" | "return" | "page";
export function miniBack(c: BackAt): BackTo {
  if (c.open) return "page";
  if (c.row && !c.held) return c.tab && !c.inRow ? "row" : "page";
  if (!c.shown) return "page";
  if (c.held) return c.tab ? "page" : "return";
  return c.tab ? "player" : "page";
}
