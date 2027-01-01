/**
 * The servers' side of switching people (core plex/PlexHome.kt + the user calls of JellyfinAuth):
 * who there is, becoming a Plex Home user (plex.tv only; the one POST, sent when somebody picks
 * that person), and whether a kept Jellyfin / Emby sign-in still works. Tokens go in headers and the
 * PIN in the body, never in an address.
 */
import { authHeaders, type Identity } from "./api/jellyfin";
import { plexHeaders } from "./api/plex";
import { HttpError, json, jsonStatus, request } from "./http";
import { parseHomeUsers, parsePublicUsers, type LikeKind, type ProfileUser } from "./profiles";
import type { PlexAs } from "./profileStore";
import type { JellyfinLikeConfig, PlexConfig } from "./store";

const PLEX_TV = "https://plex.tv";
const ASK_MS = 10_000;
const CHECK_MS = 8000;

export class WrongPin extends Error {
  constructor() { super("Wrong PIN"); Object.setPrototypeOf(this, WrongPin.prototype); }
}
export interface PlexHome { uuid: string; users: ProfileUser[]; usernames: Record<string, string> }
export interface ProfileServers {
  plexHome(c: PlexConfig): Promise<PlexHome>;
  /** Become [u]; throws [WrongPin], or an [HttpError] with plex.tv's answer. */
  plexSwitch(c: PlexConfig, u: ProfileUser, pin?: string): Promise<PlexAs>;
  publicUsers(c: JellyfinLikeConfig): Promise<ProfileUser[]>;
  /** "no": the server refuses it. No answer isn't a refusal. */
  works(c: JellyfinLikeConfig, token: string, userId: string): Promise<"yes" | "no" | "unknown">;
}

/** The sign-in's plex.tv token; gone with the tab in a browser, then the server's own. */
const account = (c: PlexConfig): string => c.accountToken || c.token;

export function profileServers(id: Identity): ProfileServers {
  return {
    async plexHome(c) {
      const headers = plexHeaders(id, account(c));
      const [me, home] = await Promise.all([
        json<{ uuid?: unknown }>(`${PLEX_TV}/api/v2/user`, { headers, timeoutMs: ASK_MS }),
        json(`${PLEX_TV}/api/v2/home/users`, { headers, timeoutMs: ASK_MS }),
      ]);
      if (typeof me.uuid !== "string" || !me.uuid) throw new Error("plex.tv didn't say who is signed in");
      return { uuid: me.uuid, ...parseHomeUsers(home) };
    },
    async plexSwitch(c, u, pin) {
      const headers = plexHeaders(id, account(c));
      if (pin) headers["Content-Type"] = "application/x-www-form-urlencoded";
      const r = await jsonStatus<{ authToken?: unknown }>(`${PLEX_TV}/api/v2/home/users/${encodeURIComponent(u.id)}/switch`, {
        method: "POST", headers, body: pin ? `pin=${encodeURIComponent(pin)}` : undefined, secret: true, timeoutMs: ASK_MS,
      });
      if (pin && (r.status === 401 || r.status === 403 || r.status === 422)) throw new WrongPin();
      const token = r.data && r.data.authToken;
      if (!r.ok || typeof token !== "string" || !token) throw new HttpError(r.status, "switch");
      // the server may have a token of its own for this user; without one it takes the user's
      let own: unknown;
      try {
        const all = await json<Array<Record<string, unknown>>>(`${PLEX_TV}/api/v2/resources?includeHttps=1`, { headers: plexHeaders(id, token), timeoutMs: ASK_MS });
        own = Array.isArray(all) ? (all.filter((x) => x && x.clientIdentifier === c.machineId)[0] || {}).accessToken : null;
      } catch { /* the user's */ }
      return { token: typeof own === "string" && own ? own : token, accountToken: token, userName: u.name };
    },
    async publicUsers(c) {
      return parsePublicUsers(c.kind as LikeKind, await json(`${c.baseUrl}/Users/Public`, { headers: authHeaders(c.kind, id), timeoutMs: ASK_MS }));
    },
    async works(c, token, userId) {
      try {
        // quiet: a refusal says nothing about the sign-in in use (serverAuth.ts)
        const r = await request(`${c.baseUrl}/Users/${encodeURIComponent(userId)}`, { headers: authHeaders(c.kind, id, token), timeoutMs: CHECK_MS, quiet: true });
        try { void r.body?.cancel(); } catch { /* */ }
        return r.ok ? "yes" : r.status === 401 || r.status === 403 ? "no" : "unknown";
      } catch { return "unknown"; }
    },
  };
}
