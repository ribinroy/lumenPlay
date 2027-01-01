import { afterEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import { App } from "../src/app";
import { demoNextEpisode, demoPlayable } from "../src/demo";
import { demoMarkers } from "../src/demoPlayer";
import type { MediaItem } from "../src/model";
import { CATALOG, labelOf, P, withPref } from "../src/prefs";
import { playerScreen } from "../src/screens/player";
import {
  activeSkip, buttonVisible, embyMarkers, firstEpisode, jellyfinNextEpisode, jellyfinSegments, nextInSeason, plexMarkers,
  plexNextSeasonKey, resumable, skipPrefs, skipTarget, startOfNext, upNextAt, UpNextClock, upNextLine, type Marker, type SkipPrefs,
} from "../src/skip";
import type { Settings } from "../src/store";

const base: Settings = { syncProgress: true } as Settings;
const prefs = (o: Partial<SkipPrefs> = {}): SkipPrefs => ({ intro: "button", credits: "button", recap: "button", autoPlayNext: true, countdownSec: 10, ...o });
const ep = (id: string, season: number, episode: number, extra: Partial<MediaItem> = {}): MediaItem =>
  ({ key: `jellyfin:s:${id}`, kind: "jellyfin", serverId: "s", serverName: "S", id, type: "episode", title: id, season, episode, providerIds: {}, ...extra });

describe("marker parsing per server", () => {
  it("Plex includeMarkers: intro / credits / commercial, final, bad entries dropped, sorted", () => {
    const m = plexMarkers({ Marker: [
      { type: "credits", startTimeOffset: 2_500_000, endTimeOffset: 2_600_000, final: true },
      { type: "intro", startTimeOffset: 60_000, endTimeOffset: 120_000 },
      { type: "bookmark", startTimeOffset: 1, endTimeOffset: 2 },
      { type: "intro", startTimeOffset: 500, endTimeOffset: 400 },
      { type: "commercial", startTimeOffset: "900000", endTimeOffset: "960000" },
    ] });
    expect(m).toEqual([
      { kind: "intro", startMs: 60_000, endMs: 120_000, final: false },
      { kind: "commercial", startMs: 900_000, endMs: 960_000, final: false },
      { kind: "credits", startMs: 2_500_000, endMs: 2_600_000, final: true },
    ]);
    expect(plexMarkers({})).toEqual([]);
  });

  it("Jellyfin /MediaSegments: Intro / Outro / Recap / Preview / Commercial in ticks", () => {
    const m = jellyfinSegments({ Items: [
      { Type: "Outro", StartTicks: 25_000_000_000, EndTicks: 26_000_000_000 },
      { Type: "Recap", StartTicks: 0, EndTicks: 300_000_000 },
      { Type: "Intro", StartTicks: 600_000_000, EndTicks: 1_200_000_000 },
      { Type: "Unknown", StartTicks: 1, EndTicks: 2 },
      { Type: "Preview", StartTicks: 5, EndTicks: 5 },
    ] });
    expect(m.map((x) => [x.kind, x.startMs, x.endMs])).toEqual([["recap", 0, 30_000], ["intro", 60_000, 120_000], ["credits", 2_500_000, 2_600_000]]);
    expect(jellyfinSegments(null)).toEqual([]);
    expect(jellyfinSegments({ Items: "x" })).toEqual([]);
  });

  it("Emby chapter MarkerType: IntroStart → IntroEnd, CreditsStart runs to the end", () => {
    const item = { Chapters: [
      { Name: "Chapter 1", StartPositionTicks: 0, MarkerType: "Chapter" },
      { Name: "Intro", StartPositionTicks: 300_000_000, MarkerType: "IntroStart" },
      { Name: "Intro end", StartPositionTicks: 900_000_000, MarkerType: "IntroEnd" },
      { Name: "Credits", StartPositionTicks: 25_000_000_000, MarkerType: "CreditsStart" },
    ] };
    expect(embyMarkers(item, 2_600_000)).toEqual([
      { kind: "intro", startMs: 30_000, endMs: 90_000 },
      { kind: "credits", startMs: 2_500_000, endMs: 2_600_000, final: true },
    ]);
    // no duration: no credits marker; IntroEnd before IntroStart: no intro
    expect(embyMarkers({ Chapters: [{ MarkerType: "IntroStart", StartPositionTicks: 9 }, { MarkerType: "IntroEnd", StartPositionTicks: 5 }, { MarkerType: "CreditsStart", StartPositionTicks: 1 }] })).toEqual([]);
  });
});

describe("skip timing and modes (SkipPlanner)", () => {
  const intro: Marker = { kind: "intro", startMs: 60_000, endMs: 120_000 };
  const credits: Marker = { kind: "credits", startMs: 2_500_000, endMs: 2_600_000, final: true };
  const recap: Marker = { kind: "recap", startMs: 0, endMs: 30_000 };
  const all = [recap, intro, credits];

  it("covers the marker until 0.5 s before its end; the button's own window is 15 s", () => {
    expect(activeSkip(all, 59_999, prefs(), false)).toBeNull();
    const p = activeSkip(all, 60_000, prefs(), false)!;
    expect(p).toEqual({ marker: intro, auto: false });
    expect(buttonVisible(p, 74_999)).toBe(true);
    expect(buttonVisible(p, 75_000)).toBe(false);
    expect(activeSkip(all, 119_499, prefs(), false)!.marker).toBe(intro);
    expect(activeSkip(all, 119_500, prefs(), false)).toBeNull();
  });

  it("modes per kind: auto / button / off (recap covers recap, preview and ads)", () => {
    expect(activeSkip(all, 70_000, prefs({ intro: "auto" }), false)).toEqual({ marker: intro, auto: true });
    expect(activeSkip(all, 70_000, prefs({ intro: "off" }), false)).toBeNull();
    expect(activeSkip(all, 10_000, prefs({ recap: "off" }), false)).toBeNull();
    expect(activeSkip(all, 10_000, prefs({ intro: "off" }), false)!.marker).toBe(recap);
    expect(buttonVisible({ marker: intro, auto: true }, 60_000)).toBe(false);
    expect(activeSkip([{ kind: "preview", startMs: 0, endMs: 9_000 }], 1_000, prefs({ recap: "auto" }), false)!.auto).toBe(true);
  });

  it("credits that run to the end hand over to Up Next when there is a next episode and auto-play", () => {
    expect(activeSkip(all, 2_550_000, prefs(), true, 2_600_000)).toBeNull();
    expect(activeSkip(all, 2_550_000, prefs(), false, 2_600_000)!.marker).toBe(credits);
    expect(activeSkip(all, 2_550_000, prefs({ autoPlayNext: false }), true, 2_600_000)!.marker).toBe(credits);
    // mid-episode credits (not final, far from the end) keep their button
    const mid: Marker = { kind: "credits", startMs: 1_000_000, endMs: 1_100_000 };
    expect(activeSkip([mid], 1_050_000, prefs(), true, 2_600_000)!.marker).toBe(mid);
  });

  it("skips to the marker's end, credits past the end to the end", () => {
    expect(skipTarget(intro, 2_600_000)).toBe(120_000);
    expect(skipTarget({ kind: "credits", startMs: 2_500_000, endMs: 2_700_000 }, 2_600_000)).toBe(2_600_000);
    expect(skipTarget(intro)).toBe(120_000);
  });

  it("reads the modes from Settings (Android keys, defaults: button, auto-play on, 10 s)", () => {
    expect(skipPrefs(base)).toEqual(prefs());
    const s = withPref(withPref(withPref(base, P.SKIP_INTRO, "auto"), P.AUTO_PLAY_COUNTDOWN, 22), P.AUTO_PLAY_NEXT, false);
    expect(s.prefs).toEqual({ "playback.skip_intro": "auto", "playback.autoplay_countdown": 22, "playback.autoplay_next": false });
    expect(skipPrefs(s)).toEqual(prefs({ intro: "auto", countdownSec: 20, autoPlayNext: false }));
    expect(labelOf(base, P.SKIP_CREDITS)).toBe("Show skip button");
    expect(labelOf(base, P.AUTO_PLAY_COUNTDOWN)).toBe("10 s");
    const titles = CATALOG.playback.map((i) => (i.type === "header" || i.type === "setting" ? i.title : ""));
    expect(titles.slice(titles.indexOf("Episodes"), titles.indexOf("Controls"))).toEqual([
      "Episodes", "Play next episode automatically", "Next episode countdown", "Ask “Still watching?”", "Skip intro", "Skip credits", "Skip recap & preview",
    ]);
  });
});

describe("Up Next: trigger point, countdown, resume", () => {
  it("starts at the end credits, else countdown + 20 s (≥ 30 s) before the end, never in the first half", () => {
    const d = 3_000_000;
    expect(upNextAt(d, [{ kind: "credits", startMs: 2_900_000, endMs: d, final: true }], 10)).toBe(2_900_000);
    expect(upNextAt(d, [{ kind: "credits", startMs: 1_000_000, endMs: 1_100_000 }], 10)).toBe(d - 30_000);
    expect(upNextAt(d, [], 30)).toBe(d - 50_000);
    expect(upNextAt(d, [{ kind: "credits", startMs: 100_000, endMs: d, final: true }], 10)).toBe(d / 2);
    expect(upNextAt(40_000, [], 10)).toBe(20_000);
  });

  it("counts down only while playing, plays at zero; Back dismisses until a seek back before the point", () => {
    const c = new UpNextClock(10_000, true);
    expect(c.tick(100, 1000, true, 250, true)).toBeNull();
    expect(c.tick(1000, 1000, false, 250, true)).toBeNull(); // next not known yet
    expect(c.tick(1000, 1000, true, 250, true)).toBe("show");
    expect(c.secondsLeft()).toBe(10);
    expect(c.tick(1250, 1000, true, 250, true)).toBe("tick");
    expect(c.secondsLeft()).toBe(10); // 9.75 s → "10 s"
    expect(c.tick(1500, 1000, true, 4000, false)).toBeNull(); // paused: no countdown
    expect(c.leftMs).toBe(9750);
    expect(c.tick(1750, 1000, true, 4750, true)).toBe("tick");
    expect(c.fraction()).toBeCloseTo(0.5);
    expect(c.tick(2000, 1000, true, 5000, true)).toBe("play");
    // Back: hidden, and stays hidden past the point
    const d = new UpNextClock(10_000, true);
    d.tick(1000, 1000, true, 250, true);
    d.dismiss();
    expect(d.tick(1100, 1000, true, 250, true)).toBeNull();
    expect(d.seeked(1500, 1000)).toBe(false);
    expect(d.dismissed).toBe(true);
    expect(d.seeked(500, 1000)).toBe(false); // was hidden: nothing to hide
    expect(d.dismissed).toBe(false);
    expect(d.tick(1000, 1000, true, 250, true)).toBe("show");
    expect(d.seeked(10, 1000)).toBe(true);
    // the sleep timer ending with this episode: no card
    expect(new UpNextClock(10_000, true).tick(1000, 1000, true, 250, true, true)).toBeNull();
  });

  it("auto-play off: the card shows without a countdown ('Press OK to play')", () => {
    const c = new UpNextClock(10_000, false);
    expect(c.tick(1000, 1000, true, 250, true)).toBe("show");
    expect(c.tick(5000, 1000, true, 60_000, true)).toBeNull();
    const n = ep("e4", 1, 4);
    expect(upNextLine(n, false, 10)).toBe("S1 · E4 · Press OK to play");
    expect(upNextLine(n, true, 8)).toBe("S1 · E4 · Playing in 8 s");
    expect(upNextLine({ ...n, season: undefined }, true, 3)).toBe("E4 · Playing in 3 s");
  });

  it("the next episode opens at its resume point, else from the start (ResumePolicy)", () => {
    expect(resumable(5_000, 3_000_000)).toBeNull();
    expect(resumable(600_000, 3_000_000)).toBe(600_000);
    expect(resumable(2_980_000, 3_000_000)).toBeNull();
    expect(resumable(2_900_000, 3_000_000)).toBeNull(); // ≥ 95 %
    expect(startOfNext(ep("x", 1, 2, { positionMs: 600_000, durationMs: 3_000_000 })).positionMs).toBe(600_000);
    expect(startOfNext(ep("x", 1, 2, { positionMs: 2_990_000, durationMs: 3_000_000 })).positionMs).toBe(0);
    expect(startOfNext(ep("x", 1, 2)).positionMs).toBe(0);
  });
});

describe("next-episode lookup", () => {
  it("Plex: next in the season by episode number, else the next season's first", () => {
    const season = [ep("3", 1, 3), ep("1", 1, 1), ep("2", 1, 2), { ...ep("s", 1, 9), type: "show" as const }];
    expect(nextInSeason(season, 1)!.id).toBe("2");
    expect(nextInSeason(season, 3)).toBeNull();
    const children = { MediaContainer: { Metadata: [
      { type: "season", ratingKey: 30, index: 3 }, { type: "season", ratingKey: 10, index: 1 }, { type: "season", ratingKey: 20, index: 2 }, { type: "episode", ratingKey: 99, index: 5 },
    ] } };
    expect(plexNextSeasonKey(children, 1)).toBe("20");
    expect(plexNextSeasonKey(children, 3)).toBeNull();
    expect(plexNextSeasonKey({}, 1)).toBeNull();
    expect(firstEpisode([ep("b", 2, 2), ep("a", 2, 1)])!.id).toBe("a");
  });

  it("Jellyfin: Episodes from StartItemId — the item after this one", () => {
    expect(jellyfinNextEpisode([ep("a", 1, 1), ep("b", 1, 2)], "a")!.id).toBe("b");
    expect(jellyfinNextEpisode([ep("a", 1, 1)], "a")).toBeNull();
    expect(jellyfinNextEpisode([ep("c", 2, 1)], "a")!.id).toBe("c");
    expect(jellyfinNextEpisode([], "a")).toBeNull();
  });

  it("demo: next in the season, then the next season; the finale and movies have none", () => {
    const e = demoPlayable("northern-static:s1e8")!;
    expect([e.season, e.episode]).toEqual([1, 8]);
    const n = demoNextEpisode(e)!;
    expect([n.season, n.episode]).toEqual([2, 1]);
    expect(demoNextEpisode(demoPlayable("northern-static:s2e8")!)).toBeNull();
    const movie = demoPlayable("paper-lanterns")!;
    expect(demoNextEpisode(movie)).toBeNull();
    expect(demoMarkers(movie)).toEqual([]);
    expect(demoMarkers(e).map((m) => m.kind)).toEqual(["recap", "intro", "credits"]);
    expect(demoPlayable("northern-static:s1e1@3000")!.positionMs).toBe(3_000_000);
  });
});

// ── the player (demo) ─────────────────────────────────────────────────────────────────────────

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));

function mount(title: string, settings?: Settings): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?demo");
  app.store.setSettings(settings ?? base); // (web storage outlives a test)
  app.reset({ el: document.createElement("div"), action: () => false });
  const it = demoPlayable(title)!;
  app.push(playerScreen(app, it, it.positionMs ?? 0)); // an explicit start (no resume prompt)
  return { app, root };
}
const q = (root: HTMLElement, sel: string) => root.querySelector(sel) as HTMLElement;
const hideOsd = (app: App) => app.dispatch("back", false); // playing: Back hides the OSD
/** With Up Next up, Back cancels it: hide the OSD by Up until nothing is above (Android). */
const hideOsdByUp = (app: App, root: HTMLElement) => {
  for (let i = 0; i < 5 && q(root, ".player").classList.contains("osd-on"); i++) app.dispatch("up", false);
};

describe("Skip + Up Next in the player (demo)", () => {
  it("Skip intro: shows in the marker, armed with the OSD hidden; OK skips to its end", async () => {
    const { app, root } = mount("northern-static:s1e2@45");
    await wait(300);
    const pill = q(root, ".skip-pos");
    expect(pill.classList.contains("on")).toBe(true);
    expect(pill.textContent).toBe("Skip intro");
    expect(pill.classList.contains("armed")).toBe(false); // OSD up: focus is on play / pause
    hideOsd(app);
    expect(pill.classList.contains("armed")).toBe(true);
    app.dispatch("ok", false);
    app.dispatch("up", false); // shows the OSD (its times)
    expect(q(root, ".t-pos").textContent).toBe("1:50");
    await wait(300);
    expect(pill.classList.contains("on")).toBe(false);
    app.pop();
  });

  it("with the OSD: ↑ from the scrubber focuses the pill, OK skips and focus returns to the scrubber", async () => {
    const { app, root } = mount("northern-static:s1e2@45");
    await wait(300);
    app.dispatch("up", false); // play → scrubber
    app.dispatch("up", false); // scrubber → Skip
    const pill = q(root, ".skip-pos");
    expect(pill.classList.contains("armed")).toBe(true);
    app.dispatch("down", false);
    expect(pill.classList.contains("armed")).toBe(false);
    expect(q(root, ".scrub").classList.contains("focused")).toBe(true);
    app.dispatch("up", false);
    app.dispatch("ok", false);
    expect(q(root, ".t-pos").textContent).toBe("1:50");
    expect(q(root, ".scrub").classList.contains("focused")).toBe(true);
    app.pop();
  });

  it("past the 15 s window the pill shows only with the OSD; auto mode skips with a notice", async () => {
    const late = mount("northern-static:s1e2@70");
    await wait(300);
    expect(q(late.root, ".skip-pos").classList.contains("on")).toBe(true);
    hideOsd(late.app);
    expect(q(late.root, ".skip-pos").classList.contains("on")).toBe(false);
    late.app.pop();
    const auto = mount("northern-static:s1e2@45", withPref(base, P.SKIP_INTRO, "auto"));
    await wait(350);
    expect(q(auto.root, ".p-notice").textContent).toBe("Skipped intro");
    expect(q(auto.root, ".skip-pos").classList.contains("on")).toBe(false);
    auto.app.pop();
  });

  it("Magic Remote: a click on the pill skips, even with the OSD hidden", async () => {
    const { app, root } = mount("northern-static:s1e2@45");
    await wait(300);
    hideOsd(app);
    const pill = q(root, ".skip-pos");
    app.top!.pointerMove!(pill.firstElementChild);
    expect(pill.classList.contains("armed")).toBe(true);
    expect(root.querySelector(".player")!.classList.contains("osd-on")).toBe(false); // the pill stays put
    app.click(pill.querySelector(".skip-label"));
    app.dispatch("up", false);
    expect(q(root, ".t-pos").textContent).toBe("1:50");
    app.pop();
  });

  it("Up Next at the credits: countdown, Back dismisses; OK plays the next episode from the start", async () => {
    const d = demoPlayable("northern-static:s1e2")!.durationMs! / 1000;
    const { app, root } = mount(`northern-static:s1e2@${d - 95}`);
    await wait(300);
    const card = q(root, ".un-pos");
    expect(card.classList.contains("on")).toBe(true);
    expect(q(root, ".un-title").textContent).toBe(demoNextEpisode(demoPlayable("northern-static:s1e2")!)!.title);
    expect(q(root, ".un-line").textContent).toMatch(/^S1 · E3 · Playing in (9|10) s$/);
    expect(q(root, ".skip-pos").classList.contains("on")).toBe(false); // the credits belong to Up Next
    hideOsdByUp(app, root);
    expect(card.classList.contains("focused")).toBe(true);
    app.dispatch("back", false); // Back: cancel Up Next (the player stays)
    expect(card.classList.contains("on")).toBe(false);
    expect(app.depth).toBe(2);
    // seek back before the credits and forward again: the card returns; OK plays the next one
    app.dispatch("down", false); // OSD (OK would pause: Android)
    app.dispatch("up", false);
    app.dispatch("left", false);
    await wait(1000); // (no key-up here: the seek lands 700 ms after the press)
    app.dispatch("right", false);
    await wait(1100);
    expect(card.classList.contains("on")).toBe(true);
    hideOsdByUp(app, root);
    app.dispatch("ok", false);
    expect(app.depth).toBe(2);
    expect(q(root, ".osd-sub").textContent).toMatch(/^S1 · E3 · /);
    expect(q(root, ".t-pos").textContent).toBe("0:00");
    app.pop();
  });

  it("Back with the controls up cancels Up Next first: no auto-play when the countdown would end", async () => {
    const d = demoPlayable("northern-static:s1e2")!.durationMs! / 1000;
    const s = withPref(base, P.AUTO_PLAY_COUNTDOWN, 5);
    const { app, root } = mount(`northern-static:s1e2@${d - 95}`, s);
    await wait(300);
    const player = q(root, ".player");
    const card = q(root, ".un-pos");
    if (!player.classList.contains("osd-on")) app.dispatch("down", false);
    expect(player.classList.contains("osd-on")).toBe(true);
    expect(card.classList.contains("on")).toBe(true);
    app.dispatch("back", false); // cancels Up Next; the controls stay up
    expect(card.classList.contains("on")).toBe(false);
    expect(player.classList.contains("osd-on")).toBe(true);
    await wait(5600); // past where the countdown would have ended
    expect(q(root, ".osd-sub").textContent).toMatch(/^S1 · E2 · /);
    expect(app.depth).toBe(2);
    app.pop();
  });

  it("the countdown runs out: the next episode plays; movies have no Up Next", async () => {
    const d = demoPlayable("northern-static:s1e2")!.durationMs! / 1000;
    const s = withPref(base, P.AUTO_PLAY_COUNTDOWN, 5);
    const { app, root } = mount(`northern-static:s1e2@${d - 95}`, s);
    await wait(300);
    expect(q(root, ".un-line").textContent).toMatch(/Playing in [45] s$/);
    await wait(5200);
    expect(q(root, ".osd-sub").textContent).toMatch(/^S1 · E3 · /);
    expect(root.querySelector(".un-pos.on")).toBeNull();
    app.pop();
    const movie = mount("paper-lanterns@6400");
    await wait(300);
    expect(movie.root.querySelector(".un-pos.on")).toBeNull();
    movie.app.pop();
  }, 10_000);
});

// ── the server calls (fetch stubbed): GET only, the right endpoints ──────────────────────────

describe("server calls for markers and the next episode", () => {
  const id = { product: "LumenPlay", version: "0", deviceName: "t", deviceId: "d" };
  function stub(routes: Record<string, unknown>): string[] {
    const calls: string[] = [];
    vi.stubGlobal("fetch", (url: string, init: { method?: string }) => {
      calls.push(`${init.method ?? "GET"} ${url.replace(/^https?:\/\/[^/]+/, "").split("?")[0]}`);
      const path = url.replace(/^https?:\/\/[^/]+/, "").split("?")[0];
      const body = routes[path];
      return Promise.resolve(body === undefined ? new Response("", { status: 404 }) : new Response(JSON.stringify(body), { status: 200 }));
    });
    return calls;
  }
  afterEach(() => vi.unstubAllGlobals());

  it("Plex: markers with the extras, next season's first episode — GETs only", async () => {
    const calls = stub({
      "/library/metadata/101/children": { MediaContainer: { Metadata: [{ ratingKey: "1", type: "episode", index: 7, title: "Seven" }, { ratingKey: "2", type: "episode", index: 8, title: "Eight" }] } },
      "/library/metadata/9/children": { MediaContainer: { Metadata: [{ ratingKey: "101", type: "season", index: 1 }, { ratingKey: "102", type: "season", index: 2 }] } },
      "/library/metadata/102/children": { MediaContainer: { Metadata: [{ ratingKey: "21", type: "episode", index: 1, parentIndex: 2, title: "New season", viewOffset: 120000, duration: 3000000 }] } },
      "/library/metadata/2": { MediaContainer: { Metadata: [{ ratingKey: "2", type: "episode", parentRatingKey: "101", Marker: [{ type: "intro", startTimeOffset: 1000, endTimeOffset: 61000 }] }] } },
    });
    const api = new PlexApi({ kind: "plex", baseUrl: "http://plex", token: "t", machineId: "m", serverName: "P", userName: "u" }, id);
    const item = { ...ep("2", 1, 8), kind: "plex" as const, seriesId: "9" };
    const x = await api.playbackExtras(item);
    expect(x.markers).toEqual([{ kind: "intro", startMs: 1000, endMs: 61000, final: false }]);
    expect(x.seasonId).toBe("101");
    const n = await api.nextEpisode(item, x.seasonId);
    expect([n!.id, n!.season, n!.episode, n!.title]).toEqual(["21", 2, 1, "New season"]);
    expect(startOfNext(n!).positionMs).toBe(120000);
    expect(calls).toEqual(["GET /library/metadata/2", "GET /library/metadata/101/children", "GET /library/metadata/9/children", "GET /library/metadata/102/children"]);
  });

  it("Jellyfin: /MediaSegments + Shows/{id}/Episodes from the item; Emby: chapter markers, no segments call", async () => {
    const calls = stub({
      "/MediaSegments/e1": { Items: [{ Type: "Intro", StartTicks: 0, EndTicks: 600_000_000 }] },
      "/Shows/s1/Episodes": { Items: [{ Id: "e1", Type: "Episode", Name: "One" }, { Id: "e2", Type: "Episode", Name: "Two", IndexNumber: 2, ParentIndexNumber: 1 }] },
      "/Users/u/Items/e1": { Id: "e1", RunTimeTicks: 30_000_000_000, Chapters: [{ MarkerType: "IntroStart", StartPositionTicks: 0 }, { MarkerType: "IntroEnd", StartPositionTicks: 300_000_000 }] },
    });
    const cfg = { kind: "jellyfin" as const, baseUrl: "http://jf", token: "t", userId: "u", serverId: "s", serverName: "J", userName: "u" };
    const item = { ...ep("e1", 1, 1), seriesId: "s1" };
    const jf = new JellyfinApi(cfg, id);
    expect((await jf.playbackExtras(item)).markers).toEqual([{ kind: "intro", startMs: 0, endMs: 60_000 }]);
    expect((await jf.nextEpisode(item))!.id).toBe("e2");
    const emby = new JellyfinApi({ ...cfg, kind: "emby" }, id);
    expect((await emby.playbackExtras(item)).markers).toEqual([{ kind: "intro", startMs: 0, endMs: 30_000 }]);
    expect(calls.filter((c) => c.indexOf("MediaSegments") >= 0)).toHaveLength(1);
    expect(calls.every((c) => c.indexOf("GET ") === 0)).toBe(true);
    // a server without /MediaSegments (older Jellyfin): no markers, no error
    stub({ "/Users/u/Items/e1": { Id: "e1" } });
    expect((await jf.playbackExtras(item)).markers).toEqual([]);
  });
});
