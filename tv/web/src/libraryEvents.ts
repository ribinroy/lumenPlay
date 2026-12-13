/**
 * "The servers' library changed" (Identify / Refresh metadata / Unmatch): process-wide caches
 * (Movies / Shows pagers, Search results) register a clear here, so the next look at them asks
 * the servers again and the copies of a re-matched title merge (or split). Also "the servers
 * changed" ([serversChanged]). No DOM, no imports.
 */
const listeners: Array<() => void> = [];

/** Run [fn] whenever the library changes (module-level caches; never removed). */
export function onLibraryChanged(fn: () => void): void { listeners.push(fn); }

/** Drop every registered cache. */
export function libraryChanged(): void {
  for (const fn of listeners) { try { fn(); } catch { /* a cache that can't clear stays stale */ } }
}

// ── the signed-in servers changed ────────────────────────────────────────────────────────

/**
 * "Which servers answer for this app" changed: a sign-in / sign-out / server switch (Store save /
 * remove), a server shown / hidden (Settings → Servers "Show in LumenPlay"), or one going offline /
 * coming back (serverOffline.ts, via App). Results cached per query or per screen came from the
 * old set: module-level caches clear on [onServersChanged] or compare [serversEpoch].
 */
let epoch = 0;
const serverListeners: Array<() => void> = [];

/** A number that changes whenever the servers do ([serversChanged]). */
export function serversEpoch(): number { return epoch; }

/** Run [fn] whenever the servers change (module-level caches; never removed). */
export function onServersChanged(fn: () => void): void { serverListeners.push(fn); }

/** The servers changed: a new [serversEpoch], every registered cache cleared. */
export function serversChanged(): void {
  epoch++;
  for (const fn of serverListeners) { try { fn(); } catch { /* a cache that can't clear stays stale */ } }
}
