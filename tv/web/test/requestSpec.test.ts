import { readFileSync } from "fs";
import { join } from "path";
import { describe, expect, it } from "vitest";
import { REQUEST_SERVER, type MediaItem, type RequestState } from "../src/model";
import { candidates, encodeQuery, signInError } from "../src/requests/client";
import { parseDetails, parseInfo, parseRequests, parseTitles } from "../src/requests/parser";
import * as R from "../src/requests/rules";

// spec/cases/requests.json against the web port (Android: core RequestSpecTest.kt).
const spec = JSON.parse(readFileSync(join(__dirname, "..", "..", "..", "spec", "cases", "requests.json"), "utf8"));
const orNull = <T>(x: T | undefined | null): T | null => x ?? null;

const title = (o: { type: string; title: string; year: number; ids: Record<string, string>; state?: RequestState }, mine: boolean): MediaItem => ({
  key: `k:${o.type}:${o.title}:${o.year}:${mine}`, kind: mine ? "jellyfin" : "plex", serverId: mine ? REQUEST_SERVER : "s", serverName: "", id: `${o.type}:${o.ids.tmdb}`,
  type: o.type === "tv" ? "show" : "movie", title: o.title, year: o.year, providerIds: o.ids, request: o.state,
});

describe("requests spec", () => {
  it("states", () => {
    for (const c of spec.titleState) expect(R.titleState(c.media, c.requests, !!c.is4k, c.seerr !== false), c.name).toBe(c.expect);
    for (const c of spec.requestState) expect(R.requestState(c.status, c.media), JSON.stringify(c)).toBe(c.expect);
  });
  it("permissions and cancelling", () => {
    for (const c of spec.allowed) expect(R.allowed(c.permissions, c.type === "tv", c.is4k, { movies4k: !!c.movies4k, series4k: !!c.series4k }), c.name).toBe(c.expect);
    for (const c of spec.cancellable) expect(R.cancellable(c.request, { id: 7, name: "A", permissions: c.permissions }), c.name).toBe(c.expect);
  });
  it("not owned", () => {
    for (const c of spec.notOwned) expect(R.notOwned(c.titles.map((t: never) => title(t, true)), c.owned.map((t: never) => title(t, false))).map((t) => t.id), c.name).toEqual(c.expect);
  });
  it("season picker", () => {
    for (const c of spec.pick) {
      const out = R.pick(c.picked, c.open, c.season);
      expect(out.slice().sort((a, b) => a - b), c.name).toEqual(c.expect);
      expect(R.pickLabel(out, c.open), c.name).toBe(c.label);
    }
  });
  it("texts", () => {
    for (const [s, t] of spec.labels) expect(R.stateLabel(s)).toBe(t);
    for (const [s, t] of spec.explain) expect(R.explain(s)).toBe(t);
    for (const c of spec.cardLine) expect(R.requestCardLine(c.type === "tv", c.year, c.state)).toBe(c.expect);
    for (const c of spec.requestLine) expect(R.requestLine(c.seasons, c.is4k)).toBe(c.expect);
    for (const c of spec.quotaLine) expect(R.quotaLine(c.quota, c.tv)).toBe(c.expect);
    for (const c of spec.errors) expect(R.errorText(c.code, c.message)).toBe(c.expect);
    for (const c of spec.signInErrors) expect(signInError(c.code, c.message, !!c.local)).toBe(c.expect);
    for (const c of spec.query) expect(encodeQuery(c.text)).toBe(c.expect);
    for (const c of spec.addresses) expect(candidates(c.typed), c.typed).toEqual(c.expect);
  });
  it("server info", () => {
    for (const c of spec.servers) expect(parseInfo("http://nas:5055", c.status, c.public), c.name).toEqual({ url: "http://nas:5055", ...c.expect });
  });
  it("search results", () => {
    expect(parseTitles(spec.titles.json, true).map((t) => ({
      id: t.id, title: t.title, year: orNull(t.year), poster: orNull(t.poster), state: t.request, tmdb: t.providerIds.tmdb, tvdb: orNull(t.providerIds.tvdb),
    }))).toEqual(spec.titles.expect);
  });
  it("details", () => {
    for (const c of spec.details) {
      const t = parseDetails(c.json, R.parseRef(c.ref) as R.RequestRef, { seerr: true, specials: false });
      const i = t.item;
      expect({
        title: i.title, year: i.year, minutes: orNull(i.durationMs && i.durationMs / 60_000), contentRating: orNull(i.rating), rating: orNull(i.score), genres: i.genres,
        imdb: orNull(i.providerIds.imdb), tvdb: orNull(i.providerIds.tvdb), poster: orNull(i.poster), backdrop: orNull(i.backdrop),
        cast: (i.people ?? []).map((p) => [p.name, orNull(p.role), orNull(p.photo)]), state: t.state, state4k: t.state4k,
        seasons: t.seasons.map((s) => [s.number, s.name, s.episodes, s.state, s.state4k]),
        open: R.openSeasons(t, false).map((s) => s.number), open4k: R.openSeasons(t, true).map((s) => s.number),
      }, c.name).toEqual(c.expect);
    }
  });
  it("my requests", () => {
    expect(parseRequests(spec.requests.json).map((l) => ({ id: l.entry.id, ref: R.refId(l.ref), is4k: l.entry.is4k, seasons: l.entry.seasons, status: l.entry.status, media: l.mediaStatus }))).toEqual(spec.requests.expect);
  });
});
