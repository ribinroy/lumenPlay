/**
 * Fix Match on Jellyfin — and Emby, which shares these endpoints (Android :core
 * JellyfinMatchService + JellyfinMatchParser):
 * - candidates `POST /Items/RemoteSearch/{Movie|Series}` with a `SearchInfo` (name + year, or
 *   provider ids) — a POST although it changes nothing: the query is a JSON body;
 * - apply `POST /Items/RemoteSearch/Apply/{id}?ReplaceAllImages=true` with the chosen result object;
 * - refresh `POST /Items/{id}/Refresh` (full metadata + images, recursive so a show's seasons and
 *   episodes follow);
 * - unmatch: the item as the server has it with empty `ProviderIds`, saved via `POST /Items/{id}`.
 * Needs an administrator: [canEdit] reads `Policy.IsAdministrator` of `GET /Users/{uid}`.
 */
import { HttpError, json, qs, request } from "../http";
import { KIND_LABEL, type MediaItem } from "../model";
import { idRecord, jellyfinProviderIds } from "../providerIds";
import type { JellyfinLikeConfig } from "../store";
import { authorization, type Identity } from "./jellyfin";
import { absoluteUrl, byId, kindOf, type MatchCandidate, type MatchQuery, type MatchService } from "./match";

/**
 * RemoteSearchResult[] → candidates (JellyfinMatchParser): the whole result object is kept as
 * `ref` (Apply takes it back as is); the source falls back to the server's name ("Emby");
 * relative image URLs and nameless results are dropped. Pure.
 */
export function parseRemoteSearch(o: unknown, server: string): MatchCandidate[] {
  const list = Array.isArray(o) ? (o as Array<Record<string, unknown> | null>) : [];
  const out: MatchCandidate[] = [];
  for (const r of list) {
    if (!r || typeof r.Name !== "string" || !r.Name) continue;
    let year = parseInt(String(r.ProductionYear ?? ""), 10);
    if (!(year > 0) && typeof r.PremiereDate === "string") year = parseInt(r.PremiereDate.slice(0, 4), 10);
    const c: MatchCandidate = {
      server, name: r.Name,
      ids: idRecord(jellyfinProviderIds(r.ProviderIds as Record<string, unknown> | undefined)),
      source: typeof r.SearchProviderName === "string" && r.SearchProviderName ? r.SearchProviderName : KIND_LABEL[kindOf(server)],
      ref: r,
    };
    if (year > 0) c.year = year;
    if (typeof r.Overview === "string" && r.Overview) c.overview = r.Overview;
    const poster = absoluteUrl(r.ImageUrl);
    if (poster) c.poster = poster;
    out.push(c);
  }
  return out;
}

/** The RemoteSearch body for [target] and [q] (ids in the server's "Imdb" / "Tmdb" / "Tvdb" keys). Pure. */
export function remoteSearchBody(target: MediaItem, q: MatchQuery): Record<string, unknown> {
  const ids: Record<string, string> = {};
  if (q.ids.imdb) ids.Imdb = q.ids.imdb;
  if (q.ids.tmdb) ids.Tmdb = q.ids.tmdb;
  if (q.ids.tvdb) ids.Tvdb = q.ids.tvdb;
  const info: Record<string, unknown> = {};
  if (!byId(q)) {
    info.Name = q.title ?? "";
    if (q.year != null) info.Year = q.year;
  }
  info.ProviderIds = ids;
  return { SearchInfo: info, ItemId: target.id, IncludeDisabledProviders: true };
}

export class JellyfinMatchService implements MatchService {
  readonly kind: "jellyfin" | "emby";
  private admin: Promise<boolean> | null = null;
  constructor(readonly cfg: JellyfinLikeConfig, private id: Identity) { this.kind = cfg.kind; }
  get server(): string { return `${this.kind}:${this.cfg.serverId}`; }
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

  /** The user's `Policy.IsAdministrator`. Remembered once answered; a network failure isn't. */
  canEdit(): Promise<boolean> {
    if (!this.admin) {
      const ask = json<Record<string, unknown>>(`${this.cfg.baseUrl}/Users/${this.cfg.userId}`, { headers: this.headers(), timeoutMs: 6000 })
        .then((u) => ((u.Policy ?? {}) as Record<string, unknown>).IsAdministrator === true);
      this.admin = ask;
      ask.catch(() => { this.admin = null; });
    }
    return this.admin.catch(() => false);
  }

  async search(target: MediaItem, q: MatchQuery): Promise<MatchCandidate[]> {
    const kind = target.type === "show" ? "Series" : "Movie";
    const o = await json(`${this.cfg.baseUrl}/Items/RemoteSearch/${kind}`, {
      method: "POST", headers: this.headers(true), body: JSON.stringify(remoteSearchBody(target, q)), timeoutMs: 30_000,
    });
    return parseRemoteSearch(o, this.server);
  }

  async apply(target: MediaItem, c: MatchCandidate): Promise<void> {
    await this.post(`Items/RemoteSearch/Apply/${target.id}`, { ReplaceAllImages: true }, c.ref);
  }

  async refresh(target: MediaItem): Promise<void> {
    await this.post(`Items/${target.id}/Refresh`, {
      Recursive: true, MetadataRefreshMode: "FullRefresh", ImageRefreshMode: "FullRefresh", ReplaceAllMetadata: true, ReplaceAllImages: true,
    });
  }

  /** `POST /Items/{id}` replaces the item's editable fields: the item as the server has it now, only `ProviderIds` emptied. */
  async unmatch(target: MediaItem): Promise<void> {
    const dto = await json<Record<string, unknown>>(`${this.cfg.baseUrl}/Users/${this.cfg.userId}/Items/${target.id}`, { headers: this.headers() });
    await this.post(`Items/${target.id}`, {}, { ...dto, ProviderIds: {} });
  }
}
