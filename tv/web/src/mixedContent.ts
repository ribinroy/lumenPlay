/**
 * Why a server can't be reached from the browser build. Served over https (GitHub Pages), the
 * page may not fetch http:// servers at all (mixed content), and newer Chrome also asks before a
 * public site may reach private addresses (Local Network Access). The TV packages run from
 * file:// and never hit either. Pure: the page's protocol is a parameter (tests pass their own).
 */
import { privateV4 } from "./discover";
import { normalizeUrl } from "./http";

export type Blocked = "http" | "local";

interface Page { protocol: string }
const here = (): Page => (typeof location !== "undefined" ? location : { protocol: "file:" });

function hostOf(url: string): string | null {
  try { return new URL(url).hostname.toLowerCase().replace(/^\[|\]$/g, ""); } catch { return null; }
}

/** localhost / 127.x / ::1: browsers treat http to these as secure (not mixed content). */
export function isLoopback(host: string): boolean {
  return host === "localhost" || /\.localhost$/.test(host) || /^127\.\d{1,3}\.\d{1,3}\.\d{1,3}$/.test(host) || host === "::1";
}

/** An address on the home network: private IPv4, link-local, *.local, loopback, or a Plex `192-168-0-20.<id>.plex.direct` name. */
export function isPrivateHost(host: string): boolean {
  const plexDirect = /^(\d{1,3})-(\d{1,3})-(\d{1,3})-(\d{1,3})\.[0-9a-f]+\.plex\.direct$/.exec(host);
  const ip = plexDirect ? plexDirect.slice(1, 5).join(".") : host;
  return !!privateV4(ip) || /^169\.254\./.test(ip) || /\.local$/.test(host) || isLoopback(host);
}

/** The page is https and [url] is a plain-http server (not loopback): the browser won't even try. */
export function blockedByPage(url: string, page: Page = here()): boolean {
  if (page.protocol !== "https:" || !/^http:\/\//i.test(url)) return false;
  const host = hostOf(url);
  return !!host && !isLoopback(host);
}

/**
 * A request to [url] failed with [err]: is the browser's security the likely reason? "http" =
 * mixed content (always blocked); "local" = an https server on the home network that failed at
 * the network level (TypeError) — Local Network Access denied, or a certificate the browser
 * doesn't trust. null = an ordinary failure (wrong address, server down, HTTP error).
 */
export function blockedReason(url: string, err: unknown, page: Page = here()): Blocked | null {
  if (blockedByPage(url, page)) return "http";
  if (page.protocol !== "https:" || !(err instanceof TypeError)) return null;
  const host = hostOf(url);
  return host && isPrivateHost(host) && !isLoopback(host) ? "local" : null;
}

/**
 * A typed server address, normalised for this page. Without a scheme it is http on the home
 * network and https elsewhere ([normalizeUrl], as on the TVs); on an https page a host name that
 * isn't on the home network ("jellyfin.example.com") is https too: http would be blocked there anyway.
 */
export function pageAwareUrl(raw: string, page: Page = here()): string | null {
  const s = raw.trim();
  if (page.protocol === "https:" && s && !/^[a-z][a-z0-9+.-]*:\/\//i.test(s)) {
    const host = hostOf("http://" + s);
    if (host && !isPrivateHost(host) && !/^\d{1,3}(\.\d{1,3}){3}$/.test(host)) return normalizeUrl("https://" + s);
  }
  return normalizeUrl(s);
}

/** The uris of a Plex server this page can try (https page: http ones are dropped, unless loopback). */
export function reachableFromPage(uris: string[], page: Page = here()): string[] {
  return uris.filter((u) => !blockedByPage(u, page));
}

/**
 * No connection of a Plex server answered: "http" = all of them are http (never tried from an
 * https page); "local" = an https page and some are on the home network (Local Network Access /
 * certificate); null = nothing browser-specific.
 */
export function plexBlocked(uris: string[], page: Page = here()): Blocked | null {
  if (page.protocol !== "https:" || !uris.length) return null;
  const left = reachableFromPage(uris, page);
  if (!left.length) return "http";
  return left.some((u) => { const host = hostOf(u); return !!host && isPrivateHost(host) && !isLoopback(host); }) ? "local" : null;
}
