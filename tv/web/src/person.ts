/**
 * The person page (Android :core library/People.kt): one cast / crew member across every
 * server that knows them — the same person on the other servers by name, what Jellyfin / Emby
 * know about them (`/Users/{uid}/Items/{personId}`: biography, born, died, birthplace, IMDb /
 * TMDb; Plex servers have no person endpoint) and their titles there, merged. Pure helpers are
 * unit-tested; the loader takes any [PersonSource] (the servers' APIs or the demo ones).
 */
import type { MediaItem, Person, ServerKind } from "./model";
import { filmography, normalize, type PersonRef } from "./search";

/** What one server knows about a person. Dates are ISO "yyyy-mm-dd". */
export interface PersonDetails {
  kind: ServerKind; serverId: string; id: string; name: string;
  overview?: string; birthDate?: string; deathDate?: string; birthPlace?: string; photo?: string;
  imdb?: string; tmdb?: string;
}

export interface PersonLink { label: string; url: string }

export interface PersonPage {
  name: string;
  refs: PersonRef[];
  overview?: string; birthDate?: string; deathDate?: string; birthPlace?: string; photo?: string;
  links: PersonLink[];
  movies: MediaItem[];
  shows: MediaItem[];
  /** Servers that failed or timed out (the page may be partial). */
  failed: number;
}

/** One server, as the person page needs it. */
export interface PersonSource {
  owns(ref: PersonRef): boolean;
  /** People on this server named like [name] (the cross-server match). */
  findPeople(name: string): Promise<PersonRef[]>;
  /** What this server knows about [ref]; null = nothing to add (Plex). */
  personDetails(ref: PersonRef): Promise<PersonDetails | null>;
  /** Movies + shows featuring [ref]. */
  personTitles(ref: PersonRef): Promise<MediaItem[]>;
}

/** The ref for a Details cast / crew entry; null when the server sent no id. */
export function personRef(p: Person, fallback?: { kind: ServerKind; serverId: string }): PersonRef | null {
  const kind = p.kind ?? (fallback && fallback.kind);
  const serverId = p.serverId ?? (fallback && fallback.serverId);
  if (!p.id || !kind || !serverId) return null;
  return { kind, serverId, id: p.id, name: p.name, photo: p.photo, role: p.job ?? "actor" };
}

const sameServer = (a: PersonRef, b: PersonRef): boolean => a.kind === b.kind && a.serverId === b.serverId;

/**
 * [start] plus the same person on the other servers ([candidates]), matched by normalised name,
 * one per server. Plex refs drop their section (a tag id is library-wide: every movie / show
 * section is asked) and keep the start's role.
 */
export function matchRefs(start: PersonRef, candidates: PersonRef[]): PersonRef[] {
  const key = normalize(start.name);
  const all = [start].concat(candidates.filter((c) => !sameServer(c, start) && normalize(c.name) === key));
  const out: PersonRef[] = [];
  for (const r of all) {
    const ref = r.kind === "plex" ? { ...r, sectionId: undefined, role: r.role || start.role } : r;
    if (!out.some((o) => sameServer(o, ref))) out.push(ref);
  }
  return out;
}

/** IMDb (nm…) / TMDb person pages. */
export function personLinks(imdb?: string, tmdb?: string): PersonLink[] {
  const out: PersonLink[] = [];
  if (imdb && /^nm\d{5,}$/.test(imdb)) out.push({ label: "IMDb", url: `https://www.imdb.com/name/${imdb}` });
  if (tmdb && /^\d+$/.test(tmdb)) out.push({ label: "TMDb", url: `https://www.themoviedb.org/person/${tmdb}` });
  return out;
}

/** Several servers' details → one header: the first value of each field wins (start first). */
export function buildPage(name: string, refs: PersonRef[], details: PersonDetails[], titles: { movies: MediaItem[]; shows: MediaItem[] }, failed: number): PersonPage {
  const first = <K extends keyof PersonDetails>(k: K): PersonDetails[K] | undefined => {
    for (const d of details) {
      const v = d[k];
      if (v != null && String(v).trim() !== "") return typeof v === "string" ? (v.trim() as PersonDetails[K]) : v;
    }
    return undefined;
  };
  const refPhoto = refs.filter((r) => !!r.photo)[0];
  return {
    name, refs,
    overview: first("overview"), birthDate: first("birthDate"), deathDate: first("deathDate"), birthPlace: first("birthPlace"),
    photo: first("photo") ?? (refPhoto && refPhoto.photo),
    links: personLinks(first("imdb"), first("tmdb")),
    movies: titles.movies, shows: titles.shows, failed,
  };
}

const MONTHS = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"];
const ISO = /^(\d{4})-(\d{2})-(\d{2})/;

/** "1956-07-09" → "9 July 1956"; anything else as given. */
export function formatDate(iso?: string): string | undefined {
  if (!iso) return undefined;
  const m = ISO.exec(iso);
  if (!m) return iso;
  const month = MONTHS[Number(m[2]) - 1];
  return month ? `${Number(m[3])} ${month} ${m[1]}` : iso;
}

/** Whole years at [death] or [today] (ISO dates). */
export function age(birth: string | undefined, death: string | undefined, today: string): number | undefined {
  const b = birth ? ISO.exec(birth) : null;
  const e = (death ? ISO.exec(death) : null) || ISO.exec(today);
  if (!b || !e) return undefined;
  let a = Number(e[1]) - Number(b[1]);
  if (Number(e[2]) < Number(b[2]) || (e[2] === b[2] && Number(e[3]) < Number(b[3]))) a--;
  return a >= 0 && a <= 130 ? a : undefined;
}

/** "Born 1 September 1996 in Oakland, California · Age 30" / "… · Died 31 August 1979 (aged 53)". */
export function lifeLine(p: PersonPage | null, today: string): string | undefined {
  if (!p) return undefined;
  const born = formatDate(p.birthDate), died = formatDate(p.deathDate), years = age(p.birthDate, p.deathDate, today);
  const parts: string[] = [];
  if (born) parts.push(`Born ${born}` + (p.birthPlace ? ` in ${p.birthPlace}` : ""));
  else if (p.birthPlace) parts.push(`Born in ${p.birthPlace}`);
  if (died) parts.push(`Died ${died}` + (years != null ? ` (aged ${years})` : ""));
  else if (years != null) parts.push(`Age ${years}`);
  return parts.length ? parts.join(" · ") : undefined;
}

/** "ACTOR" / "DIRECTOR" / "WRITER" over the name. */
export function roleLabel(ref: PersonRef | null): string {
  const r = ref && ref.role;
  return r === "director" ? "DIRECTOR" : r === "writer" ? "WRITER" : r === "actor" ? "ACTOR" : "CAST & CREW";
}

/** Today as "yyyy-mm-dd" (local). */
export function todayIso(d = new Date()): string {
  const p = (n: number) => (n < 10 ? "0" : "") + n;
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`;
}

const withTimeout = <T>(p: Promise<T>, ms: number): Promise<T | null> =>
  Promise.race([p.catch(() => null), new Promise<null>((r) => setTimeout(() => r(null), ms))]);

/** Every server concurrently; a slow / failing server never blocks the others. */
export async function loadPersonPage(sources: PersonSource[], start: PersonRef, timeoutMs = 12_000): Promise<PersonPage> {
  let failed = 0;
  const others = sources.filter((s) => !s.owns(start));
  const found = await Promise.all(others.map((s) => withTimeout(s.findPeople(start.name), timeoutMs).then((r) => { if (r === null) failed++; return r ?? []; })));
  const refs = matchRefs(start, ([] as PersonRef[]).concat(...found));
  const owner = (r: PersonRef) => sources.filter((s) => s.owns(r))[0];
  const [details, perRef] = await Promise.all([
    Promise.all(refs.map((r) => { const s = owner(r); return s ? withTimeout(s.personDetails(r), timeoutMs) : Promise.resolve(null); })),
    Promise.all(refs.map((r) => { const s = owner(r); return s ? withTimeout(s.personTitles(r), timeoutMs).then((t) => t ?? []) : Promise.resolve([] as MediaItem[]); })),
  ]);
  const g = filmography({ key: "person:" + normalize(start.name), name: start.name, refs }, perRef);
  return buildPage(start.name, refs, details.filter((d): d is PersonDetails => !!d), { movies: g.movies, shows: g.shows }, failed);
}
