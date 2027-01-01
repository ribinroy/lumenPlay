/** TVs: when the Music page's "Now playing" row is there, what it says, and what it does to the rest (spec/cases/now-row.json; Android: core NowRow.kt). Pure. */
import { lineAt, type Lyrics } from "./lyrics";

/** Also while paused: it mustn't go from under the finger on Pause. */
export const rowShows = (c: { tv: boolean; forYou: boolean; song: boolean }): boolean => c.tv && c.forYou && c.song;

/** At least half of it is in view: it stands in for the mini player. */
export function rowOnScreen(c: { top: number; height: number; scroll: number; view: number }): boolean {
  const seen = Math.min(c.top + c.height, c.scroll + c.view) - Math.max(c.top, c.scroll);
  return seen * 2 >= c.height;
}

/** The mini player; [room]: no video, not Now playing itself. The same song isn't shown twice. */
export const miniShows = (c: { song: boolean; room: boolean; row: boolean }): boolean => c.song && c.room && !c.row;

/** The row comes or goes: the page scrolls along, so what is looked at stays where it is. [seen]: nobody looked while another page lay over it. */
export const staysStill = (c: { below: boolean; scrolled: boolean; seen: boolean }): boolean => c.scrolled || c.below && c.seen;

/** How many songs the queue has, for [rowWords]; [endless]: Songs and Shuffle all top it up, what is loaded says nothing. */
export const rowCount = (c: { loaded: number; endless: boolean }): number | null => c.endless ? null : c.loaded;

/** Beside the heading. [count] null: a queue without an end. */
export function rowWords(c: { at: number; count: number | null; next: string }): string {
  return [c.count !== null && c.count > 1 ? `${c.at + 1} of ${c.count}` : "", c.next ? `Next: ${c.next}` : ""].filter((x) => x).join(" · ");
}

/** The song's lyrics are asked for: once, and only for who sees the row. */
export const rowAsks = (c: { row: boolean; asked: boolean }): boolean => c.row && !c.asked;

/** The one line of the lyrics at [ms]; "" = none, and nothing is said about it. */
export function rowLine(l: Lyrics | null, ms: number): string {
  const i = l ? lineAt(l, ms) : -1;
  return l && i >= 0 ? l.lines[i].text || "♪" : "";
}
