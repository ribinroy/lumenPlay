/**
 * Delete media from a server's disk (admins only) — the pure rules, mirroring the Android :core
 * delete package (DeletePlanner, DeleteEdit); spec/cases/delete.json binds both:
 * - [deleteAccess]: what a server lets the user delete (Jellyfin / Emby: an administrator with
 *   `EnableContentDeletion`, or only the library folders in `EnableContentDeletionFromFolders`;
 *   Plex: the owner / admin token and the server setting `allowMediaDeletion`);
 * - [deleteReason]: may one copy go (its library folder against the allowed folders);
 * - [planDelete]: only the ticked copies (none pre-ticked), never a non-deletable one;
 * - [copyLabel] / [deleteName] / [deleteTotal]: the pick-servers and confirm texts;
 * - [withoutDeleted]: deleted copies taken out of cards (children follow their show / season).
 */
import { expandFiles, fileLabels } from "./playableFiles";
import { KIND_LABEL, type MediaInfo, type MediaItem, type MediaType, type ServerKind } from "./model";
import { serverOf } from "./titleIdentity";

export type DeleteReason = "not-admin" | "deletion-off" | "folder" | "unreachable" | "unread" | "signed-out";

export type DeleteAccess =
  | { access: "everywhere" }
  | { access: "folders"; folders: string[] }
  | { access: "denied"; reason: DeleteReason };

/** One server's copy of what is deleted; [reason] set = it can't be. */
export interface DeleteCopy { item: MediaItem; reason?: DeleteReason }

export type DeleteStep = { target: MediaItem; step: "delete" } | { target: MediaItem; step: "skip"; reason: DeleteReason };

/** How one ticked copy's delete ended ([message]: user-facing, when not ok). */
export interface DeleteResult { item: MediaItem; server: string; kind: ServerKind; ok: boolean; message?: string }

/** Movies, whole shows, seasons and episodes. */
export function deletable(type: MediaType): boolean { return type === "movie" || type === "show" || type === "season" || type === "episode"; }

/** Jellyfin writes the same GUID with or without dashes, in either case: compare it bare. */
export function folderId(id: string): string { return id.replace(/-/g, "").toLowerCase(); }

/** A server's answer → access (DeletePlanner.access). */
export function deleteAccess(kind: ServerKind, admin: boolean, deletion: boolean, folders: string[] = []): DeleteAccess {
  if (!admin) return { access: "denied", reason: "not-admin" };
  if (deletion) return { access: "everywhere" };
  if (kind !== "plex" && folders.length) {
    const ids: string[] = [];
    for (const f of folders) { const b = folderId(f); if (ids.indexOf(b) < 0) ids.push(b); }
    return { access: "folders", folders: ids.sort() };
  }
  return { access: "denied", reason: "deletion-off" };
}

/** Why a copy may NOT be deleted (null: it may). Unknown folders under a folder limit: not on a guess. */
export function deleteReason(a: DeleteAccess, libraryIds: string[] | null): DeleteReason | null {
  if (a.access === "everywhere") return null;
  if (a.access === "denied") return a.reason;
  return libraryIds && libraryIds.some((id) => a.folders.indexOf(folderId(id)) >= 0) ? null : "folder";
}

/** The menus' quick check: offer Delete for a copy on a server with [a] (not asked yet: no). */
export function mayOfferDelete(a: DeleteAccess | null | undefined, libraryId: string | null | undefined): boolean {
  if (!a || a.access === "denied") return false;
  if (a.access === "everywhere") return true;
  return libraryId == null || a.folders.indexOf(folderId(libraryId)) >= 0;
}

/** The ticked copies ([ticked] = item keys) in sheet order. */
export function planDelete(copies: DeleteCopy[], ticked: string[]): DeleteStep[] {
  return copies.filter((c) => ticked.indexOf(c.item.key) >= 0)
    .map((c): DeleteStep => (c.reason ? { target: c.item, step: "skip", reason: c.reason } : { target: c.item, step: "delete" }));
}

/** "Plex ✓ · Jellyfin ✗". */
export function deleteSummary(results: Array<{ server: string; ok: boolean }>): string {
  return results.map((r) => `${KIND_LABEL[r.server.slice(0, r.server.indexOf(":")) as ServerKind]} ${r.ok ? "✓" : "✗"}`).join(" · ");
}

/** "58.2 GB" / "740 MB" (null: unknown). */
export function sizeText(bytes?: number | null): string | null {
  if (!bytes || bytes <= 0) return null;
  const gb = bytes / 1e9;
  return gb >= 1 ? `${gb.toFixed(1)} GB` : `${Math.floor(bytes / 1e6)} MB`;
}

/** What is deleted, by level: "Whole show", "Season 2", "S2 · E5", "Movie". */
export function deleteScope(item: MediaItem): string {
  if (item.type === "show") return "Whole show";
  if (item.type === "season") return item.season == null ? "Season" : item.season === 0 ? "Specials" : `Season ${item.season}`;
  if (item.type === "episode") return [item.season != null ? `S${item.season}` : null, item.episode != null ? `E${item.episode}` : null].filter(Boolean).join(" · ") || "Episode";
  return "Movie";
}

/**
 * The files a delete of [item] takes from the disk. Plex deletes every file of the title, and
 * Jellyfin every file of a movie's folder; what stays is an entry merged into it by hand
 * (MediaInfo.linked), on Jellyfin. Emby isn't known to keep one: there it counts as going.
 */
export function going(item: MediaItem): MediaInfo[] {
  const all = item.files && item.files.length ? item.files.map((f) => f.media) : item.media ? [item.media] : [];
  const own = item.kind === "jellyfin" ? all.filter((m) => !m.linked) : all;
  return own.length ? own : all;
}
function goingSize(item: MediaItem): number | null {
  const sizes = going(item).map((m) => m.sizeBytes ?? 0).filter((n) => n > 0);
  return sizes.length ? sizes.reduce((a, b) => a + b, 0) : null;
}

/**
 * Said before the held confirm when a copy isn't simply one file: which files go, and what of the
 * title stays ([kept]: its other entries on the same servers). Null = nothing to add.
 */
export function filesNote(items: MediaItem[], kept: MediaItem[] = []): string | null {
  const lines = items.map((item) => {
    if (item.type !== "movie" && item.type !== "episode") return "";
    const entries = expandFiles([{ ...item, fileId: undefined }]);
    const titles = fileLabels(entries).map((l) => l.title);
    const goes = going(item).map((m) => m.id);
    const names = titles.filter((_, i) => goes.indexOf(entries[i].media?.id) >= 0);
    const merged = entries.length - names.length;
    const others = kept.filter((k) => serverOf(k) === serverOf(item) && k.key !== item.key).length;
    const text = [
      names.length > 1 ? `${merged ? `${names.length} files go` : `All ${names.length} of its files go`}: ${names.join(", ")}.`
        : merged || others ? `Only this file goes: ${names[0] ?? titles[0]}.` : null,
      merged === 1 ? "The version merged with it stays." : merged > 1 ? `The ${merged} versions merged with it stay.` : null,
      others === 1 ? "Its other entry there stays." : others > 1 ? `Its ${others} other entries there stay.` : null,
    ].filter(Boolean).join(" ");
    return text && items.length > 1 ? `${KIND_LABEL[item.kind]}: ${text}` : text;
  }).filter((t) => !!t);
  return lines.length ? lines.join("\n") : null;
}

/** A copy's row: "Plex · 4K HDR10 · MKV · 38.4 GB", "Jellyfin · Season 2". */
export function copyLabel(item: MediaItem): string {
  const files = going(item);
  if (files.length > 1) return [KIND_LABEL[item.kind], `${files.length} files`, sizeText(goingSize(item))].filter(Boolean).join(" · ");
  const m = files[0] ?? item.media;
  const video = [m?.resolution, m?.hdr].filter(Boolean).join(" ") || null;
  const container = m?.container ? m.container.toUpperCase() : null;
  const what = !video && !container ? deleteScope(item) : null;
  return [KIND_LABEL[item.kind], what, video, container, sizeText(m?.sizeBytes)].filter(Boolean).join(" · ");
}

/** The confirm title: "Dune", "Dark (whole show)", "Dark · Season 2", "Dark · S2 · E5 · Lost". */
export function deleteName(item: MediaItem): string {
  if (item.type === "show") return `${item.title} (whole show)`;
  if (item.type === "season") return `${item.seriesTitle ?? item.title} · ${deleteScope(item)}`;
  if (item.type === "episode") return [item.seriesTitle, deleteScope(item), item.title || null].filter(Boolean).join(" · ");
  return item.title;
}

/** Total size: "46.0 GB"; "at least 38.4 GB" when some are unknown; null when none is known. */
export function deleteTotal(items: MediaItem[]): string | null {
  const sizes = items.map(goingSize);
  const known = sizes.filter((s): s is number => s != null);
  if (!known.length) return null;
  const text = sizeText(known.reduce((a, b) => a + b, 0)) as string;
  return known.length === sizes.length ? text : `at least ${text}`;
}

/** Why a copy can't go, in words. */
export function deleteMessage(reason: DeleteReason, kind: ServerKind): string {
  const label = KIND_LABEL[kind];
  const jf = kind !== "plex";
  switch (reason) {
    case "not-admin": return jf ? `Your ${label} user isn't an administrator.` : "Only the Plex server's owner can delete.";
    case "deletion-off": return jf ? `Deleting is turned off for your ${label} user.` : "“Allow media deletion” is off in Plex's settings.";
    case "folder": return `Your ${label} user can't delete from this library.`;
    case "unreachable": return `Couldn't reach ${label}.`;
    case "unread": return `Couldn't check on ${label} which files would go.`; // (the entry couldn't be read just now)
    default: return `Not signed in to ${label}.`;
  }
}

/** Plex `GET /:/prefs` → is "Allow media deletion" on? */
export function plexAllowsDeletion(o: unknown): boolean {
  const mc = (o as Record<string, unknown> | null)?.MediaContainer as Record<string, unknown> | undefined;
  const list = mc && Array.isArray(mc.Setting) ? (mc.Setting as Record<string, unknown>[]) : [];
  const s = list.filter((x) => x && x.id === "allowMediaDeletion")[0];
  if (!s) return false;
  const v = s.value;
  return v === true || v === "1" || (typeof v === "string" && v.toLowerCase() === "true");
}

/** Jellyfin / Emby `GET /Users/{uid}` → access (from its Policy). */
export function jellyfinDeleteAccess(kind: ServerKind, user: unknown): DeleteAccess {
  const p = (user as Record<string, unknown> | null)?.Policy as Record<string, unknown> | undefined;
  const raw = p && Array.isArray(p.EnableContentDeletionFromFolders) ? (p.EnableContentDeletionFromFolders as unknown[]) : [];
  const folders = raw.filter((x): x is string => typeof x === "string" && x.trim() !== "");
  return deleteAccess(kind, p?.IsAdministrator === true, p?.EnableContentDeletion === true, folders);
}

// ── taking deleted copies out of what is shown (DeleteEdit) ─────────────────────────────

/** Is [item] gone with [deleted]: the same copy, or a season / episode of it. */
export function coveredBy(deleted: MediaItem, item: MediaItem): boolean {
  if (serverOf(item) !== serverOf(deleted)) return false;
  if (item.id === deleted.id) return true;
  if (deleted.type === "show") return item.seriesId === deleted.id && (item.type === "season" || item.type === "episode");
  if (deleted.type === "season") return item.seasonId === deleted.id && item.type === "episode";
  return false;
}

export function isGone(deleted: MediaItem[], item: MediaItem): boolean { return deleted.some((d) => coveredBy(d, item)); }

/**
 * [cards] without the [deleted] copies: a card loses only those copies (the next one becomes the
 * card), a card with none left goes. The same array when nothing changed.
 */
export function withoutDeleted(deleted: MediaItem[], cards: MediaItem[]): MediaItem[] {
  if (!deleted.length) return cards;
  let changed = false;
  const out: MediaItem[] = [];
  for (const c of cards) {
    const versions = c.versions && c.versions.length ? c.versions : [c];
    if (!isGone(deleted, c) && !versions.some((v) => isGone(deleted, v))) { out.push(c); continue; }
    changed = true;
    const left = versions.filter((v) => !isGone(deleted, v));
    if (!left.length) continue;
    const primary = !isGone(deleted, c) ? c : left[0];
    out.push({ ...primary, versions: left, alsoOn: left.filter((v) => v.kind !== primary.kind).map((v) => v.kind) });
  }
  return changed ? out : cards;
}
