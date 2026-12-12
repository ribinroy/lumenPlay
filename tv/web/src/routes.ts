/**
 * Hash routes of the browser build (src/router.ts keeps them in sync with the screen stack).
 * Pure helpers, unit-tested; screens call them only behind `BROWSER_BUILD`, so TV bundles drop them.
 *
 *   (no hash)                      Home
 *   #/movies · #/shows · #/favorites · #/search  the top-nav tabs
 *   #/settings · #/settings/<sec>  Settings (at a section)
 *   #/movie/<kind>/<id>            Details of a movie (also show · episode · season · title)
 *   #/collection/<kind>/<id>       a collection
 *   #/person/<kind>/<id>/<name>    a cast / crew member (the server's person id; the name finds them on the others)
 *   #/play/<kind>/<id>             the player; opening it (reload, link) shows Details, never plays
 *
 * <kind> = plex · jellyfin · emby (one server per kind, store.ts); <id> = the server's item id.
 * Hash routes need no server rewrite rules: GitHub Pages, any sub-path, file-less hosting.
 */
import { inLibrary } from "./library";
import type { MediaItem, ServerKind } from "./model";

export type Route =
  | { name: "home" }
  | { name: "movies" | "shows" | "favorites" | "search" }
  | { name: "settings"; section?: string }
  | { name: "title" | "collection" | "play"; type: string; kind: ServerKind; id: string }
  | { name: "person"; kind: ServerKind; id: string; person: string; role?: string };

const KINDS: ServerKind[] = ["plex", "jellyfin", "emby"];
const TITLE_TYPES = ["movie", "show", "episode", "season", "title"];

/** "#/movie/jellyfin/abc" → its route; anything unknown → null (callers fall back to Home). */
export function parseRoute(hash: string): Route | null {
  const path = hash.replace(/^#/, "").replace(/^\/+/, "").replace(/\/+$/, "");
  if (!path) return { name: "home" };
  const parts = path.split("/").map((p) => { try { return decodeURIComponent(p); } catch { return p; } });
  const [head] = parts;
  if ((head === "movies" || head === "shows" || head === "favorites" || head === "search") && parts.length === 1) return { name: head };
  if (head === "settings" && parts.length <= 2) return parts[1] ? { name: "settings", section: parts[1] } : { name: "settings" };
  if (head === "person" && (parts.length === 4 || parts.length === 5) && KINDS.indexOf(parts[1] as ServerKind) >= 0 && parts[2] && parts[3]) {
    const role = parts[4] === "director" || parts[4] === "writer" ? parts[4] : undefined;
    return { name: "person", kind: parts[1] as ServerKind, id: parts[2], person: parts[3], role };
  }
  if (parts.length === 3 && KINDS.indexOf(parts[1] as ServerKind) >= 0 && parts[2]) {
    const kind = parts[1] as ServerKind, id = parts[2];
    if (head === "play") return { name: "play", type: "play", kind, id };
    if (head === "collection") return { name: "collection", type: "collection", kind, id };
    if (TITLE_TYPES.indexOf(head) >= 0) return { name: "title", type: head, kind, id };
  }
  return null;
}

/** The route as the part after "#/" ("" = Home). */
export function formatRoute(r: Route): string {
  switch (r.name) {
    case "home": return "";
    case "movies": case "shows": case "favorites": case "search": return r.name;
    case "settings": return r.section ? `settings/${enc(r.section)}` : "settings";
    case "play": return `play/${r.kind}/${enc(r.id)}`;
    case "collection": return `collection/${r.kind}/${enc(r.id)}`;
    case "person": return `person/${r.kind}/${enc(r.id)}/${enc(r.person)}` + (r.role && r.role !== "actor" ? `/${r.role}` : "");
    default: return `${r.type}/${r.kind}/${enc(r.id)}`;
  }
}

const enc = (s: string): string => encodeURIComponent(s);

/** Details of [item] ("movie/plex/123"); null for what has no server item (a Watchlist-only title). */
export function titleRoute(item: MediaItem): string | null {
  if (!item.id || !inLibrary(item)) return null;
  if (item.type === "collection") return formatRoute({ name: "collection", type: "collection", kind: item.kind, id: item.id });
  const type = TITLE_TYPES.indexOf(item.type) >= 0 ? item.type : "title";
  return formatRoute({ name: "title", type, kind: item.kind, id: item.id });
}

/** A person's page ("person/jellyfin/abc/Ada%20Lane"; a director / writer adds their role). */
export function personRoute(ref: { kind: ServerKind; id: string; name: string; role?: string }): string {
  return formatRoute({ name: "person", kind: ref.kind, id: ref.id, person: ref.name, role: ref.role });
}

/** The player on [item] ("play/jellyfin/abc"). */
export function playRoute(item: MediaItem): string | null {
  return item.id ? formatRoute({ name: "play", type: "play", kind: item.kind, id: item.id }) : null;
}

/** Settings at [section] (phones' section list: no section). */
export function settingsRoute(section?: string): string {
  return formatRoute({ name: "settings", section });
}

/** The URL (relative to the page) for a route: Home is the bare page, the rest a hash. */
export function routeHref(route: string, pathAndSearch: string): string {
  return route ? `#/${route}` : pathAndSearch;
}
