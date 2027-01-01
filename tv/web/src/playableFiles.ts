/**
 * Every file a title can play: each MediaSource (Jellyfin / Emby) or Media (Plex) of each copy,
 * including several entries of the title on one server. An *entry* is a MediaItem that stands for
 * one file: its ids, `media` and length are that file's, `fileId` is set when its copy has
 * several. Pure; the same rules as core PlayableFiles.kt (spec/cases/playable-files.json).
 */
import { formatSize, KIND_LABEL, versionTitle, type MediaFile, type MediaInfo, type MediaItem } from "./model";
import { capProblems, serverChoiceKey, versionScore } from "./policies";
import { closeLength, lastNumber, normalizeTitle, sameEpisodes, sameSpan } from "./titleIdentity";

/**
 * One entry per file of [copies], in order; a copy whose files aren't known (or has one) is one
 * entry. A file the server lists twice (Jellyfin: a version merged by hand is also an episode of
 * its own) is one. Idempotent.
 */
export function expandFiles(copies: MediaItem[]): MediaItem[] {
  const keys: string[] = [];
  const by: Record<string, MediaItem[]> = {};
  for (const c of copies) { if (!by[c.key]) { by[c.key] = []; keys.push(c.key); } by[c.key].push(c); }
  let out: MediaItem[] = [];
  for (const k of keys) {
    const same = by[k];
    if (same.some((e) => e.fileId !== undefined)) { out = out.concat(distinct(same, entryKey)); continue; }
    const files = distinct((same[0].files ?? []).filter((f) => !!f.media.id), (f) => f.media.id as string);
    out = out.concat(files.length < 2 ? [same[0]] : files.map((f) => chooseFile(same[0], f)));
  }
  return distinct(out, (e) => (e.media?.id ? `${serverChoiceKey(e)}#${e.media.id}` : entryKey(e)));
}

function distinct<T>(list: T[], key: (t: T) => string): T[] {
  const seen: Record<string, true> = {};
  return list.filter((t) => { const k = key(t); if (seen[k]) return false; seen[k] = true; return true; });
}

/** The card for one episode's entries ([pairEpisodes]): the first, with the watched state and position of the one played last. */
export function shownEpisode(group: MediaItem[]): MediaItem {
  const last = group.reduce((a, b) => ((b.lastPlayedAt ?? 0) > (a.lastPlayedAt ?? 0) ? b : a));
  return last === group[0] ? last : { ...group[0], positionMs: last.positionMs, played: last.played, lastPlayedAt: last.lastPlayedAt };
}

/**
 * The entry an episode picked from the player's list goes on in: the one of its [group] played
 * last, when it is in progress; null = none is, so the choices decide.
 */
export function startedEntry(group: MediaItem[]): MediaItem | null {
  const at = (e: MediaItem) => e.positionMs ?? 0;
  const last = group.reduce((a, b) => { const d = (b.lastPlayedAt ?? 0) - (a.lastPlayedAt ?? 0); return d > 0 || (d === 0 && at(b) > 0 && at(a) <= 0) ? b : a; });
  return at(last) > 0 ? last : null;
}

/** [item] with [file] as the one to play. */
export function chooseFile(item: MediaItem, file: MediaFile): MediaItem {
  return { ...item, mediaSourceId: file.mediaSourceId, partKey: file.partKey, mediaIndex: file.mediaIndex, media: file.media, fileId: file.media.id, durationMs: file.media.durationMs ?? item.durationMs };
}

/** [item] with its file [fileId] chosen (unchanged when it has no such file). */
export function chooseFileId(item: MediaItem, fileId: string | undefined): MediaItem {
  const f = fileId === undefined ? undefined : (item.files ?? []).filter((x) => x.media.id === fileId)[0];
  return f ? chooseFile(item, f) : item;
}

/** Unique per file ([MediaItem.key] is unique per copy only). */
export const entryKey = (e: MediaItem): string => (e.fileId !== undefined ? `${e.key}#${e.fileId}` : e.key);

/** The copies (library entries) behind [entries], once each. */
export const copiesOfEntries = (entries: MediaItem[]): MediaItem[] => distinct(entries, (e) => e.key);

/** How many files an item has. */
export const fileCount = (i: MediaItem): number => Math.max(1, (i.files ?? []).length);

/** "2 versions" on an episode's card (Android Format.fileCount). */
export const fileCountLabel = (n: number): string | null => (n > 1 ? `${n} versions` : null);

// ── choices ─────────────────────────────────────────────────────────────────────────────

const clean = (s: string | null | undefined): string => (s ?? "").replace(/\|/g, " ");
const hdrOf = (m?: MediaInfo): string => (m?.hdr === "Dolby Vision" ? "DV" : m?.hdr ?? "");

/** What is remembered for a title: "KIND:server|item|file" (before: "KIND:server" alone, still read). */
export const fileChoice = (e: MediaItem): string => [serverChoiceKey(e), e.id, e.media?.id ?? ""].join("|");

/** What is remembered for a show: "KIND:server|show|resolution|HDR|version name". */
export const seriesChoice = (e: MediaItem): string =>
  [serverChoiceKey(e), e.seriesId, e.media?.resolution, hdrOf(e.media), fileName(e)].map(clean).join("|");

/** The key a show's choice is remembered under: its name (the same show on another server included). */
export function seriesChoiceKey(e: MediaItem): string | null {
  if (e.type !== "episode") return null;
  const name = normalizeTitle(e.seriesTitle);
  return name ? `series:${name}` : e.seriesId ? `series:${serverChoiceKey(e)}:${e.seriesId}` : null;
}

/**
 * Index of the entry to play: [own] (this title's remembered choice: that file, else its copy's
 * best, else its server's best), else what matches [series] (same version name, else same
 * resolution + HDR; the same show copy, then the same server first), else the best-ranked file
 * that [fits] (the quality cap), else the best of all. Nothing picked by the user: the entries that
 * are [preferred] go before the others.
 */
export function pickFile(entries: MediaItem[], own: string | null | undefined, series?: string | null, fits: (e: MediaItem) => boolean = () => true, preferred: (e: MediaItem) => boolean = () => false): number {
  const all = entries.map((_, i) => i);
  const best = (among: number[]): number => {
    const ok = among.filter((i) => fits(entries[i]));
    let at = -1, score = -1;
    for (const i of ok.length ? ok : among) { const s = versionScore(entries[i].media); if (s > score) { at = i; score = s; } }
    return at;
  };
  if (own) {
    const o = own.split("|");
    const server = all.filter((i) => serverChoiceKey(entries[i]) === o[0]);
    const mine = server.filter((i) => entries[i].id === o[1]);
    const exact = o[2] ? mine.filter((i) => entries[i].media?.id === o[2])[0] : undefined;
    if (exact !== undefined) return exact;
    const at = best(mine.length ? mine : server);
    if (at >= 0) return at;
  }
  const s = series ? series.split("|") : [];
  if (s.length >= 5) {
    const name = normalizeTitle(s[4]);
    const named = name ? all.filter((i) => normalizeTitle(fileName(entries[i])) === name) : [];
    const found = named.length || !s[2] ? named : all.filter((i) => entries[i].media?.resolution === s[2] && hdrOf(entries[i].media) === s[3]);
    const server = found.filter((i) => serverChoiceKey(entries[i]) === s[0]);
    const show = server.filter((i) => entries[i].seriesId === s[1]);
    const at = best(show.length ? show : server.length ? server : found);
    if (at >= 0) return at;
  }
  const first = all.filter((i) => preferred(entries[i]));
  return Math.max(0, best(first.length ? first : all));
}

/** Settings → Servers "Same title on both servers" ([source]) asks for [e]'s server, and it can be reached. */
export const preferredEntry = (e: MediaItem, source: "best" | "plex" | "jellyfin", online: boolean): boolean => online && e.kind === source;

/** Whether the quality caps let a file play as it is (unknown = yes). */
export const withinCap = (m: MediaInfo | undefined, caps: { maxKbps: number | null; maxHeight: number | null }): boolean => !capProblems(m, caps).length;

// ── what the picker says ────────────────────────────────────────────────────────────────

/**
 * What each entry is called: resolution + HDR · audio, then server · container · size. Two of one
 * server that would read the same get their file's version / edition name; still the same: "Copy 2".
 */
export function fileLabels(entries: MediaItem[]): Array<{ title: string; sub: string }> {
  const titles = entries.map((e) => versionTitle(e.media));
  const seen: Record<string, number> = {};
  return entries.map((e, i) => {
    const twin = entries.some((x, j) => j !== i && titles[j] === titles[i] && serverChoiceKey(x) === serverChoiceKey(e));
    const title = [titles[i], twin ? fileName(e) : null].filter(Boolean).join(" · ");
    const sub = [KIND_LABEL[e.kind], e.media?.container ? e.media.container.toUpperCase() : null, formatSize(e.media?.sizeBytes)].filter(Boolean).join(" · ");
    const k = `${title}\n${sub}`;
    const n = (seen[k] = (seen[k] ?? 0) + 1);
    return { title: n === 1 ? title : `${title} · Copy ${n}`, sub };
  });
}

const NAME_MAX = 36;
const EXTENSION = /\.(mkv|mp4|m4v|avi|mov|ts|m2ts|webm|wmv|iso|mpg|mpeg|flv|ogv|strm)$/i;
const ID_TAG = /[[{(](imdb|tmdb|tvdb)(id)?[-=][^\]})]*[\]})]/gi;
const YEAR = /^[ ._-]*[([]?(19|20)[0-9]{2}[)\]]?(?![0-9a-zA-Z])/;
const EPISODE = /^[ ._-]*s[0-9]{1,4}[ ._-]?e[0-9]{1,4}(-?e[0-9]{1,4})?(?![0-9a-zA-Z])/i;
const EDGE_CHARS = /^[ \-–—·_.,:[\](){}]+|[ \-–—·_.,:[\](){}]+$/g;
const RESOLUTION_WORDS: Record<string, string[]> = {
  "4k": ["4k", "2160p", "uhd"], "1080p": ["1080p", "1080i"], "720p": ["720p"], sd: ["576p", "576i", "480p", "480i", "sd"],
};

/** What the file's own name says beyond the title, the numbers and the quality already shown ("Directors Cut"); null = nothing. */
export function fileName(e: MediaItem): string | null {
  const m = e.media;
  if (!m) return null;
  const raw = ((m.name ?? "").trim().split(/[/\\]/).pop() ?? "").replace(EXTENSION, "");
  const edition = /\{edition-([^}]+)\}/i.exec(raw);
  if (edition) return edition[1].trim().slice(0, NAME_MAX) || null;
  let s = raw.replace(ID_TAG, " ").trim();
  if (s.indexOf(" ") < 0) s = s.replace(/[._]/g, " ");
  const show = e.type === "episode";
  const rest = afterTitle(s, show ? e.seriesTitle : e.title);
  if (rest !== null) s = rest.replace(YEAR, "");
  if (show) { s = s.replace(EPISODE, ""); s = afterTitle(s, e.title) ?? s; }
  const shown = versionTitle(m).toLowerCase().split(/[ ·]+/).concat(RESOLUTION_WORDS[(m.resolution ?? "").toLowerCase()] ?? []);
  const out = s.split(" ").filter((w) => w && shown.indexOf(w.replace(EDGE_CHARS, "").toLowerCase()) < 0).join(" ").replace(EDGE_CHARS, "");
  if (!normalizeTitle(out)) return null;
  return out.length > NAME_MAX ? `${out.slice(0, NAME_MAX - 1).replace(/\s+$/, "")}…` : out;
}

/** [s] after [title] at its start (letters and digits compared only); null when it doesn't start with it. */
function afterTitle(s: string, title: string | undefined): string | null {
  const want = normalizeTitle(title);
  if (!want) return null;
  let n = 0;
  for (let i = 0; i < s.length; i++) {
    const c = normalizeTitle(s.charAt(i));
    if (!c) continue;
    if (want.substr(n, c.length) !== c) return null;
    n += c.length;
    if (n === want.length) return normalizeTitle(s.charAt(i + 1)) ? null : s.slice(i + 1);
  }
  return null;
}

// ── shows ───────────────────────────────────────────────────────────────────────────────

/** The same season and episode number(s), both known. */
export const sameNumber = (a: MediaItem, b: MediaItem): boolean =>
  a.season != null && a.episode != null && a.season === b.season && a.episode === b.episode && sameSpan(a, b);

/** Specials (season 0) after everything else. */
const numberOf = (e: MediaItem, episode = e.episode): number | null => (e.season == null || episode == null ? null : (e.season === 0 ? 100_000 : e.season) * 100_000 + episode);

/**
 * The episodes of one show from [lists] (the shown copy first, then other copies of it on the
 * same server), one group per season + episode number: two files the server lists as two
 * episodes, or the same episode of another copy, are one. Ids that contradict keep them apart,
 * and one file with two episodes (S1E1-E2) is neither of them.
 * Order: the first list's; episodes only another copy has go where their number belongs.
 */
export function pairEpisodes(lists: MediaItem[][]): MediaItem[][] {
  const groups: MediaItem[][] = [];
  const at: Record<string, MediaItem[][]> = {}; // number → its groups (long shows: no scan per episode)
  const keys: Record<string, true> = {};
  lists.forEach((eps, l) => {
    for (const e of eps) {
      if (keys[e.key]) continue;
      keys[e.key] = true;
      const n = numberOf(e);
      const same = n === null ? [] : at[n] ?? (at[n] = []);
      const twin = same.filter((g) => sameNumber(e, g[0]) && sameEpisodes([e], g[0]).length > 0)[0];
      if (twin) { twin.push(e); continue; }
      const g = [e];
      same.push(g);
      if (l === 0 || n === null) { groups.push(g); continue; }
      let i = -1;
      groups.forEach((x, j) => { if (x[0].season === e.season && (x[0].episode ?? 0) < (e.episode as number)) i = j + 1; });
      if (i < 0) i = groups.findIndex((x) => { const m = numberOf(x[0]); return m !== null && m > n; });
      groups.splice(i < 0 ? groups.length : i, 0, g);
    }
  });
  return groups;
}

/**
 * The files of the episode after [current]: [own] is what its server says comes next in its own
 * show copy (possibly the same episode's other file: skipped), [others] are the following
 * episodes of the show's other copies. Empty = it was the last.
 */
export function nextFiles(current: MediaItem, own: MediaItem[], others: MediaItem[]): MediaItem[] {
  const from = numberOf(current), at = numberOf(current, lastNumber(current)); // (past the last one its file holds)
  const within = (e: MediaItem) => { const n = numberOf(e); return n !== null && from !== null && at !== null && n >= from && n <= at; };
  const following = own.filter((e) => e.key !== current.key && !within(e));
  const first: MediaItem | undefined = following[0];
  let pick = first;
  if (at !== null && current.season !== 0) for (const e of others) {
    const n = numberOf(e), p = pick ? numberOf(pick) : null;
    if (n !== null && e.season !== 0 && n > at && (!pick || pick.season === 0 || n < (p ?? 0))) pick = e;
  }
  if (!pick) return [];
  const p = pick;
  return distinct([p].concat(following, others).filter((e) => e === p || (sameNumber(e, p) && sameEpisodes([e], p).length > 0)), (e) => e.key);
}

/** Whether two files run equally long (3 s / 1 %): the same cut, so chapters and skip markers of one fit the other. */
export function sameCut(aMs: number | undefined, bMs: number | undefined): boolean {
  if (!aMs || !bMs) return true;
  return closeLength(aMs, bMs);
}
