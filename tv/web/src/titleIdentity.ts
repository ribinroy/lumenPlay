/**
 * THE rule for "is this the same title / show / episode?" across servers (port of :core
 * TitleIdentity). Pure; the shared cases in spec/cases/title-identity.json +
 * title-normalisation.json bind it to Android. Nothing else compares titles or their ids itself
 * (people are matched by name in person.ts — not titles).
 *
 * Two items are the same title when they are of the same type family and:
 *  1. they share any provider id (IMDb / TMDb / TVDb) → same;
 *  2. both carry an id of the SAME provider but no value matches → different (a remake, a
 *     different show with the same name);
 *  3. otherwise → the normalised title + year decide, and only across different servers.
 *
 * Used by:
 * - [sameTitle] / [Grouper] / [mergeTitles]: every Home row, search, person pages, collection
 *   titles, the merged browse pager, Similar titles, the Watchlist row (mergeWatchlist),
 *   "watched on any server" (watchedAnywhere), Details' versions from Home (withVersions), the
 *   demo's copies;
 * - [idsMatch]: Identify / Mark as watched / Delete targets (the other servers' copies by id);
 * - [sameOnServer]: findCopies (a title's other entry on its own server: Details' versions, a
 *   show's copy in another library);
 * - [sameWithinServer] / [idKeys] / [titleYearKey]: FavoritesBook (hearts, removals);
 * - [sameEpisodes]: Delete (a season's / episode's copy inside each server's show);
 *   [sameShows] / [sameName]: kept with Android's (its findSame episode lookup);
 * - [nameKey]: Shows (one show per Up Next), the screensaver's one slide per show;
 * - [collectionNameKey]: mergeCollections (a Plex collection = a Jellyfin box set);
 * - [idVerdictOf]: pickCandidate (Identify's id lookups).
 */
import { serverKey, type MediaItem, type MediaType } from "./model";

export type IdVerdict = "match" | "conflict" | "unknown";

/** Type families: only items of one family can be the same title. */
export function family(t: MediaType): number {
  return t === "movie" ? 0 : t === "show" ? 1 : t === "season" ? 2 : t === "episode" ? 3 : t === "collection" ? 5 : 4;
}

/**
 * One UTF-16 unit is a letter (L*) or a decimal digit (Nd) — Kotlin's Char.isLetterOrDigit.
 * `\p{…}` needs the `u` flag (Chrome 64+); built at runtime so older engines fall back to Latin.
 */
const LETTER_OR_DIGIT: RegExp = (() => {
  try { return new RegExp("^[\\p{L}\\p{Nd}]$", "u"); } catch { return /^[a-z0-9À-ɏ]$/i; }
})();

/**
 * Title text for comparisons: lower-case letters and digits only, Unicode-aware ("Amélie",
 * "君の名は。", "മഞ്ഞുമ്മൽ ബോയ്സ്" keep their letters). Per UTF-16 unit, as on Android: combining
 * marks, punctuation, spaces and characters outside the BMP are dropped.
 */
export function normalizeTitle(title: string | null | undefined): string {
  const s = (title ?? "").toLowerCase();
  let out = "";
  for (let i = 0; i < s.length; i++) {
    const c = s.charAt(i);
    const code = c.charCodeAt(0);
    if (code >= 0xd800 && code <= 0xdfff) continue; // a surrogate half is no letter on its own
    if ((code >= 0x61 && code <= 0x7a) || (code >= 0x30 && code <= 0x39) || (code > 0x7f && LETTER_OR_DIGIT.test(c))) out += c;
  }
  return out;
}

const idOf = (i: MediaItem, k: "imdb" | "tmdb" | "tvdb"): string | undefined => (i.providerIds ? i.providerIds[k] || undefined : undefined);
const KINDS: Array<"imdb" | "tmdb" | "tvdb"> = ["imdb", "tmdb", "tvdb"];

/** Provider-id relation of two id sets (rules 1–2), e.g. an Identify candidate's. */
export function idVerdictOf(a: Record<string, string | undefined>, b: Record<string, string | undefined>): IdVerdict {
  let conflict = false;
  for (const k of KINDS) {
    const x = a[k] || undefined, y = b[k] || undefined;
    if (x && x === y) return "match";
    if (x && y) conflict = true;
  }
  return conflict ? "conflict" : "unknown";
}

/** Provider-id relation of [a] and [b] (rules 1–2). */
export function idVerdict(a: MediaItem, b: MediaItem): IdVerdict {
  return idVerdictOf(a.providerIds ?? {}, b.providerIds ?? {});
}

export const serverOf = (i: MediaItem): string => serverKey(i.kind, i.serverId);

/** Same family and a shared provider id (rule 1 only — no title fallback). */
export const idsMatch = (a: MediaItem, b: MediaItem): boolean => family(a.type) === family(b.type) && idVerdict(a, b) === "match";

/** The last episode number [e] covers (its own, unless one file holds several). */
export const lastNumber = (e: MediaItem): number | undefined => (e.episode == null ? undefined : Math.max(e.episode, e.episodeEnd ?? e.episode));

/**
 * Two episodes cover the same numbers: a file with two episodes (S1E1-E2) is no copy of either
 * one. Plex never says where an episode ends, so nothing can be told against one of its.
 */
export function sameSpan(a: MediaItem, b: MediaItem): boolean {
  if (a.type !== "episode" || b.type !== "episode" || a.kind === "plex" || b.kind === "plex") return true;
  const length = (e: MediaItem) => (lastNumber(e) ?? 0) - (e.episode ?? 0);
  return length(a) === length(b);
}

/** Same family and both carry an id of one provider, none matching (rule 2). */
export const conflicts = (a: MediaItem, b: MediaItem): boolean => family(a.type) === family(b.type) && idVerdict(a, b) === "conflict";

/** The full rule (see the file doc). */
export function sameTitle(a: MediaItem, b: MediaItem): boolean {
  if (family(a.type) !== family(b.type) || !sameSpan(a, b)) return false;
  const v = idVerdict(a, b);
  if (v !== "unknown") return v === "match";
  if (serverOf(a) === serverOf(b)) return false;
  const k = titleYearKey(a);
  return k !== null && k === titleYearKey(b);
}

/**
 * Two entries of ONE server's list (its favorites / Watchlist) that are one title: the same
 * entry, or [sameTitle] without its "different servers" condition — rules 1–3 with title + year
 * also deciding within a server (a list names each title once, so two entries alike are one).
 */
export function sameWithinServer(a: MediaItem, b: MediaItem): boolean {
  if (a.key === b.key) return true;
  if (family(a.type) !== family(b.type)) return false;
  const v = idVerdict(a, b);
  if (v !== "unknown") return v === "match";
  const k = titleYearKey(a);
  return k !== null && k === titleYearKey(b);
}

/**
 * Two library entries of ONE server are one title, so the files of both are its versions (two
 * libraries have it): a shared id. Name and year alone are two films as likely as one: they count
 * only when neither entry has any id and both run about as long.
 */
export function sameOnServer(a: MediaItem, b: MediaItem): boolean {
  if (serverOf(a) !== serverOf(b) || family(a.type) !== family(b.type) || !sameSpan(a, b)) return false;
  const v = idVerdict(a, b);
  if (v !== "unknown") return v === "match";
  if (idKeys(a).length || idKeys(b).length || !a.durationMs || !b.durationMs) return false;
  const k = titleYearKey(a);
  return k !== null && k === titleYearKey(b) && closeLength(a.durationMs, b.durationMs);
}

/** Two lengths are the same cut's: 3 s / 1 % apart at most. */
export const closeLength = (aMs: number, bMs: number): boolean => Math.abs(aMs - bMs) <= Math.max(3_000, Math.max(aMs, bMs) / 100);

/** Key for a show's (or any) name on its own — no year, no ids: normalised, null when nothing is left. */
export function nameKey(name: string | null | undefined): string | null {
  const n = normalizeTitle(name);
  return n ? n : null;
}

/** [a] and [b] are the same name ([nameKey]); two blank names are not. */
export function sameName(a: string | null | undefined, b: string | null | undefined): boolean {
  const k = nameKey(a);
  return k !== null && k === nameKey(b);
}

/**
 * Key for a collection's name: a Plex collection and a Jellyfin / Emby box set carry no provider
 * ids, so "The Matrix Collection" and "The Matrix" are one by name. Empty = never pairs.
 */
export function collectionNameKey(name: string): string {
  return normalizeTitle(name.toLowerCase().replace(/collection/g, ""));
}

/**
 * Which of [candidates] (shows on one server whose name matches) is [series] (the show on the
 * other server, read in full) — two shows can share a name ("The Office" 2001 / 2005). A shared
 * provider id decides; then candidates whose ids contradict [series]' are out, as are ones whose
 * year is more than a year off; one left is the show, more are ambiguous (none) unless an exact
 * year singles one out. Without [series] only a single candidate is taken.
 */
export function sameShows(candidates: MediaItem[], series: MediaItem | null | undefined): MediaItem[] {
  const shows = candidates.filter((c, i) => c.type === "show" && candidates.map((x) => x.key).indexOf(c.key) === i);
  if (!series) return shows.length === 1 ? shows : [];
  const byId = shows.filter((c) => idVerdict(c, series) === "match");
  if (byId.length) return byId;
  const left = shows.filter((c) => idVerdict(c, series) !== "conflict" && (c.year == null || series.year == null || Math.abs(c.year - series.year) <= 1));
  if (left.length <= 1) return left;
  const sameYear = left.filter((c) => series.year != null && c.year === series.year);
  return sameYear.length === 1 ? sameYear : [];
}

/** [found] (episodes with the right show + S/E numbers) that can be [episode]: contradicting ids and other spans ([sameSpan]) out, a shared id wins. */
export function sameEpisodes(found: MediaItem[], episode: MediaItem): MediaItem[] {
  const ok = found.filter((e) => e.type === "episode" && !conflicts(e, episode) && sameSpan(e, episode));
  const byId = ok.filter((e) => idVerdict(e, episode) === "match");
  return byId.length ? byId : ok;
}

/** Titles shorter than this (normalised) never pair by title + year. */
export const MIN_TITLE_CHARS = 2;

/** Fallback key for movies / shows: family + normalised title + year ("0:t:theodyssey:2026"). */
export function titleYearKey(i: MediaItem): string | null {
  if (i.type !== "movie" && i.type !== "show") return null;
  if (i.year == null) return null;
  const n = normalizeTitle(i.title);
  return n.length >= MIN_TITLE_CHARS ? `${family(i.type)}:t:${n}:${i.year}` : null;
}

/**
 * One episode listed twice on ONE server (the same show in two libraries, or a second file the
 * server didn't merge): the same show name, numbers and episode name. Null when any is missing:
 * two shows of one name are told apart by their episodes' names.
 */
export function twinKey(i: MediaItem): string | null {
  if (i.type !== "episode" || i.season == null || i.episode == null) return null;
  const show = nameKey(i.seriesTitle), name = nameKey(i.title);
  return show && name ? `${serverOf(i)}|${show}|${i.season}|${i.episode}-${lastNumber(i)}|${name}` : null;
}

/** Family-scoped provider id keys ("1:imdb:tt…"): two items share a key ⇔ rule 1 holds. */
export function idKeys(i: MediaItem): string[] {
  const f = family(i.type);
  const out: string[] = [];
  for (const k of KINDS) { const v = idOf(i, k); if (v) out.push(`${f}:${k}:${v}`); }
  return out;
}

export type Placement =
  | { kind: "duplicate" }
  | { kind: "joined"; group: number }
  | { kind: "created"; group: number }
  /** The item bridged [group] and the later groups [absorbed] (ascending): their members were
   *  appended to [group] in that order, then the item; [absorbed] stay empty from now on. */
  | { kind: "merged"; group: number; absorbed: number[] };

/**
 * Incremental grouping by [sameTitle] with hash indexes (TitleIdentity.Grouper), so a long
 * merged listing (the browse pager) and a short Home row share one implementation. Items are
 * offered in preference order; [place] says where each goes.
 *
 * Grouping by shared ids is transitive: an item sharing its IMDb id with group A and its TMDb id
 * with group B bridges them, so B folds into A ("merged") — the earlier group survives and keeps
 * its number, a folded group stays empty. Groups whose versions contradict ([conflicts]) are
 * never folded.
 */
export class Grouper {
  private seenKeys: Record<string, true> = {};
  /** Per id, its group — more than one only when it is on episodes of a different span ([sameSpan]). */
  private byId: Record<string, number[]> = {};
  private byTitle: Record<string, number[]> = {};
  private byTwin: Record<string, number> = {};
  /** Union-find parent of each group (a folded group points at the one it joined). */
  private parent: number[] = [];
  readonly members: MediaItem[][] = [];

  get groupCount(): number { return this.members.length; }

  private find(g: number): number {
    let r = g;
    while (this.parent[r] !== r) r = this.parent[r];
    while (this.parent[g] !== r) { const n = this.parent[g]; this.parent[g] = r; g = n; }
    return r;
  }

  private spans(g: number, item: MediaItem): boolean { return this.members[g].every((m) => sameSpan(m, item)); }

  place(item: MediaItem): Placement {
    if (this.seenKeys[item.key]) return { kind: "duplicate" };
    this.seenKeys[item.key] = true;
    const ids = idKeys(item);
    const tk = titleYearKey(item);
    const twin = twinKey(item);
    const hits: number[] = [];
    for (const k of ids) {
      for (const at of this.byId[k] ?? []) {
        const h = this.find(at);
        if (hits.indexOf(h) < 0 && this.spans(h, item)) hits.push(h);
      }
    }
    hits.sort((a, b) => a - b);
    let existing: number | undefined = hits[0];
    if (existing === undefined && twin && this.byTwin[twin] !== undefined) {
      // the same episode listed twice on this server
      const t = this.find(this.byTwin[twin]);
      if (!this.members[t].some((m) => conflicts(m, item))) existing = t;
    }
    if (existing === undefined && tk && this.byTitle[tk]) {
      // no shared id: pair by title + year with a group that has no copy on this server yet
      // and no version whose ids contradict this one
      existing = this.byTitle[tk].map((g) => this.find(g))
        .filter((g) => !this.members[g].some((m) => serverOf(m) === serverOf(item) || conflicts(m, item)))[0];
    }
    const g = existing !== undefined ? existing : (this.parent.push(this.members.length), this.members.push([]) - 1);
    // later groups this item also shares an id with fold into the earliest one, unless one of
    // their versions contradicts a version already in it
    const absorbed: number[] = [];
    for (const other of hits.slice(1)) {
      const target = this.members[g];
      if (this.members[other].some((o) => conflicts(o, item) || target.some((t) => conflicts(t, o) || !sameSpan(t, o)))) continue;
      target.push(...this.members[other]);
      this.members[other] = [];
      this.parent[other] = g;
      absorbed.push(other);
    }
    this.members[g].push(item);
    for (const k of ids) { const l = this.byId[k] ?? (this.byId[k] = []); if (!l.some((x) => this.spans(this.find(x), item))) l.push(g); }
    if (twin && this.byTwin[twin] === undefined) this.byTwin[twin] = g;
    if (tk) { const l = this.byTitle[tk] || (this.byTitle[tk] = []); if (l.indexOf(g) < 0) l.push(g); }
    // (byId / byTitle may still name a folded group: lookups resolve it with find)
    if (absorbed.length) return { kind: "merged", group: g, absorbed };
    return existing !== undefined ? { kind: "joined", group: g } : { kind: "created", group: g };
  }
}

/** [group] (first = preferred) as one card: the first copy, remembering the others. */
export function asTitle(group: MediaItem[]): MediaItem {
  const first: MediaItem = { ...group[0], alsoOn: undefined, versions: undefined };
  if (group.length < 2) return first;
  first.versions = [first].concat(group.slice(1));
  const kinds = group.slice(1).map((g) => g.kind).filter((k, i, a) => k !== first.kind && a.indexOf(k) === i);
  if (kinds.length) first.alsoOn = kinds;
  return first;
}

/** HomeRowsBuilder.merge: [items] (in preference order) grouped into titles; order of first appearance. */
export function mergeTitles(items: MediaItem[]): MediaItem[] {
  const g = new Grouper();
  for (const it of items) g.place(it);
  return g.members.filter((m) => m.length > 0).map(asTitle);
}
