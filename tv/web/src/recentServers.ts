/**
 * The last [RECENT_MAX] Jellyfin / Emby servers connected to, newest first (Android core
 * store/RecentServers.kt; shared spec case recent-servers.json). Only kind, address, name and
 * server id — never a token or user. Offered again in the connect flow's server list.
 *
 * One server = same kind and the same server id (when both know one) or the same address
 * (scheme + host compared case-insensitively, a trailing slash ignored). Remembering one again
 * moves it to the top with the newer address / name; the oldest drops past [RECENT_MAX]. Plex is
 * never kept (its servers come from the plex.tv account). Pure.
 */
export type RecentKind = "jellyfin" | "emby";
export interface RecentServer { kind: RecentKind; url: string; name: string; id?: string }

export const RECENT_MAX = 5;

/** The list's texts (Android RecentServers.TAG / FORGET / …). */
export const RECENT_COPY = {
  tag: "Recent",
  forget: "Forget a recent server…",
  forgetTitle: "Forget a recent server",
  forgetHint: "It's only taken off this list — nothing changes on the server.",
} as const;

/** An address for comparing: trimmed, no trailing slash, scheme + host lower-cased. */
export function recentKey(url: string): string {
  const t = url.trim().replace(/\/+$/, "");
  const i = t.indexOf("://");
  if (i < 0) return t.toLowerCase();
  const slash = t.indexOf("/", i + 3);
  const end = slash < 0 ? t.length : slash;
  return t.slice(0, end).toLowerCase() + t.slice(end);
}

/** The same server: same kind, and the same id (both known) or the same address. */
export function sameRecent(a: RecentServer, b: RecentServer): boolean {
  return a.kind === b.kind && ((a.id != null && a.id === b.id) || recentKey(a.url) === recentKey(b.url));
}

/** [list] with [server] first (replacing the same server) and at most [RECENT_MAX] entries. */
export function addRecent(list: RecentServer[], server: { kind: string; url: string; name: string; id?: string | null }): RecentServer[] {
  if ((server.kind !== "jellyfin" && server.kind !== "emby") || !server.url.trim()) return list.slice(0, RECENT_MAX);
  const clean: RecentServer = { kind: server.kind, url: server.url.trim().replace(/\/+$/, ""), name: server.name.trim() };
  const id = server.id?.trim();
  if (id) clean.id = id;
  return [clean].concat(list.filter((s) => !sameRecent(s, clean))).slice(0, RECENT_MAX);
}

/** [list] without [kind]'s server at [url]. */
export function removeRecent(list: RecentServer[], kind: string, url: string): RecentServer[] {
  const k = recentKey(url);
  return list.filter((s) => !(s.kind === kind && recentKey(s.url) === k));
}

/** Never throws: unreadable text = none; Plex / unknown kinds and entries without an address are skipped. */
export function decodeRecent(text: string | null | undefined): RecentServer[] {
  if (!text) return [];
  let raw: unknown;
  try { raw = JSON.parse(text); } catch { return []; }
  if (!Array.isArray(raw)) return [];
  const out: RecentServer[] = [];
  for (const o of raw as Array<Record<string, unknown>>) {
    if (!o || (o.kind !== "jellyfin" && o.kind !== "emby") || typeof o.url !== "string" || !o.url.trim()) continue;
    const s: RecentServer = { kind: o.kind, url: o.url, name: typeof o.name === "string" ? o.name : "" };
    if (typeof o.id === "string" && o.id.trim()) s.id = o.id;
    out.push(s);
  }
  return out.slice(0, RECENT_MAX);
}

/** "192.168.0.20:8096" / "jellyfin.example.com" — the address without its scheme. */
export function recentAddress(url: string): string { return url.replace(/^[a-z]+:\/\//i, ""); }
