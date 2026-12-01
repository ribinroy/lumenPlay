/**
 * Provider ids (IMDb / TMDb / TVDb) as Android normalises them (ExternalIds.of, PlexParser
 * .parseGuids, JellyfinParser.externalIds) — the keys that pair titles across servers, so both
 * apps must read them identically. Pure; spec/cases/provider-ids.json binds it to Android.
 */
export interface ProviderIds { imdb?: string; tmdb?: string; tvdb?: string }

const IMDB = /^tt\d{5,}$/;
const NUMERIC = /^\d+$/;

/** ExternalIds.of: trimmed; IMDb lower-case "tt" + ≥ 5 digits; TMDb / TVDb digits only; else dropped. */
export function externalIds(imdb?: string | null, tmdb?: string | null, tvdb?: string | null): ProviderIds {
  const out: ProviderIds = {};
  const i = imdb == null ? "" : String(imdb).trim().toLowerCase();
  const m = tmdb == null ? "" : String(tmdb).trim();
  const v = tvdb == null ? "" : String(tvdb).trim();
  if (IMDB.test(i)) out.imdb = i;
  if (NUMERIC.test(m)) out.tmdb = m;
  if (NUMERIC.test(v)) out.tvdb = v;
  return out;
}

/**
 * Plex Guid ids ("imdb://tt…", "tmdb://…", legacy "com.plexapp.agents.imdb://tt…?lang=en").
 * New-agent "plex://…" guids carry none; legacy episode guids ("thetvdb://<series>/<s>/<e>")
 * are not item ids. The first id of each kind wins.
 */
export function plexGuidIds(guids: string[]): ProviderIds {
  let imdb: string | undefined, tmdb: string | undefined, tvdb: string | undefined;
  for (const g of guids) {
    const at = g.indexOf("://");
    if (at <= 0) continue;
    const scheme = g.slice(0, at).toLowerCase();
    const value = g.slice(at + 3).split("?")[0];
    if (!value || value.indexOf("/") >= 0) continue;
    const kind = scheme.slice(scheme.lastIndexOf(".") + 1);
    if (kind === "imdb") { if (imdb === undefined) imdb = value; }
    else if (kind === "tmdb" || kind === "themoviedb") { if (tmdb === undefined) tmdb = value; }
    else if (kind === "tvdb" || kind === "thetvdb") { if (tvdb === undefined) tvdb = value; }
  }
  return externalIds(imdb, tmdb, tvdb);
}

/** Jellyfin / Emby `ProviderIds` ({"Imdb": "tt…", "Tmdb": "…", "Tvdb": "…"}), keys case-insensitive. */
export function jellyfinProviderIds(p: Record<string, unknown> | null | undefined): ProviderIds {
  if (!p) return {};
  const get = (name: string): string | undefined => {
    for (const k of Object.keys(p)) if (k.toLowerCase() === name) { const v = p[k]; return v == null ? undefined : String(v); }
    return undefined;
  };
  return externalIds(get("imdb"), get("tmdb"), get("tvdb"));
}

/** As the MediaItem field: a plain record of the ids that are set. */
export function idRecord(ids: ProviderIds): Record<string, string> {
  const out: Record<string, string> = {};
  if (ids.imdb) out.imdb = ids.imdb;
  if (ids.tmdb) out.tmdb = ids.tmdb;
  if (ids.tvdb) out.tvdb = ids.tvdb;
  return out;
}
