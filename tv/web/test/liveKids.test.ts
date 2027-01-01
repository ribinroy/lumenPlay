/**
 * Live TV doesn't exist while Kids is watching (live/store.ts liveTvBlocked): every way to it, the
 * tuner of a channel that was on, and its return afterwards. Android: LiveTvKidsTest / KidsLiveTvTest.
 * And what belongs to films only: playback speed and subtitle timing.
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import type { App, Screen } from "../src/app";
import { demoSources } from "../src/demoHome";
import type { Row } from "../src/library";
import { html5Engine } from "../src/engine";
import { readHomeCache, writeHomeCache } from "../src/homeCache";
import { sourcesFor, type HomeSource } from "../src/homeLoad";
import { enabledKeys } from "../src/homeRows";
import { KidsGate } from "../src/kidsGate";
import { KIDS_KEY, kidsTag, memoryKids, setKidsActive, useKids } from "../src/kidsState";
import { channelItem, type LiveChannel } from "../src/live/guide";
import { installLiveTv, liveActive, liveTv } from "../src/live/store";
import { switchKids } from "../src/screens/kids";
import { liveScreen } from "../src/screens/live";
import { livePlayerScreen } from "../src/screens/livePlayer";
import { openTab } from "../src/screens/tabs";
import { installRouter } from "../src/router";
import { demoApp, fakeEngine, fakeServer, key, run, signedIn } from "./liveFakes";

/** Kids is set up (unrated titles allowed: the laxest there is), watching or not. */
const kids = (active: boolean) => {
  const kv = memoryKids();
  kv.setItem(KIDS_KEY, JSON.stringify({ maxAge: 12, showUnrated: true, pin: "x", active }));
  useKids(kv);
};
const isLive = (s: Screen | undefined) => !!s && !!(s.el.classList.contains("live-player") || s.el.querySelector(".lt-row, .lg-cell") || s.channelKeys);
const stack = (app: App) => app.stackView();
const CH: LiveChannel = { key: key(1), kind: "jellyfin", serverId: "s", id: "c1", name: "One", number: "1", favorite: false } as LiveChannel;

beforeEach(() => { localStorage.clear(); vi.useFakeTimers(); kids(false); });
afterEach(() => { useKids(null); vi.unstubAllGlobals(); vi.useRealTimers(); document.body.innerHTML = ""; });

async function watching() {
  const server = fakeServer(), engine = fakeEngine(), app = signedIn(), told: boolean[] = [];
  installLiveTv(app, (on) => told.push(on));
  await run(10);
  liveTv(app).refresh();
  await run(10);
  const s = livePlayerScreen(app, key(1), engine.make);
  app.push(s);
  await run(1200);
  engine.playing();
  expect(server.open).toEqual(["ls1-c1"]);
  return { server, engine, app, s, told };
}

describe("switching to Kids while a channel is on", () => {
  it("stops it, frees the tuner and leaves nothing live on the back stack", async () => {
    const { server, engine, app, told } = await watching();
    switchKids(app, true);
    await run(100);
    expect(server.open).toEqual([]);
    expect(engine.log.slice(-1)).toEqual(["destroy"]);
    expect(stack(app).some(isLive)).toBe(false);
    expect([liveActive(app), told.slice(-1)]).toEqual([false, [false]]);
    expect([liveTv(app).channels, liveTv(app).current]).toEqual([null, null]);
  });
  it("the switch alone is enough: a player still open goes silent and can't tune again", async () => {
    const { server, engine, app, s } = await watching();
    setKidsActive(true);
    await run(100);
    expect([server.open, engine.log.slice(-1)]).toEqual([[], ["stop"]]);
    const asked = server.seen.length;
    for (const a of ["ok", "chup", "chdown", "chlast", "next"] as const) { s.action(a, false); await run(3000); }
    expect(server.seen.length).toBe(asked);
    expect(server.open).toEqual([]);
    app.pop();
  });
  it("while it is still tuning: closed as soon as the server has answered", async () => {
    const server = fakeServer(), engine = fakeEngine(), app = signedIn();
    installLiveTv(app, () => undefined);
    await run(10); liveTv(app).refresh(); await run(10);
    app.push(livePlayerScreen(app, key(1), engine.make));
    await run(300);
    switchKids(app, true);
    await run(3000);
    expect([server.most.open, server.open]).toEqual([1, []]);
    expect(engine.log.filter((l) => l.startsWith("load"))).toEqual([]);
  });
  it("leaving Kids brings Live TV back", async () => {
    const { server, app } = await watching();
    switchKids(app, true); await run(100);
    switchKids(app, false); await run(100);
    expect(liveActive(app)).toBe(true);
    liveTv(app).refresh(); await run(10);
    expect(liveTv(app).channels?.length).toBe(5);
    const engine = fakeEngine();
    app.push(livePlayerScreen(app, key(2), engine.make));
    await run(1200);
    expect(server.open).toEqual(["ls2-c2"]);
  });
});

describe("no way to Live TV in Kids", () => {
  for (const [name, on] of [["Kids is on", () => kids(true)], ["the setup can't be read", () => { const kv = memoryKids(); kv.setItem(KIDS_KEY, "{broken"); useKids(kv); }]] as const) {
    it(`${name}: not offered, the servers aren't even asked, nothing tunes`, async () => {
      on();
      const server = fakeServer(), app = signedIn();
      installLiveTv(app, () => undefined);
      await run(50);
      const live = liveTv(app);
      live.refresh(true); live.tune({}, CH); live.needAround(0, Date.now());
      await run(3000);
      expect([liveActive(app), live.channels, server.open]).toEqual([false, null, []]);
      expect(server.seen.filter((x) => /LiveTv|PlaybackInfo/.test(x))).toEqual([]);
    });
  }
  it("the screens themselves: a page saying it isn't available, also in the demo", () => {
    kids(true);
    for (const app of [demoApp(), signedIn()]) for (const s of [liveScreen(app), liveScreen(app, false, "guide"), livePlayerScreen(app, key(1), fakeEngine().make)]) {
      expect(isLive(s)).toBe(false);
      expect(s.el.classList.contains("kpin")).toBe(true);
    }
    expect(liveActive(demoApp())).toBe(false);
  });
  it("the tab: a stale one goes Home", () => {
    const app = demoApp();
    openTab(app, "live");
    expect(isLive(app.top)).toBe(true);
    openTab(app, "home");
    kids(true);
    openTab(app, "live");
    expect(app.depth).toBe(1);
  });
  it("the URL #/live, typed or reloaded", async () => {
    const open = async () => {
      const app = demoApp();
      const history = { state: null, length: 1, pushState() { /* */ }, replaceState() { /* */ }, go() { /* */ }, back() { /* */ } } as unknown as History;
      const r = installRouter(app, { history, location: { pathname: "/", search: "?demo", hash: "#/live" } as unknown as Location });
      await run(200);
      const top = app.top;
      r.dispose();
      return { app, top };
    };
    expect(isLive((await open()).top)).toBe(true);
    kids(true);
    const { app, top } = await open();
    expect([isLive(top), app.depth]).toEqual([false, 1]);
  });
  it("Home's On now: not read, not in the demo, not as a skeleton", async () => {
    const server = fakeServer(), app = signedIn();
    const onNow = async (s: HomeSource[]) => { const p = Promise.all(s.map((x) => (x.onNow ? x.onNow() : []))); await run(200); return ([] as unknown[]).concat(...await p).length; };
    const rows = [{ key: "on_now", enabled: true }];
    const shown = (liveTv: boolean) => enabledKeys(rows, { kinds: ["jellyfin"], liveTv }).indexOf("on_now") >= 0;
    expect(await onNow(demoSources())).toBeGreaterThan(0);
    expect([shown(true), shown(false)]).toEqual([true, false]);
    kids(true);
    // (Live TV only: "Who's watching?" asks the server for its people on its own, at any moment)
    const live = () => server.seen.filter((x) => /LiveTv/.test(x)).length;
    const before = live();
    expect([await onNow(demoSources()), await onNow(sourcesFor(app))]).toEqual([0, 0]);
    expect(live()).toBe(before);
  });
  it("Home saved before the switch: another tag, and its channels don't pass the filter", () => {
    const row = { id: "on_now", title: "On now", items: [channelItem(CH as never, Date.now())] } as unknown as Row;
    writeHomeCache("jellyfin:s" + kidsTag(), [row]);
    expect(readHomeCache("jellyfin:s" + kidsTag())).not.toBeNull();
    kids(true);
    expect(readHomeCache("jellyfin:s" + kidsTag())).toBeNull();
    expect(new KidsGate({ maxAge: 16, showUnrated: true }).title({ ...row.items[0], rating: "G" })).toBeNull();
  });
  it("a link to a channel's or programme's id as if it were a title", async () => {
    kids(true);
    for (const Type of ["TvChannel", "LiveTvChannel", "Program", "LiveTvProgram"]) {
      vi.stubGlobal("fetch", async () => new Response(JSON.stringify({ Id: "c1", Name: "One", Type })));
      const app = signedIn();
      expect(app.apis()[0]).toBeInstanceOf(JellyfinApi);
      await expect(app.apis()[0].item("c1")).rejects.toMatchObject({ kidsBlocked: true });
    }
  });
});

describe("speed and subtitle timing stay with films", () => {
  it("the live player offers neither, and their keys do nothing", async () => {
    const { engine, app, s } = await watching();
    for (const a of ["slower", "faster"] as const) app.dispatch(a, false);
    app.dispatch("ok", false); app.dispatch("down", false);
    await run(500);
    expect(s.el.textContent).not.toMatch(/speed|timing|1\.\d+×/i);
    expect(engine.log.filter((l) => /speed|offset/.test(l))).toEqual([]);
  });
  it("a film's speed and shift end with its engine", () => {
    const ev = { onPlaying() { /* */ }, onError() { /* */ }, onEnded() { /* */ } } as never;
    const film = html5Engine(ev), v = film.el as HTMLVideoElement;
    film.setSpeed!(2); film.setSubtitleOffset(1500);
    expect(v.playbackRate).toBe(2);
    film.destroy();
    const app = demoApp();
    const s = livePlayerScreen(app, "jellyfin:demo-jellyfin:live-2", (e) => html5Engine(e));
    const live = s.el.querySelector("video");
    expect(live).not.toBeNull();
    expect(live).not.toBe(v);
    expect([live!.playbackRate, live!.defaultPlaybackRate]).toEqual([1, 1]);
    s.destroy?.();
  });
});
