/**
 * Details' "More like this" (Android :core library/Similar.kt): the merge (also replayed from
 * spec/cases/similar.json in sharedSpec.test.ts), the two servers' endpoints against fetch fakes
 * (never a real server), the quiet fallback when Plex has no /similar, and the Details row in
 * demo mode (hidden when empty, OK opens the title, Back returns to the card).
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import { App } from "../src/app";
import { demoLibrary, demoSimilar } from "../src/demo";
import type { MediaItem } from "../src/model";
import { detailsScreen } from "../src/screens/details";
import { buildSimilar, loadSimilar, SIMILAR_LIMIT, type SimilarSource } from "../src/similar";
import { focusableAt } from "../src/ui/pointer";

const id = { deviceId: "dev-1", product: "LumenPlay", version: "1", deviceName: "TV" };
const plexCfg = { kind: "plex" as const, baseUrl: "http://plex:32400", token: "ptok", machineId: "m1", serverName: "Home Server", userName: "u" };
const jfCfg = { kind: "jellyfin" as const, baseUrl: "http://jf:8096", token: "jtok", userId: "u1", serverId: "s1", serverName: "Media Room", userName: "u" };

function it2(o: Partial<MediaItem> & { kind: MediaItem["kind"]; id: string }): MediaItem {
  const serverId = o.serverId ?? (o.kind === "plex" ? "m1" : "s1");
  return { key: `${o.kind}:${serverId}:${o.id}`, serverId, serverName: "S", type: "movie", title: o.id, providerIds: {}, ...o };
}

const PLEX_SIMILAR = {
  MediaContainer: {
    size: 4, Metadata: [
      { ratingKey: "301", type: "movie", title: "Alpha", year: 2001, Guid: [{ id: "imdb://tt0000002" }] },
      { ratingKey: "302", type: "movie", title: "Beta", year: 2002, Guid: [{ id: "imdb://tt0000003" }] },
      { ratingKey: "101", type: "movie", title: "Example Movie", year: 2010, Guid: [{ id: "imdb://tt0000001" }] },
      { ratingKey: "303", type: "show", title: "A Show", year: 2003 },
    ],
  },
};
const JF_SIMILAR = {
  Items: [
    { Id: "j-beta", Name: "Beta", Type: "Movie", ProductionYear: 2002, ProviderIds: { Imdb: "tt0000003" } },
    { Id: "j-gamma", Name: "Gamma", Type: "Movie", ProductionYear: 2004, ProviderIds: { Imdb: "tt0000004" }, UserData: { Played: true } },
  ],
  TotalRecordCount: 2,
};

interface Call { url: URL; headers: Record<string, string>; method: string }

/** fetch → [calls]; Plex /similar answers [plex] (a status = that HTTP error), Jellyfin /Items/m1/Similar its list. */
function fakeFetch(plex: unknown | number = PLEX_SIMILAR): Call[] {
  const calls: Call[] = [];
  vi.stubGlobal("fetch", (u: string, init: RequestInit = {}) => {
    const url = new URL(u);
    calls.push({ url, headers: (init.headers ?? {}) as Record<string, string>, method: init.method ?? "GET" });
    const send = (body: unknown, status = 200) => Promise.resolve(new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } }));
    if (url.pathname === "/library/metadata/101/similar") return typeof plex === "number" ? send({}, plex) : send(plex);
    if (url.pathname === "/Items/m1/Similar") return send(JF_SIMILAR);
    return send({}, 404);
  });
  return calls;
}

const title = [
  it2({ kind: "plex", id: "101", title: "Example Movie", providerIds: { imdb: "tt0000001" } }),
  it2({ kind: "jellyfin", id: "m1", title: "Example Movie", providerIds: { imdb: "tt0000001" } }),
];
const apis = (): SimilarSource[] => [new PlexApi(plexCfg, id), new JellyfinApi(jfCfg, id)];

describe("buildSimilar (SimilarTitles.build)", () => {
  it("interleaves the servers, merges the same title into one card with both versions", () => {
    const out = buildSimilar(title, [
      [it2({ kind: "plex", id: "p-a", providerIds: { imdb: "tt0000002" } }), it2({ kind: "plex", id: "p-b", providerIds: { imdb: "tt0000003" } })],
      [it2({ kind: "jellyfin", id: "j-b", providerIds: { imdb: "tt0000003" } })],
    ]);
    expect(out.map((t) => (t.versions ?? [t]).map((v) => v.id))).toEqual([["p-a"], ["j-b", "p-b"]]);
    expect(out[1].alsoOn).toEqual(["plex"]);
  });

  it("drops the title, keeps its own type, caps at 20; an episode gets nothing", () => {
    const many = Array.from({ length: 30 }, (_, i) => it2({ kind: "plex", id: `m${i}`, providerIds: { imdb: `tt10000${10 + i}` } }));
    const out = buildSimilar(title, [[title[0], it2({ kind: "plex", id: "s", type: "show" })].concat(many)]);
    expect(out).toHaveLength(SIMILAR_LIMIT);
    expect(out.every((t) => t.type === "movie" && t.id !== "101")).toBe(true);
    expect(buildSimilar([it2({ kind: "plex", id: "e", type: "episode" })], [many])).toEqual([]);
  });
});

describe("similar endpoints (fetch fakes)", () => {
  afterEach(() => { vi.unstubAllGlobals(); vi.restoreAllMocks(); });

  it("Plex GET /library/metadata/{id}/similar?includeGuids=1 + Jellyfin GET /Items/{id}/Similar?UserId=…; tokens in headers only", async () => {
    const calls = fakeFetch();
    const out = await loadSimilar(title, apis());
    expect(out.map((t) => t.title)).toEqual(["Alpha", "Beta", "Gamma"]);
    expect((out[1].versions ?? []).map((v) => v.kind).sort()).toEqual(["jellyfin", "plex"]);
    expect(out[2].played).toBe(true);
    const plex = calls.filter((c) => c.url.pathname.endsWith("/similar"))[0];
    expect(plex.url.searchParams.get("includeGuids")).toBe("1");
    expect(plex.headers["X-Plex-Token"]).toBe("ptok");
    const jf = calls.filter((c) => c.url.pathname.endsWith("/Similar"))[0];
    expect(jf.url.searchParams.get("UserId")).toBe("u1");
    expect(jf.url.searchParams.get("Fields")).toContain("ProviderIds");
    for (const c of calls) {
      expect(c.method).toBe("GET");
      expect(c.url.toString()).not.toContain("ptok");
      expect(c.url.toString()).not.toContain("jtok");
    }
  });

  it("a Plex server without /similar (404) or with an empty answer falls back quietly to the other server", async () => {
    fakeFetch(404);
    expect((await loadSimilar(title, apis())).map((t) => t.title)).toEqual(["Beta", "Gamma"]);
    vi.unstubAllGlobals();
    fakeFetch({ MediaContainer: { size: 0 } });
    expect((await loadSimilar(title, apis())).map((t) => t.title)).toEqual(["Beta", "Gamma"]);
  });

  it("asks only the servers that have the title; a slow server is dropped after the timeout", async () => {
    const calls = fakeFetch();
    expect((await loadSimilar(title.slice(0, 1), apis())).map((t) => t.title)).toEqual(["Alpha", "Beta"]);
    expect(calls.some((c) => c.url.pathname.endsWith("/Similar"))).toBe(false);
    const slow: SimilarSource = { kind: "plex", similar: () => new Promise(() => undefined) };
    const quick: SimilarSource = { kind: "jellyfin", similar: () => Promise.resolve([it2({ kind: "jellyfin", id: "q", providerIds: { imdb: "tt0000009" } })]) };
    expect((await loadSimilar(title, [slow, quick], 20)).map((t) => t.id)).toEqual(["q"]);
  });
});

describe("Details: More like this (demo)", () => {
  const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

  it("demo similar = same server, same kind, a shared genre, most shared first; never the title", () => {
    const orchard = demoLibrary("plex").movies.filter((m) => m.title === "The Glass Orchard")[0];
    const sim = demoSimilar(orchard, 24);
    expect(sim.length).toBeGreaterThan(3);
    expect(sim.every((m) => m.kind === "plex" && m.type === "movie" && m.id !== orchard.id)).toBe(true);
    const shared = sim.map((m) => (m.genres ?? []).filter((g) => (orchard.genres ?? []).indexOf(g) >= 0).length);
    expect(shared.every((n, i) => n > 0 && (i === 0 || n <= shared[i - 1]))).toBe(true);
  });

  it("shows the row after Cast once loaded, OK opens the title's Details, Back returns to its card", async () => {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset({ el: document.createElement("div"), action: () => false });
    const p = demoLibrary("plex").movies.filter((m) => m.title === "The Glass Orchard")[0];
    const j = demoLibrary("jellyfin").movies.filter((m) => m.title === "The Glass Orchard")[0];
    app.push(detailsScreen(app, { ...p, versions: [p, j], alsoOn: ["jellyfin"] }));
    expect(root.querySelector(".det-similar")).toBeNull(); // loads after the page
    await tick(30);
    const row = root.querySelector(".det-similar") as HTMLElement;
    expect(row).not.toBeNull();
    expect(row.previousElementSibling?.classList.contains("det-extras")).toBe(true); // Extras above it, Cast above that
    expect(row.previousElementSibling?.previousElementSibling?.classList.contains("det-cast")).toBe(true);
    expect(row.querySelector(".det-section")?.textContent).toBe("MORE LIKE THIS");
    const cards = row.querySelectorAll(".pcard");
    expect(cards.length).toBeGreaterThan(3);
    const titles = Array.prototype.map.call(cards, (c: Element) => c.querySelector(".pc-text b")?.textContent) as string[];
    expect(titles).not.toContain("The Glass Orchard");
    expect(titles.filter((t, i) => titles.indexOf(t) !== i)).toEqual([]); // one card per title across both servers
    // OK on the 2nd card → its Details on top
    const second = cards[1] as HTMLElement;
    const hit = focusableAt(second);
    hit?.focus.set(hit.el, true);
    app.dispatch("ok", false);
    expect(root.querySelector(".det-title-main")?.textContent).toBe(titles[1].toUpperCase());
    app.dispatch("back", false);
    const back = root.querySelector(".det-similar .pcard.focused") as HTMLElement | null;
    expect(back?.querySelector(".pc-text b")?.textContent).toBe(titles[1]);
  });

  it("an episode's Details has no row (and nothing is asked)", async () => {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset({ el: document.createElement("div"), action: () => false });
    const ep: MediaItem = { ...demoLibrary("plex").movies[0], type: "episode", seriesTitle: "X", season: 1, episode: 1 };
    app.push(detailsScreen(app, ep));
    await tick(30);
    expect(root.querySelector(".det-similar")).toBeNull();
  });
});
