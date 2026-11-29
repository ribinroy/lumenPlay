/**
 * The card menu's Mark as watched / unwatched: Jellyfin / Emby only (POST / DELETE
 * /Users/{uid}/PlayedItems/{id}); Plex stays read-only (GET only), as in the Android app. In
 * demo mode only the in-memory demo data changes.
 */
import { JellyfinApi } from "./api/jellyfin";
import type { App } from "./app";
import { demoSetWatched } from "./demo";
import type { MediaItem, ServerKind } from "./model";

/** Servers whose watched state the app may write: Jellyfin / Emby. Plex stays read-only (GET only). */
export function canWrite(kind: ServerKind): boolean { return kind !== "plex"; }

/** Write [played] for [item] to its server. True = done (the caller refreshes its rows). */
export async function setWatched(app: App, item: MediaItem, played: boolean): Promise<boolean> {
  if (!canWrite(item.kind)) return false;
  if (app.demo) { demoSetWatched(item, played); return true; }
  const apis = app.apis().filter((a): a is JellyfinApi => a instanceof JellyfinApi && a.kind === item.kind);
  const api = apis.filter((a) => a.cfg.serverId === item.serverId)[0] ?? apis[0];
  if (!api) return false;
  try {
    await api.setPlayed(item.id, played);
    return true;
  } catch { return false; }
}
