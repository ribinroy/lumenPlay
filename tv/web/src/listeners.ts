/** Add [fn] to a module's [list] of listeners. Returns the unsubscribe. */
export function subscribe<T>(list: T[], fn: T): () => void {
  list.push(fn);
  return () => { const i = list.indexOf(fn); if (i >= 0) list.splice(i, 1); };
}
