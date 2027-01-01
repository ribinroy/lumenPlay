/**
 * The queue kept over a reload: what is written down and how it is read back. Pure. Only names, ids
 * and paths are kept, never an address or a sign-in: pictures and streams are built again from the
 * server's sign-in of the day. Each server is kept with its user, so nobody else gets the queue.
 */
import type { ServerKind } from "../model";
import type { MusicRef, Track } from "./model";
import { EMPTY, type Feed, type Queue, type QueueEntry, type Repeat, type SongOrder } from "./queue";

const VERSION = 1;
export const MAX_SAVED = 500;
/** Of those, how many already played ones are kept at most. */
const MAX_BEHIND = 100;
/** A server and who is signed in there. */
export interface Owner { kind: ServerKind; serverId: string; user: string }

const KINDS: ServerKind[] = ["plex", "jellyfin", "emby"];
const str = (v: unknown, max = 1000): string => (typeof v === "string" ? v.slice(0, max) : "");
const whole = (v: unknown): number => (typeof v === "number" && isFinite(v) && v >= 0 ? Math.floor(v) : 0);
type Row = unknown[];
const ORDERS: SongOrder[] = ["title", "artist", "album", "added"];

/** [q] as text ([stamp] names this version of it); "" = nothing worth keeping. [limit]: at most so many songs, around the playing one. */
export function write(q: Queue, positionMs: number, stamp: string, owners: Owner[], limit = MAX_SAVED): string {
  const from = Math.max(0, Math.min(q.at - Math.min(MAX_BEHIND, Math.floor(limit / 5)), q.entries.length - limit));
  const entries = q.entries.slice(from, from + limit);
  if (!entries.length || q.at < 0) return "";
  const servers: Owner[] = [];
  const ref = (r: MusicRef | undefined): Row | 0 => {
    const o = r && owners.filter((x) => x.kind === r.kind && x.serverId === r.serverId)[0];
    if (!r || !o) return 0;
    if (servers.indexOf(o) < 0) servers.push(o);
    return [servers.indexOf(o), r.id];
  };
  const rows = entries.map((e): Row => {
    const t = e.track;
    return [t.refs.map(ref).filter(Boolean), t.title, t.artist, t.album, Math.round(t.durationMs), ref(t.albumRef), ref(t.artistRef), t.media || 0, t.pic ? [t.pic.from, t.pic.path] : 0, t.disc || 0, t.index || 0, e.fed === undefined ? null : e.fed];
  });
  const begun = q.from === "favorites" ? q.from : ref(q.from);
  const ids = entries.map((e) => e.id);
  return JSON.stringify({
    v: VERSION, stamp, servers, at: q.at - from, ms: Math.round(positionMs), shuffle: q.shuffle ? 1 : 0, repeat: q.repeat, from: begun,
    feed: q.feed ? [q.feed.mix ? 1 : 0, ref(q.feed.shelf), q.feed.order, q.feed.next, q.feed.stale ? 1 : 0] : 0,
    order: q.shuffle ? q.order.map((id) => ids.indexOf(id)).filter((i) => i >= 0) : 0, songs: rows,
  });
}

/** Which song, and where in it: written often, so apart from the queue; [stamp] = the queue it belongs to. */
export const writePlace = (stamp: string, at: number, ms: number): string => JSON.stringify([stamp, at, Math.round(ms)]);

export interface Restored { queue: Queue; positionMs: number; stamp: string; /** Some songs were left out. */ dropped: boolean }
/**
 * Read both back for [owners], the servers signed in and shown now; songs of any other are left out.
 * [art] builds a picture's address. Null = nothing (left), or not readable.
 */
export function read(text: string | null, place: string | null, owners: Owner[], art: (t: Track) => string | undefined, nextId: () => number): Restored | null {
  try {
    const o = JSON.parse(text || "null") as Record<string, unknown> | null;
    if (!o || o.v !== VERSION || !Array.isArray(o.songs) || !Array.isArray(o.servers)) return null;
    const servers = (o.servers as Owner[]).map((s) => (s && KINDS.indexOf(s.kind) >= 0 ? owners.filter((x) => x.kind === s.kind && x.serverId === s.serverId && x.user === s.user)[0] : undefined));
    const ref = (r: unknown): MusicRef | undefined => {
      const s = Array.isArray(r) ? servers[r[0] as number] : undefined, id = s && str((r as Row)[1], 200);
      return s && id ? { kind: s.kind, serverId: s.serverId, id } : undefined;
    };
    const stamp = str(o.stamp, 60);
    let at = whole(o.at), ms = whole(o.ms);
    const p = place ? JSON.parse(place) as Row : null;
    if (Array.isArray(p) && p[0] === stamp) { at = whole(p[1]); ms = whole(p[2]); }
    const made = (o.songs as Row[]).slice(0, MAX_SAVED).map((r): QueueEntry | null => {
      if (!Array.isArray(r) || !Array.isArray(r[0])) return null;
      const refs = (r[0] as Row).map(ref).filter((x): x is MusicRef => !!x);
      if (!refs.length || !str(r[1])) return null;
      const pic = Array.isArray(r[8]) ? { from: str(r[8][0], 200), path: str(r[8][1]) } : undefined;
      const t: Track = { type: "track", refs, title: str(r[1]), artist: str(r[2]), album: str(r[3]), durationMs: whole(r[4]), albumRef: ref(r[5]), artistRef: ref(r[6]), media: str(r[7]) || undefined, pic, disc: whole(r[9]) || undefined, index: whole(r[10]) || undefined };
      t.art = art(t);
      return typeof r[11] === "number" ? { id: nextId(), track: t, fed: r[11] } : { id: nextId(), track: t };
    });
    const entries = made.filter((e): e is QueueEntry => !!e);
    if (!entries.length) return null;
    const same = made[at];
    // its song is gone: the next one that is left, from its start
    const now = same || made.slice(at + 1).filter(Boolean)[0] || entries[0];
    const order: number[] = [];
    if (o.shuffle && Array.isArray(o.order)) for (const i of o.order as number[]) { const e = made[i]; if (e && order.indexOf(e.id) < 0) order.push(e.id); }
    for (const e of entries) if (order.indexOf(e.id) < 0) order.push(e.id);
    const repeat: Repeat = o.repeat === "all" || o.repeat === "one" ? o.repeat : "off";
    const f = Array.isArray(o.feed) ? o.feed as Row : null;
    const feed: Feed | undefined = f ? { mix: !!f[0], shelf: ref(f[1]), order: ORDERS.filter((x) => x === f[2])[0] || "title", next: typeof f[3] === "number" && f[3] >= 0 ? whole(f[3]) : -1, stale: !!f[4] || undefined } : undefined;
    return {
      queue: { ...EMPTY, entries, at: entries.indexOf(now), shuffle: !!o.shuffle, repeat, order, from: o.from === "favorites" ? o.from : ref(o.from), feed: feed && (feed.mix || feed.shelf || feed.next < 0) ? feed : undefined }, stamp, dropped: entries.length < made.length,
      positionMs: same && (!same.track.durationMs || ms < same.track.durationMs - 1000) ? ms : 0,
    };
  } catch { return null; }
}
