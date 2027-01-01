/**
 * Whether a Home reload changed anything on screen (Android HomeViewModel compares its rows the
 * same way): unchanged rows aren't redrawn, and a refresh that changed nothing a card shows keeps
 * the rows in place.
 */
import type { Row } from "./library";
import type { MediaItem } from "./model";
import { isNew } from "./screens/cards";

/** Same rows, same titles in the same order (a finished load that changed nothing isn't redrawn). */
export function sameRows(a: Row[], b: Row[]): boolean {
  if (a.length !== b.length) return false;
  return a.every((r, i) => r.id === b[i].id && r.items.length === b[i].items.length &&
    r.items.every((t, j) => t.key === b[i].items[j].key && !!t.played === !!b[i].items[j].played && (t.positionMs ?? 0) === (b[i].items[j].positionMs ?? 0)));
}

/** Everything a card or row head shows is the same (a refresh may then keep the rows on screen). */
export function sameHome(a: Row[], b: Row[]): boolean {
  if (!sameRows(a, b)) return false;
  // what the card shows: "NEW" rather than the raw added date
  const card = (t: MediaItem) => [t.title, t.seriesTitle, t.durationMs, t.unwatched, (t.alsoOn ?? []).join(","), t.thumb, t.poster, t.backdrop, isNew(t) ? 1 : 0,
    // not shown, but a second file must reach what the card plays and offers
    (t.files ?? []).map((f) => f.media.id).join(",")].join("|");
  return a.every((r, i) => r.title === b[i].title && r.subtitle === b[i].subtitle && r.style === b[i].style &&
    r.items.every((t, j) => card(t) === card(b[i].items[j])));
}
