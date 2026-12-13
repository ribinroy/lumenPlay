/**
 * Which signed-in servers no longer accept our sign-in ("signed out"; Android core
 * ServerAuthState + ServerAuthWatch): the token was revoked, so the server answers every
 * authenticated call with 401. Separate from offline (serverOffline.ts): the server is up, it just
 * no longer knows us. While signed out it is treated like an offline server — its titles leave
 * every listing (serverOffline's kinds include it), its cached cards go, Home stops calling it
 * (one light re-check every [RECHECK_EVERY_MS], and Settings → Servers' check) — and Home, the
 * header avatar and Settings → Servers say "sign in again".
 *
 * Not flappy: only a 401 on a library / browse / details GET counts ([classify]): two in a row,
 * or one on the libraries / user call. 403 (a permission: admin-only actions), sign-in
 * endpoints, images and streams never do. A later 2xx on a counted call, or signing in again
 * (a new token: [setAuthServers]), brings it back. http.ts tells every answer of a token-carrying
 * request ([onServerAnswer]). Shared with Android: spec/cases/server-auth.json.
 */
import { onServerAnswer } from "./http";
import { KIND_LABEL, serverKind, type ServerKind } from "./model";
import type { ServerConfig } from "./store";
import { setSignedOutKeys } from "./serverOffline";

export type AuthSignal = "ok" | "unauthorized" | "decisive" | "ignore";

/** 401s in a row (outside the libraries / user call) that sign a server out. */
export const STRIKES = 2;
/** While signed out: how often one libraries call checks whether it is back (ms). */
export const RECHECK_EVERY_MS = 300_000;
/** That call's timeout (ms). */
export const RECHECK_TIMEOUT_MS = 10_000;

const PLEX_IGNORED = ["matches", "match", "unmatch", "refresh", "analyze", "subtitles", "thumb", "art", "banner", "clearlogo", "theme", "file", "parts", "prefs"];
const JELLYFIN_IGNORED = ["images", "remotesearch", "remotesubtitles", "subtitles", "refresh", "download", "authenticatebyname", "authenticatewithquickconnect", "public", "playbackinfo"];
const JELLYFIN_ROOTS = ["users", "items", "shows", "persons", "genres", "movies", "mediasegments", "useritems", "userviews", "search"];

/**
 * What an answer [status] to [method] [path] on a [kind] server says about the sign-in. [path]
 * is relative to the server's address (no query). Pure; spec server-auth `classify`.
 */
export function classify(kind: ServerKind, method: string, path: string, status: number): AuthSignal {
  if (method.toUpperCase() !== "GET") return "ignore";
  const p = "/" + path.replace(/^\/+|\/+$/g, "");
  const segs = p.toLowerCase().split("/").filter((x) => !!x);
  let counted: boolean;
  let decisive: boolean;
  if (kind === "plex") {
    counted = (segs[0] === "library" || segs[0] === "hubs" || p === "/myplex/account") && !segs.some((x) => PLEX_IGNORED.indexOf(x) >= 0);
    decisive = p === "/library/sections" || p === "/myplex/account";
  } else {
    counted = JELLYFIN_ROOTS.indexOf(segs[0]) >= 0 && !segs.some((x) => JELLYFIN_IGNORED.indexOf(x) >= 0);
    decisive = (segs.length === 1 && segs[0] === "userviews") ||
      (segs.length === 2 && segs[0] === "users") ||
      (segs.length === 3 && segs[0] === "users" && segs[2] === "views");
  }
  if (!counted) return "ignore";
  if (status >= 200 && status <= 299) return "ok";
  if (status === 401) return decisive ? "decisive" : "unauthorized";
  return "ignore";
}

let signedOut: string[] = [];
const strikes: Record<string, number> = {};
const listeners: Array<(keys: readonly string[], back: boolean) => void> = [];

function set(next: string[], back: boolean): void {
  signedOut = next;
  setSignedOutKeys(next, back); // the listings leave them out (and hear the change)
  for (const l of listeners.slice()) l(signedOut, back);
}

/** The server [key] answered a counted call with [signal]. */
export function observe(key: string, signal: AuthSignal): void {
  if (signal === "ignore") return;
  if (signal === "ok") {
    delete strikes[key];
    if (isSignedOut(key)) set(signedOut.filter((k) => k !== key), true);
    return;
  }
  const n = (strikes[key] = (strikes[key] || 0) + 1);
  if ((signal === "decisive" || n >= STRIKES) && !isSignedOut(key)) set(signedOut.concat([key]), false);
}

/** Signed in to the server [key] again (a new token): signed in, no strikes. */
export function signedIn(key: string): void {
  delete strikes[key];
  if (isSignedOut(key)) set(signedOut.filter((k) => k !== key), true);
}

/** Servers no longer configured never stay "signed out". */
export function retainAuth(keys: readonly string[]): void {
  for (const k of Object.keys(strikes)) if (keys.indexOf(k) < 0) delete strikes[k];
  const next = signedOut.filter((k) => keys.indexOf(k) >= 0);
  if (next.length !== signedOut.length) set(next, true);
}

/** Is the server [key] ("kind:id") signed out? */
export function isSignedOut(key: string): boolean { return signedOut.indexOf(key) >= 0; }

/** Signed-out server keys. */
export function signedOutKeys(): readonly string[] { return signedOut; }

/** Kinds of the signed-out servers (one per kind on the web). */
export function signedOutKinds(): ServerKind[] { return signedOut.map(serverKind).filter((k, i, a) => a.indexOf(k) === i); }

/** Is a server of [kind] signed out? */
export function isKindSignedOut(kind: ServerKind): boolean { return signedOutKinds().indexOf(kind) >= 0; }

/** Told on every change; [back] = a server came back. Returns the unsubscribe. */
export function onSignedOutChange(fn: (keys: readonly string[], back: boolean) => void): () => void {
  listeners.push(fn);
  return () => { const i = listeners.indexOf(fn); if (i >= 0) listeners.splice(i, 1); };
}

/** Demo (`?demo&signedout=jellyfin`) / tests: mark [keys] signed out. */
export function forceSignedOut(keys: readonly string[]): void { set(keys.slice(), false); }

// ── which server a request went to ─────────────────────────────────────────────────────────

export interface AuthServer { key: string; kind: ServerKind; baseUrl: string; token: string }
interface Entry { key: string; kind: ServerKind; origin: string; prefix: string; token: string }
let entries: Entry[] = [];

/**
 * Every signed-in server; replaces the previous set. A server whose token changed (signed in
 * again) counts as signed in; one no longer listed is forgotten.
 */
export function setAuthServers(servers: readonly AuthServer[]): void {
  const next: Entry[] = [];
  for (const s of servers) {
    let u: URL;
    try { u = new URL(s.baseUrl); } catch { continue; }
    next.push({ key: s.key, kind: s.kind, origin: u.origin.toLowerCase(), prefix: u.pathname.replace(/\/+$/, ""), token: s.token });
  }
  for (const e of next) {
    const old = entries.filter((o) => o.key === e.key)[0];
    if (old && old.token !== e.token) signedIn(e.key);
  }
  entries = next;
  retainAuth(next.map((e) => e.key));
}

/** The configured server [url] goes to and the path relative to its address; null = none. */
export function matchServer(url: string): { key: string; kind: ServerKind; path: string } | null {
  let u: URL;
  try { u = new URL(url); } catch { return null; }
  const origin = u.origin.toLowerCase();
  for (const e of entries) {
    if (e.origin !== origin) continue;
    const path = u.pathname;
    if (e.prefix && !(path === e.prefix || path.indexOf(e.prefix + "/") === 0)) continue;
    return { key: e.key, kind: e.kind, path: path.slice(e.prefix.length) || "/" };
  }
  return null;
}

// every answer to a token-carrying request (http.ts) is looked at
onServerAnswer((url, method, status) => {
  if (!entries.length) return;
  const m = matchServer(url);
  if (m) observe(m.key, classify(m.kind, method, m.path, status));
});

/** Tests. */
export function resetAuth(): void {
  entries = [];
  for (const k of Object.keys(strikes)) delete strikes[k];
  if (signedOut.length) set([], true);
}

// ── wording (Android SignedOutText) ────────────────────────────────────────────────────────

/** Settings → Servers: the signed-out server's status pill. */
export const SIGNED_OUT_STATUS = "Signed out — sign in again";
/** Home's banner body. */
export const SIGNED_OUT_BODY = "Its titles are hidden until you do.";

/** Home's banner title for the signed-out servers [names]: "Media Room: sign in again". */
export function signedOutTitle(names: readonly string[]): string { return `${names.join(" and ")}: sign in again`; }

/** Player / Details Play on a signed-out server: "Media Room: sign in again in Settings → Servers." */
export function signedOutMessage(name: string): string { return `${name}: sign in again in Settings → Servers.`; }

/**
 * The signed-out servers among [configs] (kinds in [out]), named for Home's banner: the server's
 * name, else its kind ("Jellyfin"). Pure.
 */
export function signedOutServers(configs: readonly ServerConfig[], out: readonly ServerKind[]): Array<{ kind: ServerKind; name: string }> {
  return configs.filter((c) => out.indexOf(c.kind) >= 0).map((c) => ({ kind: c.kind, name: c.serverName || KIND_LABEL[c.kind] }));
}
