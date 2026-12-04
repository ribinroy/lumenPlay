/**
 * Identify / Fix Match, app side (the More menu on Details, the card menu): which servers this
 * user may change (checked once per session: Jellyfin / Emby admin, Plex owner), the services
 * for the signed-in servers, the plan + run over every server that has the title, and — after
 * an action — the caches dropped and the title loaded again from every server so its copies
 * merge (or split). `?demo`: fake services, so the flow is clickable with no server.
 */
import { JellyfinApi } from "./api/jellyfin";
import { JellyfinMatchService } from "./api/jellyfinMatch";
import { canIdentify, isSearchable, matchFailure, parseMatchQuery, type MatchCandidate, type MatchFailure, type MatchService } from "./api/match";
import { PlexApi } from "./api/plex";
import { PlexMatchService } from "./api/plexMatch";
import type { App } from "./app";
import { onAServer } from "./library";
import { libraryChanged } from "./libraryEvents";
import { planAllowed, planMatch, runMatch, type MatchRequest, type MatchResult, type MatchStep } from "./matchPlan";
import type { MediaItem, ServerKind } from "./model";
import type { ServerConfig } from "./store";
import { family, mergeTitles, serverOf } from "./titleIdentity";

const keyOf = (kind: ServerKind, serverId: string) => `${kind}:${serverId}`;
const cfgServerId = (c: ServerConfig) => (c.kind === "plex" ? c.machineId : c.serverId);

/** Per server ("<kind>:<serverId>"): may this user change matches (session cache). */
const caps: Record<string, boolean> = {};
const asked: Record<string, Promise<void>> = {};

/** The match services of the signed-in, shown servers (demo: the two fictional servers). */
export function matchServices(app: App): MatchService[] {
  if (app.demo) return [demoService("plex"), demoService("jellyfin")];
  const hidden = app.store.settings().hidden ?? [];
  return app.store.servers().filter((c) => hidden.indexOf(c.kind) < 0)
    .map((c): MatchService => (c.kind === "plex" ? new PlexMatchService(c, app.identity) : new JellyfinMatchService(c, app.identity)));
}

function serviceFor(app: App, step: MatchStep): MatchService | null {
  return matchServices(app).filter((s) => keyOf(s.kind, s.serverId) === step.server)[0] ?? null;
}

/** Ask every server once per session whether this user may change matches; resolves when all answered. */
export function primeMatchCaps(app: App): Promise<void> {
  if (app.demo) return Promise.resolve();
  return Promise.all(matchServices(app).map((s) => {
    const k = keyOf(s.kind, s.serverId);
    if (!asked[k]) asked[k] = s.canMatch().then((ok) => { caps[k] = ok; }, () => { caps[k] = false; });
    return asked[k];
  })).then(() => undefined);
}

/** Tests: forget the session's answers. */
export function resetMatchCaps(): void { for (const k of Object.keys(caps)) delete caps[k]; for (const k of Object.keys(asked)) delete asked[k]; }

/** May this user change matches on [server] (unknown yet: no — the actions appear once it answered). */
export function matchAllowed(app: App, server: string): boolean { return app.demo || caps[server] === true; }

/** The plan for [title]: one step per server that has it, the first allowed one primary. */
export function matchPlanFor(app: App, title: MediaItem): MatchStep[] {
  return planMatch(title, (server) => matchAllowed(app, server));
}

/** Show Identify / Refresh metadata / Unmatch for [title]? A movie or show this user may change somewhere. */
export function canMatchTitle(app: App, title: MediaItem): boolean {
  return onAServer(title) && canIdentify(title) && planAllowed(matchPlanFor(app, title));
}

/** The search on the plan's primary server ([text]: the search box). */
export async function searchCandidates(app: App, steps: MatchStep[], text: string): Promise<{ candidates: MatchCandidate[]; failure?: MatchFailure }> {
  const primary = steps.filter((s) => s.primary)[0];
  const svc = primary ? serviceFor(app, primary) : null;
  if (!primary || !svc) return { candidates: [], failure: "forbidden" };
  const q = parseMatchQuery(text);
  if (!isSearchable(q)) return { candidates: [] };
  try { return { candidates: await svc.search(primary.item, q) }; } catch (e) { return { candidates: [], failure: matchFailure(e) }; }
}

/** Run [req] on every server of [steps]; then the library caches are dropped (any server took it). */
export async function runMatchFor(app: App, steps: MatchStep[], req: MatchRequest): Promise<MatchResult[]> {
  const results = await runMatch(steps, (s) => serviceFor(app, s), req);
  if (results.some((r) => r.ok)) libraryChanged();
  return results;
}

/**
 * [title] loaded again after a match: every copy fresh from its server, plus the titles the
 * other servers have under the same ids, merged as Home merges them (TitleIdentity). The group
 * holding the title's own copy is returned (null: its server didn't answer).
 */
export async function reloadTitle(app: App, title: MediaItem): Promise<MediaItem | null> {
  if (app.demo) return title;
  const copies = (title.versions && title.versions.length ? title.versions : [title]).filter(onAServer);
  const apis = app.apis();
  const apiOf = (c: MediaItem) => apis.filter((a) => a.kind === c.kind && cfgServerId(a.cfg as ServerConfig) === c.serverId)[0];
  const fresh = (await Promise.all(copies.map((c): Promise<MediaItem | null> => {
    const api = apiOf(c);
    return api ? api.item(c.id).then((x): MediaItem | null => (x ? { ...x, positionMs: x.positionMs ?? c.positionMs } : null), () => null) : Promise.resolve(null);
  }))).filter((x): x is MediaItem => !!x);
  const own = fresh.filter((x) => serverOf(x) === serverOf(title))[0];
  if (!own) return null;
  const ids: Record<string, string> = {};
  fresh.forEach((x) => { for (const k of Object.keys(x.providerIds)) if (!ids[k]) ids[k] = x.providerIds[k]; });
  const have = fresh.map(serverOf);
  const found = Object.keys(ids).length === 0 ? [] : ([] as MediaItem[]).concat(...await Promise.all(apis.map((a) => {
    if (have.indexOf(keyOf(a.kind, cfgServerId(a.cfg as ServerConfig))) >= 0) return Promise.resolve([] as MediaItem[]);
    const q = a instanceof JellyfinApi ? a.byAnyProviderIds([ids], 20)
      : a instanceof PlexApi ? a.byGuids(Object.keys(ids).map((k) => `${k}://${ids[k]}`)) : Promise.resolve([] as MediaItem[]);
    return q.catch(() => [] as MediaItem[]);
  })));
  const all = [own].concat(fresh.filter((x) => x !== own), found.filter((x) => family(x.type) === family(own.type)));
  const groups = mergeTitles(all);
  return groups.filter((g) => serverOf(g) === serverOf(own) || (g.versions ?? []).some((v) => v.key === own.key))[0] ?? own;
}

// ── ?demo: fictional servers that answer at once ───────────────────────────────────────────

const DEMO_ALTS: Array<[string, string]> = [
  ["midnight-atlas", "A paper-folding girl and a clockwork fox follow a star map that only appears on the darkest night of the year."],
  ["kite-season", "A grandfather and his granddaughter enter the windiest kite festival on the coast with a kite made from old maps."],
];

/** Demo candidates for [item] and [text]: the title itself first, then two near misses. */
export function demoCandidates(item: MediaItem, text: string): MatchCandidate[] {
  const q = parseMatchQuery(text);
  const slug = (item.poster ?? "").replace(/^demo:poster\//, "") || "glass-orchard";
  const name = q.title || item.title;
  const year = q.year ?? item.year;
  const ids = { imdb: q.ids.imdb ?? "tt9000101", tmdb: q.ids.tmdb ?? "990101" };
  return [
    { key: "demo:1", name, year, overview: item.overview, poster: `demo:poster/${slug}`, providerIds: ids, source: "TheMovieDb", score: 100, payload: "demo:1" },
    { key: "demo:2", name: `${name}: Director's Cut`, year: year ? year + 1 : undefined, overview: DEMO_ALTS[0][1], poster: `demo:poster/${DEMO_ALTS[0][0]}`, providerIds: { tmdb: "990102" }, source: "TheMovieDb", score: 72, payload: "demo:2" },
    { key: "demo:3", name: `The ${name.replace(/^The /, "")} Story`, year: year ? year - 3 : undefined, overview: DEMO_ALTS[1][1], poster: `demo:poster/${DEMO_ALTS[1][0]}`, providerIds: { imdb: "tt9000103" }, source: "The Open Movie Database", score: 41, payload: "demo:3" },
  ];
}

function demoService(kind: "plex" | "jellyfin"): MatchService {
  const wait = <T>(v: T) => new Promise<T>((r) => setTimeout(() => r(v), 350));
  return {
    kind, serverId: `demo-${kind}`, serverName: kind === "plex" ? "Home Server" : "Media Room",
    canMatch: () => Promise.resolve(true),
    search: (item, q) => wait(demoCandidates(item, q.title ? `${q.title}${q.year ? " " + q.year : ""}` : q.ids.imdb ?? q.ids.tmdb ?? "")),
    apply: () => wait(undefined),
    refresh: () => wait(undefined),
    unmatch: () => wait(undefined),
    currentIds: () => wait({ imdb: "tt9000101" }),
  };
}
