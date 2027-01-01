/** `?demo`: Delete on fictional servers — nothing is sent, nothing on any disk changes (mediaDelete.ts). */
import type { DeleteService } from "./api/deleteMedia";
import type { DeleteAccess } from "./deletePlan";
import { demoLibrary } from "./demo";
import { seasonItem } from "./mediaDelete";
import type { MediaItem } from "./model";

/** Demo copies: the same title / season / episode on both fictional servers (by ids, else by name). */
export function demoCopies(item: MediaItem): MediaItem[] {
  const out: MediaItem[] = [item];
  const slug = (item.poster ?? "").replace(/^demo:poster\//, "");
  for (const kind of ["plex", "jellyfin"] as const) {
    if (kind === item.kind) continue;
    const lib = demoLibrary(kind);
    if (item.type === "movie") { const m = lib.movies.filter((x) => x.poster === item.poster)[0]; if (m) out.push(m); continue; }
    const show = lib.shows.filter((x) => x.poster === `demo:poster/${slug}`)[0];
    if (!show) continue;
    if (item.type === "show") { out.push(show); continue; }
    const eps = lib.episodes[`${slug}-${item.season}`] ?? [];
    if (item.type === "season") { if (eps.length && item.season != null) out.push(seasonItem(show, `${show.id}-s${item.season}`, item.season)); continue; }
    const e = eps.filter((x) => x.episode === item.episode)[0];
    if (e) out.push(e);
  }
  return out;
}

/** Demo: Plex may delete everywhere; the Jellyfin user only movies (its show / episode copies are greyed). */
function demoService(kind: "plex" | "jellyfin"): DeleteService {
  return {
    kind, server: `${kind}:demo-${kind}`,
    access: () => Promise.resolve<DeleteAccess>(kind === "plex" ? { access: "everywhere" } : { access: "folders", folders: ["films"] }),
    libraryIds: (item) => Promise.resolve(item.type === "movie" ? ["films"] : ["series"]),
    remove: () => new Promise<void>((r) => setTimeout(r, 700)),
  };
}

export const DEMO_DELETE_SERVICES = [demoService("plex"), demoService("jellyfin")];
