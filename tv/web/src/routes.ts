/**
 * Hash routes of the browser build (src/router.ts keeps them in sync with the screen stack).
 * Pure helpers, unit-tested; screens call them only behind `BROWSER_BUILD`, so TV bundles drop them.
 *
 *   (no hash)                      Home
 *   #/movies · #/shows · #/live · #/favorites · #/search  the top-nav tabs (#/live: also while a channel
 *                                  plays — a reload shows the channels, it never tunes)
 *   #/music · #/music/albums (artists · playlists · favorites)  the Music tab · #/music/playing  Now playing
 *   #/music/album/<kind>/<id>      an album (also artist · playlist)
 *   #/music/folders · #/music/folder/<kind>/<id>/<name>[/<id>/<name>…]  the music folders · one, with those above it
 *   #/settings · #/settings/<sec>  Settings (at a section)
 *   #/movie/<kind>/<id>            Details of a movie (also show · episode · season · title)
 *   #/collection/<kind>/<id>       a collection
 *   #/person/<kind>/<id>/<name>    a cast / crew member (the server's person id; the name finds them on the others)
 *   #/request/<movie|tv>/<tmdb id> a title from the request server · #/requests  My requests
 *   #/play/<kind>/<id>             the player; opening it (reload, link) shows Details, never plays
 *
 * <kind> = plex · jellyfin · emby (one server per kind, store.ts); <id> = the server's item id.
 * Hash routes need no server rewrite rules: GitHub Pages, any sub-path, file-less hosting.
 */
import { inLibrary } from "./library";
import type { MediaItem, ServerKind } from "./model";
import { parseRef } from "./requests/rules";

/** A route to one title: what [Route] has with a server's id. */
export type TitleRoute = Extract<Route, { kind: unknown; id: unknown }>;
export type Route =
  | { name: "home" }
  | { name: "movies" | "shows" | "live" | "favorites" | "search" }
  | { name: "music"; view?: string }
  | { name: "music-item"; type: "album" | "artist" | "playlist"; kind: ServerKind; id: string }
  /** The folder and those above it, the top one first. */
  | { name: "music-folder"; kind: ServerKind; trail: Array<{ id: string; title: string }> }
  | { name: "settings"; section?: string }
  | { name: "request"; id: string }
  | { name: "requests" }
  | { name: "title" | "collection" | "play"; type: string; kind: ServerKind; id: string }
  | { name: "person"; kind: ServerKind; id: string; person: string; role?: string };

const KINDS: ServerKind[] = ["plex", "jellyfin", "emby"];
const MUSIC_VIEWS = ["favorites", "albums", "artists", "songs", "playlists", "folders", "playing"];
const MUSIC_TYPES = ["album", "artist", "playlist"];
const TITLE_TYPES = ["movie", "show", "episode", "season", "title"];

/** "#/movie/jellyfin/abc" → its route; anything unknown → null (callers fall back to Home). */
export function parseRoute(hash: string): Route | null {
  const path = hash.replace(/^#/, "").replace(/^\/+/, "").replace(/\/+$/, "");
  if (!path) return { name: "home" };
  const parts = path.split("/").map((p) => { try { return decodeURIComponent(p); } catch { return p; } });
  const [head] = parts;
  if ((head === "movies" || head === "shows" || head === "live" || head === "favorites" || head === "search") && parts.length === 1) return { name: head };
  if (head === "music") {
    if (parts.length === 1) return { name: "music" };
    if (parts.length === 2 && MUSIC_VIEWS.indexOf(parts[1]) >= 0) return { name: "music", view: parts[1] };
    if (parts[1] === "folder" && parts.length > 4 && parts.length % 2 === 1 && KINDS.indexOf(parts[2] as ServerKind) >= 0 && parts.every((p) => !!p)) {
      const trail: Array<{ id: string; title: string }> = [];
      for (let i = 3; i < parts.length; i += 2) trail.push({ id: parts[i], title: parts[i + 1] });
      return { name: "music-folder", kind: parts[2] as ServerKind, trail };
    }
    if (parts.length === 4 && MUSIC_TYPES.indexOf(parts[1]) >= 0 && KINDS.indexOf(parts[2] as ServerKind) >= 0 && parts[3]) return { name: "music-item", type: parts[1] as "album", kind: parts[2] as ServerKind, id: parts[3] };
    return null;
  }
  if (head === "settings" && parts.length <= 2) return parts[1] ? { name: "settings", section: parts[1] } : { name: "settings" };
  if (head === "requests" && parts.length === 1) return { name: "requests" };
  if (head === "request" && parts.length === 3 && parseRef(`${parts[1]}:${parts[2]}`)) return { name: "request", id: `${parts[1]}:${parts[2]}` };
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
    case "movies": case "shows": case "live": case "favorites": case "search": return r.name;
    case "music": return r.view ? `music/${r.view}` : "music";
    case "music-item": return `music/${r.type}/${r.kind}/${enc(r.id)}`;
    case "music-folder": return `music/folder/${r.kind}/${r.trail.map((f) => `${enc(f.id)}/${enc(f.title)}`).join("/")}`;
    case "settings": return r.section ? `settings/${enc(r.section)}` : "settings";
    case "requests": return "requests";
    case "request": return `request/${r.id.replace(":", "/")}`;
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
  // a trailer has no route of its own: the URL stays on its title's Details
  return item.id && item.type !== "other" ? formatRoute({ name: "play", type: "play", kind: item.kind, id: item.id }) : null;
}

/** Settings at [section] (phones' section list: no section). */
export function settingsRoute(section?: string): string {
  return formatRoute({ name: "settings", section });
}

/** The app's name: the tab title on Home (and any page without a name of its own). */
export const APP_NAME = "LumenPlay";

/**
 * The browser tab title for a screen at [route] ("" = Home): "<page> — LumenPlay", the page being
 * the nav name (Movies, Shows, Favorites, Search, Settings), the person's name, or [name] for a
 * title's Details / collection / player (tabName). Home and anything unknown: "LumenPlay".
 */
export function tabTitle(route: string, name?: string): string {
  const r = parseRoute(route ? `#/${route}` : "");
  let page: string | undefined;
  if (r) {
    switch (r.name) {
      case "movies": page = "Movies"; break;
      case "shows": page = "Shows"; break;
      case "live": page = "Live TV"; break;
      case "music": page = r.view === "playing" ? "Now playing" : "Music"; break;
      case "music-folder": page = r.trail[r.trail.length - 1].title; break;
      case "favorites": page = "Favorites"; break;
      case "search": page = "Search"; break;
      case "settings": page = "Settings"; break;
      case "requests": page = "My requests"; break;
      case "person": page = r.person; break;
      case "title": case "collection": case "play": case "request": case "music-item": page = name; break;
    }
  }
  page = page ? page.trim() : "";
  return page ? `${page} — ${APP_NAME}` : APP_NAME;
}

/** A title's name for the tab: a movie / show / collection its name; an episode "Show · S1 E2"; a season "Show · Season 1". */
export function itemTabName(item: MediaItem): string {
  const show = item.seriesTitle || "";
  if (item.type === "episode") {
    const se = [item.season != null ? `S${item.season}` : "", item.episode != null ? `E${item.episode}` : ""].filter(Boolean).join(" ");
    return [show, se || item.title].filter(Boolean).join(" · ");
  }
  if (item.type === "season") return [show, item.title].filter(Boolean).join(" · ");
  return item.title;
}

/** The URL (relative to the page) for a route: Home is the bare page, the rest a hash. */
export function routeHref(route: string, pathAndSearch: string): string {
  return route ? `#/${route}` : pathAndSearch;
}
