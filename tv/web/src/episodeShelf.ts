/**
 * The player's episode shelf (Down from the controls while an episode plays): which episodes it
 * shows and where its season labels go. Port of core playback/EpisodeShelf.kt; both replay
 * `spec/cases/episode-shelf.json` (test/sharedSpec.test.ts).
 *
 * The row is the show's episodes in series order (season, then episode number), across seasons,
 * with the playing one where it falls (`playing`: highlighted, focused on open). Specials
 * (season 0) stay out — Up Next never reaches them either — unless a special is what's playing:
 * then they're in too (season 0 sorts first). A long show keeps a window around the playing one:
 * up to SHELF_MAX_BEFORE before it, the rest after, SHELF_MAX_CARDS in all.
 */
import type { MediaItem } from "./model";

/** At most this many cards (the playing one included): a long-running show stays light. */
export const SHELF_MAX_CARDS = 50;

/** At most this many cards before the playing one (the rest of the window comes after it). */
export const SHELF_MAX_BEFORE = 15;

/** The row: [cards] in series order, [playing] = the playing episode's index in it. */
export interface ShelfCards { cards: MediaItem[]; playing: number }

const SPECIALS = 0;
const LAST = Number.MAX_VALUE;

/**
 * The show's episodes from [episodes] (any order: seasons, other items and duplicate ids are
 * dropped) with [current] (as given: the player's own item, e.g. with its live position) in its
 * place. Found by id, else by its season + episode number; not found, it goes in where its
 * numbers put it (without numbers: alone). At most [limit] cards around it.
 */
export function shelfOrder(episodes: MediaItem[], current: MediaItem, limit = SHELF_MAX_CARDS): ShelfCards {
  const withSpecials = current.season === SPECIALS;
  const seen: Record<string, true> = {};
  const eps = episodes
    .filter((e) => {
      if (e.type !== "episode" || (!withSpecials && e.season === SPECIALS) || seen[e.id]) return false;
      seen[e.id] = true;
      return true;
    })
    .map((e, i) => ({ e, i }))
    // season, then episode; unnumbered last; ties keep the server's order (stable on old engines too)
    .sort((a, b) => (a.e.season ?? LAST) - (b.e.season ?? LAST) || (a.e.episode ?? LAST) - (b.e.episode ?? LAST) || a.i - b.i)
    .map((x) => x.e);
  let at = -1;
  for (let i = 0; i < eps.length; i++) if (eps[i].id === current.id) { at = i; break; }
  if (at < 0 && current.season != null && current.episode != null) {
    for (let i = 0; i < eps.length; i++) if (eps[i].season === current.season && eps[i].episode === current.episode) { at = i; break; }
  }
  let all: MediaItem[];
  let playing: number;
  if (at >= 0) {
    all = eps.slice();
    all[at] = current;
    playing = at;
  } else if (current.season == null || current.episode == null) {
    all = [current];
    playing = 0;
  } else {
    let ins = eps.length;
    for (let i = 0; i < eps.length; i++) if (after(eps[i], current)) { ins = i; break; }
    all = eps.slice(0, ins).concat([current], eps.slice(ins));
    playing = ins;
  }
  // the window: up to SHELF_MAX_BEFORE before the playing one, the rest after; near the end of
  // the show the window slides back so it stays full
  const n = Math.max(1, limit);
  let from = Math.max(0, playing - Math.min(SHELF_MAX_BEFORE, n - 1));
  const end = Math.min(all.length, from + n);
  from = Math.min(from, Math.max(0, end - n));
  return { cards: all.slice(from, end), playing: playing - from };
}

/** Room around the playing episode's guessed place in its season listing (numbering gaps, specials). */
export const SHELF_WINDOW_SLACK = 10;

/** How many of the playing episode's season listing the shelf reads (from [shelfSeasonStart]). */
export const SHELF_SEASON_PAGE = SHELF_MAX_CARDS + SHELF_MAX_BEFORE + 2 * SHELF_WINDOW_SLACK;

/**
 * EpisodeShelf.seasonStart: where the shelf starts reading [current]'s season listing — its place
 * guessed from its episode number, less SHELF_MAX_BEFORE and SHELF_WINDOW_SLACK. A 700-episode
 * season is never read whole (over the body cap) — only SHELF_SEASON_PAGE episodes from here.
 */
export function shelfSeasonStart(current: MediaItem): number {
  return Math.max(0, (current.episode ?? 1) - 1 - SHELF_MAX_BEFORE - SHELF_WINDOW_SLACK);
}

/**
 * EpisodeShelf.nextSeasonNeed: how many of the next season's first episodes the row still has
 * room for after [season] (what was read of [current]'s season). 0 = the season fills it.
 */
export function shelfNextSeasonNeed(season: MediaItem[], current: MediaItem, limit = SHELF_MAX_CARDS): number {
  const all = shelfOrder(season, current, season.length + 1);
  const after = all.cards.length - 1 - all.playing;
  return Math.max(0, Math.max(1, limit) - 1 - Math.min(all.playing, SHELF_MAX_BEFORE) - after);
}

/** Per card: its season's name where a season starts in the row (the first card too), else null. */
export function shelfSeasonLabels(cards: MediaItem[]): Array<string | null> {
  return cards.map((e, i) => (i > 0 && e.season === cards[i - 1].season ? null : seasonName(e.season)));
}

export function seasonName(season: number | undefined): string | null {
  if (season == null) return null;
  return season === SPECIALS ? "Specials" : `Season ${season}`;
}

function after(e: MediaItem, current: MediaItem): boolean {
  if (current.season == null || e.season == null) return false;
  if (e.season !== current.season) return e.season > current.season;
  if (current.episode == null || e.episode == null) return false;
  return e.episode > current.episode;
}
