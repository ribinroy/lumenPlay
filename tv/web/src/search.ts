/**
 * Unified search, as on Android (core library/Search.kt): rank by how well a title matches the
 * query, interleave the servers within a rank, merge the same title across servers and group
 * into Movies / Shows / Episodes / People; a person picked from the results lists their titles
 * from every server that knows them. Pure (unit-tested); [searchAll] runs the servers.
 */
import { interleave, mergeTitles, releaseKey, stableSort } from "./browse";
import type { MediaItem, ServerKind } from "./model";

/** A person on one server. Plex people are section-scoped ([sectionId] + [role] build the filmography query). */
export interface PersonRef { kind: ServerKind; serverId: string; id: string; name: string; photo?: string; sectionId?: string; role?: string }
export interface SearchHits { items: MediaItem[]; people: PersonRef[] }
/** A person shown once even if several servers / sections know them; the first ref is the face. */
export interface PersonResult { key: string; name: string; refs: PersonRef[] }

export interface SearchGroups {
  query: string;
  movies: MediaItem[];
  shows: MediaItem[];
  episodes: MediaItem[];
  people: PersonResult[];
  /** Servers that failed or timed out (results may be partial). */
  failed: number;
}

export const GROUP_LIMIT = 30;
export const SEARCH_LIMIT = 20;
export const MIN_LEN = 2;
export const MAX_LEN = 60;
export const emptyGroups = (query = ""): SearchGroups => ({ query, movies: [], shows: [], episodes: [], people: [], failed: 0 });
export const isEmpty = (g: SearchGroups): boolean => !g.movies.length && !g.shows.length && !g.episodes.length && !g.people.length;

// letters / digits of the common scripts (no \p{L}: Samsung's Chrome 63 has no Unicode property escapes)
const NON_ALNUM = /[^a-z0-9ß-ɏͰ-ϿЀ-ӿ֐-׿؀-ۿऀ-ॿ぀-ヿ㐀-鿿가-힯]+/g;

/** "Amélie (2001)!" → "amelie 2001". */
export function normalize(s: string): string {
  const base = typeof s.normalize === "function" ? s.normalize("NFD").replace(/[̀-ͯ]+/g, "") : s;
  return base.toLowerCase().replace(NON_ALNUM, " ").trim();
}

/** Relevance of [text] for [query] (lower is better): 0 exact, 1 prefix, 2 a word starts with it, 3 contains, 4 other. */
export function rank(text: string, query: string): number {
  const t = normalize(text);
  const q = normalize(query);
  if (!q) return 4;
  if (t === q) return 0;
  if (t.indexOf(q) === 0) return 1;
  if (t.split(" ").some((w) => w.indexOf(q) === 0) || (" " + t).indexOf(" " + q) >= 0) return 2;
  if (t.indexOf(q) >= 0) return 3;
  return 4;
}

/** Best match of the item's own title or (episodes) its show's title. */
export function rankOf(item: MediaItem, query: string): number {
  return Math.min(rank(item.title, query), item.seriesTitle ? rank(item.seriesTitle, query) : 99);
}

/** People by normalised name: the same person on two servers / sections shows once. */
export function mergePeople(query: string, perServer: PersonRef[][]): PersonResult[] {
  const ordered = stableSort(interleave(perServer), (a, b) => rank(a.name, query) - rank(b.name, query));
  const groups: Record<string, PersonRef[]> = {};
  const order: string[] = [];
  for (const p of ordered) {
    const k = normalize(p.name);
    if (!k) continue;
    if (!groups[k]) { groups[k] = []; order.push(k); }
    const refs = groups[k];
    if (!refs.some((r) => r.kind === p.kind && r.serverId === p.serverId && r.id === p.id && r.sectionId === p.sectionId)) refs.push(p);
  }
  return order.map((k) => {
    const refs = groups[k];
    // best-ranked spelling of the name; the face is the first ref that has a photo
    const withPhoto = stableSort(refs, (a, b) => (a.photo ? 0 : 1) - (b.photo ? 0 : 1));
    return { key: "person:" + k, name: refs[0].name, refs: withPhoto };
  });
}

/** One query's answers from every server → grouped, ranked, merged results. */
export function groupResults(query: string, perServer: SearchHits[], failed = 0, limit = GROUP_LIMIT): SearchGroups {
  const pick = (type: MediaItem["type"]): MediaItem[] => {
    const ranked = perServer.map((h) => stableSort(h.items.filter((i) => i.type === type), (a, b) => rankOf(a, query) - rankOf(b, query)));
    // round-robin keeps both servers visible; the stable sort keeps rank first
    const mixed = stableSort(interleave(ranked), (a, b) => rankOf(a, query) - rankOf(b, query));
    return mergeTitles(mixed).slice(0, limit);
  };
  return {
    query,
    movies: pick("movie"),
    shows: pick("show"),
    episodes: pick("episode"),
    people: mergePeople(query, perServer.map((h) => h.people)).slice(0, limit),
    failed,
  };
}

/** A person's titles from every server that knows them: newest first, merged across servers. */
export function filmography(person: PersonResult, perRef: MediaItem[][]): SearchGroups {
  const all = stableSort(([] as MediaItem[]).concat(...perRef), (a, b) => {
    const x = releaseKey(a), y = releaseKey(b);
    if (x == null && y == null) return 0;
    if (x == null) return 1;
    if (y == null) return -1;
    return x < y ? 1 : x > y ? -1 : 0;
  });
  const merged = mergeTitles(all);
  return { ...emptyGroups(person.name), movies: merged.filter((t) => t.type === "movie"), shows: merged.filter((t) => t.type === "show") };
}

/** Server names behind a row ("Plex + Jellyfin"), in the order they first appear. */
export function serverLabel(kinds: ServerKind[]): string {
  const label: Record<ServerKind, string> = { plex: "Plex", jellyfin: "Jellyfin", emby: "Emby" };
  return kinds.filter((k, i, a) => a.indexOf(k) === i).map((k) => label[k]).join(" + ");
}

/** Recent searches: newest first, max 8, case-insensitive de-dup. */
export function addRecent(list: string[], query: string, max = 8): string[] {
  const q = query.trim().replace(/\n/g, " ");
  return [q].concat(list.filter((x) => x.toLowerCase() !== q.toLowerCase())).slice(0, max);
}

/** A search source: one server (or a demo one). */
export interface SearchSource { search(query: string, limit: number): Promise<SearchHits>; personTitles(ref: PersonRef): Promise<MediaItem[]>; owns(ref: PersonRef): boolean }

const withTimeout = <T>(p: Promise<T>, ms: number): Promise<T | null> =>
  Promise.race([p.catch(() => null), new Promise<null>((r) => setTimeout(() => r(null), ms))]);

/** Every server concurrently; a slow / failing server never blocks the others. */
export async function searchAll(sources: SearchSource[], query: string, timeoutMs = 12_000): Promise<SearchGroups> {
  const q = query.trim();
  if (!q) return emptyGroups(q);
  const results = await Promise.all(sources.map((s) => withTimeout(s.search(q, SEARCH_LIMIT), timeoutMs)));
  return groupResults(q, results.map((r) => r ?? { items: [], people: [] }), results.filter((r) => r === null).length);
}

export async function filmographyAll(sources: SearchSource[], person: PersonResult, timeoutMs = 12_000): Promise<SearchGroups> {
  const perRef = await Promise.all(person.refs.map((ref) => {
    const src = sources.filter((s) => s.owns(ref))[0];
    return src ? withTimeout(src.personTitles(ref), timeoutMs).then((r) => r ?? []) : Promise.resolve([] as MediaItem[]);
  }));
  return filmography(person, perRef);
}
