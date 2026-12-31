/**
 * Live TV on screen: where it shows, the channel list and guide, and the live player — above all
 * that every way out of it gives the tuner back. Demo mode for the looks, a fake server for the tuner.
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import type { Engine, EngineEvents } from "../src/engine";
import { liveNative } from "../src/hls";
import { moveShownRow } from "../src/homeRows";
import { installLiveTv, liveActive, liveTv } from "../src/live/store";
import { channelAction, KEY } from "../src/platform";
import { livePlayerScreen, ZAP_MS } from "../src/screens/livePlayer";
import { liveScreen } from "../src/screens/live";
import { topNav } from "../src/ui/chrome";

/* eslint-disable @typescript-eslint/no-explicit-any */
type J = any;
const HOST = "http://jf.local:8096";
const CONFIG = { kind: "jellyfin" as const, baseUrl: HOST, token: "tok", userId: "u1", serverId: "s", serverName: "S", userName: "U" };
const key = (n: number) => `jellyfin:s:c${n}`;

/** A Jellyfin with one tuner: who has it open, by live stream id. */
function fakeServer(o: { channels?: number; allowed?: boolean; dead?: string } = {}) {
  const open: string[] = [], seen: string[] = [];
  let n = 0;
  const most = { open: 0 };
  vi.stubGlobal("fetch", async (u: string, init: RequestInit = {}) => {
    const url = new URL(u), at = `${init.method ?? "GET"} ${url.pathname}`;
    const body: J = init.body ? JSON.parse(String(init.body)) : {};
    seen.push(at + (init.keepalive ? " keepalive" : ""));
    const send = (x: J, status = 200) => new Response(status === 204 ? null : JSON.stringify(x), { status });
    const close = (id: string | null) => { const i = open.indexOf(String(id)); if (i >= 0) open.splice(i, 1); };
    if (at === "GET /Users/u1") return send({ Policy: { EnableLiveTvAccess: o.allowed !== false } });
    if (at === "GET /LiveTv/Channels") {
      const count = o.channels ?? 5;
      return send({ TotalRecordCount: count, Items: Array.from({ length: count }, (_x, i) => ({ Id: `c${i + 1}`, Name: `Channel ${i + 1}`, ChannelNumber: String(i + 1) })) });
    }
    if (at === "GET /LiveTv/Programs") return send({ Items: [] });
    const tune = /^POST \/Items\/(\w+)\/PlaybackInfo$/.exec(at);
    if (tune) {
      await new Promise((r) => setTimeout(r, 1000));
      if (tune[1] === o.dead) return send({}, 500);
      const id = `ls${++n}-${tune[1]}`;
      open.push(id);
      most.open = Math.max(most.open, open.length);
      return send({ PlaySessionId: `ps${n}`, MediaSources: [{ Id: "m", LiveStreamId: id, TranscodingUrl: `/videos/${tune[1]}/master.m3u8?PlaySessionId=ps${n}&LiveStreamId=${id}`, MediaStreams: [] }] });
    }
    if (at === "POST /Sessions/Playing/Stopped") close(body.LiveStreamId);
    if (at === "POST /LiveStreams/Close") close(url.searchParams.get("LiveStreamId"));
    return send(null, 204);
  });
  return { open, seen, most };
}

function fakeEngine() {
  const log: string[] = [];
  let events: EngineEvents | null = null, paused = false, at = 0;
  const make = (ev: EngineEvents): Engine => {
    events = ev;
    return {
      el: document.createElement("div"), name: "html5", switchesAudio: false,
      load(url: string, startMs: number, live?: boolean) { log.push(`load ${/videos\/(\w+)/.exec(url)![1]} ${startMs} ${live}`); paused = false; },
      stop() { log.push("stop"); }, liveEndMs: () => 60_000, play() { paused = false; }, pause() { paused = true; }, seek(ms: number) { at = ms; log.push(`seek ${ms}`); },
      setVolume() { /* */ }, positionMs: () => at, durationMs: () => 0, paused: () => paused, tracks: () => [], selectTrack() { /* */ }, destroy() { log.push("destroy"); },
    } as unknown as Engine;
  };
  return { log, make, playing: () => events!.onPlaying(), breaks: () => events!.onError(false), ends: () => events!.onEnded(), at: (ms: number) => { at = ms; } };
}

const run = (ms = 0) => vi.advanceTimersByTimeAsync(ms);
const setHidden = (on: boolean) => Object.defineProperty(document, "hidden", { configurable: true, get: () => on });

function signedIn(): App {
  localStorage.setItem("lumenplay.servers.v1", JSON.stringify([CONFIG]));
  const app = new App(document.createElement("div"), "");
  app.reset({ el: document.createElement("div"), action: () => false });
  return app;
}
function demoApp(): App {
  const app = new App(document.createElement("div"), "?demo");
  app.reset({ el: document.createElement("div"), action: () => false });
  return app;
}

beforeEach(() => { localStorage.clear(); vi.useFakeTimers(); });
afterEach(() => { vi.unstubAllGlobals(); vi.useRealTimers(); setHidden(false); });

describe("where Live TV shows", () => {
  it("only once a server offers it to this user", async () => {
    fakeServer();
    const app = signedIn(), told: boolean[] = [];
    installLiveTv(app, (on) => told.push(on));
    expect(liveActive(app)).toBe(false);
    await run(10);
    expect([liveActive(app), told]).toEqual([true, [true]]);
  });
  it("not without the right to it, and not without channels", async () => {
    for (const o of [{ allowed: false }, { channels: 0 }]) {
      fakeServer(o);
      const app = signedIn();
      installLiveTv(app, () => undefined);
      await run(10);
      expect(liveActive(app)).toBe(false);
    }
  });
  it("gone again with its server", async () => {
    fakeServer();
    const app = signedIn(), told: boolean[] = [];
    installLiveTv(app, (on) => told.push(on));
    await run(10);
    app.store.remove("jellyfin");
    await run(10);
    expect(told).toEqual([true, false]);
  });
  it("the tab: between Shows and Favorites, hidden without Live TV", () => {
    const tabs = (on: boolean) => Array.from(topNav("home", true, on).el.querySelectorAll<HTMLElement>(".nav-pill:not(.nav-off)")).map((e) => e.getAttribute("data-tab"));
    expect(tabs(false)).not.toContain("live");
    const t = tabs(true);
    expect(t.slice(t.indexOf("shows"), t.indexOf("shows") + 3)).toEqual(["shows", "live", "favorites"]);
  });
  it("moving a Home row passes rows Settings doesn't list", () => {
    const rows = ["a", "on_now", "b"].map((k) => ({ key: k, enabled: true }));
    const order = (delta: number, k: string) => moveShownRow(rows, k, delta, (x) => x !== "on_now").map((r) => r.key).join();
    expect([order(1, "a"), order(-1, "b"), order(-1, "a")]).toEqual(["on_now,b,a", "b,a,on_now", "a,on_now,b"]);
  });
});

describe("the Live TV screen", () => {
  const titleOf = (el: HTMLElement) => el.querySelector(".lt-row.on")?.textContent;
  it("lists the channels, favourites first, only as many rows as fit", async () => {
    const app = demoApp();
    const s = liveScreen(app);
    app.push(s);
    await run(50);
    const rows = Array.from(s.el.querySelectorAll(".lt-row"));
    expect(rows.length).toBeGreaterThan(5);
    expect(rows.slice(0, 4).map((r) => r.querySelector(".ch-num")!.textContent)).toEqual(["1", "2", "4", "3"]);
    s.action("down", false);
    await run(50);
    expect(titleOf(s.el)).toContain("Lumen Cinema");
  });
  it("OK opens the player on the focused channel; Back returns to the list", async () => {
    const app = demoApp();
    const s = liveScreen(app);
    app.push(s);
    await run(50);
    app.dispatch("ok", false);
    await run(50);
    expect(app.top!.el.classList.contains("live-player")).toBe(true);
    expect(app.top!.el.querySelector(".osd-sub")!.textContent).toContain("Harbour One");
    app.dispatch("back", false); app.dispatch("back", false);
    await run(500);
    expect(app.top).toBe(s);
  });
  it("the guide keeps few cells however far it moves", async () => {
    const app = demoApp();
    const s = liveScreen(app, false, "guide");
    app.push(s);
    await run(50);
    for (let i = 0; i < 40; i++) { s.action("right", true); await run(60); }
    for (let i = 0; i < 6; i++) { s.action("down", true); await run(60); }
    await run(500);
    expect(s.el.querySelectorAll(".lg-cell").length).toBeGreaterThan(5);
    expect(s.el.querySelectorAll(".lg-cell").length).toBeLessThan(160);
    expect(s.el.querySelectorAll(".lg-cell.on").length).toBe(1);
  });
});

describe("the live player gives the tuner back", () => {
  async function watching(o: Parameters<typeof fakeServer>[0] = {}) {
    const server = fakeServer(o), engine = fakeEngine(), app = signedIn();
    installLiveTv(app, () => undefined);
    await run(10);
    liveTv(app).refresh();
    await run(10);
    const s = livePlayerScreen(app, key(1), engine.make);
    app.push(s);
    await run(1200);
    if (o.dead !== "c1") engine.playing();
    return { server, engine, app, s };
  }
  const card = (el: HTMLElement) => el.querySelector(".lp-error")!.classList.contains("on");

  it("plays from the moment of tuning in, without a resume point", async () => {
    const { server, engine, s } = await watching();
    expect(server.open).toEqual(["ls1-c1"]);
    expect(engine.log).toEqual(["load c1 0 true"]);
    await run(10_000);
    expect(server.seen).toContain("POST /Sessions/Playing/Progress");
    s.destroy!();
  });
  it("on Back", async () => {
    const { server, app } = await watching();
    app.dispatch("back", false); app.dispatch("back", false);
    await run(1000);
    expect([server.open, app.top!.el.classList.contains("live-player")]).toEqual([[], false]);
  });
  it("when another screen replaces everything (Home)", async () => {
    const { server, app } = await watching();
    app.reset({ el: document.createElement("div"), action: () => false });
    await run(1000);
    expect(server.open).toEqual([]);
  });
  it("left while still tuning: closed as soon as the server answers", async () => {
    const server = fakeServer(), engine = fakeEngine(), app = signedIn();
    installLiveTv(app, () => undefined);
    await run(10); liveTv(app).refresh(); await run(10);
    app.push(livePlayerScreen(app, key(1), engine.make));
    await run(100);
    app.pop();
    await run(3000);
    expect([server.most.open, server.open, engine.log]).toEqual([1, [], ["destroy"]]);
  });
  it("changing channels: only the last one is tuned, after the old one is closed", async () => {
    const { server, engine, app, s } = await watching();
    app.dispatch("chup", false); await run(100); app.dispatch("chup", false);
    expect(s.el.querySelector(".osd-sub")!.textContent).toContain("Channel 3");
    await run(ZAP_MS + 2000);
    expect([server.open, server.most.open]).toEqual([["ls2-c3"], 1]);
    expect(engine.log.slice(-2)).toEqual(["stop", "load c3 0 true"]);
    app.dispatch("chlast", false);
    await run(ZAP_MS + 2000);
    expect(server.open).toEqual(["ls3-c1"]);
    s.destroy!(); await run(100);
    expect(server.open).toEqual([]);
  });
  it("a broken stream is tuned again once, then says so", async () => {
    const { server, engine, s } = await watching();
    engine.breaks();
    await run(1500);
    expect([server.open, card(s.el)]).toEqual([["ls2-c1"], false]);
    engine.playing(); engine.ends();
    await run(1500);
    expect([server.open, card(s.el)]).toEqual([[], true]);
    s.action("ok", false); // Try again
    await run(1500);
    expect([server.open, card(s.el)]).toEqual([["ls3-c1"], false]);
  });
  it("a channel that can't be tuned: the card, nothing left open", async () => {
    const { server, s } = await watching({ dead: "c1" });
    expect([server.open, card(s.el)]).toEqual([[], true]);
  });
  it("a channel without a picture", async () => {
    const server = fakeServer(), engine = fakeEngine(), app = signedIn();
    installLiveTv(app, () => undefined);
    await run(10); liveTv(app).refresh(); await run(10);
    const s = livePlayerScreen(app, key(1), engine.make);
    app.push(s);
    await run(60_000);
    expect([server.open, card(s.el)]).toEqual([[], true]);
  });
  it("the page closing: one request that outlives it, and nothing is tuned afterwards", async () => {
    const { server, app, s } = await watching();
    app.closing();
    expect(server.seen).toContain("POST /LiveStreams/Close keepalive");
    s.shown!();
    await run(3000);
    expect(server.open).toEqual([]);
  });
  it("pausing and seeking stay inside what the server kept", async () => {
    const { engine, app } = await watching();
    engine.at(4000);
    app.dispatch("rw", false);
    expect(engine.log.slice(-1)).toEqual(["seek 0"]);
    app.dispatch("ff", false); app.dispatch("ff", false);
    const to = Number(engine.log.slice(-1)[0].split(" ")[1]);
    expect(to).toBeLessThanOrEqual(60_000);
  });
});

describe("keys and engines", () => {
  it("CH keys: Samsung's own, LG's Page Up / Down", () => {
    expect([KEY.CH_UP, KEY.PAGE_UP, KEY.CH_DOWN, KEY.PAGE_DOWN, KEY.CH_LAST, 13].map(channelAction)).toEqual(["chup", "chup", "chdown", "chdown", "chlast", null]);
  });
  it("only Safari's native HLS is used for a channel", () => {
    expect([liveNative("maybe", "Google Inc."), liveNative("maybe", "Apple Computer, Inc.")]).toEqual(["", "maybe"]);
  });
});
