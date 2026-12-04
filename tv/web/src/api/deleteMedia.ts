/**
 * Delete on ONE server — Android :core PlexDeleteService / JellyfinDeleteService:
 * - Plex: `DELETE /library/metadata/{ratingKey}` (movie, show, season, episode). Owner / admin
 *   token only, and only with "Allow media deletion" on: [access] reads `GET /:/prefs` (admins
 *   only; 401 / 403 = not an admin) and its `allowMediaDeletion` setting.
 * - Jellyfin / Emby: `DELETE /Items/{id}`. An administrator with `Policy.EnableContentDeletion`,
 *   or the item's library in `EnableContentDeletionFromFolders` ([access] reads `GET
 *   /Users/{uid}`, [libraryIds] `GET /Items/{id}/Ancestors`).
 * Access is remembered once a server answered (a refusal too); a network failure isn't.
 * Tokens travel in headers, never in the URL.
 */
import { HttpError, json, qs, request } from "../http";
import { KIND_LABEL, type MediaItem, type ServerKind } from "../model";
import { jellyfinDeleteAccess, deleteAccess, plexAllowsDeletion, type DeleteAccess } from "../deletePlan";
import type { JellyfinLikeConfig, PlexConfig } from "../store";
import { authorization, type Identity } from "./jellyfin";
import { plexHeaders } from "./plex";

export interface DeleteService {
  readonly kind: ServerKind;
  /** "<kind>:<serverId>". */
  readonly server: string;
  /** What the signed-in user may delete here. Never throws. */
  access(): Promise<DeleteAccess>;
  /** [item]'s library folder ids (Jellyfin / Emby: its ancestors). */
  libraryIds(item: MediaItem): Promise<string[]>;
  /** Delete [item] and its files on the server's disk. */
  remove(item: MediaItem): Promise<void>;
}

/** User-facing text for a failed delete (DeleteErrors.message). */
export function deleteError(e: unknown, kind: ServerKind): string {
  const label = KIND_LABEL[kind];
  if (e instanceof HttpError) {
    if (e.status === 401 || e.status === 403) return `Not allowed: ${label} refused to delete it.`;
    if (e.status === 404) return `${label} doesn't have it any more.`;
    if (e.status === 0) return `Couldn't reach ${label}.`;
    return `${label} answered with an error (HTTP ${e.status}).`;
  }
  if (e instanceof TypeError) return `Couldn't reach ${label}.`;
  return `${label}: something went wrong.`;
}

/** [probe] asked once: an answer (or a 401 / 403 refusal = not an admin) is remembered; anything else is "unreachable" for now. */
function cachedAccess(probe: () => Promise<DeleteAccess>): () => Promise<DeleteAccess> {
  let known: DeleteAccess | null = null;
  return () => {
    if (known) return Promise.resolve(known);
    return probe().then((a) => (known = a), (e): DeleteAccess => {
      if (e instanceof HttpError && (e.status === 401 || e.status === 403)) return (known = { access: "denied", reason: "not-admin" });
      return { access: "denied", reason: "unreachable" };
    });
  };
}

async function send(url: string, method: string, headers: Record<string, string>): Promise<void> {
  const res = await request(url, { method, headers, timeoutMs: 30_000 });
  if (!res.ok) throw new HttpError(res.status, `HTTP ${res.status}`);
}

export class PlexDeleteService implements DeleteService {
  readonly kind = "plex" as const;
  constructor(readonly cfg: PlexConfig, private id: Identity) {}
  get server(): string { return `plex:${this.cfg.machineId}`; }

  readonly access = cachedAccess(() =>
    json(`${this.cfg.baseUrl}/:/prefs`, { headers: plexHeaders(this.id, this.cfg.token), timeoutMs: 6000 })
      .then((o) => deleteAccess("plex", true, plexAllowsDeletion(o))));

  libraryIds(): Promise<string[]> { return Promise.resolve([]); }

  remove(item: MediaItem): Promise<void> {
    return send(`${this.cfg.baseUrl}/library/metadata/${encodeURIComponent(item.id)}`, "DELETE", plexHeaders(this.id, this.cfg.token));
  }
}

export class JellyfinDeleteService implements DeleteService {
  readonly kind: "jellyfin" | "emby";
  constructor(readonly cfg: JellyfinLikeConfig, private id: Identity) { this.kind = cfg.kind; }
  get server(): string { return `${this.kind}:${this.cfg.serverId}`; }

  private headers(): Record<string, string> {
    return { "X-Emby-Authorization": authorization(this.id, this.cfg.token), "X-Emby-Token": this.cfg.token };
  }

  readonly access = cachedAccess(() =>
    json(`${this.cfg.baseUrl}/Users/${this.cfg.userId}`, { headers: this.headers(), timeoutMs: 6000 })
      .then((u) => jellyfinDeleteAccess(this.kind, u)));

  async libraryIds(item: MediaItem): Promise<string[]> {
    const o = await json<unknown>(`${this.cfg.baseUrl}/Items/${encodeURIComponent(item.id)}/Ancestors${qs({ userId: this.cfg.userId })}`, { headers: this.headers() });
    return Array.isArray(o) ? o.map((a) => (a as Record<string, unknown>)?.Id).filter((x): x is string => typeof x === "string") : [];
  }

  remove(item: MediaItem): Promise<void> {
    return send(`${this.cfg.baseUrl}/Items/${encodeURIComponent(item.id)}`, "DELETE", this.headers());
  }
}
