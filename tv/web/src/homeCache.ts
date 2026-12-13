/**
 * Home's last rows in localStorage, for an instant start (Android data/HomeCache): the rows show
 * at once, then refresh in place. Tagged with the servers they came from, so another sign-in
 * never shows someone else's rows. Size-capped: a big Home keeps fewer titles per row, and one
 * still too big isn't stored. Titles and artwork paths only: a snapshot that would hold a
 * server token isn't written. Any read problem (old format, corrupt JSON) just means "no cache".
 */
import type { Row } from "./library";

const KEY = "lp.homeCache";
const FORMAT = 1;
/** The most the snapshot may take (characters of JSON; localStorage is ~5 MB per origin). */
export const MAX_CHARS = 400 * 1024;
/** Titles kept per row when the whole Home doesn't fit in [MAX_CHARS]. */
const TRIMMED_ITEMS = 16;

interface Stored { v: number; tag: string; rows: Row[] }

/**
 * A title on two servers lists itself first in its own `versions` (titleIdentity.ts asTitle), a
 * cycle JSON can't hold: stored as this marker, and turned back into the title itself on read.
 */
const SELF = "$self";
function encodeSelf(this: unknown, key: string, value: unknown): unknown {
  return key === "versions" && Array.isArray(value) ? value.map((v) => (v === this ? SELF : v)) : value;
}
function restoreSelf(rows: Row[]): Row[] {
  for (const r of rows) for (const it of r.items) {
    const vs = it && (it as { versions?: unknown[] }).versions;
    if (Array.isArray(vs)) for (let i = 0; i < vs.length; i++) if (vs[i] === SELF) vs[i] = it;
  }
  return rows;
}

function kv(): Storage | null {
  try { return typeof localStorage !== "undefined" ? localStorage : null; } catch { return null; }
}

/** The rows last stored for [tag] (null = none, another tag, or unreadable). */
export function readHomeCache(tag: string, store: Storage | null = kv()): Row[] | null {
  if (!store) return null;
  try {
    const raw = store.getItem(KEY);
    if (!raw) return null;
    const o = JSON.parse(raw) as Stored;
    if (!o || o.v !== FORMAT || o.tag !== tag || !Array.isArray(o.rows)) return null;
    return restoreSelf(o.rows.filter((r) => r && typeof r.id === "string" && Array.isArray(r.items)));
  } catch { return null; }
}

/**
 * Store [rows] for [tag]; false when it wasn't (too big, holds one of [secrets], no storage).
 * A row's titles past [TRIMMED_ITEMS] are dropped when the whole doesn't fit.
 */
export function writeHomeCache(tag: string, rows: Row[], secrets: string[] = [], store: Storage | null = kv(), max = MAX_CHARS): boolean {
  if (!store) return false;
  // never throws: Home's load goes on after this (its last rows, the empty hint, focus)
  let json: string;
  try {
    json = JSON.stringify({ v: FORMAT, tag, rows } as Stored, encodeSelf);
    if (json.length > max) {
      const trimmed = rows.map((r) => (r.items.length > TRIMMED_ITEMS ? { ...r, items: r.items.slice(0, TRIMMED_ITEMS) } : r));
      json = JSON.stringify({ v: FORMAT, tag, rows: trimmed } as Stored, encodeSelf);
    }
  } catch { clearHomeCache(store); return false; }
  if (json.length > max || secrets.some((s) => !!s && json.indexOf(s) >= 0)) { clearHomeCache(store); return false; }
  try { store.setItem(KEY, json); return true; } catch { clearHomeCache(store); return false; } // quota
}

export function clearHomeCache(store: Storage | null = kv()): void {
  try { if (store) store.removeItem(KEY); } catch { /* none */ }
}
