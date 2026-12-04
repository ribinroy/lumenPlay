/**
 * Jellyfin / Emby Identify (MatchService), the same REST API on both:
 *  - search: `POST /Items/RemoteSearch/Movie|Series` with `{ SearchInfo: { Name, Year, ProviderIds }, ItemId }`
 *    (the servers take the query as a POST body; the TODO's "GET" is the dashboard's wording);
 *  - apply: `POST /Items/RemoteSearch/Apply/{id}?ReplaceAllImages=true` with the chosen RemoteSearchResult;
 *  - refresh: `POST /Items/{id}/Refresh` (full metadata + images, the match kept);
 *  - unmatch: the item's DTO posted back to `POST /Items/{id}` with empty ProviderIds.
 * Administrators only (the user's `Policy.IsAdministrator`). Mirrors the Android :core
 * JellyfinMatchService.
 */
import { HttpError, json, qs, request } from "../http";
import type { MediaItem } from "../model";
import { idRecord, jellyfinProviderIds } from "../providerIds";
import type { JellyfinLikeConfig } from "../store";
import { authorization, type Identity } from "./jellyfin";
import { MatchError, type MatchCandidate, type MatchQuery, type MatchService } from "./match";

/** RemoteSearchResult[] → candidates (the raw result kept: Apply takes it back as it came). Pure. */
export function parseRemoteSearch(o: unknown): MatchCandidate[] {
  const list = Array.isArray(o) ? o : [];
  const out: MatchCandidate[] = [];
  const seen: Record<string, boolean> = {};
  list.forEach((x, i) => {
    const r = (x ?? {}) as Record<string, unknown>;
    const name = String(r.Name ?? "").trim();
    if (!name) return;
    const ids = idRecord(jellyfinProviderIds(r.ProviderIds as Record<string, unknown> | undefined));
    const source = typeof r.SearchProviderName === "string" ? r.SearchProviderName : undefined;
    const idKey = ["imdb", "tmdb", "tvdb"].map((k) => ids[k] ?? "").join("/");
    const key = idKey !== "//" ? `${source ?? ""}:${idKey}` : `${source ?? ""}#${i}`;
    if (seen[key]) return;
    seen[key] = true;
    let year = Number(r.ProductionYear);
    if (!(year > 0) && typeof r.PremiereDate === "string") year = Number(r.PremiereDate.slice(0, 4));
    out.push({
      key,
      name,
      year: year > 0 ? year : undefined,
      overview: typeof r.Overview === "string" && r.Overview.trim() ? r.Overview.trim() : undefined,
      poster: typeof r.ImageUrl === "string" && /^https?:\/\//i.test(r.ImageUrl) ? r.ImageUrl : undefined,
      providerIds: ids,
      source,
      payload: r,
    });
  });
  return out;
}

/** The RemoteSearch body for [item] and [q] (ids in the server's "Imdb" / "Tmdb" / "Tvdb" keys). Pure. */
export function remoteSearchBody(item: MediaItem, q: MatchQuery): Record<string, unknown> {
  const ids: Record<string, string> = {};
  if (q.ids.imdb) ids.Imdb = q.ids.imdb;
  if (q.ids.tmdb) ids.Tmdb = q.ids.tmdb;
  if (q.ids.tvdb) ids.Tvdb = q.ids.tvdb;
  const info: Record<string, unknown> = { ProviderIds: ids };
  if (q.title) info.Name = q.title;
  if (q.year) info.Year = q.year;
  return { SearchInfo: info, ItemId: item.id, IncludeDisabledProviders: true };
}

export class JellyfinMatchService implements MatchService {
  readonly kind: "jellyfin" | "emby";
  constructor(readonly cfg: JellyfinLikeConfig, private id: Identity) { this.kind = cfg.kind; }
  get serverId(): string { return this.cfg.serverId; }
  get serverName(): string { return this.cfg.serverName; }

  private headers(json = false): Record<string, string> {
    const h: Record<string, string> = { "X-Emby-Authorization": authorization(this.id, this.cfg.token), "X-Emby-Token": this.cfg.token };
    if (json) h["Content-Type"] = "application/json";
    return h;
  }

  private async post(path: string, params: Record<string, string | number | boolean | undefined>, body?: unknown): Promise<void> {
    const res = await request(`${this.cfg.baseUrl}/${path}${qs(params)}`, {
      method: "POST", headers: this.headers(body !== undefined), body: body !== undefined ? JSON.stringify(body) : undefined,
    });
    if (!res.ok) throw new HttpError(res.status, `HTTP ${res.status}`);
  }

  async canMatch(): Promise<boolean> {
    try {
      const u = await json<Record<string, unknown>>(`${this.cfg.baseUrl}/Users/${this.cfg.userId}`, { headers: this.headers(), timeoutMs: 6000 });
      return ((u.Policy ?? {}) as Record<string, unknown>).IsAdministrator === true;
    } catch { return false; }
  }

  async search(item: MediaItem, q: MatchQuery): Promise<MatchCandidate[]> {
    const kind = item.type === "show" ? "Series" : item.type === "movie" ? "Movie" : null;
    if (!kind) throw new MatchError("unsupported");
    const o = await json(`${this.cfg.baseUrl}/Items/RemoteSearch/${kind}`, {
      method: "POST", headers: this.headers(true), body: JSON.stringify(remoteSearchBody(item, q)), timeoutMs: 30_000,
    });
    return parseRemoteSearch(o);
  }

  async apply(item: MediaItem, c: MatchCandidate): Promise<void> {
    if (!c.payload || typeof c.payload !== "object") throw new MatchError("unsupported");
    await this.post(`Items/RemoteSearch/Apply/${item.id}`, { ReplaceAllImages: true }, c.payload);
  }

  async refresh(item: MediaItem): Promise<void> {
    await this.post(`Items/${item.id}/Refresh`, {
      Recursive: true, MetadataRefreshMode: "FullRefresh", ImageRefreshMode: "FullRefresh", ReplaceAllMetadata: false, ReplaceAllImages: true,
    });
  }

  async unmatch(item: MediaItem): Promise<void> {
    const dto = await json<Record<string, unknown>>(`${this.cfg.baseUrl}/Users/${this.cfg.userId}/Items/${item.id}`, { headers: this.headers() });
    await this.post(`Items/${item.id}`, {}, { ...dto, ProviderIds: {} });
  }

  async currentIds(item: MediaItem): Promise<Record<string, string>> {
    const dto = await json<Record<string, unknown>>(`${this.cfg.baseUrl}/Users/${this.cfg.userId}/Items/${item.id}`, { headers: this.headers() });
    return idRecord(jellyfinProviderIds(dto.ProviderIds as Record<string, unknown> | undefined));
  }
}
