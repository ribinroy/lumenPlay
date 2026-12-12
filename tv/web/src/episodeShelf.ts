/**
 * The player's episode shelf (Down from the controls while an episode plays): which episodes it
 * shows and where its season labels go. Port of core playback/EpisodeShelf.kt; both replay
 * `spec/cases/episode-shelf.json` (test/sharedSpec.test.ts).
 *
 * The row starts at the playing episode and continues with the ones after it in series order
 * (season, then episode number), across season ends. Specials (season 0) stay out — Up Next
 * never reaches them either — unless a special is what's playing: then the specials after it
 * come first, then season 1 on.
 */
import type { MediaItem } from "./model";

/** At most this many cards (the playing one included): a long-running show stays light. */
export const SHELF_MAX_CARDS = 50;

const SPECIALS = 0;
const LAST = Number.MAX_VALUE;

/**
 * [current] (as given: the player's own item, e.g. with its live position) followed by the
 * episodes after it from [episodes] (any order: seasons, other items and duplicate ids are
 * dropped). Found by id, else by its season + episode number; not found at all, the episodes
 * numbered after it follow.
 */
export function shelfOrder(episodes: MediaItem[], current: MediaItem, limit = SHELF_MAX_CARDS): MediaItem[] {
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
  const following = at >= 0 ? eps.slice(at + 1) : eps.filter((e) => after(e, current));
  return [current].concat(following).slice(0, Math.max(1, limit));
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
