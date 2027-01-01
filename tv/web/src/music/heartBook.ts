/**
 * What is a favorite on which server, as far as the servers have said: every answer that carries a
 * song, album or artist notes it here, so a heart looks the same wherever that thing is shown.
 * A change made here wins over answers that were already on their way. No DOM, no requests.
 */
import { refKey, type MusicRef } from "./model";

let now = 0;
/** What to show. */
let shown: Record<string, boolean> = Object.create(null);
/** What the server last said or accepted: a refused change goes back to this. */
let agreed: Record<string, boolean> = Object.create(null);
/** When the last change of a thing ended; Infinity while one is under way. */
let changed: Record<string, number> = Object.create(null);
/** Each thing's writes one after the other; the newest one's number. */
const line: Record<string, Promise<unknown>> = Object.create(null);
const newest: Record<string, number> = Object.create(null);
let listeners: Array<() => void> = [];
let telling = false;
/** When everything was last forgotten: what was asked or changed before says nothing any more. */
let since0 = 0;

/** Every heart is drawn again: a copy on another server was found (twins.ts). */
export function redraw(): void { tell(); }
function tell(): void {
  if (telling) return;
  telling = true;
  void Promise.resolve().then(() => { telling = false; for (const f of listeners.slice()) f(); });
}
export function onHearts(fn: () => void): () => void { listeners.push(fn); return () => { listeners = listeners.filter((x) => x !== fn); }; }

/** The moment a request starts; its answer is noted with it ([saw]). */
export const readStarts = (): number => ++now;
/** A server's answer to a request begun at [since]: [ref] is ([on]) or isn't a favorite. */
export function saw(ref: MusicRef, on: boolean, since: number): void {
  const k = refKey(ref);
  if (since <= since0 || changed[k] > since) return;
  agreed[k] = on;
  if (shown[k] === on) return;
  shown[k] = on;
  tell();
}
export const hearted = (ref: MusicRef): boolean => shown[refKey(ref)] === true;

/** Show [on] at once and [write] it; resolves false when that failed (and it is shown as it was). */
export function change(ref: MusicRef, on: boolean, write: () => Promise<void>): Promise<boolean> {
  const k = refKey(ref), mine = newest[k] = (newest[k] || 0) + 1, life = since0;
  shown[k] = on;
  changed[k] = Infinity;
  tell();
  const run = (line[k] || Promise.resolve()).then(write).then(() => { if (life === since0) agreed[k] = on; return true; }, () => false).then((ok) => {
    if (newest[k] !== mine || life !== since0) return ok;
    changed[k] = ++now;
    if (!ok && shown[k] !== !!agreed[k]) { shown[k] = !!agreed[k]; tell(); }
    return ok;
  });
  line[k] = run;
  return run;
}

/** Another user, other servers: nothing is known. */
export function forgetHearts(): void { since0 = ++now; shown = Object.create(null); agreed = Object.create(null); changed = Object.create(null); tell(); }
