/**
 * Servers found unreachable (Android core ServerHealth): while one is, it counts as not connected:
 * its titles leave every listing (Home, grids, Favorites, search, versions), the server marks
 * count only the others, and its header avatar dims. Only a network error or a timeout makes a
 * server offline (an HTTP error means it is up); the next success brings it back. Signals: Home's
 * libraries call, Settings → Servers' check and a probe every 30 s while one is offline.
 * Settings → Servers still lists it. One server per kind on the web, so keyed by kind.
 */
import { HttpError } from "./http";
import type { MediaItem, ServerKind } from "./model";

let offline: ServerKind[] = [];
const listeners: Array<(now: readonly ServerKind[], back: boolean) => void> = [];

/** Whether [e] (a failed request) means the server can't be reached: network error or timeout. */
export function unreachable(e: unknown): boolean {
  if (e instanceof HttpError) return e.status === 0; // 0 = our timeout; any status = it answered
  if (e instanceof TypeError) return true;           // fetch: "Failed to fetch" / network error
  const name = e && typeof e === "object" ? String((e as { name?: unknown }).name) : "";
  return name === "AbortError" || name === "TimeoutError" || name === "NetworkError";
}

export function offlineKinds(): readonly ServerKind[] { return offline; }

export function isOffline(kind: ServerKind): boolean { return offline.indexOf(kind) >= 0; }

function set(next: ServerKind[], back: boolean): void {
  offline = next;
  for (const l of listeners.slice()) l(offline, back);
}

/** A request to [kind] succeeded: it is online. */
export function reachable(kind: ServerKind): void {
  if (isOffline(kind)) set(offline.filter((k) => k !== kind), true);
}

/** A request to [kind] failed with [e]: offline only when it couldn't be reached. */
export function failed(kind: ServerKind, e: unknown): void {
  if (!isOffline(kind) && unreachable(e)) set(offline.concat([kind]), false);
}

/** Only the signed-in kinds stay tracked (signed out = no longer "offline"). */
export function retain(kinds: readonly ServerKind[]): void {
  const next = offline.filter((k) => kinds.indexOf(k) >= 0);
  if (next.length !== offline.length) set(next, false);
}

/** Tests. */
export function resetOffline(): void { offline = []; }

/** Told on every change; [back] = a server came back. Returns the unsubscribe. */
export function onOfflineChange(fn: (now: readonly ServerKind[], back: boolean) => void): () => void {
  listeners.push(fn);
  return () => { const i = listeners.indexOf(fn); if (i >= 0) listeners.splice(i, 1); };
}

// ── pure filters (unit-tested; Android ServerHealth.onlineTitle / onlineVersions) ─────────────

/** [item] without its copies on [off]; null when every copy is there (the title leaves). */
export function onlineItem(item: MediaItem, off: readonly ServerKind[]): MediaItem | null {
  if (!off.length) return item;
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
