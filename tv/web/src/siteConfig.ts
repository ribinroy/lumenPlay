/**
 * Site settings for a self-hosted web deployment (tv/docker): which kinds of server people can
 * connect, and optionally one fixed Jellyfin server. The container writes them into config.js
 * (window.LUMENPLAY_CONFIG) at start-up from its environment, so one published image serves any
 * home. Browser build only — the TV packages always offer everything.
 *
 *   window.LUMENPLAY_CONFIG = { servers: ["jellyfin"], jellyfinUrl: "http://192.168.0.20:8096" }
 */
import { BROWSER_BUILD } from "./buildTarget";
import { normalizeUrl } from "./http";
import type { ServerKind } from "./model";

export const ALL_KINDS: ServerKind[] = ["plex", "jellyfin", "emby"];

export interface SiteConfig {
  /** Kinds offered for sign-in, in the usual order; never empty. */
  kinds: ServerKind[];
  /** The one Jellyfin server people sign in to (no picker, no typed address), or null. */
  jellyfinUrl: string | null;
}

/** Parses the raw window.LUMENPLAY_CONFIG; anything missing or invalid means "no limit". */
export function parseSiteConfig(raw: unknown): SiteConfig {
  const o = raw && typeof raw === "object" ? (raw as Record<string, unknown>) : {};
  const list = Array.isArray(o.servers) ? o.servers
    : typeof o.servers === "string" ? o.servers.split(",") : [];
  const wanted = list.map((x) => String(x).trim().toLowerCase());
  const kinds = ALL_KINDS.filter((k) => wanted.indexOf(k) >= 0);
  const url = typeof o.jellyfinUrl === "string" && o.jellyfinUrl.trim() ? normalizeUrl(o.jellyfinUrl.trim()) : null;
  return { kinds: kinds.length ? kinds : ALL_KINDS.slice(), jellyfinUrl: url || null };
}

/** This copy runs in the Docker image (its start-up script says so): a new version comes from whoever runs it. */
export const selfHosted = (): boolean => BROWSER_BUILD && !!(window as unknown as { LUMENPLAY_CONFIG?: { docker?: unknown } }).LUMENPLAY_CONFIG?.docker;

let cached: SiteConfig | null = null;

export function siteConfig(): SiteConfig {
  if (!cached) cached = parseSiteConfig(BROWSER_BUILD ? (window as unknown as { LUMENPLAY_CONFIG?: unknown }).LUMENPLAY_CONFIG : null);
  return cached;
}

/** Tests: use this config (null = read the page again). */
export function setSiteConfig(c: SiteConfig | null): void { cached = c; }

export const allowedKind = (k: ServerKind): boolean => siteConfig().kinds.indexOf(k) >= 0;
