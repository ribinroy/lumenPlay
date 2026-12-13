/**
 * The cross-server rules of Identify / Refresh / Unmatch (Android :core MatchPlanner +
 * CrossServerMatch) — pure apart from the services [runMatchPlan] is handed, and table-tested
 * against spec/cases/identify.json:
 * - [matchTargets]: what to act on — one movie / show per server. An episode or season card
 *   acts on its show (seasons and episodes follow the show's match).
 * - [matchLead]: whose search fills the candidate list — a Jellyfin / Emby copy when there is one
 *   (its candidates carry IMDb / TMDb ids, which map the choice onto the other servers; Plex's own
 *   agent answers with bare `plex://` guids).
 * - [planMatch]: the same action on every server that has the title. The chosen candidate goes to
 *   its own server as is; every other server looks it up by the candidate's provider ids.
 * - [pickCandidate]: which of a server's id-lookup results is the chosen title.
 */
import {
  errorMessage, kindOf, MatchNotFound, skipMessage,
  type MatchAction, type MatchCandidate, type MatchService, type SkipReason,
} from "./api/match";
import { KIND_LABEL, type MediaItem, type ServerKind } from "./model";
import { idVerdictOf, serverOf } from "./titleIdentity";

/** One server's part of an action, decided before anything is sent. */
export type PlanStep =
  | { step: "apply"; target: MediaItem; candidate: MatchCandidate }
  | { step: "lookup"; target: MediaItem; ids: Record<string, string> }
  | { step: "refresh"; target: MediaItem }
  | { step: "unmatch"; target: MediaItem }
  | { step: "skip"; target: MediaItem; reason: SkipReason };

/** One server's outcome; [message] says why it failed. */
export interface ServerResult { server: string; kind: ServerKind; ok: boolean; message?: string }

/** Only these can be identified (a season / episode follows its show). */
export function identifiable(item: MediaItem): boolean { return item.type === "movie" || item.type === "show"; }

/**
 * One target per server from a merged title's [versions] (first copy per server wins): movies /
 * shows as they are; an episode or season with a known show id → that show (title from
 * `seriesTitle`); anything else is left out.
 */
export function matchTargets(versions: MediaItem[]): MediaItem[] {
  const out: MediaItem[] = [];
  const seen: Record<string, boolean> = {};
  for (const v of versions) {
    const t = targetOf(v);
    if (!t || seen[serverOf(t)]) continue;
    seen[serverOf(t)] = true;
    out.push(t);
  }
  return out;
}

function targetOf(item: MediaItem): MediaItem | null {
  if (identifiable(item)) return item;
  if ((item.type === "episode" || item.type === "season") && item.seriesId) {
    return {
      key: `${item.kind}:${item.serverId}:${item.seriesId}`, kind: item.kind, serverId: item.serverId, serverName: item.serverName,
      id: item.seriesId, type: "show", title: item.seriesTitle ?? item.title, providerIds: {},
    };
  }
  return null;
}

/** The target whose server searches: the first editable Jellyfin / Emby copy, else the first editable one. */
export function matchLead(targets: MediaItem[], editable: (server: string) => boolean): MediaItem | null {
  const ok = targets.filter((t) => editable(serverOf(t)));
  return ok.filter((t) => t.kind !== "plex")[0] ?? ok[0] ?? null;
}

/**
 * Per-server steps for [action] on [targets], in target order. A server the user can't edit is
 * skipped ("not-allowed"). Identify needs [chosen]: its own server applies it; any other server
 * looks up its ids, or is skipped ("no-shared-id") when it has none.
 */
export function planMatch(action: MatchAction, targets: MediaItem[], editable: (server: string) => boolean, chosen?: MatchCandidate): PlanStep[] {
  if (action === "identify" && !chosen) throw new Error("identify needs a chosen candidate");
  return targets.map((t): PlanStep => {
    const server = serverOf(t);
    if (!editable(server)) return { step: "skip", target: t, reason: "not-allowed" };
    if (action === "refresh") return { step: "refresh", target: t };
    if (action === "unmatch") return { step: "unmatch", target: t };
    const c = chosen as MatchCandidate;
    if (c.server === server) return { step: "apply", target: t, candidate: c };
    if (!Object.keys(c.ids).length) return { step: "skip", target: t, reason: "no-shared-id" };
    return { step: "lookup", target: t, ids: c.ids };
  });
}

/**
 * The result of an id lookup that is [wanted]: the first candidate sharing an id with it; failing
 * that, the first candidate that carries no ids at all (Plex's agent resolves the id itself but
 * answers without ids, so its top hit is trusted). A candidate whose ids differ is never picked.
 */
export function pickCandidate(wanted: Record<string, string>, cands: MatchCandidate[]): MatchCandidate | null {
  return cands.filter((c) => idVerdictOf(c.ids, wanted) === "match")[0] ?? cands.filter((c) => !Object.keys(c.ids).length)[0] ?? null;
}

/** "Plex ✓ · Jellyfin ✗" (servers in result order). */
export function matchSummary(results: Array<{ server: string; ok: boolean }>): string {
  return results.map((r) => `${KIND_LABEL[kindOf(r.server)]} ${r.ok ? "✓" : "✗"}`).join(" · ");
}

/** The servers' names for a sheet line: "Plex and Jellyfin". */
export function serverNames(targets: MediaItem[]): string {
  const names = targets.map((t) => KIND_LABEL[t.kind]);
  return names.length <= 1 ? names.join("") : names.slice(0, -1).join(", ") + " and " + names[names.length - 1];
}

/** Run [steps] (servers in parallel, independently: one failing never stops the others); never throws. */
export function runMatchPlan(steps: PlanStep[], service: (server: string) => MatchService | null): Promise<ServerResult[]> {
  return Promise.all(steps.map(async (s): Promise<ServerResult> => {
    const server = serverOf(s.target), kind = s.target.kind;
    if (s.step === "skip") return { server, kind, ok: false, message: skipMessage(s.reason, kind) };
    const svc = service(server);
    if (!svc) return { server, kind, ok: false, message: `Not signed in to ${KIND_LABEL[kind]}.` };
    try {
      if (s.step === "apply") await svc.apply(s.target, s.candidate);
      else if (s.step === "refresh") await svc.refresh(s.target);
      else if (s.step === "unmatch") await svc.unmatch(s.target);
      else {
        const found = await svc.search(s.target, { title: null, year: null, ids: { imdb: s.ids.imdb, tmdb: s.ids.tmdb, tvdb: s.ids.tvdb } });
        const pick = pickCandidate(s.ids, found);
        if (!pick) throw new MatchNotFound(kind);
        await svc.apply(s.target, pick);
      }
      return { server, kind, ok: true };
    } catch (e) {
      return { server, kind, ok: false, message: errorMessage(e, kind) };
    }
  }));
}
