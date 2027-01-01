/** Live TV tests: a fake one-tuner Jellyfin, a fake engine, an app signed in to it / in demo mode. */
import { vi } from "vitest";
import { App } from "../src/app";
import type { Engine, EngineEvents } from "../src/engine";

/* eslint-disable @typescript-eslint/no-explicit-any */
type J = any;
export const HOST = "http://jf.local:8096";
const CONFIG = { kind: "jellyfin" as const, baseUrl: HOST, token: "tok", userId: "u1", serverId: "s", serverName: "S", userName: "U" };
export const key = (n: number) => `jellyfin:s:c${n}`;

/** A Jellyfin with one tuner: who has it open, by live stream id. */
export function fakeServer(o: { channels?: number; allowed?: boolean; dead?: string } = {}) {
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

export function fakeEngine() {
  const log: string[] = [];
  let events: EngineEvents | null = null, paused = false, at = 0;
  const make = (ev: EngineEvents): Engine => {
    events = ev;
    return {
      el: document.createElement("div"), name: "html5", switchesAudio: false,
      load(url: string, startMs: number, live?: boolean) { log.push(`load ${/videos\/(\w+)/.exec(url)![1]} ${startMs} ${live}`); paused = false; },
      stop() { log.push("stop"); }, liveEndMs: () => 60_000, play() { paused = false; }, pause() { paused = true; }, seek(ms: number) { at = ms; log.push(`seek ${ms}`); },
      setVolume() { /* */ }, setSpeed(r: number) { log.push(`speed ${r}`); return true; }, setSubtitleOffset(ms: number) { log.push(`offset ${ms}`); }, positionMs: () => at, ready: () => true, durationMs: () => 0, paused: () => paused, tracks: () => [], selectTrack() { /* */ }, destroy() { log.push("destroy"); },
    } as unknown as Engine;
  };
  return { log, make, playing: () => events!.onPlaying(), breaks: () => events!.onError(false), ends: () => events!.onEnded(), at: (ms: number) => { at = ms; } };
}

export const run = (ms = 0) => vi.advanceTimersByTimeAsync(ms);
export const setHidden = (on: boolean) => Object.defineProperty(document, "hidden", { configurable: true, get: () => on });

export function signedIn(): App {
  localStorage.setItem("lumenplay.servers.v1", JSON.stringify([CONFIG]));
  const app = new App(document.createElement("div"), "");
  app.reset({ el: document.createElement("div"), action: () => false });
  return app;
}
export function demoApp(): App {
  const app = new App(document.createElement("div"), "?demo");
  app.reset({ el: document.createElement("div"), action: () => false });
  return app;
}
