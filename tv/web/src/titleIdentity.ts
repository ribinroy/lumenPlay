/**
 * THE rule for "is this the same title?" across servers (port of :core TitleIdentity) — Home
 * rows, the merged browse pager, search, collections and the Watchlist all use it. Pure; the
 * shared cases in spec/cases/title-identity.json + title-normalisation.json bind it to Android.
 *
 * Two items are the same title when they are of the same type family and:
 *  1. they share any provider id (IMDb / TMDb / TVDb) → same;
 *  2. both carry an id of the SAME provider but no value matches → different (a remake, a
 *     different show with the same name);
 *  3. otherwise → the normalised title + year decide, and only across different servers.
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

/** Provider-id relation of [a] and [b] (rules 1–2). */
export function idVerdict(a: MediaItem, b: MediaItem): IdVerdict {
  let conflict = false;
  for (const k of KINDS) {
    const x = idOf(a, k), y = idOf(b, k);
    if (x && x === y) return "match";
    if (x && y) conflict = true;
  }
  return conflict ? "conflict" : "unknown";
}

export const serverOf = (i: MediaItem): string => serverKey(i.kind, i.serverId);

/** Same family and a shared provider id (rule 1 only — no title fallback). */
export const idsMatch = (a: MediaItem, b: MediaItem): boolean => family(a.type) === family(b.type) && idVerdict(a, b) === "match";

/** Same family and both carry an id of one provider, none matching (rule 2). */
export const conflicts = (a: MediaItem, b: MediaItem): boolean => family(a.type) === family(b.type) && idVerdict(a, b) === "conflict";

/** The full rule (see the file doc). */
export function sameTitle(a: MediaItem, b: MediaItem): boolean {
  if (family(a.type) !== family(b.type)) return false;
  const v = idVerdict(a, b);
  if (v !== "unknown") return v === "match";
  if (serverOf(a) === serverOf(b)) return false;
  const k = titleYearKey(a);
  return k !== null && k === titleYearKey(b);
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
  private byId: Record<string, number> = {};
  private byTitle: Record<string, number[]> = {};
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

  place(item: MediaItem): Placement {
    if (this.seenKeys[item.key]) return { kind: "duplicate" };
    this.seenKeys[item.key] = true;
    const ids = idKeys(item);
    const tk = titleYearKey(item);
    const hits: number[] = [];
    for (const k of ids) {
      if (this.byId[k] === undefined) continue;
      const h = this.find(this.byId[k]);
      if (hits.indexOf(h) < 0) hits.push(h);
    }
    hits.sort((a, b) => a - b);
    let existing: number | undefined = hits[0];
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
      if (this.members[other].some((o) => conflicts(o, item) || target.some((t) => conflicts(t, o)))) continue;
      target.push(...this.members[other]);
      this.members[other] = [];
      this.parent[other] = g;
      absorbed.push(other);
    }
    this.members[g].push(item);
    for (const k of ids) if (this.byId[k] === undefined) this.byId[k] = g;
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
