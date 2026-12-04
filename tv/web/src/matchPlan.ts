/**
 * The cross-server planner (Android :core MatchPlanner): an Identify / Refresh / Unmatch runs on
 * EVERY server that has the title — the merged title's copies (paired by IMDb / TMDb / TVDb ids,
 * TitleIdentity) — in one go, the title's own server first. Identify applies the picked
 * candidate there, then matches each other copy to the same ids (the candidate's, else the ids
 * the first server now reports), searching that server by id. Each server gets its own result
 * ("Plex ✓ · Jellyfin ✕ needs an admin user"). Pure apart from the services it is handed.
 */
import {
  canIdentify, failureText, MatchError, matchFailure, sameIds,
  type MatchAction, type MatchCandidate, type MatchFailure, type MatchQuery, type MatchService,
} from "./api/match";
import { onAServer } from "./library";
import { KIND_LABEL, type MediaItem, type ServerKind } from "./model";
import { normalizeTitle, serverOf } from "./titleIdentity";

/** One server's part of the plan. */
export interface MatchStep {
  item: MediaItem;
  /** "<kind>:<serverId>". */
  server: string;
  kind: ServerKind;
  /** The step whose server searches / applies first (the candidate came from it). */
  primary: boolean;
  /** This user may change matches on that server. */
  allowed: boolean;
}

/** One server's outcome. */
export interface MatchResult { kind: ServerKind; server: string; serverName: string; ok: boolean; reason?: MatchFailure }

/**
 * The plan for [title] (a merged card: its `versions` are every copy): one step per server, the
 * title's own copy first; [allowed] says which servers this user may change. The primary step is
 * the first allowed one. Only movies and whole shows on a real server are planned.
 */
export function planMatch(title: MediaItem, allowed: (server: string, kind: ServerKind) => boolean): MatchStep[] {
  const copies = [title].concat(title.versions ?? []).filter((c) => onAServer(c) && canIdentify(c));
  const steps: MatchStep[] = [];
  const seen: Record<string, boolean> = {};
  for (const c of copies) {
    const server = serverOf(c);
    if (seen[server]) continue;
    seen[server] = true;
    steps.push({ item: c, server, kind: c.kind, primary: false, allowed: allowed(server, c.kind) });
  }
  const first = steps.filter((s) => s.allowed)[0];
  if (first) {
    first.primary = true;
    // the primary server runs first
    steps.splice(steps.indexOf(first), 1);
    steps.unshift(first);
  }
  return steps;
}

/** Any server of the plan may be changed (else the menus hide the actions). */
export function planAllowed(steps: MatchStep[]): boolean { return steps.some((s) => s.allowed); }

/** The servers' names for the confirm line: "Plex and Jellyfin". */
export function planServers(steps: MatchStep[]): string {
  const names = steps.filter((s) => s.allowed).map((s) => KIND_LABEL[s.kind]);
  return names.length <= 1 ? names.join("") : names.slice(0, -1).join(", ") + " and " + names[names.length - 1];
}

/**
 * Of [cands] (a server's search for the other copy), the one that is the same title as the
 * applied candidate: a shared IMDb / TMDb / TVDb id; else (results without ids, e.g. Plex's own
 * agent) the same normalised name and year (± 1); else, for a search by id, the top result.
 */
export function pickSameTitle(cands: MatchCandidate[], ids: Record<string, string>, name: string, year: number | undefined, byId: boolean): MatchCandidate | null {
  const byIds = cands.filter((c) => sameIds(c.providerIds, ids))[0];
  if (byIds) return byIds;
  const n = normalizeTitle(name);
  const byName = cands.filter((c) => Object.keys(c.providerIds).length === 0 && n && normalizeTitle(c.name) === n &&
    (!year || !c.year || Math.abs(c.year - year) <= 1))[0];
  if (byName) return byName;
  if (byId) return cands.filter((c) => Object.keys(c.providerIds).length === 0)[0] ?? null;
  return null;
}

export type MatchRequest =
  | { action: "identify"; candidate: MatchCandidate }
  | { action: "refresh" }
  | { action: "unmatch" };

/**
 * Run [req] over [steps] with each server's [service]; never throws. Not-allowed servers get a
 * "forbidden" result without a request. Identify: the primary applies the candidate; the others
 * are matched by ids (none known → "noIds"), searched on their own server.
 */
export async function runMatch(steps: MatchStep[], service: (s: MatchStep) => MatchService | null, req: MatchRequest): Promise<MatchResult[]> {
  const out: MatchResult[] = [];
  let ids: Record<string, string> | null = null;
  const c = req.action === "identify" ? req.candidate : null;
  for (const s of steps) {
    const svc = service(s);
    const result = (ok: boolean, reason?: MatchFailure): MatchResult =>
      ({ kind: s.kind, server: s.server, serverName: svc ? svc.serverName : KIND_LABEL[s.kind], ok, reason });
    if (!s.allowed) { out.push(result(false, "forbidden")); continue; }
    if (!svc) { out.push(result(false, "offline")); continue; }
    try {
      if (req.action === "refresh") await svc.refresh(s.item);
      else if (req.action === "unmatch") await svc.unmatch(s.item);
      else if (c && s.primary) {
        await svc.apply(s.item, c);
        ids = Object.keys(c.providerIds).length ? c.providerIds : await svc.currentIds(s.item).catch(() => ({}));
      } else if (c) {
        const known: Record<string, string> = ids ?? c.providerIds;
        if (!Object.keys(known).length) throw new MatchError("noIds");
        const q: MatchQuery = { title: "", ids: { imdb: known.imdb, tmdb: known.tmdb, tvdb: known.tvdb } };
        let pick = pickSameTitle(await svc.search(s.item, q), known, c.name, c.year, true);
        // a server that can't search by id: by the candidate's name + year
        if (!pick) pick = pickSameTitle(await svc.search(s.item, { title: c.name, year: c.year, ids: {} }), known, c.name, c.year, false);
        if (!pick) throw new MatchError("noMatch");
        await svc.apply(s.item, pick);
      }
      out.push(result(true));
    } catch (e) {
      out.push(result(false, matchFailure(e)));
    }
  }
  return out;
}

/** "Plex ✓ · Jellyfin ✓" / "Plex ✓ · Jellyfin ✕ needs an admin user". */
export function resultLine(results: MatchResult[]): string {
  return results.map((r) => `${KIND_LABEL[r.kind]} ${r.ok ? "✓" : "✕"}${r.ok || !r.reason ? "" : " " + failureText(r.kind, r.reason)}`).join(" · ");
}

/** Every server took it. */
export function allOk(results: MatchResult[]): boolean { return results.length > 0 && results.every((r) => r.ok); }

/** Verb lines for the sheets. */
export const ACTION_TITLE: Record<MatchAction, string> = { identify: "Identify", refresh: "Refresh metadata", unmatch: "Unmatch" };
