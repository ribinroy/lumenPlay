/**
 * Details' "Extras" row: behind the scenes, deleted scenes, interviews, featurettes, further
 * trailers (Android :core library/Extras.kt — Extras + ExtrasRepository; spec/cases/extras.json).
 * Every server that has the title is asked (Plex `/library/metadata/{id}/extras`, Jellyfin / Emby
 * `SpecialFeatures` + `LocalTrailers`); the answers are merged without doubles. An extra plays like
 * a trailer (type "other", from the start): no progress, watched mark or resume point anywhere.
 */
import type { MediaItem, MediaType, ServerKind } from "./model";
import { withTimeout } from "./similar";
import { closeLength, sameName } from "./titleIdentity";

/** ExtraKind: what an extra is, in the row's order (trailers last: Details has a button for one). */
export const EXTRA_KINDS = ["behind", "featurette", "deleted", "scene", "interview", "short", "clip", "music", "other", "trailer"] as const;
export type ExtraKind = (typeof EXTRA_KINDS)[number];

const LABELS: Record<ExtraKind, string> = {
  behind: "Behind the scenes", featurette: "Featurette", deleted: "Deleted scene", scene: "Scene", interview: "Interview",
  short: "Short", clip: "Clip", music: "Music video", other: "Extra", trailer: "Trailer",
};

export function extraLabel(kind: ExtraKind): string { return LABELS[kind]; }

export interface Extra { item: MediaItem; kind: ExtraKind }

/** The most cards the row shows. */
export const EXTRAS_LIMIT = 40;

export function extrasSupported(type: MediaType): boolean { return type === "movie" || type === "show"; }

/** Plex's `subtype` of an extra (`extraType` 1 is a trailer even without one). */
export function plexExtraKind(subtype: unknown, extraType: unknown): ExtraKind {
  switch (String(subtype ?? "").toLowerCase()) {
    case "trailer": return "trailer";
    case "behindthescenes": return "behind";
    case "featurette": return "featurette";
    case "deletedscene": return "deleted";
    case "scene": case "sceneorsample": return "scene";
    case "interview": return "interview";
    case "short": return "short";
    case "musicvideo": case "lyricmusicvideo": case "livemusicvideo": return "music";
    default: return Number(extraType) === 1 ? "trailer" : "other";
  }
}

/** Jellyfin / Emby `ExtraType`; null = nothing to show in the row (samples, theme music / videos). */
export function jellyfinExtraKind(extraType: unknown): ExtraKind | null {
  switch (String(extraType ?? "").toLowerCase()) {
    case "trailer": return "trailer";
    case "behindthescenes": return "behind";
    case "featurette": return "featurette";
    case "deletedscene": return "deleted";
    case "scene": return "scene";
    case "interview": return "interview";
    case "short": return "short";
    case "clip": return "clip";
    case "sample": case "themesong": case "themevideo": return null;
    default: return "other";
  }
}

/**
 * [item] as an extra of [of] (same server): plays from the start, with its own picture (else the
 * title's), and nothing a card would mark (watched, new, in progress).
 */
export function asExtra(item: MediaItem, kind: ExtraKind, of: MediaItem): Extra {
  return {
    kind,
    item: { ...item, type: "other", thumb: item.thumb ?? of.backdrop ?? of.poster, positionMs: undefined, played: undefined, addedAt: undefined, lastPlayedAt: undefined },
  };
}

/** The card's first line: its own name, else what it is. */
export function extraTitle(e: Extra): string { return e.item.title.trim() || LABELS[e.kind]; }

/** The card's second line: "Behind the scenes · 4:12" (the kind only once, when it is the name too). */
export function extraLine(e: Extra): string {
  const label = LABELS[e.kind];
  return [label === extraTitle(e) ? null : label, extraLength(e.item.durationMs)].filter(Boolean).join(" · ");
}

/** "4:12", "1:02:05"; null when unknown. */
export function extraLength(ms: number | null | undefined): string | null {
  const s = Math.floor((ms ?? 0) / 1000);
  if (s <= 0) return null;
  const two = (n: number): string => (n < 10 ? `0${n}` : String(n));
  return s >= 3600 ? `${Math.floor(s / 3600)}:${two(Math.floor(s / 60) % 60)}:${two(s % 60)}` : `${Math.floor(s / 60)}:${two(s % 60)}`;
}

/**
 * [perServer] = each server's extras in its own order, the shown copy's server first. An id counts
 * once; on two servers the same name with about the same length (or one unknown) is one extra — the
 * first server's, with the clearer kind. Sorted by kind. A lone trailer is no row: the Trailer
 * button plays it (Extras.build).
 */
export function buildExtras(perServer: Extra[][], limit = EXTRAS_LIMIT): Extra[] {
  const out: Extra[] = [];
  for (const list of perServer) {
    const before = out.length; // only another server's can be the same one: a server lists each once
    const taken: number[] = [];
    for (const e of list) {
      if (out.some((x) => x.item.key === e.item.key)) continue;
      let twin = -1;
      for (let i = 0; i < before && twin < 0; i++) if (taken.indexOf(i) < 0 && same(out[i], e)) twin = i;
      if (twin < 0) { out.push(e); continue; }
      taken.push(twin);
      if (out[twin].kind === "other") out[twin] = { item: out[twin].item, kind: e.kind };
    }
  }
  if (out.length === 1 && out[0].kind === "trailer") return [];
  const at = (e: Extra): number => EXTRA_KINDS.indexOf(e.kind);
  return out.map((e, i) => ({ e, i })).sort((a, b) => at(a.e) - at(b.e) || a.i - b.i).slice(0, limit).map((x) => x.e);
}

function same(a: Extra, b: Extra): boolean {
  if (!sameName(extraTitle(a), extraTitle(b))) return false;
  const x = a.item.durationMs, y = b.item.durationMs;
  return x == null || y == null || closeLength(x, y);
}

/** A server that can answer (PlexApi, JellyfinApi, the demo). */
export interface ExtrasSource {
  readonly kind: ServerKind;
  extras(item: MediaItem): Promise<Extra[]>;
}

/** ExtrasRepository: one ask per server among [versions]; a failing or slow server counts as "none". */
export async function loadExtras(versions: MediaItem[], sources: ExtrasSource[], timeoutMs = 6_000): Promise<Extra[]> {
  if (!versions[0] || !extrasSupported(versions[0].type)) return [];
  const seen: string[] = [];
  const asks: Array<Promise<Extra[]>> = [];
  for (const v of versions) {
    const server = `${v.kind}:${v.serverId}`;
    if (seen.indexOf(server) >= 0) continue;
    seen.push(server);
    const src = sources.filter((s) => s.kind === v.kind)[0];
    if (src) asks.push(withTimeout(src.extras(v), timeoutMs).catch(() => [] as Extra[]));
  }
  return buildExtras(await Promise.all(asks));
}
