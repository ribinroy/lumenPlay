/** Identify / Fix Match: query parsing, candidate parsers, the Plex / Jellyfin services (fetch faked), the planner. */
import { afterEach, describe, expect, it, vi } from "vitest";
import { JellyfinMatchService, parseRemoteSearch, remoteSearchBody } from "../src/api/jellyfinMatch";
import { defaultQueryText, failureText, MatchError, matchFailure, parseMatchQuery, type MatchCandidate, type MatchService } from "../src/api/match";
import { parsePlexMatches, plexOwned, plexSearchTitle, PlexMatchService } from "../src/api/plexMatch";
import { HttpError } from "../src/http";
import { allOk, pickSameTitle, planAllowed, planMatch, planServers, resultLine, runMatch, type MatchStep } from "../src/matchPlan";
import type { MediaItem } from "../src/model";

const id = { product: "LumenPlay", version: "0", deviceName: "t", deviceId: "d" };
const plexCfg = { kind: "plex" as const, baseUrl: "http://plex:32400", token: "ptok", machineId: "m1", serverName: "Home Server", userName: "u", accountToken: "acct" };
const jfCfg = { kind: "jellyfin" as const, baseUrl: "http://jf:8096", token: "jtok", userId: "u1", serverId: "s1", serverName: "Media Room", userName: "u" };

const item = (o: Partial<MediaItem>): MediaItem => ({ key: "k", kind: "plex", serverId: "m1", serverName: "Home Server", id: "42", type: "movie", title: "T", providerIds: {}, ...o });

describe("the search box (parseMatchQuery)", () => {
  it("title + trailing year, with or without brackets", () => {
    expect(parseMatchQuery("Thuppakki 2012")).toEqual({ title: "Thuppakki", year: 2012, ids: {} });
    expect(parseMatchQuery("  Thuppakki (2012) ")).toEqual({ title: "Thuppakki", year: 2012, ids: {} });
    expect(parseMatchQuery("Blade Runner 2049", 2026)).toEqual({ title: "Blade Runner 2049", ids: {} }); // a future year: part of the title
    expect(parseMatchQuery("Dune 2021", 2026)).toEqual({ title: "Dune", year: 2021, ids: {} });
    expect(parseMatchQuery("1917")).toEqual({ title: "1917", ids: {} }); // nothing before it: the title
    expect(parseMatchQuery("Indian Soldier Never On Holiday")).toEqual({ title: "Indian Soldier Never On Holiday", ids: {} });
  });
  it("pasted ids and links", () => {
    expect(parseMatchQuery("tt2187153")).toEqual({ title: "", ids: { imdb: "tt2187153" } });
    expect(parseMatchQuery("https://www.imdb.com/title/TT2187153/")).toEqual({ title: "", ids: { imdb: "tt2187153" } });
    expect(parseMatchQuery("tmdb:136283")).toEqual({ title: "", ids: { tmdb: "136283" } });
    expect(parseMatchQuery("tmdb 136283")).toEqual({ title: "", ids: { tmdb: "136283" } });
    expect(parseMatchQuery("https://www.themoviedb.org/movie/136283-thuppakki")).toEqual({ title: "", ids: { tmdb: "136283" } });
    expect(parseMatchQuery("tvdb-81189")).toEqual({ title: "", ids: { tvdb: "81189" } });
  });
  it("pre-filled with the title and year", () => {
    expect(defaultQueryText(item({ title: "Thuppakki", year: 2012 }))).toBe("Thuppakki 2012");
    expect(defaultQueryText(item({ title: "Pilot", type: "episode", seriesTitle: "Northern Static" }))).toBe("Northern Static");
  });
});

describe("candidate parsers", () => {
  it("Plex SearchResult: guid, name, year, summary, poster (relative → server transcode), legacy guid ids", () => {
    const c = parsePlexMatches({ MediaContainer: { SearchResult: [
      { guid: "plex://movie/5d77", name: "Thuppakki", year: 2012, score: 100, thumb: "https://metadata-static.plex.tv/p.jpg", summary: "A captain on leave…" },
      { guid: "com.plexapp.agents.imdb://tt2187153?lang=en", name: "Thuppakki", year: 2012, thumb: "/library/metadata/1/thumb" },
      { guid: "plex://movie/5d77", name: "dup" },
      { name: "no guid" },
    ] } }, plexCfg);
    expect(c.map((x) => [x.key, x.name, x.year, x.score, x.source])).toEqual([
      ["plex://movie/5d77", "Thuppakki", 2012, 100, "Plex"],
      ["com.plexapp.agents.imdb://tt2187153?lang=en", "Thuppakki", 2012, undefined, "imdb"],
    ]);
    expect(c[0].poster).toBe("https://metadata-static.plex.tv/p.jpg");
    expect(c[0].overview).toBe("A captain on leave…");
    expect(c[0].providerIds).toEqual({});
    expect(c[1].providerIds).toEqual({ imdb: "tt2187153" });
    expect(c[1].poster).toContain("http://plex:32400/photo/:/transcode?");
    expect(c[1].poster).toContain("X-Plex-Token=ptok");
    expect(c[0].payload).toBe("plex://movie/5d77");
  });
  it("Jellyfin RemoteSearchResult: ids, year (else PremiereDate), image, provider; the raw result kept", () => {
    const raw = [
      { Name: "Thuppakki", ProductionYear: 2012, ProviderIds: { Tmdb: "136283", Imdb: "tt2187153" }, ImageUrl: "https://image.tmdb.org/t/p/original/x.jpg", SearchProviderName: "TheMovieDb", Overview: "Jagadish…" },
      { Name: "Thuppakki", PremiereDate: "2012-11-13T00:00:00Z", ProviderIds: { Imdb: "tt2187153" }, SearchProviderName: "The Open Movie Database" },
      { Name: "" },
    ];
    const c = parseRemoteSearch(raw);
    expect(c.map((x) => [x.name, x.year, x.source, x.providerIds])).toEqual([
      ["Thuppakki", 2012, "TheMovieDb", { imdb: "tt2187153", tmdb: "136283" }],
      ["Thuppakki", 2012, "The Open Movie Database", { imdb: "tt2187153" }],
    ]);
    expect(c[0].poster).toBe("https://image.tmdb.org/t/p/original/x.jpg");
    expect(c[0].payload).toBe(raw[0]);
    expect(parseRemoteSearch({})).toEqual([]);
  });
  it("Plex id search title; plex.tv ownership", () => {
    expect(plexSearchTitle({ title: "", ids: { imdb: "tt1" } })).toBe("imdb-tt1");
    expect(plexSearchTitle({ title: "", ids: { tmdb: "5" } })).toBe("tmdb-5");
    expect(plexSearchTitle({ title: "X", ids: {} })).toBe("X");
    expect(plexOwned([{ clientIdentifier: "m1", owned: true }], "m1")).toBe(true);
    expect(plexOwned([{ clientIdentifier: "m1", owned: false }], "m1")).toBe(false);
    expect(plexOwned([{ clientIdentifier: "m2", owned: true }], "m1")).toBeNull();
  });
  it("Jellyfin RemoteSearch body", () => {
    expect(remoteSearchBody(item({ id: "abc" }), { title: "Thuppakki", year: 2012, ids: {} }))
      .toEqual({ SearchInfo: { Name: "Thuppakki", Year: 2012, ProviderIds: {} }, ItemId: "abc", IncludeDisabledProviders: true });
    expect(remoteSearchBody(item({ id: "abc" }), { title: "", ids: { imdb: "tt1", tmdb: "2" } }))
      .toEqual({ SearchInfo: { ProviderIds: { Imdb: "tt1", Tmdb: "2" } }, ItemId: "abc", IncludeDisabledProviders: true });
  });
  it("errors → reasons → texts", () => {
    expect(matchFailure(new HttpError(403, ""))).toBe("forbidden");
    expect(matchFailure(new HttpError(401, ""))).toBe("forbidden");
    expect(matchFailure(new HttpError(404, ""))).toBe("notFound");
    expect(matchFailure(new HttpError(0, "timeout"))).toBe("offline");
    expect(matchFailure(new TypeError("Failed to fetch"))).toBe("offline");
    expect(matchFailure(new MatchError("noIds"))).toBe("noIds");
    expect(matchFailure(new HttpError(500, ""))).toBe("failed");
    expect(failureText("jellyfin", "forbidden")).toBe("needs an admin user");
    expect(failureText("plex", "forbidden")).toBe("needs the server owner");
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
  it("search by title + year, by id; apply, refresh, unmatch are PUTs with the server token", async () => {
    const calls = stub({
      "GET plex:32400/library/metadata/42/matches": { MediaContainer: { SearchResult: [{ guid: "plex://movie/5d77", name: "Thuppakki", year: 2012 }] } },
      "PUT plex:32400/library/metadata/42/match": null,
      "PUT plex:32400/library/metadata/42/refresh": null,
      "PUT plex:32400/library/metadata/42/unmatch": null,
    });
    const svc = new PlexMatchService(plexCfg, id);
    const it42 = item({});
    const c = await svc.search(it42, parseMatchQuery("Thuppakki 2012"));
    expect(c[0].name).toBe("Thuppakki");
    expect(calls[0].query).toEqual({ manual: "1", title: "Thuppakki", year: "2012" });
    expect(calls[0].headers["X-Plex-Token"]).toBe("ptok");
    await svc.search(it42, parseMatchQuery("tt2187153"));
    expect(calls[1].query).toEqual({ manual: "1", title: "imdb-tt2187153" });
    await svc.apply(it42, c[0]);
    expect([calls[2].method, calls[2].path, calls[2].query]).toEqual(["PUT", "plex:32400/library/metadata/42/match", { guid: "plex://movie/5d77", name: "Thuppakki", year: "2012" }]);
    await svc.refresh(it42);
    await svc.unmatch(it42);
    expect(calls.slice(3).map((x) => `${x.method} ${x.path}`)).toEqual(["PUT plex:32400/library/metadata/42/refresh", "PUT plex:32400/library/metadata/42/unmatch"]);
  });
  it("a refused write throws (403 → forbidden); ownership from plex.tv", async () => {
    stub({
      "PUT plex:32400/library/metadata/42/unmatch": () => new Response("", { status: 403 }),
      "GET plex.tv/api/v2/resources": [{ clientIdentifier: "m1", owned: false }],
    });
    const svc = new PlexMatchService(plexCfg, id);
    await expect(svc.unmatch(item({}))).rejects.toMatchObject({ status: 403 });
    expect(await svc.canMatch()).toBe(false);
    stub({ "GET plex.tv/api/v2/resources": [{ clientIdentifier: "m1", owned: true }] });
    expect(await svc.canMatch()).toBe(true);
  });
  it("current ids after a match (includeGuids)", async () => {
    stub({ "GET plex:32400/library/metadata/42": { MediaContainer: { Metadata: [{ ratingKey: "42", type: "movie", title: "Thuppakki", Guid: [{ id: "imdb://tt2187153" }, { id: "tmdb://136283" }] }] } } });
    expect(await new PlexMatchService(plexCfg, id).currentIds(item({}))).toEqual({ imdb: "tt2187153", tmdb: "136283" });
  });
});

describe("JellyfinMatchService", () => {
  it("RemoteSearch POST (Movie / Series), Apply with the raw result, Refresh, Unmatch posts the DTO with no ids", async () => {
    const result = { Name: "Thuppakki", ProductionYear: 2012, ProviderIds: { Tmdb: "136283" }, SearchProviderName: "TheMovieDb" };
    const calls = stub({
      "POST jf:8096/Items/RemoteSearch/Movie": [result],
      "POST jf:8096/Items/RemoteSearch/Series": [],
      "POST jf:8096/Items/RemoteSearch/Apply/a1": null,
      "POST jf:8096/Items/a1/Refresh": null,
      "GET jf:8096/Users/u1/Items/a1": { Id: "a1", Name: "Indian Soldier", ProviderIds: { Imdb: "tt0000001" }, Genres: ["Action"] },
      "POST jf:8096/Items/a1": null,
    });
    const svc = new JellyfinMatchService(jfCfg, id);
    const a1 = item({ kind: "jellyfin", id: "a1", serverId: "s1" });
    const c = await svc.search(a1, parseMatchQuery("Thuppakki 2012"));
    expect(calls[0].body).toEqual({ SearchInfo: { Name: "Thuppakki", Year: 2012, ProviderIds: {} }, ItemId: "a1", IncludeDisabledProviders: true });
    expect(calls[0].headers["X-Emby-Token"]).toBe("jtok");
    await svc.search({ ...a1, type: "show" }, parseMatchQuery("x"));
    expect(calls[1].path).toBe("jf:8096/Items/RemoteSearch/Series");
    await svc.apply(a1, c[0]);
    expect([calls[2].method, calls[2].path, calls[2].query, calls[2].body]).toEqual(["POST", "jf:8096/Items/RemoteSearch/Apply/a1", { ReplaceAllImages: "true" }, result]);
    await svc.refresh(a1);
    expect(calls[3].query.MetadataRefreshMode).toBe("FullRefresh");
    expect(calls[3].query.ReplaceAllMetadata).toBe("false");
    await svc.unmatch(a1);
    expect(calls[5].method + " " + calls[5].path).toBe("POST jf:8096/Items/a1");
    expect(calls[5].body).toEqual({ Id: "a1", Name: "Indian Soldier", ProviderIds: {}, Genres: ["Action"] });
  });
  it("admins only", async () => {
    stub({ "GET jf:8096/Users/u1": { Policy: { IsAdministrator: false } } });
    const svc = new JellyfinMatchService(jfCfg, id);
    expect(await svc.canMatch()).toBe(false);
    stub({ "GET jf:8096/Users/u1": { Policy: { IsAdministrator: true } } });
    expect(await svc.canMatch()).toBe(true);
    stub({});
    expect(await svc.canMatch()).toBe(false); // can't tell: hidden
  });
});

// ── the cross-server planner ───────────────────────────────────────────────────────────────

const plexCopy = item({ key: "plex:m1:42", title: "Indian Soldier Never On Holiday", year: 2012, providerIds: { imdb: "tt0000001" } });
const jfCopy = item({ key: "jellyfin:s1:a1", kind: "jellyfin", serverId: "s1", serverName: "Media Room", id: "a1", title: "Indian Soldier Never On Holiday", year: 2012, providerIds: { imdb: "tt0000001" } });
const merged: MediaItem = { ...plexCopy, versions: [plexCopy, jfCopy] };

/** A fake MatchService that logs calls; [results] = what its search returns; [fail] = per-op errors. */
function fake(kind: "plex" | "jellyfin", log: string[], results: MatchCandidate[] = [], fail: Record<string, Error> = {}, ids: Record<string, string> = {}): MatchService {
  const go = (op: string, extra = "") => { log.push(`${kind} ${op}${extra}`); if (fail[op]) throw fail[op]; };
  return {
    kind, serverId: kind === "plex" ? "m1" : "s1", serverName: kind === "plex" ? "Home Server" : "Media Room",
    canMatch: async () => true,
    search: async (_i, q) => { go("search", " " + (q.title || JSON.stringify(q.ids))); return results; },
    apply: async (_i, c) => go("apply", " " + c.key),
    refresh: async () => go("refresh"),
    unmatch: async () => go("unmatch"),
    currentIds: async () => { go("ids"); return ids; },
  };
}
const cand = (key: string, name: string, year: number, providerIds: Record<string, string> = {}): MatchCandidate => ({ key, name, year, providerIds, payload: key });

describe("planMatch / runMatch (every server that has the title)", () => {
  it("one step per server, the title's own server first; not-allowed servers are kept for the result", () => {
    const steps = planMatch(merged, () => true);
    expect(steps.map((s) => [s.kind, s.primary, s.allowed])).toEqual([["plex", true, true], ["jellyfin", false, true]]);
    expect(planServers(steps)).toBe("Plex and Jellyfin");
    // the Plex user isn't the owner: Jellyfin searches first
    const jfFirst = planMatch(merged, (server) => server.indexOf("jellyfin") === 0);
    expect(jfFirst.map((s) => [s.kind, s.primary, s.allowed])).toEqual([["jellyfin", true, true], ["plex", false, false]]);
    expect(planAllowed(planMatch(merged, () => false))).toBe(false);
    // episodes, collections, Watchlist-only titles: nothing to plan
    expect(planMatch(item({ type: "episode" }), () => true)).toEqual([]);
    expect(planMatch(item({ type: "collection" }), () => true)).toEqual([]);
    expect(planMatch(item({ serverId: "plex-watchlist" }), () => true)).toEqual([]);
  });

  it("identify: the candidate on the primary, the same ids on the other copy", async () => {
    const log: string[] = [];
    const picked = cand("plex://movie/5d77", "Thuppakki", 2012, { imdb: "tt2187153", tmdb: "136283" });
    const jf = fake("jellyfin", log, [cand("tmdb:x", "Thuppakki", 2012, { tmdb: "136283" })]);
    const steps = planMatch(merged, () => true);
    const res = await runMatch(steps, (s) => (s.kind === "plex" ? fake("plex", log) : jf), { action: "identify", candidate: picked });
    expect(log).toEqual(["plex apply plex://movie/5d77", 'jellyfin search {"imdb":"tt2187153","tmdb":"136283"}', "jellyfin apply tmdb:x"]);
    expect(resultLine(res)).toBe("Plex ✓ · Jellyfin ✓");
    expect(allOk(res)).toBe(true);
  });

  it("identify with a Plex-agent candidate (no ids): the ids Plex reports after the match", async () => {
    const log: string[] = [];
    const steps = planMatch(merged, () => true);
    const plex = fake("plex", log, [], {}, { imdb: "tt2187153" });
    const jf = fake("jellyfin", log, [cand("omdb:1", "Thuppakki", 2012, { imdb: "tt2187153" })]);
    const res = await runMatch(steps, (s) => (s.kind === "plex" ? plex : jf), { action: "identify", candidate: cand("plex://movie/5d77", "Thuppakki", 2012) });
    expect(log).toEqual(["plex apply plex://movie/5d77", "plex ids", 'jellyfin search {"imdb":"tt2187153"}', "jellyfin apply omdb:1"]);
    expect(resultLine(res)).toBe("Plex ✓ · Jellyfin ✓");
  });

  it("per-server errors: a non-admin Jellyfin, a failing write, no ids to match on", async () => {
    const log: string[] = [];
    const forbidden = await runMatch(planMatch(merged, (s) => s.indexOf("plex") === 0), (s) => fake(s.kind as "plex", log), { action: "refresh" });
    expect(resultLine(forbidden)).toBe("Plex ✓ · Jellyfin ✕ needs an admin user");
    expect(log).toEqual(["plex refresh"]); // no request to the server we may not change
    const refused = await runMatch(planMatch(merged, () => true), (s) => fake(s.kind as "plex", [], [], s.kind === "jellyfin" ? { unmatch: new HttpError(403, "") } : {}), { action: "unmatch" });
    expect(resultLine(refused)).toBe("Plex ✓ · Jellyfin ✕ needs an admin user");
    expect(allOk(refused)).toBe(false);
    const noIds = await runMatch(planMatch(merged, () => true), (s) => fake(s.kind as "plex", []), { action: "identify", candidate: cand("plex://x", "X", 2000) });
    expect(resultLine(noIds)).toBe("Plex ✓ · Jellyfin ✕ no IMDb / TMDb id to match on");
    const offline = await runMatch(planMatch(merged, () => true), (s) => (s.kind === "plex" ? fake("plex", []) : null), { action: "refresh" });
    expect(resultLine(offline)).toBe("Plex ✓ · Jellyfin ✕ server didn't answer");
  });

  it("pickSameTitle: ids first, then name + year for id-less results, then the top id-search hit", () => {
    const a = cand("a", "Thuppakki", 2012, { tmdb: "1" });
    const b = cand("b", "Thuppakki", 2013);
    const z = cand("z", "Something Else", 1999);
    expect(pickSameTitle([b, a], { tmdb: "1" }, "Thuppakki", 2012, true)).toBe(a);
    expect(pickSameTitle([z, b], { imdb: "tt9" }, "Thuppakki", 2012, false)).toBe(b);
    expect(pickSameTitle([z], { imdb: "tt9" }, "Thuppakki", 2012, false)).toBeNull();
    expect(pickSameTitle([z], { imdb: "tt9" }, "Thuppakki", 2012, true)).toBe(z);
    expect(pickSameTitle([cand("q", "Q", 1, { imdb: "tt8" })], { imdb: "tt9" }, "Q", 1, true)).toBeNull();
  });

  it("a single-server title is a single step", async () => {
    const steps: MatchStep[] = planMatch(jfCopy, () => true);
    expect(steps.length).toBe(1);
    const log: string[] = [];
    expect(resultLine(await runMatch(steps, () => fake("jellyfin", log), { action: "unmatch" }))).toBe("Jellyfin ✓");
  });
});
