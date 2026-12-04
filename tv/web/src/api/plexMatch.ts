/**
 * Plex Fix Match (MatchService): `GET /library/metadata/{id}/matches?manual=1&title=&year=` →
 * candidates; `PUT …/match?guid=&name=&year=` applies one; `PUT …/refresh` re-downloads the
 * metadata; `PUT …/unmatch` clears it. An id search uses Plex's own form as the title
 * ("imdb-tt0111161", "tmdb-278", "tvdb-81189"). Only the server's owner may do this: plex.tv's
 * resources say `owned` for each server. Mirrors the Android :core PlexMatchService.
 */
import { json, qs, request, HttpError } from "../http";
import type { MediaItem } from "../model";
import { idRecord, plexGuidIds } from "../providerIds";
import type { PlexConfig } from "../store";
import type { Identity } from "./jellyfin";
import { MatchError, type MatchCandidate, type MatchQuery, type MatchService } from "./match";
import { parseMetadata, plexHeaders } from "./plex";

const PLEX_TV = "https://plex.tv";

/** `MediaContainer.SearchResult[]` → candidates (absolute poster URLs; legacy guids give ids). Pure. */
export function parsePlexMatches(o: unknown, cfg: Pick<PlexConfig, "baseUrl" | "token">): MatchCandidate[] {
  const mc = ((o as Record<string, unknown>)?.MediaContainer ?? {}) as Record<string, unknown>;
  const list = (mc.SearchResult ?? mc.Metadata ?? []) as Record<string, unknown>[];
  const out: MatchCandidate[] = [];
  const seen: Record<string, boolean> = {};
  for (const r of Array.isArray(list) ? list : []) {
    const guid = typeof r.guid === "string" ? r.guid : "";
    const name = String(r.name ?? r.title ?? "").trim();
    if (!guid || !name || seen[guid]) continue;
    seen[guid] = true;
    const year = Number(r.year);
    const thumb = typeof r.thumb === "string" ? r.thumb : "";
    out.push({
      key: guid,
      name,
      year: year > 0 ? year : undefined,
      overview: typeof r.summary === "string" && r.summary.trim() ? r.summary.trim() : undefined,
      poster: !thumb ? undefined : /^https?:\/\//i.test(thumb) ? thumb
        : `${cfg.baseUrl}/photo/:/transcode${qs({ width: 160, height: 240, minSize: 1, url: thumb, "X-Plex-Token": cfg.token })}`,
      providerIds: idRecord(plexGuidIds([guid])),
      source: guid.indexOf("plex://") === 0 ? "Plex" : guid.slice(0, guid.indexOf("://")).replace(/^com\.plexapp\.agents\./, ""),
      score: Number(r.score) >= 0 ? Number(r.score) : undefined,
      payload: guid,
    });
  }
  return out;
}

/** The title Plex's Fix Match searches with: ids in Plex's "imdb-tt…" form first, else the title. */
export function plexSearchTitle(q: MatchQuery): string {
  if (q.ids.imdb) return `imdb-${q.ids.imdb}`;
  if (q.ids.tmdb) return `tmdb-${q.ids.tmdb}`;
  if (q.ids.tvdb) return `tvdb-${q.ids.tvdb}`;
  return q.title;
}

/** plex.tv resources: is [machineId] owned by this account? null = not listed / unknown. Pure. */
export function plexOwned(list: unknown, machineId: string): boolean | null {
  if (!Array.isArray(list)) return null;
  for (const r of list as Record<string, unknown>[]) {
    if (String(r.clientIdentifier ?? "") === machineId) return r.owned === true || r.owned === 1 || r.owned === "1";
  }
  return null;
}

export class PlexMatchService implements MatchService {
  readonly kind = "plex" as const;
  constructor(readonly cfg: PlexConfig, private id: Identity) {}
  get serverId(): string { return this.cfg.machineId; }
  get serverName(): string { return this.cfg.serverName; }

  private url(path: string, params: Record<string, string | number | boolean | undefined> = {}): string {
    return `${this.cfg.baseUrl}${path}${qs(params)}`;
  }

  private async put(path: string, params: Record<string, string | number | boolean | undefined> = {}): Promise<void> {
    const res = await request(this.url(path, params), { method: "PUT", headers: plexHeaders(this.id, this.cfg.token) });
    if (!res.ok) throw new HttpError(res.status, `HTTP ${res.status}`);
  }

  /** The owner only: plex.tv lists the server as `owned` (a plex.tv that can't be asked: allowed — the server decides). */
  async canMatch(): Promise<boolean> {
    try {
      const list = await json(`${PLEX_TV}/api/v2/resources${qs({ includeHttps: 1 })}`, { headers: plexHeaders(this.id, this.cfg.accountToken || this.cfg.token), timeoutMs: 6000 });
      return plexOwned(list, this.cfg.machineId) !== false;
    } catch { return true; }
  }

  async search(item: MediaItem, q: MatchQuery): Promise<MatchCandidate[]> {
    const title = plexSearchTitle(q);
    if (!title) return [];
    const byId = title !== q.title;
    const o = await json(this.url(`/library/metadata/${item.id}/matches`, { manual: 1, title, year: byId ? undefined : q.year }), { headers: plexHeaders(this.id, this.cfg.token) });
    return parsePlexMatches(o, this.cfg);
  }

  async apply(item: MediaItem, c: MatchCandidate): Promise<void> {
    if (typeof c.payload !== "string" || !c.payload) throw new MatchError("unsupported");
    await this.put(`/library/metadata/${item.id}/match`, { guid: c.payload, name: c.name, year: c.year });
  }

  async refresh(item: MediaItem): Promise<void> { await this.put(`/library/metadata/${item.id}/refresh`, { force: 1 }); }

  async unmatch(item: MediaItem): Promise<void> { await this.put(`/library/metadata/${item.id}/unmatch`); }

  async currentIds(item: MediaItem): Promise<Record<string, string>> {
    const o = await json<Record<string, unknown>>(this.url(`/library/metadata/${item.id}`, { includeGuids: 1 }), { headers: plexHeaders(this.id, this.cfg.token) });
    const md = (((o.MediaContainer ?? {}) as Record<string, unknown>).Metadata ?? []) as Record<string, unknown>[];
    const now = md[0] ? parseMetadata(md[0], this.cfg) : null;
    return now ? now.providerIds : {};
  }
}
