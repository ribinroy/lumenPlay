/**
 * The card menu's Mark as watched / unwatched (Android's WatchedWrites): Plex /:/scrobble ·
 * /:/unscrobble, Jellyfin / Emby POST / DELETE /Users/{uid}/PlayedItems/{id} — on EVERY server
 * that has the title (identify.copiesOf, the lookup Identify uses), as Android does. In demo
 * mode only the in-memory demo data changes.
 */
import { JellyfinApi } from "./api/jellyfin";
import { PlexApi } from "./api/plex";
import type { App } from "./app";
import { demoSetWatched } from "./demo";
import { copiesOf } from "./identify";
import type { MediaItem } from "./model";
import type { ServerConfig } from "./store";
import { serverOf } from "./titleIdentity";

const cfgServer = (c: ServerConfig) => `${c.kind}:${c.kind === "plex" ? c.machineId : c.serverId}`;

/**
 * Write [played] for [item] to every server that has the title. True = every server took it
 * (the caller refreshes its rows); false = at least one refused (the others still changed).
 */
export async function setWatched(app: App, item: MediaItem, played: boolean): Promise<boolean> {
  const apis = app.demo ? [] : app.apis(); // before anything is awaited: it is this person's mark
  const copies = await copiesOf(app, item).catch(() => [item]);
  if (app.demo) { copies.forEach((c) => demoSetWatched(c, played)); return true; }
  const results = await Promise.all(copies.map(async (c) => {
    const api = apis.filter((a) => cfgServer(a.cfg as ServerConfig) === serverOf(c))[0];
    try {
      if (api instanceof PlexApi || api instanceof JellyfinApi) { await api.setPlayed(c.id, played); return true; }
    } catch { /* refused: reported below */ }
    return false;
  }));
  return results.length > 0 && results.every((ok) => ok);
}
