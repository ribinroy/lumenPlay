/**
 * Fix Match on a Plex Media Server (what Plex Web's "Fix Match…" / "Refresh Metadata" /
 * "Unmatch" send) — Android :core PlexMatchService + PlexMatchParser:
 * - candidates `GET /library/metadata/{id}/matches?manual=1&title=&year=` — an id search passes
 *   Plex's own id syntax as the title ("imdb-tt0111161", "tmdb-603", "tvdb-81189");
 * - apply `PUT /library/metadata/{id}/match?guid=&name=&year=`;
 * - refresh `PUT /library/metadata/{id}/refresh`; unmatch `PUT /library/metadata/{id}/unmatch`.
 * Only the server's owner / admin token may do this: [canEdit] probes `GET /:/prefs` (server
 * settings), which Plex answers for admins only. The token travels in a header.
 */
import { HttpError, json, qs, request } from "../http";
import type { MediaItem } from "../model";
import { idRecord, plexGuidIds, type ProviderIds } from "../providerIds";
import type { PlexConfig } from "../store";
import type { Identity } from "./jellyfin";
import { absoluteUrl, byId, type MatchCandidate, type MatchQuery, type MatchService } from "./match";
import { plexHeaders } from "./plex";

/**
 * `MediaContainer.SearchResult[]` → candidates (PlexMatchParser): each carries a `guid` (what
 * `/match` takes back), name, year and — on current servers — a summary and an absolute poster
 * URL. Plex's own agent answers with `plex://` guids (no ids); legacy agents' guids
 * (`com.plexapp.agents.imdb://tt…`) carry one. Results without guid or name are dropped. Pure.
 */
export function parsePlexMatches(o: unknown, server: string): MatchCandidate[] {
  const mc = (o as Record<string, unknown> | null)?.MediaContainer as Record<string, unknown> | undefined;
  const list = mc && Array.isArray(mc.SearchResult) ? (mc.SearchResult as Record<string, unknown>[]) : [];
  const out: MatchCandidate[] = [];
  for (const r of list) {
    const guid = typeof r.guid === "string" && r.guid ? r.guid : null;
    const name = typeof r.name === "string" && r.name ? r.name : null;
    if (!guid || !name) continue;
    const year = parseInt(String(r.year ?? ""), 10);
    const c: MatchCandidate = { server, name, ids: idRecord(plexGuidIds([guid])), source: "Plex", ref: guid };
    if (year > 0) c.year = year;
    if (typeof r.summary === "string" && r.summary) c.overview = r.summary;
    const poster = absoluteUrl(r.thumb);
    if (poster) c.poster = poster;
    out.push(c);
  }
  return out;
}

/** Plex's id search syntax (IMDb first: every agent knows it). */
export function plexIdTitle(ids: ProviderIds): string {
  return ids.imdb ? `imdb-${ids.imdb}` : ids.tmdb ? `tmdb-${ids.tmdb}` : ids.tvdb ? `tvdb-${ids.tvdb}` : "";
}

export class PlexMatchService implements MatchService {
  readonly kind = "plex" as const;
  private admin: Promise<boolean> | null = null;
  constructor(readonly cfg: PlexConfig, private id: Identity) {}
  get server(): string { return `plex:${this.cfg.machineId}`; }
  get serverName(): string { return this.cfg.serverName; }

  private url(path: string, params: Record<string, string | number | boolean | undefined> = {}): string {
    return `${this.cfg.baseUrl}/${path}${qs(params)}`;
  }

  private async put(path: string, params: Record<string, string | number | boolean | undefined> = {}): Promise<void> {
    const res = await request(this.url(path, params), { method: "PUT", headers: plexHeaders(this.id, this.cfg.token) });
    if (!res.ok) throw new HttpError(res.status, `HTTP ${res.status}`);
  }

  /** `GET /:/prefs` answers the owner / admins only. Remembered once answered; a network failure isn't. */
  canEdit(): Promise<boolean> {
    if (!this.admin) {
      const ask = request(this.url(":/prefs"), { headers: plexHeaders(this.id, this.cfg.token), timeoutMs: 6000 }).then((r) => r.ok);
      this.admin = ask;
      ask.catch(() => { this.admin = null; });
    }
    return this.admin.catch(() => false);
  }

  async search(target: MediaItem, q: MatchQuery): Promise<MatchCandidate[]> {
    const id = byId(q);
    const o = await json(this.url(`library/metadata/${encodeURIComponent(target.id)}/matches`, {
      manual: 1, title: id ? plexIdTitle(q.ids) : q.title ?? "", year: !id && q.year != null ? q.year : undefined,
    }), { headers: plexHeaders(this.id, this.cfg.token), timeoutMs: 30_000 });
    return parsePlexMatches(o, this.server);
  }

  async apply(target: MediaItem, c: MatchCandidate): Promise<void> {
    await this.put(`library/metadata/${encodeURIComponent(target.id)}/match`, { guid: String(c.ref), name: c.name, year: c.year });
  }

  async refresh(target: MediaItem): Promise<void> { await this.put(`library/metadata/${encodeURIComponent(target.id)}/refresh`); }

  async unmatch(target: MediaItem): Promise<void> { await this.put(`library/metadata/${encodeURIComponent(target.id)}/unmatch`); }
}
