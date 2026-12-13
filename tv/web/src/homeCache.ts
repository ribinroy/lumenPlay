/**
 * Home's last rows in localStorage, for an instant start (Android data/HomeCache): the rows show
 * at once, then refresh in place. Tagged with the servers they came from, so another sign-in
 * never shows someone else's rows. Size-capped: a big Home keeps fewer titles per row, and one
 * still too big isn't stored. Titles and artwork URLs without their tokens: Plex / Jellyfin /
 * Emby artwork URLs carry the server token in the query (`X-Plex-Token`, `ApiKey`, `api_key`), which is
 * stored as a placeholder and filled in on read with the server's current token ([readHomeCache]
 * `tokens`); a snapshot that would still hold a token isn't written. Any read problem (old
 * format, corrupt JSON) just means "no cache".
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
  if (typeof value === "string") return stripTokens(value);
  return key === "versions" && Array.isArray(value) ? value.map((v) => (v === this ? SELF : v)) : value;
}

/** Where a URL's token was: put back on read ([fillTokens]). */
const TOKEN_MARK = "lp-token";
const TOKEN_PARAM = /([?&](?:X-Plex-Token|api_key|ApiKey)=)[^&#]*/gi;

/** [s] with the value of every `X-Plex-Token` / `api_key` / `ApiKey` query parameter replaced by [TOKEN_MARK]. Pure. */
export function stripTokens(s: string): string {
  return s.indexOf("=") < 0 ? s : s.replace(TOKEN_PARAM, `$1${TOKEN_MARK}`);
}

/**
 * Put the tokens back: every string under a title gets the token of that title's server
 * (`kind:serverId` in [tokens]); a server with none keeps an empty token (the image just won't
 * load until Home refreshes). Walks nested objects (versions, people…), each under its own
 * nearest title's server.
 */
function fillTokens(value: unknown, tokens: Record<string, string>, token: string, seen: unknown[]): unknown {
  if (typeof value === "string") {
    return value.indexOf(TOKEN_MARK) < 0 ? value : value.replace(TOKEN_PARAM, (m, p: string) => (m === p + TOKEN_MARK ? p + encodeURIComponent(token) : m));
  }
  if (!value || typeof value !== "object" || seen.indexOf(value) >= 0) return value;
  seen.push(value);
  const o = value as Record<string, unknown>;
  const own = typeof o.kind === "string" && typeof o.serverId === "string" ? tokens[`${o.kind}:${o.serverId}`] ?? "" : token;
  if (Array.isArray(value)) { for (let i = 0; i < value.length; i++) value[i] = fillTokens(value[i], tokens, own, seen); return value; }
  for (const k of Object.keys(o)) o[k] = fillTokens(o[k], tokens, own, seen);
  return value;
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

/**
 * The rows last stored for [tag] (null = none, another tag, or unreadable), their artwork URLs
 * carrying [tokens] again (server key "kind:id" → that server's current token).
 */
export function readHomeCache(tag: string, store: Storage | null = kv(), tokens: Record<string, string> = {}): Row[] | null {
  if (!store) return null;
  try {
    const raw = store.getItem(KEY);
    if (!raw) return null;
    const o = JSON.parse(raw) as Stored;
    if (!o || o.v !== FORMAT || o.tag !== tag || !Array.isArray(o.rows)) return null;
    const rows = o.rows.filter((r) => r && typeof r.id === "string" && Array.isArray(r.items));
    fillTokens(rows, tokens, "", []);
    return restoreSelf(rows);
  } catch { return null; }
}

/**
 * Store [rows] for [tag], tokens stripped from URLs ([stripTokens]); false when it wasn't (too
 * big, still holds one of [secrets] — the backstop for a token anywhere else —, no storage).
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
