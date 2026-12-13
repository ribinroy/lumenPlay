import { describe, expect, it } from "vitest";
import type { MediaServerApi } from "../src/api/server";
import { App, type Screen } from "../src/app";
import type { MediaItem } from "../src/model";
import { PlaybackSession, REPORT_EVERY_MS, type SessionOptions } from "../src/playback";
import { playItem } from "../src/screens/playItem";

const movie: MediaItem = {
  key: "jellyfin:s:m1", kind: "jellyfin", serverId: "s", serverName: "Home", id: "m1", type: "movie", title: "Paper Lanterns",
  providerIds: {}, positionMs: 754_000, durationMs: 6_000_000,
} as MediaItem;

/** A server that logs what the player asks of it (every kind reports: Plex too, since Plex sync). */
function fakeApi(kind: "jellyfin" | "plex" = "jellyfin", direct: string | null = "http://srv/direct") {
  const log: string[] = [];
  const api: MediaServerApi = {
    kind, cfg: { baseUrl: "http://srv" },
    directUrl: () => direct,
    hlsUrl: (_i, s) => `http://srv/hls?session=${s}`,
    stopTranscode: async (s) => { log.push(`stopTranscode ${s}`); },
    playbackExtras: async () => ({ chapters: [], trickplay: null, markers: [] }),
    nextEpisode: async () => null,
    thumbSource: () => ({ baseUrl: "http://srv", tokenParam: "t", token: "x" }),
  };
  api.report = async (event, _item, pos, paused, session, method, keepalive) => { log.push(`${event} ${pos} ${paused ? "paused" : "playing"} ${session} ${method}${keepalive ? " keepalive" : ""}`); };
  return { api, log };
}

function session(over: Partial<SessionOptions> = {}) {
  const engineLog: string[] = [];
  let pos = 754_000;
  let clock = 1_000_000;
  const { api, log } = fakeApi();
  const msgs: string[] = [];
  const s = new PlaybackSession({
    item: movie, api,
    engine: { load: (url, start) => engineLog.push(`load ${url} @${start}`), destroy: () => { engineLog.push("destroy"); pos = 0; } },
    sync: true, directPlay: true, transcode: true,
    withCaps: (url) => `${url}&caps`,
    position: () => pos, paused: () => false,
    say: (t) => msgs.push(t),
    sessionId: "S1",
    now: () => clock,
    ...over,
  });
  // [log]: the built-in fake server's (tests passing their own [api] read that one's log)
  return { s, log, engineLog, msgs, setPos: (p: number) => { pos = p; }, advance: (ms: number) => { clock += ms; } };
}

describe("Playback session", () => {
  it("direct-plays from the resume point", () => {
    const t = session();
    t.s.open();
    expect(t.engineLog).toEqual(["load http://srv/direct @754000"]);
    expect(t.s.method).toBe("DirectPlay");
  });

  it("reports start → progress (every 10 s) → stop, in that order and once each end", () => {
    const t = session();
    t.s.open();
    expect(t.s.playing()).toBe(true);
    expect(t.s.playing()).toBe(false); // a later `playing` (after a pause) is no new start
    t.s.tick(); // too soon
    t.advance(REPORT_EVERY_MS + 1);
    t.setPos(764_000);
    t.s.tick();
    t.s.destroy();
    t.s.destroy();
    expect(t.log).toEqual([
      "start 754000 playing S1 DirectPlay",
      "progress 764000 playing S1 DirectPlay",
      "stop 764000 playing S1 DirectPlay keepalive",
    ]);
    expect(t.engineLog.filter((x) => x === "destroy")).toHaveLength(1);
  });

  it("nothing reaches the server after destroy (a released engine reads 0:00)", () => {
    const t = session();
    t.s.open();
    t.s.playing();
    t.s.destroy();
    t.s.report("progress");
    t.advance(REPORT_EVERY_MS + 1);
    t.s.tick();
    t.s.error(true); // a late error: no fallback either
    expect(t.log.map((x) => x.split(" ")[0])).toEqual(["start", "stop"]);
    expect(t.engineLog).toEqual(["load http://srv/direct @754000", "destroy"]);
  });

  it("never started: no stop report, and no progress after the player went", () => {
    const t = session();
    t.s.open();
    t.s.destroy();
    t.s.report("progress");
    expect(t.log).toEqual([]);
  });

  it("falls back from direct play to the server's HLS (with the quality caps), once", () => {
    const t = session();
    t.s.open();
    t.s.error(true);
    expect(t.engineLog[1]).toBe("load http://srv/hls?session=S1&caps @754000");
    expect(t.s.method).toBe("Transcode");
    t.s.error(true);
    expect(t.engineLog).toHaveLength(2);
    expect(t.msgs[t.msgs.length - 1]).toBe("This TV can't play this file.");
    // conversion off in Settings: says so instead
    const off = session({ transcode: false });
    off.s.open();
    off.s.error(true);
    expect(off.engineLog).toHaveLength(1);
    expect(off.msgs[off.msgs.length - 1]).toContain("conversion is off");
  });

  it("no direct play (Settings, or no file): straight to the transcode", () => {
    const t = session({ directPlay: false });
    t.s.open();
    expect(t.engineLog).toEqual(["load http://srv/hls?session=S1&caps @754000"]);
  });

  it("ends the server's transcode on destroy, whether progress syncs or not", () => {
    for (const sync of [true, false]) {
      const { api, log } = fakeApi();
      const t = session({ api, sync });
      t.s.open();
      t.s.error(true);
      t.s.playing();
      t.s.destroy();
      expect(log.filter((x) => x.startsWith("stopTranscode"))).toEqual(["stopTranscode S1"]);
      expect(log.some((x) => x.startsWith("start"))).toBe(sync);
    }
    // direct play: no transcode to end
    const { api, log } = fakeApi();
    const d = session({ api });
    d.s.open();
    d.s.destroy();
    expect(log).toEqual([]);
  });

  it("Plex: start / stop reports like the others, and its transcode is still ended", () => {
    const { api, log } = fakeApi("plex", null);
    const t = session({ api });
    t.s.open();
    expect(t.engineLog[0]).toBe("load http://srv/hls?session=S1&caps @754000");
    t.s.playing();
    t.s.destroy();
    expect(log).toEqual(["start 754000 playing S1 Transcode", "stop 754000 playing S1 Transcode keepalive", "stopTranscode S1"]);
    expect(t.s.syncs).toBe(true);
  });

  it("the page closing mid-playback: a keepalive stop where it is, the Plex transcode ended — once, nothing after", () => {
    const { api, log } = fakeApi("plex", null);
    const t = session({ api });
    t.s.open();
    t.s.playing();
    t.setPos(1_200_000);
    t.s.closing();
    t.s.closing(); // pagehide twice
    t.advance(REPORT_EVERY_MS + 1);
    t.s.tick();
    t.s.report("progress", true); // the background's progress report that follows: dropped
    t.s.destroy(); // (if the page lingered) no second stop or transcode stop
    expect(log).toEqual(["start 754000 playing S1 Transcode", "stop 1200000 playing S1 Transcode keepalive", "stopTranscode S1"]);
  });

  it("the page closing before the first frames: no stop report, the transcode still ended", () => {
    const { api, log } = fakeApi("plex", null);
    const t = session({ api });
    t.s.open();
    t.s.closing();
    expect(log).toEqual(["stopTranscode S1"]);
  });

  it("a mere background (no closing) keeps reporting progress, and the stop comes when the player goes", () => {
    const t = session();
    t.s.open();
    t.s.playing();
    t.s.report("progress", true);
    t.s.destroy();
    expect(t.log.map((x) => x.split(" ")[0])).toEqual(["start", "progress", "stop"]);
  });

  it("a trailer (type other) never reports: no progress, no watched, the title's resume point untouched", () => {
    for (const kind of ["jellyfin", "plex"] as const) {
      const { api, log } = fakeApi(kind);
      const t = session({ api, item: { ...movie, kind, id: "t1", type: "other", positionMs: 0 } });
      expect(t.s.syncs).toBe(false);
      t.s.open(0);
      t.s.playing();
      t.advance(REPORT_EVERY_MS + 1);
      t.s.tick();
      t.s.report("progress", true);
      t.s.stop();
      t.s.destroy();
      expect(log).toEqual([]);
      expect(t.engineLog[0]).toBe("load http://srv/direct @0");
    }
  });
});

describe("playItem (Play on a card)", () => {
  function mount() {
    const root = document.createElement("div");
    const app = new App(root, "?nodemo");
    const owner: Screen = { el: document.createElement("div"), action: () => false };
    app.reset(owner);
    return { app, owner };
  }
  const player = (): Screen => ({ el: document.createElement("div"), action: () => false });

  it("a double press opens one player", async () => {
    const { app, owner } = mount();
    let made = 0;
    const show: MediaItem = { ...movie, type: "show" } as MediaItem;
    let release: (m: MediaItem | null) => void = () => undefined;
    app.allApis = app.apis = () => [{ kind: "jellyfin", firstEpisode: () => new Promise<MediaItem | null>((r) => { release = r; }) }] as never;
    const a = playItem(app, show, owner, () => { made++; return player(); });
    const b = playItem(app, show, owner, () => { made++; return player(); });
    release({ ...movie, type: "episode" } as MediaItem);
    expect(await a).toBe(true);
    expect(await b).toBe(false);
    expect(made).toBe(1);
    expect(app.depth).toBe(2);
    // a movie plays straight away — but not from a screen that isn't on top any more
    expect(await playItem(app, movie, owner, player)).toBe(false);
  });

  it("the user left while the first episode was looked up: no player", async () => {
    const { app, owner } = mount();
    const other: Screen = { el: document.createElement("div"), action: () => false };
    let release: (m: MediaItem | null) => void = () => undefined;
    app.allApis = app.apis = () => [{ kind: "jellyfin", firstEpisode: () => new Promise<MediaItem | null>((r) => { release = r; }) }] as never;
    const p = playItem(app, { ...movie, type: "show" } as MediaItem, owner, player);
    app.push(other); // e.g. Details opened meanwhile
    release({ ...movie, type: "episode" } as MediaItem);
    expect(await p).toBe(false);
    expect(app.top).toBe(other);
  });
});
