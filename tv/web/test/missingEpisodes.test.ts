/**
 * Details' missing / upcoming episodes (Android :core MissingEpisodesTest; the pure rules are
 * replayed from spec/cases/missing-episodes.json in sharedSpec.test.ts): how Jellyfin is asked,
 * that an episode without a file never reaches a listing, the next episode or the player's
 * shelf, and the Details row in demo mode — nothing on such a card plays or marks.
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import { App } from "../src/app";
import { demoLibrary, demoMissing, demoMissingSources, demoNextEpisode, demoShowEpisodes } from "../src/demo";
import { shelfOrder } from "../src/episodeShelf";
import { airOf, missingStatus, MissingLoader, type MissingSource } from "../src/missingEpisodes";
import type { MediaItem } from "../src/model";
import { P, withPref } from "../src/prefs";
import { detailsScreen } from "../src/screens/details";

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));
const id = { deviceId: "d", product: "LumenPlay", version: "1", deviceName: "TV" };
const jf = () => new JellyfinApi({ kind: "jellyfin", baseUrl: "http://jf:8096", token: "t", userId: "u", serverId: "j", serverName: "J", userName: "u" }, id);
const item = (o: Partial<MediaItem>): MediaItem => {
  const kind = o.kind ?? "jellyfin";
  return { key: `${kind}:x:${o.id}`, kind, serverId: "x", serverName: "S", id: "i", type: "episode", title: "T", providerIds: {}, ...o };
};
const show = item({ id: "show", type: "show" });
const ep = (idv: string, episode: number, o: Partial<MediaItem> = {}) => item({ id: idv, seriesId: "show", seasonId: "s1", season: 1, episode, ...o });

type Row = [string, number, number, boolean];
let rows: Row[] = [];
/** A Jellyfin whose user displays missing episodes: they are in every listing not asked to leave them out. */
function server(): URL[] {
  rows = [["e1", 1, 1, false], ["e2", 1, 2, false], ["v3", 1, 3, true], ["e4", 1, 4, false], ["v5", 1, 5, true], ["w1", 2, 1, true]];
  const calls: URL[] = [];
  const dto = ([i, s, n, virtual]: Row) => ({ Id: i, Type: "Episode", Name: i, SeriesId: "show", SeasonId: `s${s}`, ParentIndexNumber: s, IndexNumber: n, PremiereDate: "2027-01-14T00:00:00.0000000Z", LocationType: virtual ? "Virtual" : "FileSystem" });
  vi.stubGlobal("fetch", (u: string) => {
    const url = new URL(u), q = url.searchParams;
    calls.push(url);
    let out: unknown[] = [];
    if (url.pathname === "/Shows/show/Seasons") out = [1, 2].map((n) => ({ Id: `s${n}`, Type: "Season", IndexNumber: n, LocationType: "Virtual" }));
    else if (url.pathname === "/Users/u/Items") out = rows.filter((r) => `s${r[1]}` === q.get("ParentId") && (q.get("LocationTypes") !== "Virtual" || r[3])).map(dto);
    else if (url.pathname === "/Shows/show/Episodes") {
      let l = rows.filter((r) => (!q.get("SeasonId") || `s${r[1]}` === q.get("SeasonId")) && (q.get("IsMissing") !== "false" || !r[3]));
      const from = q.get("StartItemId");
      if (from) l = l.slice(l.findIndex((r) => r[0] === from));
      out = l.slice(0, Number(q.get("Limit") || 999)).map(dto);
    }
    return Promise.resolve(new Response(JSON.stringify({ Items: out, TotalRecordCount: out.length }), { headers: { "Content-Type": "application/json" } }));
  });
  return calls;
}
afterEach(() => vi.unstubAllGlobals());

describe("Jellyfin / Emby", () => {
  it("asks a season's /Items for Virtual episodes", async () => {
    const calls = server();
    const got = await jf().missingEpisodes("s1");
    expect(got.map((m) => [m.id, m.season, m.episode, m.premiere])).toEqual([["v3", 1, 3, "2027-01-14T00:00:00.0000000Z"], ["v5", 1, 5, "2027-01-14T00:00:00.0000000Z"]]);
    expect(calls.map((u) => [u.pathname, u.searchParams.get("LocationTypes"), u.searchParams.get("IsMissing")])).toEqual([["/Users/u/Items", "Virtual", "true"]]);
  });

  it("never in the show's episodes, the next episode or the player's shelf", async () => {
    const calls = server();
    expect((await jf().episodes(show)).map((e) => e.id)).toEqual(["e1", "e2", "e4"]);
    expect((await jf().nextEpisode(ep("e2", 2)))?.id).toBe("e4");
    expect(await jf().nextEpisode(ep("e4", 4))).toBeNull();
    const row = shelfOrder(await jf().shelfEpisodes(ep("e2", 2)), ep("e2", 2));
    expect(row.cards.map((e) => e.id)).toEqual(["e1", "e2", "e4"]);
    expect(calls.every((u) => u.searchParams.get("IsMissing") === "false")).toBe(true);
  });

  it("dropped even from a server that ignores IsMissing", async () => {
    vi.stubGlobal("fetch", () => Promise.resolve(new Response(JSON.stringify({ Items: [
      { Id: "e2", Type: "Episode", Name: "e2", IndexNumber: 2, ParentIndexNumber: 1 },
      { Id: "v3", Type: "Episode", Name: "v3", IndexNumber: 3, ParentIndexNumber: 1, LocationType: "Virtual" }], TotalRecordCount: 2 }))));
    expect(await jf().nextEpisode(ep("e2", 2))).toBeNull();
    expect((await jf().nextUp()).map((e) => e.id)).toEqual(["e2"]);
  });
});

describe("MissingLoader", () => {
  const plex = (episodes: () => Promise<MediaItem[]>): MissingSource => ({ kind: "plex", episodes });
  const plexShow = item({ kind: "plex", id: "7", type: "show" });

  it("an episode on any server isn't missing; a season is, when no server has any of it", async () => {
    server();
    const l = new MissingLoader([plexShow, show], [plex(() => Promise.resolve([ep("p3", 3, { kind: "plex" })])), jf()]);
    expect((await l.episodes(1)).map((m) => m.id)).toEqual(["v5"]);
    expect((await l.seasons()).map((t) => [t.id, t.label, t.unwatched])).toEqual([["s2", "Season 2", false]]);
    expect((await l.episodes(2)).map((m) => m.id)).toEqual(["w1"]);
  });

  it("a server that can't answer: no guess", async () => {
    server();
    const l = new MissingLoader([show, plexShow], [plex(() => Promise.reject(new Error("down"))), jf()]);
    expect(await l.episodes(1)).toEqual([]);
    expect(await l.seasons()).toEqual([]);
  });

  it("Plex only: nothing is asked", async () => {
    const calls = server();
    const episodes = vi.fn(() => Promise.resolve([] as MediaItem[]));
    const l = new MissingLoader([plexShow], [plex(episodes), jf()]);
    expect(await l.episodes(1)).toEqual([]);
    expect(await l.seasons()).toEqual([]);
    expect(episodes).not.toHaveBeenCalled();
    expect(calls).toEqual([]);
  });
});

describe("Details (demo)", () => {
  const fable = (kind: "plex" | "jellyfin") => demoLibrary(kind).shows.filter((s) => s.title === "Fable & Fern")[0];
  const open = (on = true, title = fable("jellyfin")) => {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.store.setSettings(withPref(app.store.settings(), P.MISSING_EPISODES, on));
    app.reset({ el: document.createElement("div"), action: () => false });
    app.push(detailsScreen(app, title));
    return { root, app };
  };

  it("one missing, one upcoming, always relative to today", () => {
    const got = demoMissing(`${fable("jellyfin").id}-s1`).map((m) => airOf(m.premiere, Date.now()).upcoming);
    expect(got).toEqual([false, true]);
  });

  it("the year only for a date more than half a year away (not just across New Year)", () => {
    const now = new Date(2026, 11, 31, 12).getTime();
    const m = { ...demoMissing(`${fable("jellyfin").id}-s1`)[1], premiere: "2027-01-09" };
    expect(missingStatus(m, now)).not.toContain("2027");
    expect(missingStatus({ ...m, premiere: "2027-12-09" }, now)).toContain("2027");
  });

  it("shows them after the real ones; OK opens the info, never the player", async () => {
    const { root, app } = open();
    await tick(30);
    const cards = Array.from(root.querySelectorAll(".det-episodes .pcard")) as HTMLElement[];
    expect(cards.length).toBe(12);
    const gone = cards.filter((c) => c.classList.contains("pc-missing"));
    expect(gone.length).toBe(2);
    expect(cards.indexOf(gone[0])).toBe(10);
    expect(gone[0].querySelector(".pc-text span")?.textContent).toBe("S1 · E11 · Not on your server");
    expect(gone[1].querySelector(".pc-text span")?.textContent).toMatch(/^S1 · E12 · Airs /);
    expect(root.querySelector('[data-role="play"]')?.textContent).toContain("S1 · E1");
    const top = app.top;
    app.top?.longPress?.(gone[0]);
    const sheet = root.querySelector(".cmenu") as HTMLElement;
    expect(Array.from(sheet.querySelectorAll(".cmenu-row")).map((r) => r.textContent)).toEqual(["Close"]);
    expect(sheet.textContent).toContain("The Borrowed Ending");
    expect(sheet.querySelector(".cmenu-body")?.textContent).toContain("A customer returns a novel");
    app.top?.action("back", false);
    expect(root.querySelector(".cmenu")).toBeNull();
    // the remote's Play key on the card: its info too
    app.top?.action("down", false);
    for (let i = 0; i < 12; i++) app.top?.action("right", false);
    expect((root.querySelector(".focused") as HTMLElement).classList.contains("pc-missing")).toBe(true);
    app.top?.action("play", false);
    expect(root.querySelector(".cmenu")).toBeTruthy();
    expect(app.top).toBe(top);
  });

  it("the Plex copy too, when the title is on Jellyfin as well; a Plex-only one has none", async () => {
    const p = fable("plex"), j = fable("jellyfin");
    const { root } = open(true, { ...p, versions: [p, j] });
    await tick(30);
    expect(root.querySelectorAll(".pc-missing").length).toBe(2);
    const alone = open(true, p);
    await tick(30);
    expect(alone.root.querySelectorAll(".pc-missing").length).toBe(0);
  });

  it("Settings off: none", async () => {
    const { root } = open(false);
    await tick(30);
    expect(root.querySelectorAll(".det-episodes .pcard").length).toBe(10);
  });

  it("never in the demo player's shelf or next episode", async () => {
    const [, j] = demoMissingSources();
    const eps = await j.episodes(fable("jellyfin"));
    expect(eps.length).toBe(10);
    expect(demoShowEpisodes(eps[0]).length).toBe(10);
    expect(demoNextEpisode(eps[9])).toBeNull();
  });
});
