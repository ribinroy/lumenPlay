/**
 * "The servers' library changed" (Identify / Refresh metadata / Unmatch): process-wide caches
 * (Movies / Shows pagers, Search results) register a clear here, so the next look at them asks
 * the servers again and the copies of a re-matched title merge (or split). No DOM, no imports.
 */
const listeners: Array<() => void> = [];

/** Run [fn] whenever the library changes (module-level caches; never removed). */
export function onLibraryChanged(fn: () => void): void { listeners.push(fn); }

/** Drop every registered cache. */
export function libraryChanged(): void {
  for (const fn of listeners) { try { fn(); } catch { /* a cache that can't clear stays stale */ } }
}
