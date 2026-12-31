/**
 * Servers found unreachable (Android core ServerHealth): while one is, it counts as not connected:
 * its titles leave every listing (Home, grids, Favorites, search, versions), the server marks
 * count only the others, and its header avatar dims. Only a network failure counts (an HTTP error
 * means it is up): failing to connect at all (refused, unknown host …) at once, a timeout or a
 * broken read on the second in a row (a NAS spinning up isn't offline); any answer clears the
 * count, and a success brings it back (spec/cases/server-offline.json `strikes`). Signals: Home's
 * libraries call, Settings → Servers' check and a probe every 30 s while one is offline.
 * Settings → Servers still lists it. Keyed by server ([serverKey], "kind:id", Android Server.key);
 * one server per kind on the web, so the listings filter by kind ([offlineKinds]).
 */
import { HttpError, NetworkError } from "./http";
import { REQUEST_SERVER, serverKind, type MediaItem, type ServerKind } from "./model";
import { serversChanged } from "./libraryEvents";

/** Slow network failures in a row that make a server offline (Android ServerHealth.STRIKES). */
export const STRIKES = 2;
/** Settings → Servers' check, the probe and its period, one Home call (ms; Android ServerHealth). */
export const CHECK_TIMEOUT_MS = 8_000;
export const PROBE_TIMEOUT_MS = 10_000;
export const PROBE_EVERY_MS = 30_000;
export const HOME_CALL_TIMEOUT_MS = 20_000;

let offline: string[] = [];
/** Servers signed out (serverAuth.ts): they leave the listings like offline ones. */
let signedOut: string[] = [];
/** Kinds left out of every listing: offline OR signed out (one server per kind on the web). */
let kinds: ServerKind[] = [];
/** Kinds found unreachable (network only: the header's crossed avatar). */
let netKinds: ServerKind[] = [];
const strikes: Record<string, number> = {};
const listeners: Array<(now: readonly ServerKind[], back: boolean) => void> = [];

/**
 * Whether [e] (a failed request) means the server can't be reached: our timeout or a network
 * error tagged by http.ts. Any other error (an HTTP status, a parser bug's TypeError) is not.
 */
export function unreachable(e: unknown): boolean {
  if (e instanceof HttpError) return e.status === 0; // 0 = our timeout; any status = it answered
  return e instanceof NetworkError;
}

/** Whether [e] can't be a slow server: fetch failed to connect at all (refused, unknown host …). */
export function definite(e: unknown): boolean {
  return e instanceof NetworkError && e.stage === "connect";
}

/**
 * The kinds every listing leaves out: offline servers and signed-out ones alike (spec
 * server-auth `unavailable`; Android ServerHealth.unavailable).
 */
export function offlineKinds(): readonly ServerKind[] { return kinds; }

/** Is a server of [kind] left out of the listings — offline or signed out (one per kind on the web)? */
export function isOffline(kind: ServerKind): boolean { return kinds.indexOf(kind) >= 0; }

/** Is a server of [kind] unreachable (network only, not signed out): the header's crossed avatar. */
export function isUnreachable(kind: ServerKind): boolean { return netKinds.indexOf(kind) >= 0; }

/** Is the server [key] ("kind:id") offline? */
export function isServerOffline(key: string): boolean { return offline.indexOf(key) >= 0; }

const uniqueKinds = (keys: string[]): ServerKind[] => keys.map(serverKind).filter((k, i, a) => a.indexOf(k) === i);

function set(next: string[], back: boolean): void {
  offline = next;
  netKinds = uniqueKinds(next);
  kinds = uniqueKinds(next.concat(signedOut));
  serversChanged(); // results cached from the old set (Search, Movies / Shows) aren't reused
  for (const l of listeners.slice()) l(kinds, back);
}

/** A request to the server [key] succeeded: it is online. */
export function reachable(key: string): void {
  delete strikes[key];
  if (isServerOffline(key)) set(offline.filter((k) => k !== key), true);
}

/** A request to the server [key] failed with [e]: offline only when it couldn't be reached (see above). */
export function failed(key: string, e: unknown): void {
  if (!unreachable(e)) { delete strikes[key]; return; } // it answered
  const n = (strikes[key] = (strikes[key] || 0) + 1);
  if (!isServerOffline(key) && (definite(e) || n >= STRIKES)) set(offline.concat([key]), false);
}

/** Only the signed-in servers ([keys]) stay tracked (signed out = no longer "offline"). */
export function retain(keys: readonly string[]): void {
  for (const k of Object.keys(strikes)) if (keys.indexOf(k) < 0) delete strikes[k];
  const next = offline.filter((k) => keys.indexOf(k) >= 0);
  if (next.length !== offline.length) set(next, false);
}

/**
 * The signed-out servers (serverAuth.ts tells): they leave the listings too; [back] = one came
 * back. Listeners hear it like an offline change (Home reloads, the marks recount).
 */
export function setSignedOutKeys(next: readonly string[], back: boolean): void {
  signedOut = next.slice();
  set(offline, back);
}

/** Tests. */
export function resetOffline(): void { offline = []; signedOut = []; kinds = []; netKinds = []; for (const k of Object.keys(strikes)) delete strikes[k]; }

/** Told on every change; [back] = a server came back. Returns the unsubscribe. */
export function onOfflineChange(fn: (now: readonly ServerKind[], back: boolean) => void): () => void {
  listeners.push(fn);
  return () => { const i = listeners.indexOf(fn); if (i >= 0) listeners.splice(i, 1); };
}

// ── pure filters (unit-tested; Android ServerHealth.onlineTitle / onlineVersions) ─────────────

/** [item] without its copies on [off]; null when every copy is there (the title leaves). */
export function onlineItem(item: MediaItem, off: readonly ServerKind[]): MediaItem | null {
  if (!off.length || item.serverId === REQUEST_SERVER) return item; // (not on any of the servers)
  const all = item.versions && item.versions.length ? item.versions : [item];
  const left = all.filter((v) => off.indexOf(v.kind) < 0);
  if (!left.length) return null;
  if (left.length === all.length) return item;
  const first = off.indexOf(item.kind) < 0 ? item : left[0];
  const versions = left.length > 1 ? left : undefined;
  return { ...first, versions, alsoOn: versions ? versions.filter((v) => v.kind !== first.kind).map((v) => v.kind) : undefined };
}

/** [items] without the offline servers' copies (the same list when nothing is offline). */
export function onlineItems(items: MediaItem[], off: readonly ServerKind[]): MediaItem[] {
  if (!off.length) return items;
  const out: MediaItem[] = [];
  let changed = false;
  for (const it of items) { const o = onlineItem(it, off); if (o !== it) changed = true; if (o) out.push(o); }
  return changed ? out : items;
}
