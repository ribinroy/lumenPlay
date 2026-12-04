/**
 * Identify / Fix Match: the services against a faked fetch (endpoints, methods, bodies, admin
 * checks), the cross-server run, and web-only details. The parsers' and planner's shared rules
 * are also replayed from spec/cases/identify.json (sharedSpec.test.ts).
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { JellyfinMatchService, parseRemoteSearch, remoteSearchBody } from "../src/api/jellyfinMatch";
import { errorMessage, MatchNotFound, parseMatchQuery, prefillQuery, skipMessage, type MatchCandidate, type MatchService } from "../src/api/match";
import { parsePlexMatches, plexIdTitle, PlexMatchService } from "../src/api/plexMatch";
import { HttpError } from "../src/http";
import { matchLead, matchSummary, matchTargets, pickCandidate, planMatch, runMatchPlan, serverNames } from "../src/matchPlan";
import type { MediaItem } from "../src/model";

const id = { product: "LumenPlay", version: "0", deviceName: "t", deviceId: "d" };
const plexCfg = { kind: "plex" as const, baseUrl: "http://plex:32400", token: "ptok", machineId: "m1", serverName: "Home Server", userName: "u" };
const jfCfg = { kind: "jellyfin" as const, baseUrl: "http://jf:8096", token: "jtok", userId: "u1", serverId: "s1", serverName: "Media Room", userName: "u" };

const item = (o: Partial<MediaItem>): MediaItem => ({ key: "plex:m1:42", kind: "plex", serverId: "m1", serverName: "Home Server", id: "42", type: "movie", title: "T", providerIds: {}, ...o });

describe("the search field", () => {
  it("title + bracketed year; ids and links; the prefill", () => {
    expect(parseMatchQuery("Thuppakki (2012)")).toEqual({ title: "Thuppakki", year: 2012, ids: {} });
    expect(parseMatchQuery("Thuppakki 2012")).toEqual({ title: "Thuppakki 2012", year: null, ids: {} }); // only a year in brackets counts
    expect(parseMatchQuery("https://www.imdb.com/title/TT2349460/")).toEqual({ title: null, year: null, ids: { imdb: "tt2349460" } });
    expect(parseMatchQuery("tmdb:136835")).toEqual({ title: null, year: null, ids: { tmdb: "136835" } });
    expect(prefillQuery("Thuppakki", 2012)).toBe("Thuppakki (2012)");
    expect(plexIdTitle({ imdb: "tt1", tmdb: "2" })).toBe("imdb-tt1");
    expect(plexIdTitle({ tvdb: "5" })).toBe("tvdb-5");
  });
  it("Plex relative thumbs and Jellyfin relative images are dropped (they'd need the token)", () => {
    expect(parsePlexMatches({ MediaContainer: { SearchResult: [{ guid: "plex://m/1", name: "A", thumb: "/library/metadata/1/thumb" }] } }, "plex:m1")[0].poster).toBeUndefined();
    expect(parseRemoteSearch([{ Name: "A", ImageUrl: "/Items/1/Images/Primary" }], "jellyfin:s1")[0].poster).toBeUndefined();
    expect(parseRemoteSearch([{ Name: "A" }], "emby:e")[0].source).toBe("Emby");
  });
  it("RemoteSearch body: name + year, or ids only", () => {
    expect(remoteSearchBody(item({ id: "abc" }), parseMatchQuery("Thuppakki (2012)")))
      .toEqual({ SearchInfo: { Name: "Thuppakki", Year: 2012, ProviderIds: {} }, ItemId: "abc", IncludeDisabledProviders: true });
    expect(remoteSearchBody(item({ id: "abc" }), { title: null, year: null, ids: { imdb: "tt1234567", tmdb: "2" } }))
      .toEqual({ SearchInfo: { ProviderIds: { Imdb: "tt1234567", Tmdb: "2" } }, ItemId: "abc", IncludeDisabledProviders: true });
  });
  it("error texts", () => {
    expect(errorMessage(new HttpError(403, ""), "jellyfin")).toBe("Your Jellyfin user isn't an administrator.");
    expect(errorMessage(new HttpError(401, ""), "plex")).toBe("Only the Plex server's owner can change matches.");
    expect(errorMessage(new HttpError(404, ""), "emby")).toBe("Emby doesn't have this title any more.");
    expect(errorMessage(new HttpError(500, ""), "plex")).toBe("Plex answered with an error (HTTP 500).");
    expect(errorMessage(new HttpError(0, "timeout"), "plex")).toBe("Couldn't reach Plex.");
    expect(errorMessage(new TypeError("Failed to fetch"), "jellyfin")).toBe("Couldn't reach Jellyfin.");
    expect(errorMessage(new MatchNotFound("jellyfin"), "jellyfin")).toBe("Jellyfin couldn't find this title by its id.");
    expect(skipMessage("no-shared-id", "emby")).toBe("No IMDb or TMDb id to find it on Emby.");
  });
});

// ── the services against a faked fetch ─────────────────────────────────────────────────────

interface Call { method: string; path: string; query: Record<string, string>; body?: unknown; headers: Record<string, string> }
function stub(routes: Record<string, unknown | ((c: Call) => Response)>): Call[] {
  const calls: Call[] = [];
  vi.stubGlobal("fetch", (url: string, init: { method?: string; body?: string; headers?: Record<string, string> }) => {
    const u = new URL(url);
    const query: Record<string, string> = {};
    u.searchParams.forEach((v, k) => { query[k] = v; });
    const call: Call = { method: init.method ?? "GET", path: u.host + u.pathname, query, body: init.body ? JSON.parse(init.body) : undefined, headers: init.headers ?? {} };
    calls.push(call);
    const r = routes[`${call.method} ${call.path}`];
    if (typeof r === "function") return Promise.resolve((r as (c: Call) => Response)(call));
    return Promise.resolve(r === undefined ? new Response("", { status: 404 }) : new Response(r === null ? "" : JSON.stringify(r), { status: 200 }));
  });
  return calls;
}
afterEach(() => vi.unstubAllGlobals());

describe("PlexMatchService", () => {
  it("search by title + year, by id; apply, refresh, unmatch are PUTs with the token in a header", async () => {
    const calls = stub({
      "GET plex:32400/library/metadata/42/matches": { MediaContainer: { SearchResult: [{ guid: "plex://movie/5d77", name: "Thuppakki", year: 2012 }] } },
      "PUT plex:32400/library/metadata/42/match": null,
      "PUT plex:32400/library/metadata/42/refresh": null,
      "PUT plex:32400/library/metadata/42/unmatch": null,
    });
    const svc = new PlexMatchService(plexCfg, id);
    expect(svc.server).toBe("plex:m1");
    const it42 = item({});
    const c = await svc.search(it42, parseMatchQuery("Thuppakki (2012)"));
    expect(c.map((x) => [x.server, x.name, x.year, x.ref])).toEqual([["plex:m1", "Thuppakki", 2012, "plex://movie/5d77"]]);
    expect(calls[0].query).toEqual({ manual: "1", title: "Thuppakki", year: "2012" });
    expect(calls[0].headers["X-Plex-Token"]).toBe("ptok");
    await svc.search(it42, parseMatchQuery("tt2349460"));
    expect(calls[1].query).toEqual({ manual: "1", title: "imdb-tt2349460" });
    await svc.apply(it42, c[0]);
    expect([calls[2].method, calls[2].path, calls[2].query]).toEqual(["PUT", "plex:32400/library/metadata/42/match", { guid: "plex://movie/5d77", name: "Thuppakki", year: "2012" }]);
    await svc.refresh(it42);
    await svc.unmatch(it42);
    expect(calls.slice(3).map((x) => `${x.method} ${x.path}`)).toEqual(["PUT plex:32400/library/metadata/42/refresh", "PUT plex:32400/library/metadata/42/unmatch"]);
    expect(calls.every((x) => x.path.indexOf("X-Plex-Token") < 0 && !x.query["X-Plex-Token"])).toBe(true);
  });
  it("owner / admin: GET /:/prefs answers; remembered; a refused write throws", async () => {
    const calls = stub({ "GET plex:32400/:/prefs": { MediaContainer: {} }, "PUT plex:32400/library/metadata/42/unmatch": () => new Response("", { status: 403 }) });
    const svc = new PlexMatchService(plexCfg, id);
    expect(await svc.canEdit()).toBe(true);
    expect(await svc.canEdit()).toBe(true);
    expect(calls.filter((c) => c.path.indexOf(":/prefs") >= 0)).toHaveLength(1);
    await expect(svc.unmatch(item({}))).rejects.toMatchObject({ status: 403 });
    stub({ "GET plex:32400/:/prefs": () => new Response("", { status: 401 }) });
    expect(await new PlexMatchService(plexCfg, id).canEdit()).toBe(false);
  });
});

describe("JellyfinMatchService", () => {
  it("RemoteSearch POST (Movie / Series), Apply with the raw result, Refresh, Unmatch posts the DTO with no ids", async () => {
    const result = { Name: "Thuppakki", ProductionYear: 2012, ProviderIds: { Tmdb: "136835" }, SearchProviderName: "TheMovieDb" };
    const calls = stub({
      "POST jf:8096/Items/RemoteSearch/Movie": [result],
      "POST jf:8096/Items/RemoteSearch/Series": [],
      "POST jf:8096/Items/RemoteSearch/Apply/a1": null,
      "POST jf:8096/Items/a1/Refresh": null,
      "GET jf:8096/Users/u1/Items/a1": { Id: "a1", Name: "Indian Soldier", ProviderIds: { Imdb: "tt0000001" }, Genres: ["Action"] },
      "POST jf:8096/Items/a1": null,
    });
    const svc = new JellyfinMatchService(jfCfg, id);
    expect(svc.server).toBe("jellyfin:s1");
    const a1 = item({ kind: "jellyfin", id: "a1", serverId: "s1" });
    const c = await svc.search(a1, parseMatchQuery("Thuppakki (2012)"));
    expect(calls[0].body).toEqual({ SearchInfo: { Name: "Thuppakki", Year: 2012, ProviderIds: {} }, ItemId: "a1", IncludeDisabledProviders: true });
    expect(calls[0].headers["X-Emby-Token"]).toBe("jtok");
    expect(c[0].ids).toEqual({ tmdb: "136835" });
    await svc.search({ ...a1, type: "show" }, parseMatchQuery("Dark"));
    expect(calls[1].path).toBe("jf:8096/Items/RemoteSearch/Series");
    await svc.apply(a1, c[0]);
    expect([calls[2].method, calls[2].path, calls[2].query, calls[2].body]).toEqual(["POST", "jf:8096/Items/RemoteSearch/Apply/a1", { ReplaceAllImages: "true" }, result]);
    await svc.refresh(a1);
    expect(calls[3].query).toEqual({ Recursive: "true", MetadataRefreshMode: "FullRefresh", ImageRefreshMode: "FullRefresh", ReplaceAllMetadata: "true", ReplaceAllImages: "true" });
    await svc.unmatch(a1);
    expect(calls[5].method + " " + calls[5].path).toBe("POST jf:8096/Items/a1");
    expect(calls[5].body).toEqual({ Id: "a1", Name: "Indian Soldier", ProviderIds: {}, Genres: ["Action"] });
  });
  it("administrators only; a server that can't answer isn't remembered", async () => {
    stub({ "GET jf:8096/Users/u1": { Policy: { IsAdministrator: false } } });
    expect(await new JellyfinMatchService(jfCfg, id).canEdit()).toBe(false);
    stub({ "GET jf:8096/Users/u1": { Policy: { IsAdministrator: true } } });
    const svc = new JellyfinMatchService(jfCfg, id);
    expect(await svc.canEdit()).toBe(true);
    vi.stubGlobal("fetch", () => Promise.reject(new TypeError("Failed to fetch")));
    const off = new JellyfinMatchService(jfCfg, id);
    expect(await off.canEdit()).toBe(false);
    stub({ "GET jf:8096/Users/u1": { Policy: { IsAdministrator: true } } });
    expect(await off.canEdit()).toBe(true); // asked again
  });
});

// ── the cross-server run ───────────────────────────────────────────────────────────────────

const plexCopy = item({ key: "plex:m1:42", title: "Indian Soldier Never On Holiday", year: 2012, providerIds: { imdb: "tt0000001" } });
const jfCopy = item({ key: "jellyfin:s1:a1", kind: "jellyfin", serverId: "s1", serverName: "Media Room", id: "a1", title: "Indian Soldier Never On Holiday", year: 2012, providerIds: { imdb: "tt0000001" } });

/** A fake MatchService that logs calls; [results] = what its search returns; [fail] = per-op errors. */
function fake(kind: "plex" | "jellyfin", log: string[], results: MatchCandidate[] = [], fail: Record<string, Error> = {}): MatchService {
  const go = (op: string, extra = "") => { log.push(`${kind} ${op}${extra}`); if (fail[op]) throw fail[op]; };
  return {
    kind, server: kind === "plex" ? "plex:m1" : "jellyfin:s1", serverName: kind,
    canEdit: async () => true,
    search: async (_t, q) => { go("search", " " + (q.title || JSON.stringify(q.ids))); return results; },
    apply: async (_t, c) => go("apply", " " + String(c.ref)),
    refresh: async () => go("refresh"),
    unmatch: async () => go("unmatch"),
  };
}
const cand = (server: string, ref: string, name: string, ids: Record<string, string> = {}): MatchCandidate => ({ server, name, ids, source: "x", ref });
const both = matchTargets([plexCopy, jfCopy]);
const all = () => true;

describe("runMatchPlan (every server that has the title)", () => {
  it("identify: the lead's candidate applied there, the other server looks it up by id and applies its own result", async () => {
    const log: string[] = [];
    expect(matchLead(both, all)?.kind).toBe("jellyfin"); // its candidates carry ids
    const chosen = cand("jellyfin:s1", "tmdb:136835", "Thuppakki", { imdb: "tt2349460", tmdb: "136835" });
    const plex = fake("plex", log, [cand("plex:m1", "plex://movie/5d77", "Thuppakki")]);
    const jf = fake("jellyfin", log);
    const res = await runMatchPlan(planMatch("identify", both, all, chosen), (s) => (s === "plex:m1" ? plex : jf));
    expect(log.sort()).toEqual(['jellyfin apply tmdb:136835', 'plex apply plex://movie/5d77', 'plex search {"imdb":"tt2349460","tmdb":"136835"}']);
    expect(matchSummary(res)).toBe("Plex ✓ · Jellyfin ✓");
  });

  it("per-server failures with their reason; the others still run", async () => {
    const notAdmin = await runMatchPlan(planMatch("refresh", both, (s) => s === "plex:m1"), (s) => fake(s === "plex:m1" ? "plex" : "jellyfin", []));
    expect(matchSummary(notAdmin)).toBe("Plex ✓ · Jellyfin ✗");
    expect(notAdmin[1].message).toBe("Your Jellyfin user isn't an administrator.");
    const refused = await runMatchPlan(planMatch("unmatch", both, all), (s) => (s === "plex:m1" ? fake("plex", [], [], { unmatch: new HttpError(500, "") }) : fake("jellyfin", [])));
    expect(matchSummary(refused)).toBe("Plex ✗ · Jellyfin ✓");
    expect(refused[0].message).toBe("Plex answered with an error (HTTP 500).");
    const chosen = cand("jellyfin:s1", "j", "Thuppakki", { imdb: "tt2349460" });
    const wrong = await runMatchPlan(planMatch("identify", both, all, chosen), (s) => (s === "plex:m1" ? fake("plex", [], [cand("plex:m1", "p", "Other", { imdb: "tt0000009" })]) : fake("jellyfin", [])));
    expect(wrong[0].message).toBe("Plex couldn't find this title by its id.");
    const gone = await runMatchPlan(planMatch("refresh", both, all), (s) => (s === "plex:m1" ? null : fake("jellyfin", [])));
    expect(gone[0].message).toBe("Not signed in to Plex.");
  });

  it("an episode card acts on its show; names for the sheet", () => {
    const ep = item({ type: "episode", id: "e1", seriesId: "s9", seriesTitle: "Dark", title: "Secrets" });
    expect(matchTargets([ep]).map((t) => [t.type, t.id, t.title, t.key])).toEqual([["show", "s9", "Dark", "plex:m1:s9"]]);
    expect(serverNames(both)).toBe("Plex and Jellyfin");
    expect(pickCandidate({ imdb: "tt1" }, [cand("p", "a", "A", { imdb: "tt2" }), cand("p", "b", "B")])?.ref).toBe("b");
  });
});
