/**
 * Plex: PIN sign-in at plex.tv/link, server discovery, Home rows and direct-play URLs.
 * READ-ONLY, like the Android app: only GET requests ever reach the user's Plex server
 * (no timeline / scrobble writes) — Plex keeps its own resume points.
 */
import { json, qs, request } from "../http";
import type { MediaItem, MediaType, Person } from "../model";
import type { PlexConfig } from "../store";
import type { Identity } from "./jellyfin";

const PLEX_TV = "https://plex.tv";
export const LINK_URL = "plex.tv/link";

export function plexHeaders(id: Identity, token?: string): Record<string, string> {
  const h: Record<string, string> = {
    Accept: "application/json",
    "X-Plex-Product": id.product,
    "X-Plex-Version": id.version,
    "X-Plex-Client-Identifier": id.deviceId,
    "X-Plex-Platform": "Web",
    "X-Plex-Device": id.deviceName,
    "X-Plex-Device-Name": id.deviceName,
  };
  if (token) h["X-Plex-Token"] = token;
  return h;
}

export interface Pin { id: number; code: string; expiresAt: number }

/** POST /api/v2/pins → a short 4-character code the user enters at plex.tv/link. */
export async function createPin(id: Identity): Promise<Pin> {
  const o = await json<Record<string, unknown>>(`${PLEX_TV}/api/v2/pins`, { method: "POST", headers: plexHeaders(id) });
  const expires = o.expiresAt ? Date.parse(String(o.expiresAt)) : Date.now() + 15 * 60_000;
  return { id: Number(o.id), code: String(o.code), expiresAt: isNaN(expires) ? Date.now() + 15 * 60_000 : expires };
}

/** GET /api/v2/pins/{id} → the account token once the user linked the code, else null. */
export async function pinToken(id: Identity, pinId: number): Promise<string | null> {
  const o = await json<Record<string, unknown>>(`${PLEX_TV}/api/v2/pins/${pinId}`, { headers: plexHeaders(id) });
  return o.authToken ? String(o.authToken) : null;
}

export interface PlexServerChoice { name: string; machineId: string; token: string; uris: string[] }

/** plex.tv resources → owned servers with their connection URIs (LAN first, relay last). Pure parse is tested. */
export function parseResources(list: unknown): PlexServerChoice[] {
  if (!Array.isArray(list)) return [];
  const out: PlexServerChoice[] = [];
  for (const r of list as Record<string, unknown>[]) {
    const provides = String(r.provides ?? "");
    if (!provides.split(",").includes("server")) continue;
    const conns = ((r.connections ?? []) as Record<string, unknown>[]).slice().sort((a, b) => rank(a) - rank(b));
    const uris = conns.map((c) => String(c.uri ?? "")).filter(Boolean);
    if (!uris.length) continue;
    out.push({ name: String(r.name ?? "Plex"), machineId: String(r.clientIdentifier ?? ""), token: String(r.accessToken ?? ""), uris });
  }
  return out;
}

function rank(c: Record<string, unknown>): number {
  if (c.relay) return 3;
  if (c.local) return 0;
  return 1;
}

export async function servers(id: Identity, accountToken: string): Promise<PlexServerChoice[]> {
  const list = await json(`${PLEX_TV}/api/v2/resources${qs({ includeHttps: 1, includeRelay: 1 })}`, { headers: plexHeaders(id, accountToken) });
  return parseResources(list);
}

/** The first URI that answers GET /identity with the server token. */
export async function reachableUri(id: Identity, choice: PlexServerChoice): Promise<string | null> {
  for (const uri of choice.uris) {
    try {
      const res = await request(`${uri}/identity`, { headers: plexHeaders(id, choice.token || undefined), timeoutMs: 4000 });
      if (res.ok) return uri.replace(/\/+$/, "");
    } catch { /* next */ }
  }
  return null;
}

export async function accountName(id: Identity, accountToken: string): Promise<string> {
  try {
    const o = await json<Record<string, unknown>>(`${PLEX_TV}/api/v2/user`, { headers: plexHeaders(id, accountToken) });
    return String(o.friendlyName || o.username || o.title || "Plex user");
  } catch { return "Plex user"; }
}

/** A signed-in Plex server (GET only). */
export class PlexApi {
  readonly kind = "plex" as const;
  constructor(readonly cfg: PlexConfig, private id: Identity) {}

  private get<T>(path: string, params: Record<string, string | number | boolean | undefined> = {}): Promise<T> {
    return json<T>(`${this.cfg.baseUrl}${path}${qs(params)}`, { headers: plexHeaders(this.id, this.cfg.token) });
  }

  private items(o: unknown): MediaItem[] {
    const mc = ((o as Record<string, unknown>)?.MediaContainer ?? {}) as Record<string, unknown>;
    const md = (mc.Metadata ?? []) as Record<string, unknown>[];
    return md.map((m) => parseMetadata(m, this.cfg)).filter((x): x is MediaItem => x !== null);
  }

  async onDeck(size = 24): Promise<MediaItem[]> {
    return this.items(await this.get("/library/onDeck", { includeGuids: 1, "X-Plex-Container-Start": 0, "X-Plex-Container-Size": size }));
  }

  async recentlyAdded(size = 30): Promise<MediaItem[]> {
    return this.items(await this.get("/library/recentlyAdded", { includeGuids: 1, "X-Plex-Container-Start": 0, "X-Plex-Container-Size": size }));
  }

  async item(ratingKey: string): Promise<MediaItem | null> {
    return this.items(await this.get(`/library/metadata/${ratingKey}`, { includeGuids: 1 }))[0] ?? null;
  }

  /** A show (or season): its first unwatched episode (else the first one). */
  async firstEpisode(show: MediaItem): Promise<MediaItem | null> {
    const eps = await this.episodes(show);
    return eps.find((e) => !e.played) ?? eps[0] ?? null;
  }

  /** Every episode of a show (Details' episodes row). */
  async episodes(show: MediaItem): Promise<MediaItem[]> {
    return this.items(await this.get(`/library/metadata/${show.id}/allLeaves`, { includeGuids: 1 }));
  }

  /** Direct play: the part file itself (token in the query: <video> can't send headers). */
  directUrl(item: MediaItem): string | null {
    if (!item.partKey) return null;
    return `${this.cfg.baseUrl}${item.partKey}${qs({ "X-Plex-Token": this.cfg.token })}`;
  }

  /** Fallback: Plex's HLS transcode (a GET; nothing is written to the library). */
  hlsUrl(item: MediaItem, session: string): string {
    return `${this.cfg.baseUrl}/video/:/transcode/universal/start.m3u8${qs({
      path: `/library/metadata/${item.id}`,
      protocol: "hls",
      directPlay: 0,
      directStream: 1,
      fastSeek: 1,
      mediaIndex: 0,
      partIndex: 0,
      session,
      "X-Plex-Client-Identifier": this.id.deviceId,
      "X-Plex-Product": this.id.product,
      "X-Plex-Platform": "Web",
      "X-Plex-Token": this.cfg.token,
    })}`;
  }
}

/** Plex Metadata → MediaItem. Pure: unit-tested. */
export function parseMetadata(m: Record<string, unknown>, cfg: Pick<PlexConfig, "baseUrl" | "token" | "machineId" | "serverName">): MediaItem | null {
  const id = m.ratingKey as string | undefined;
  if (!id) return null;
  const t = String(m.type ?? "");
  const type: MediaType = t === "movie" ? "movie" : t === "episode" ? "episode" : t === "show" ? "show" : t === "season" ? "season" : "other";
  if (type === "other") return null;
  const photo = (path: unknown, w: number, h: number) =>
    typeof path === "string" && path
      ? `${cfg.baseUrl}/photo/:/transcode${qs({ width: w, height: h, minSize: 1, upscale: 1, url: path, "X-Plex-Token": cfg.token })}`
      : undefined;
  const providers: Record<string, string> = {};
  for (const g of (m.Guid ?? []) as Record<string, unknown>[]) {
    const s = String(g.id ?? "");
    const mm = /^(imdb|tmdb|tvdb):\/\/(.+)$/.exec(s);
    if (mm) providers[mm[1]] = mm[2];
  }
  const media = ((m.Media ?? []) as Record<string, unknown>[])[0];
  const part = ((media?.Part ?? []) as Record<string, unknown>[])[0];
  const genres = ((m.Genre ?? []) as Record<string, unknown>[]).map((g) => String(g.tag ?? "")).filter(Boolean);
  const isEp = type === "episode";
  const isSeason = type === "season";
  return {
    key: `plex:${cfg.machineId}:${id}`,
    kind: "plex",
    serverId: cfg.machineId,
    serverName: cfg.serverName,
    id,
    type: isSeason ? "show" : type,
    title: String((isSeason ? m.parentTitle : m.title) ?? ""),
    seriesTitle: isEp ? (m.grandparentTitle as string | undefined) : undefined,
    seriesId: isEp ? (m.grandparentRatingKey as string | undefined) : undefined,
    season: isEp ? (m.parentIndex as number | undefined) : undefined,
    episode: isEp ? (m.index as number | undefined) : undefined,
    year: (m.year as number | undefined) ?? undefined,
    overview: (m.summary as string | undefined) || undefined,
    rating: (m.contentRating as string | undefined) ?? undefined,
    genres: genres.length ? genres : undefined,
    durationMs: (m.duration as number | undefined) ?? undefined,
    positionMs: (m.viewOffset as number | undefined) ?? undefined,
    lastPlayedAt: m.lastViewedAt ? Number(m.lastViewedAt) * 1000 : undefined,
    addedAt: m.addedAt ? Number(m.addedAt) * 1000 : undefined,
    played: Number(m.viewCount ?? 0) > 0 && !m.viewOffset,
    poster: photo(isEp ? m.grandparentThumb ?? m.thumb : m.thumb, 280, 420),
    thumb: photo(m.thumb, 480, 270),
    backdrop: photo(m.art ?? (isEp ? m.grandparentArt : undefined), 1920, 1080),
    providerIds: providers,
    partKey: (part?.key as string | undefined) ?? undefined,
    media: media ? {
      resolution: media.videoResolution ? (/^4k$/i.test(String(media.videoResolution)) ? "4K" : /^\d+$/.test(String(media.videoResolution)) ? `${media.videoResolution}p` : String(media.videoResolution).toUpperCase()) : undefined,
      audio: Number(media.audioChannels) >= 8 ? "7.1" : Number(media.audioChannels) >= 6 ? "5.1" : Number(media.audioChannels) === 2 ? "Stereo" : undefined,
      container: (media.container as string | undefined) || undefined,
      sizeBytes: Number(part?.size ?? 0) || undefined,
    } : undefined,
    people: plexPeople(m, cfg),
  };
}

/** Role (cast) + Director tags of a metadata detail answer. */
function plexPeople(m: Record<string, unknown>, cfg: Pick<PlexConfig, "baseUrl" | "token">): Person[] | undefined {
  const roles = (m.Role ?? []) as Record<string, unknown>[];
  const dirs = (m.Director ?? []) as Record<string, unknown>[];
  if (!roles.length && !dirs.length) return undefined;
  const photo = (t: unknown) => (typeof t !== "string" || !t ? undefined : /^https?:/.test(t) ? t : `${cfg.baseUrl}${t}${t.indexOf("?") >= 0 ? "&" : "?"}X-Plex-Token=${cfg.token}`);
  return roles.slice(0, 15).map((r) => ({ name: String(r.tag ?? ""), role: (r.role as string | undefined) || undefined, photo: photo(r.thumb) }))
    .concat(dirs.slice(0, 1).map((d) => ({ name: String(d.tag ?? ""), role: "Director", photo: photo(d.thumb) })))
    .filter((p) => p.name);
}
