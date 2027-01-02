/**
 * The music folders as they lie on the server: what one shows and in which order, the path on top,
 * the first level, and what Play takes. No page and no server here. Android: core Folders.kt;
 * shared cases: spec/cases/music-folders.json.
 */
import { HttpError } from "../http";
import { KIND_LABEL } from "../model";
import type { MusicRef, Track } from "./model";
import type { MusicSource } from "./source";

/** A folder, or a music library ([sub] says more: its server). */
export interface Folder { ref: MusicRef; title: string; sub?: string }
/** One page of a folder as its server lists it. [path]: the song's file there, if it says so. */
export interface FolderPart { folders: Folder[]; songs: Array<{ track: Track; path?: string }>; next: number | null; total?: number }
/** What a folder shows: [folders], then [songs]; [cut] = there are more than are read. */
export interface Level { folders: Folder[]; songs: Track[]; cut?: boolean }

const PAGE = 500;
/** Entries read of one folder. */
export const MAX_ENTRIES = 5000;
/** Songs Play and Shuffle take from a folder and everything under it. */
export const MAX_SONGS = 1000;
/** Folders asked for them: a huge tree with hardly a song in it ends somewhere. */
const MAX_FOLDERS = 400;
const AT_ONCE = 4;
/** In an id: what follows is a subfolder that the server itself doesn't list. */
const SUB = "//";

const separator = (path: string): string => (path.indexOf("/") >= 0 ? "/" : "\\");
/** The last part of [path]. */
export function fileName(path: string): string {
  const parts = path.split(separator(path)).filter(Boolean);
  return parts[parts.length - 1] || path;
}

function plain(s: string): string { return (typeof s.normalize === "function" ? s.normalize("NFD") : s).replace(/[\u0300-\u036f]/g, "").toLowerCase(); }
/** Names as a file list has them: numbers by their value, case and accents don't count. */
export function compareNames(a: string, b: string): number {
  const x = plain(a).match(/\d+|\D+/g) || [], y = plain(b).match(/\d+|\D+/g) || [];
  for (let i = 0; i < x.length && i < y.length; i++) {
    let p = x[i], q = y[i];
    if (/^\d/.test(p) && /^\d/.test(q)) { p = p.replace(/^0+(?=\d)/, ""); q = q.replace(/^0+(?=\d)/, ""); if (p.length !== q.length) return p.length - q.length; }
    if (p !== q) return p < q ? -1 : 1;
  }
  return x.length - y.length;
}
/** (the same on every browser: old ones don't keep the order of equals) */
function sorted<T>(all: T[], name: (x: T) => string): T[] { return all.map((x, i) => ({ x, i, n: name(x) })).sort((a, b) => compareNames(a.n, b.n) || a.i - b.i).map((e) => e.x); }

/** What [ref] shows of what its server listed. [base]: the listed folder's own path, if it has one. */
export function arrange(ref: MusicRef, base: string | undefined, folders: Folder[], songs: FolderPart["songs"]): Level {
  const at = ref.id.indexOf(SUB), sub = at < 0 ? "" : ref.id.slice(at + SUB.length), out = sub ? [] : folders.slice();
  const named = songs.every((s) => !!s.path);
  let own = songs;
  if (base) {
    const sep = separator(base), under = base.replace(/[\\/]+$/, "") + sep + (sub ? sub.split("/").join(sep) + sep : ""), made: Record<string, true> = Object.create(null);
    for (const f of out) made[f.title] = true;
    own = songs.filter((s) => {
      if (!s.path || s.path.slice(0, under.length) !== under) return !sub;
      const rest = s.path.slice(under.length), i = rest.indexOf(sep);
      if (i < 0) return true;
      const title = rest.slice(0, i);
      if (!made[title]) { made[title] = true; out.push({ ref: { ...ref, id: ref.id + (sub ? "/" : SUB) + title }, title }); }
      return false;
    });
  }
  return { folders: sorted(out, (f) => f.title), songs: (named ? sorted(own, (s) => fileName(s.path as string)) : own).map((s) => s.track) };
}

/** A folder whose subfolders only show in its songs' paths, as listed: those open without asking again. */
export interface Listing { id: string; base: string; folders: Folder[]; songs: FolderPart["songs"]; cut: boolean; at: number }
const KEPT = 2, KEPT_MS = 10 * 60_000;

/**
 * Everything in [ref], read page by page; [read] hears how far it is. Throws when the server doesn't answer.
 * A folder the server lists is always asked for; a subfolder it doesn't comes out of that one's last listing.
 */
export async function readFolder(source: MusicSource, ref: MusicRef, read: (n: number, total: number) => void = () => undefined): Promise<Level> {
  const from = source.folders, id = { ...ref, id: ref.id.split(SUB)[0] };
  if (!from) throw new Error("no folders");
  const kept = from.listings, sub = ref.id.indexOf(SUB) >= 0;
  if (kept) for (let i = kept.length - 1; i >= 0; i--) if (Date.now() - kept[i].at >= KEPT_MS) kept.splice(i, 1);
  const last = kept && sub ? kept.filter((l) => l.id === id.id)[0] : undefined;
  if (last) return { ...arrange(ref, last.base, last.folders, last.songs), cut: last.cut };
  const folders: Folder[] = [], songs: FolderPart["songs"] = [];
  let next: number | null = 0;
  try {
    while (next !== null && next < MAX_ENTRIES) {
      const at: number = next, p: FolderPart = await from.list(id, at, PAGE);
      folders.push(...p.folders);
      songs.push(...p.songs);
      next = p.next !== null && p.next > at ? p.next : null;
      if (next !== null) read(next, p.total || 0);
    }
    const base = songs.length && from.where ? await from.where(id) : undefined, cut = next !== null, level = { ...arrange(ref, base, folders, songs), cut };
    if (kept) {
      for (let i = kept.length - 1; i >= 0; i--) if (kept[i].id === id.id) kept.splice(i, 1);
      if (base && (sub || level.folders.some((f) => f.ref.id.indexOf(SUB) >= 0))) { kept.unshift({ id: id.id, base, folders, songs, cut, at: Date.now() }); kept.length = Math.min(kept.length, KEPT); }
    }
    return level;
  } catch (e) {
    // Jellyfin answers 401 for a library this user may not see, as for a sign-in it doesn't know: this asks which
    if (e instanceof HttpError && e.status === 401) await source.available();
    throw e;
  }
}

/** The line on top: "Music / Mixes / 2010". [depth] = how many of [trail] lead there; undefined = left out. */
export function pathParts(trail: string[]): Array<{ title: string; depth?: number }> {
  const all = trail.map((title, i) => ({ title, depth: i + 1 }));
  if (trail[0] !== "Music") all.unshift({ title: "Music", depth: 0 }); // a library of that name isn't said twice
  return all.length <= 5 ? all : [all[0], { title: "…" } as { title: string; depth?: number }].concat(all.slice(-3));
}

/** The music libraries of every server, null = it didn't answer. */
export function rootsOf(servers: Array<{ kind: MusicSource["kind"]; name: string; libs: Folder[] | null }>): Folder[] {
  const there = servers.filter((s) => s.libs && s.libs.length), out: Folder[] = [];
  for (const s of there) {
    const libs = s.libs as Folder[], name = there.filter((x) => x.name === s.name).length > 1 ? `${s.name} (${KIND_LABEL[s.kind]})` : s.name;
    for (const l of libs) out.push(there.length < 2 ? { ...l, sub: s.name } : libs.length < 2 ? { ...l, title: name, sub: l.title } : { ...l, title: `${name} · ${l.title}` });
  }
  return out;
}

/**
 * The songs of [start] and of everything under it, as they are shown: a folder's subfolders before its
 * own songs. At most [cap]; [more] = there are others. [mix]: the folders in any order, so a mix of a
 * large library isn't only its first letters.
 */
export async function collect(start: MusicRef, read: (f: MusicRef) => Promise<Level>, cap = MAX_SONGS, mix?: () => number): Promise<{ songs: Track[]; more: boolean }> {
  type Step = { f?: MusicRef; t?: Track };
  let line: Step[] = [{ f: start }], asked = 0, failure: unknown = null, more = false;
  const seen: Record<string, true> = Object.create(null);
  seen[start.id] = true;
  for (;;) {
    const open = line.filter((s) => s.f).slice(0, AT_ONCE);
    const sure = !open.length || mix ? line.filter((s) => s.t).length : line.indexOf(open[0]);
    if (!open.length || sure > cap || asked >= MAX_FOLDERS) break;
    asked += open.length;
    const got = await Promise.all(open.map((s) => read(s.f as MusicRef).catch((e): null => { failure = e; return null; })));
    if (asked === 1 && !got[0]) throw failure;
    const next: Step[] = [];
    for (const s of line) {
      const i = open.indexOf(s), l = i < 0 ? null : got[i];
      if (i < 0) { next.push(s); continue; }
      if (!l) continue;
      if (l.cut) more = true;
      const inside = l.folders.filter((f) => !seen[f.ref.id] && (seen[f.ref.id] = true));
      if (mix) for (let k = inside.length - 1; k > 0; k--) { const j = Math.floor(mix() * (k + 1)), x = inside[k]; inside[k] = inside[j]; inside[j] = x; }
      for (const f of inside) next.push({ f: f.ref });
      for (const t of l.songs) next.push({ t });
    }
    line = next;
  }
  const songs = line.filter((s) => s.t).map((s) => s.t as Track);
  if (!songs.length && failure) throw failure;
  return { songs: songs.slice(0, cap), more: more || songs.length > cap || line.some((s) => !!s.f) };
}

/** What to say when a folder couldn't be read. */
export function failWords(e: unknown): string {
  const status = e instanceof HttpError ? e.status : 0;
  return status === 401 || status === 403 ? "You have no access to this folder." : status === 404 || status === 400 ? "This folder isn't there any more." : "The server didn't answer.";
}
