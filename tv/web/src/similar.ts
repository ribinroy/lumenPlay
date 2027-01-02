/**
 * Details' "More like this" row (Android :core library/Similar.kt — SimilarTitles +
 * SimilarRepository; spec/cases/similar.json): every server that has the title is asked for
 * its similar titles (Plex `/library/metadata/{id}/similar`, Jellyfin / Emby
 * `/Items/{id}/Similar`); the answers are interleaved, merged across servers by TitleIdentity
 * (a title on both servers = one card with every version) and the title itself is dropped.
 */
import { interleave } from "./library";
import type { MediaItem, MediaType, ServerKind } from "./model";
import { mergeTitles, sameTitle, serverOf } from "./titleIdentity";

/** SimilarTitles.LIMIT: the most cards the row shows. */
export const SIMILAR_LIMIT = 20;
/** SimilarTitles.FETCH: asked of each server (the merge and the filters drop some). */
export const SIMILAR_FETCH = 24;

/** Only movies (similar movies) and shows (similar shows) get the row. */
export function similarSupported(type: MediaType): boolean { return type === "movie" || type === "show"; }

/**
 * [versions] = the title's copies; [perServer] = each server's answer in its own order. Keeps
 * the title's own type, drops every copy of the title, merges (SimilarTitles.build).
 */
export function buildSimilar(versions: MediaItem[], perServer: MediaItem[][], limit = SIMILAR_LIMIT): MediaItem[] {
  const first = versions[0];
  if (!first || !similarSupported(first.type)) return [];
  const candidates = interleave(perServer).filter((c) => c.type === first.type && !versions.some((v) => v.key === c.key || sameTitle(v, c)));
  return mergeTitles(candidates).slice(0, limit);
}

/** A server that can answer "more like this" (PlexApi, JellyfinApi, the demo). */
export interface SimilarSource {
  readonly kind: ServerKind;
  similar(item: MediaItem, limit: number): Promise<MediaItem[]>;
}

/**
 * [ask] once per server among [versions] (with its first copy there), all at the same time, in
 * the versions' order. A failing or slow server counts as "none"; one without a source isn't asked.
 */
export function askEachServer<S extends { readonly kind: ServerKind }, T>(versions: MediaItem[], sources: S[], ask: (source: S, copy: MediaItem) => Promise<T[]>, timeoutMs: number): Promise<T[][]> {
  const seen: string[] = [];
  const asks: Array<Promise<T[]>> = [];
  for (const v of versions) {
    const server = serverOf(v);
    if (seen.indexOf(server) >= 0) continue;
    seen.push(server);
    const src = sources.filter((s) => s.kind === v.kind)[0];
    if (src) asks.push(withTimeout(ask(src, v), timeoutMs).catch(() => [] as T[]));
  }
  return Promise.all(asks);
}

/**
 * SimilarRepository.similar: one call per server among [versions] (its first copy there); a
 * failing or slow server counts as "none" (never thrown). Empty = no row.
 */
export async function loadSimilar(versions: MediaItem[], sources: SimilarSource[], timeoutMs = 12_000): Promise<MediaItem[]> {
  const first = versions[0];
  if (!first || !similarSupported(first.type)) return [];
  return buildSimilar(versions, await askEachServer(versions, sources, (src, v) => src.similar(v, SIMILAR_FETCH), timeoutMs));
}

export function withTimeout<T>(p: Promise<T>, ms: number): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    const t = setTimeout(() => reject(new Error("timeout")), ms);
    p.then((v) => { clearTimeout(t); resolve(v); }, (e) => { clearTimeout(t); reject(e); });
  });
}
