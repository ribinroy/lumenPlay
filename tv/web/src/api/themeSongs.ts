/**
 * Theme songs for Details (Settings → Display → Theme music), as on Android
 * (core/playback/ThemeSongs.kt). GET-only on every server.
 *  - Plex: the item's `theme` / `grandparentTheme` / `parentTheme` (`/library/metadata/{id}/theme/{ts}`).
 *  - Jellyfin / Emby: `/Items/{id}/ThemeSongs` (inherited from the show) → `/Audio/{songId}/stream?static=true`.
 * Unlike Android the URL carries the token in its query: an <audio> element can't send headers
 * (as the player's direct-play URLs do).
 */
import type { MediaItem } from "../model";
import type { ServerConfig } from "../store";
import { HttpError, json, qs } from "../http";
import { authorization, type Identity } from "./jellyfin";
import { plexHeaders } from "./plex";

/** Continuity key: the show for episodes / seasons (one theme across them), else the title. */
export function themeKey(item: MediaItem): string {
  const id = item.type === "episode" || item.type === "season" ? item.seriesId || item.id : item.id;
  return `${item.kind}:${item.serverId}:${id}`;
}

type Obj = Record<string, unknown>;
const isObj = (x: unknown): x is Obj => !!x && typeof x === "object" && !Array.isArray(x);

/** `/library/metadata/{id}` JSON → the theme path (own, else the show's, else the season's). */
export function plexThemePath(o: unknown): string | null {
  const mc = isObj(o) ? o.MediaContainer : null;
  const list = isObj(mc) && Array.isArray(mc.Metadata) ? mc.Metadata : [];
  const m = list.filter(isObj)[0];
  if (!m) return null;
  for (const k of ["theme", "grandparentTheme", "parentTheme"]) {
    const v = m[k];
    // never anything outside the server's metadata tree (an absolute URL, another host)
    if (typeof v === "string" && v.indexOf("/library/metadata/") === 0) return v;
  }
  return null;
}

/** `/Items/{id}/ThemeSongs` JSON → the first song's id. */
export function jellyfinSongId(o: unknown): string | null {
  const items = isObj(o) && Array.isArray(o.Items) ? o.Items : [];
  for (const it of items) {
    const id = isObj(it) ? it.Id : null;
    if (typeof id === "string" && id.trim()) return id;
  }
  return null;
}

/** [url] is on [base]'s server (same scheme, host and port) and carries no user:password. */
function sameServer(base: string, url: string): string | null {
  try {
    const b = new URL(base), u = new URL(url);
    return u.protocol === b.protocol && u.host === b.host && !u.username && !u.password ? url : null;
  } catch { return null; }
}

/**
 * The theme's stream URL for [item] on [cfg] (its server), or null when it has none or the server
 * answers with an error. A network failure, timeout or [signal] abort rejects (so callers don't
 * remember it as "no theme").
 */
export async function resolveTheme(cfg: ServerConfig, id: Identity, item: MediaItem, signal?: AbortSignal): Promise<string | null> {
  if (cfg.kind !== item.kind) return null;
  const base = cfg.baseUrl.replace(/\/+$/, "");
  try {
    if (cfg.kind === "plex") {
      const o = await json(`${base}/library/metadata/${encodeURIComponent(item.id)}`, { headers: plexHeaders(id, cfg.token), signal });
      const path = plexThemePath(o);
      if (!path) return null;
      return sameServer(base, `${base}${path}${path.indexOf("?") >= 0 ? "&" : "?"}X-Plex-Token=${encodeURIComponent(cfg.token)}`);
    }
    const owner = item.type === "episode" || item.type === "season" ? item.seriesId || item.id : item.id;
    const o = await json(`${base}/Items/${encodeURIComponent(owner)}/ThemeSongs${qs({ UserId: cfg.userId, InheritFromParent: true })}`,
      { headers: { "X-Emby-Authorization": authorization(id, cfg.token), "X-Emby-Token": cfg.token }, signal });
    const song = jellyfinSongId(o);
    if (!song) return null;
    return sameServer(base, `${base}/Audio/${encodeURIComponent(song)}/stream${qs({ static: true, api_key: cfg.token })}`);
  } catch (e) {
    if (e instanceof HttpError && e.status > 0) return null; // the server said no
    throw e;
  }
}
