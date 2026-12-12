/**
 * Settings → Servers: is a signed-in server reachable, and how many movie / show libraries does
 * it have (Android SettingsViewModel.checkServers: Plex /library/sections, Jellyfin / Emby the
 * user's views). Counting is pure (unit-tested).
 */
import type { Identity } from "./api/jellyfin";
import { authorization } from "./api/jellyfin";
import { plexHeaders } from "./api/plex";
import { json } from "./http";
import { CHECK_TIMEOUT_MS, failed, reachable } from "./serverOffline";
import { configKey, type ServerConfig } from "./store";

export interface Health { checking: boolean; reachable: boolean; libraries?: number }

const VIDEO = ["movie", "show", "movies", "tvshows", "homevideos", "musicvideos", "mixed"];

/** Movie / show libraries in a Plex /library/sections answer. */
export function countPlexLibraries(o: unknown): number {
  const dirs = (((o ?? {}) as Record<string, unknown>).MediaContainer as Record<string, unknown> | undefined)?.Directory;
  return Array.isArray(dirs) ? dirs.filter((d) => VIDEO.indexOf(String((d as Record<string, unknown>).type ?? "")) >= 0).length : 0;
}

/** Video libraries in a Jellyfin / Emby /Users/{id}/Views answer (collection type unset = mixed). */
export function countJellyfinLibraries(o: unknown): number {
  const items = ((o ?? {}) as Record<string, unknown>).Items;
  return Array.isArray(items) ? items.filter((d) => { const t = (d as Record<string, unknown>).CollectionType; return t == null || VIDEO.indexOf(String(t)) >= 0; }).length : 0;
}

/** (Also tells serverOffline: an answer brings an offline server back, a network error counts against it. [timeoutMs]: the probe waits PROBE_TIMEOUT_MS.) */
export async function checkServer(cfg: ServerConfig, id: Identity, timeoutMs: number = CHECK_TIMEOUT_MS): Promise<Health> {
  try {
    if (cfg.kind === "plex") {
      const o = await json(`${cfg.baseUrl}/library/sections`, { headers: plexHeaders(id, cfg.token), timeoutMs });
      reachable(configKey(cfg));
      return { checking: false, reachable: true, libraries: countPlexLibraries(o) };
    }
    const o = await json(`${cfg.baseUrl}/Users/${cfg.userId}/Views`, { headers: { "X-Emby-Authorization": authorization(id, cfg.token), "X-Emby-Token": cfg.token }, timeoutMs });
    reachable(configKey(cfg));
    return { checking: false, reachable: true, libraries: countJellyfinLibraries(o) };
  } catch (e) {
    failed(configKey(cfg), e);
    return { checking: false, reachable: false };
  }
}
