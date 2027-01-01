/**
 * Identify / Fix Match, app side (the More menu on Details, the card menu) — Android's
 * MatchFixes: one MatchService per signed-in server, which servers this user may change (asked
 * once per session: Jellyfin / Emby admin, Plex owner) so the menus can decide synchronously,
 * the search on the lead server, the plan run over every server that has the title, and — after
 * a change — the caches dropped and the title read again from every server so its copies merge
 * (or split). `?demo`: fake services, so the flow is clickable with no server.
 */
import { kidsActive } from "./kidsState";
import { JellyfinApi } from "./api/jellyfin";
import { JellyfinMatchService } from "./api/jellyfinMatch";
import { errorMessage, isBlankQuery, parseMatchQuery, type MatchAction, type MatchCandidate, type MatchService } from "./api/match";
import { PlexApi } from "./api/plex";
import { PlexMatchService } from "./api/plexMatch";
import { copyOf } from "./titleFiles";
import type { App } from "./app";
import { demoLibrary } from "./demo";
import { onAServer } from "./library";
import { libraryChanged } from "./libraryEvents";
import { matchLead, matchTargets, planMatch, runMatchPlan, type ServerResult } from "./matchPlan";
import { KIND_LABEL, type MediaItem } from "./model";
import type { ServerConfig } from "./store";
import { family, idsMatch, mergeTitles, sameTitle, serverOf } from "./titleIdentity";

const cfgServer = (c: ServerConfig) => `${c.kind}:${c.kind === "plex" ? c.machineId : c.serverId}`;

/** Per server ("<kind>:<serverId>"): may this user change matches (this session's answers). */
const editableServers: Record<string, boolean> = {};
const asked: Record<string, Promise<void>> = {};
let services: { sig: string; list: MatchService[] } | null = null;

/** The match services of the signed-in, shown servers (demo: the two fictional servers). Kept while the sign-ins don't change. */
export function matchServices(app: App): MatchService[] {
  if (kidsActive()) return []; // not in Kids
  if (app.demo) return DEMO_SERVICES;
  const hidden = app.store.settings().hidden ?? [];
  const cfgs = app.store.servers().filter((c) => hidden.indexOf(c.kind) < 0);
  const sig = cfgs.map((c) => `${cfgServer(c)}@${c.baseUrl}#${c.token.length}`).join(",");
  if (!services || services.sig !== sig) {
    services = { sig, list: cfgs.map((c): MatchService => (c.kind === "plex" ? new PlexMatchService(c, app.identity) : new JellyfinMatchService(c, app.identity))) };
  }
  return services.list;
}

function serviceFor(app: App, server: string): MatchService | null {
  return matchServices(app).filter((s) => s.server === server)[0] ?? null;
}

/** Ask every server once per session whether this user may change matches; resolves when all answered. */
export function primeMatchCaps(app: App): Promise<void> {
  if (app.demo) return Promise.resolve();
  return Promise.all(matchServices(app).map((s) => {
    if (!asked[s.server]) asked[s.server] = s.canEdit().then((ok) => { editableServers[s.server] = ok; });
    return asked[s.server];
  })).then(() => undefined);
}

/** Tests: forget the session's answers. */
export function resetMatchCaps(): void {
  for (const k of Object.keys(editableServers)) delete editableServers[k];
  for (const k of Object.keys(asked)) delete asked[k];
  services = null;
}

/** May this user change matches on [server] (not answered yet: no — the actions appear once it has). */
export function matchAllowed(app: App, server: string): boolean { return app.demo || editableServers[server] === true; }

/** One target per server for [title] (a merged card: every copy is in `versions`). */
export function matchTargetsFor(title: MediaItem): MediaItem[] {
  const versions = title.versions && title.versions.length ? title.versions : [title];
  return matchTargets(versions.filter(onAServer));
}

/** The server whose search fills the candidate list (null: this user may change none). */
export function matchLeadFor(app: App, targets: MediaItem[]): MediaItem | null {
  return matchLead(targets, (s) => matchAllowed(app, s));
}

/** Show Identify / Refresh metadata / Unmatch for [title]? A movie / show (or an episode's show) the user may change somewhere. */
export function canMatchTitle(app: App, title: MediaItem): boolean {
  if (kidsActive()) return false;
  return onAServer(title) && !!matchLeadFor(app, matchTargetsFor(title));
}

/** Candidates from the lead server for [text] (the search field); [error] = the failure's text. */
export async function searchCandidates(app: App, targets: MediaItem[], text: string): Promise<{ candidates: MatchCandidate[]; error?: string }> {
  const lead = matchLeadFor(app, targets);
  if (!lead) return { candidates: [], error: "No server allows changing matches." };
  const svc = serviceFor(app, serverOf(lead));
  if (!svc) return { candidates: [], error: `Not signed in to ${KIND_LABEL[lead.kind]}.` };
  const q = parseMatchQuery(text);
  if (isBlankQuery(q)) return { candidates: [] };
  try { return { candidates: await svc.search(lead, q) }; } catch (e) { return { candidates: [], error: errorMessage(e, lead.kind) }; }
}

/** [action] on every target ([chosen] for Identify); the library caches are dropped once any server took it. Never throws. */
export async function runMatchFor(app: App, action: MatchAction, targets: MediaItem[], chosen?: MatchCandidate): Promise<ServerResult[]> {
  const steps = planMatch(action, targets, (s) => matchAllowed(app, s), chosen);
  const results = await runMatchPlan(steps, (s) => serviceFor(app, s));
  if (results.some((r) => r.ok)) libraryChanged();
  return results;
}

/**
 * [title] read again after a change: every copy fresh from its server, plus the titles the other
 * servers have under the same ids, merged as Home merges them (TitleIdentity) — Home's merge
 * predates the fix. The group holding the title's own copy is returned (null: its server didn't
 * answer). An episode card's title is its show after a match, so the show is what comes back.
 */
export async function reloadTitle(app: App, title: MediaItem): Promise<MediaItem | null> {
  if (app.demo) return title;
  const { fresh, found } = await copiesEverywhere(app, matchTargetsFor(title));
  const own = fresh.filter((x) => serverOf(x) === serverOf(title))[0] ?? fresh[0];
  if (!own) return null;
  const all = [own].concat(fresh.filter((x) => x !== own), found.filter((x) => family(x.type) === family(own.type)));
  return mergeTitles(all).filter((g) => g.key === own.key || (g.versions ?? []).some((v) => v.key === own.key))[0] ?? own;
}

/**
 * What Identify / Refresh / Unmatch on [title] acts on: its movie / show on EVERY server that
 * has it. A card carries only the copies its row knew (Continue Watching: the one
 * in progress), so its copies are read again and the other servers asked for the same ids — the
 * lookup [reloadTitle] does. Falls back to the card's own copies when the servers don't answer.
 */
export async function resolveMatchTargets(app: App, title: MediaItem): Promise<MediaItem[]> {
  const own = matchTargetsFor(title);
  if (!own.length) return own;
  if (app.demo) return demoMatchTargets(own);
  try {
    const { fresh, found } = await copiesEverywhere(app, own);
    // a copy that didn't load stays as the card had it
    const base = own.map((t) => fresh.filter((x) => serverOf(x) === serverOf(t))[0] ?? t);
    return matchTargets(base.concat(found.filter((x) => base.some((b) => idsMatch(b, x)))));
  } catch {
    return own;
  }
}

/**
 * [item] (a movie, show or episode) on every server that has it, one copy per server, its own
 * first — what Mark as watched / unwatched acts on (HomeRepository.copiesOf). The card's copies
 * are read again and the other servers asked for the same ids, as for Identify; the card's own
 * copies when the servers don't answer.
 */
export async function copiesOf(app: App, item: MediaItem): Promise<MediaItem[]> {
  const own = [item].concat((item.versions ?? []).filter((v) => v.type === item.type && serverOf(v) !== serverOf(item)));
  // (the entries of one server the title is known to have are all the title: two libraries)
  const twins = (item.versions ?? []).filter((v) => v.type === item.type).map(copyOf);
  const onePerServer = (list: MediaItem[]) => {
    const one = list.filter((x, i) => list.map(serverOf).indexOf(serverOf(x)) === i);
    return one.concat(twins.filter((v, i) => one.every((x) => x.key !== v.key) && twins.map((x) => x.key).indexOf(v.key) === i));
  };
  if (app.demo) {
    const lib = (["plex", "jellyfin"] as const).map((k) => demoLibrary(k)).reduce((a, l) => a.concat(l.movies, l.shows), [] as MediaItem[]);
    return onePerServer(own.concat(lib.filter((x) => x.type === item.type && own.some((b) => sameTitle(b, x)))));
  }
  try {
    const { fresh, found } = await copiesEverywhere(app, own);
    const base = own.map((t) => fresh.filter((x) => serverOf(x) === serverOf(t))[0] ?? t);
    return onePerServer(base.concat(found.filter((x) => x.type === item.type && base.some((b) => idsMatch(b, x)))));
  } catch {
    return onePerServer(own);
  }
}

/** Demo: the same title on the other fictional server (by id, else by title + year). */
function demoMatchTargets(own: MediaItem[]): MediaItem[] {
  const all = (["plex", "jellyfin"] as const).map((k) => demoLibrary(k)).reduce((a, l) => a.concat(l.movies, l.shows), [] as MediaItem[]);
  const base = own.map((t) => all.filter((x) => x.key === t.key)[0] ?? t);
  return matchTargets(base.concat(all.filter((x) => base.some((b) => sameTitle(b, x)))));
}

/** [copies] read fresh from their servers, plus what the servers without one have under the same provider ids. */
async function copiesEverywhere(app: App, copies: MediaItem[]): Promise<{ fresh: MediaItem[]; found: MediaItem[] }> {
  const apis = app.apis();
  const apiOf = (c: MediaItem) => apis.filter((a) => cfgServer(a.cfg as ServerConfig) === serverOf(c))[0];
  const fresh = (await Promise.all(copies.map((c): Promise<MediaItem | null> => {
    const api = apiOf(c);
    return api ? api.item(c.id).then((x): MediaItem | null => (x ? { ...x, positionMs: x.positionMs ?? c.positionMs } : null), () => null) : Promise.resolve(null);
  }))).filter((x): x is MediaItem => !!x);
  const ids: Record<string, string> = {};
  fresh.forEach((x) => { for (const k of Object.keys(x.providerIds)) if (!ids[k]) ids[k] = x.providerIds[k]; });
  const have = fresh.map(serverOf);
  const found = Object.keys(ids).length === 0 ? [] : ([] as MediaItem[]).concat(...await Promise.all(apis.map((a) => {
    if (have.indexOf(cfgServer(a.cfg as ServerConfig)) >= 0) return Promise.resolve([] as MediaItem[]);
    const q = a instanceof JellyfinApi ? a.byAnyProviderIds([ids], 20)
      : a instanceof PlexApi ? a.byGuids(Object.keys(ids).map((k) => `${k}://${ids[k]}`)) : Promise.resolve([] as MediaItem[]);
    return q.catch(() => [] as MediaItem[]);
  })));
  return { fresh, found };
}

// ── ?demo: fictional servers that answer after a short wait ─────────────────────────────────

const DEMO_ALTS: Array<[string, string]> = [
  ["midnight-atlas", "A paper-folding girl and a clockwork fox follow a star map that only appears on the darkest night of the year."],
  ["kite-season", "A grandfather and his granddaughter enter the windiest kite festival on the coast with a kite made from old maps."],
];

/** Demo candidates for [target] and [text] from [server]: the title itself first, then two near misses. */
export function demoCandidates(target: MediaItem, text: string, server: string): MatchCandidate[] {
  const q = parseMatchQuery(text);
  const slug = (target.poster ?? "").replace(/^demo:poster\//, "") || "glass-orchard";
  const name = q.title || target.title;
  const year = q.year ?? target.year;
  const ids: Record<string, string> = { imdb: q.ids.imdb ?? "tt9000101", tmdb: q.ids.tmdb ?? "990101" };
  const at = (n: number) => (year ? { year: year + n } : {});
  return [
    { server, name, ...at(0), overview: target.overview, poster: `demo:poster/${slug}`, ids, source: "TheMovieDb", ref: "demo:1" },
    { server, name: `${name}: Director's Cut`, ...at(1), overview: DEMO_ALTS[0][1], poster: `demo:poster/${DEMO_ALTS[0][0]}`, ids: { tmdb: "990102" }, source: "TheMovieDb", ref: "demo:2" },
    { server, name: `The ${name.replace(/^The /, "")} Story`, ...at(-3), overview: DEMO_ALTS[1][1], poster: `demo:poster/${DEMO_ALTS[1][0]}`, ids: { imdb: "tt9000103" }, source: "The Open Movie Database", ref: "demo:3" },
  ];
}

function demoService(kind: "plex" | "jellyfin"): MatchService {
  const wait = <T>(v: T) => new Promise<T>((r) => setTimeout(() => r(v), 350));
  const server = `${kind}:demo-${kind}`;
  return {
    kind, server, serverName: kind === "plex" ? "Home Server" : "Media Room",
    canEdit: () => Promise.resolve(true),
    search: (t, q) => wait(demoCandidates(t, q.title ? (q.year ? `${q.title} (${q.year})` : q.title) : q.ids.imdb ?? q.ids.tmdb ?? q.ids.tvdb ?? "", server)),
    apply: () => wait(undefined),
    refresh: () => wait(undefined),
    unmatch: () => wait(undefined),
  };
}

const DEMO_SERVICES = [demoService("plex"), demoService("jellyfin")];
