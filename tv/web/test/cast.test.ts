/**
 * Google Cast in the browser build (src/cast.ts, src/castPlan.ts): where it is offered, the URLs a
 * receiver gets (the token only to the title's own server), progress reports from a fake
 * receiver (the browser policy and the TV builds: test/builds.test.ts).
 */
import { describe, expect, it } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import type { MediaServerApi } from "../src/api/server";
import { CAST_SENDER_URL, castSenderSupported, loadCastSender, setCastStateForDemo } from "../src/cast";
import { castDecision, castInputOf, castMedia, CastReporter, ownServer } from "../src/castPlan";
import type { MediaItem } from "../src/model";
import { installCastMini } from "../src/ui/castUi";

const id = { product: "LumenPlay", version: "0", deviceName: "t", deviceId: "d" };
const TOKEN = "SECRET-TOKEN";
const jf = () => new JellyfinApi({ kind: "jellyfin", baseUrl: "http://192.168.1.30:8096", token: TOKEN, userId: "u", serverId: "s", serverName: "J", userName: "u" }, id);
const emby = () => new JellyfinApi({ kind: "emby", baseUrl: "http://192.168.1.31:8096", token: TOKEN, userId: "u", serverId: "e", serverName: "E", userName: "u" }, id);
const plex = () => new PlexApi({ kind: "plex", baseUrl: "http://192.168.1.20:32400", token: TOKEN, machineId: "m", serverName: "P", userName: "u" }, id);

const CHROME = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
const ANDROID_CHROME = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

function movie(kind: "jellyfin" | "emby" | "plex", media: MediaItem["media"]): MediaItem {
  return { key: `${kind}:s:42`, kind, serverId: "s", serverName: "S", id: "42", mediaSourceId: "src1", type: "movie", title: "Dune", providerIds: {},
    durationMs: 7_200_000, partKey: "/library/parts/77/123/file.mkv", media } as MediaItem;
}

describe("Cast: where it is offered", () => {
  it("Chrome on a desktop or Android phone, on a secure page of the browser build", () => {
    expect(castSenderSupported({ browserBuild: true, secure: true, userAgent: CHROME })).toBe(true);
    expect(castSenderSupported({ browserBuild: true, secure: true, userAgent: ANDROID_CHROME })).toBe(true);
  });
  it("never in the TV packages, on an http page, or a browser without a Cast sender", () => {
    expect(castSenderSupported({ browserBuild: false, secure: true, userAgent: CHROME })).toBe(false);
    expect(castSenderSupported({ browserBuild: true, secure: false, userAgent: CHROME })).toBe(false);
    for (const ua of [
      "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_0) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15",
      "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:133.0) Gecko/20100101 Firefox/133.0",
      "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/131.0 Mobile/15E148 Safari/604.1",
      CHROME + " Edg/131.0.0.0",
    ]) expect(castSenderSupported({ browserBuild: true, secure: true, userAgent: ua })).toBe(false);
  });
  it("never on a TV's own browser (a TV is the screen)", () => {
    for (const ua of [
      "Mozilla/5.0 (Web0S; Linux/SmartTV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/79.0.3945.79 Safari/537.36 WebAppManager",
      "Mozilla/5.0 (SMART-TV; LINUX; Tizen 6.0) AppleWebKit/537.36 (KHTML, like Gecko) 76.0.3809.146/6.0 TV Safari/537.36",
      "Mozilla/5.0 (X11; Linux armv7l) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/114.0.0.0 Safari/537.36 CrKey/1.56.500000",
    ]) expect(castSenderSupported({ browserBuild: true, secure: true, userAgent: ua })).toBe(false);
  });
  it("loads Google's sender script once and waits for the Cast API", async () => {
    const win: { __onGCastApiAvailable?: (ok: boolean) => void } = {};
    const p = loadCastSender(document, win);
    expect(loadCastSender(document, win)).toBe(p);
    const scripts = Array.from(document.head.querySelectorAll("script")).filter((s) => s.src === CAST_SENDER_URL);
    expect(scripts.length).toBe(1);
    win.__onGCastApiAvailable!(true);
    await expect(p).resolves.toBe(true);
  });
});

describe("Cast: what the receiver gets", () => {
  it("a cast-safe file plays as is (Jellyfin: ApiKey, the file's own URL)", () => {
    const it = movie("jellyfin", { container: "mp4", videoCodec: "H.264", height: 1080, audioCodec: "AAC" });
    const d = castDecision(castInputOf(it));
    expect(d.method).toBe("direct");
    const m = castMedia(jf(), it, d, "sess");
    const u = new URL(m.url);
    expect(u.pathname).toBe("/Videos/42/stream");
    expect(u.searchParams.get("ApiKey")).toBe(TOKEN);
    expect(m.contentType).toBe("video/mp4");
  });
  it("an MKV with DTS: the server's HLS, video copied, stereo AAC; a text subtitle as WebVTT with the token", () => {
    const it = movie("emby", { container: "mkv", videoCodec: "H.264", height: 1080, audioCodec: "DCA" });
    const sub = { id: "3", codec: "subrip", language: "eng", title: "English" };
    const d = castDecision(castInputOf(it, sub));
    expect(d).toEqual({ method: "remux", subtitle: "sidecar", copyAudio: false });
    const m = castMedia(emby(), it, d, "sess", sub);
    const u = new URL(m.url);
    expect(u.pathname).toBe("/Videos/42/master.m3u8");
    expect(u.searchParams.get("VideoCodec")).toBe("h264");
    expect(u.searchParams.get("AudioCodec")).toBe("aac");
    expect(u.searchParams.get("AllowVideoStreamCopy")).toBe("true");
    expect(u.searchParams.get("api_key")).toBe(TOKEN);
    expect(m.contentType).toBe("application/x-mpegURL");
    const v = new URL(m.vtt!.url);
    expect(v.pathname).toBe("/Videos/42/src1/Subtitles/3/0/Stream.vtt");
    expect(v.searchParams.get("api_key")).toBe(TOKEN);
  });
  it("Plex: HEVC 4K is converted for the Chromecast profile from the start, a subtitle burned in", () => {
    const it = movie("plex", { container: "mkv", videoCodec: "HEVC", height: 2160, audioCodec: "TRUEHD" });
    const sub = { id: "102", codec: "srt", language: "eng" };
    const d = castDecision(castInputOf(it, sub));
    expect(d).toEqual({ method: "transcode", subtitle: "burn", copyAudio: false });
    const m = castMedia(plex(), it, d, "sess", sub);
    const u = new URL(m.url);
    expect(u.pathname).toBe("/video/:/transcode/universal/start.m3u8");
    expect(u.searchParams.get("subtitles")).toBe("burn");
    expect(u.searchParams.get("subtitleStreamID")).toBe("102");
    expect(u.searchParams.get("videoResolution")).toBe("1920x1080");
    expect(u.searchParams.get("X-Plex-Platform")).toBe("Chromecast");
    expect(u.searchParams.get("offset")).toBe("0");
    expect(u.searchParams.get("X-Plex-Token")).toBe(TOKEN);
    expect(m.vtt).toBeUndefined();
  });
  it("a URL off the server's own host is refused (the token goes nowhere else)", () => {
    expect(ownServer("http://192.168.1.20:32400/x", "http://192.168.1.20:32400")).toBe(true);
    expect(ownServer("http://192.168.1.20:8080/x", "http://192.168.1.20:32400")).toBe(false);
    expect(ownServer("https://192.168.1.20:32400/x", "http://192.168.1.20:32400")).toBe(false);
    const evil: MediaServerApi = Object.assign(Object.create(jf()), { directUrl: () => "http://evil.example/f.mp4?ApiKey=" + TOKEN }) as MediaServerApi;
    const it = movie("jellyfin", { container: "mp4", videoCodec: "H.264", height: 720, audioCodec: "AAC" });
    expect(() => castMedia(evil, it, castDecision(castInputOf(it)), "s")).toThrow();
  });
});

describe("Cast: progress from a fake receiver", () => {
  function setup(sync = true) {
    const log: string[] = [];
    let clock = 0;
    const api = { kind: "jellyfin", report: async (e: string, _i: MediaItem, pos: number, paused: boolean, s: string, m: string) => { log.push(`${e} ${pos}${paused ? " paused" : ""} ${s} ${m}`); } } as unknown as MediaServerApi;
    const remembered: string[] = [];
    const r = new CastReporter(api, movie("jellyfin", {}), "S1", "DirectStream", sync, () => clock, (p, ended) => remembered.push(`${p}${ended ? " ended" : ""}`));
    return { r, log, remembered, tick: (ms: number) => { clock += ms; } };
  }
  it("start at the resume point once it plays, progress every 10 s, at once on pause", () => {
    const t = setup();
    t.r.onStatus({ state: "loading", positionMs: 0 });
    t.r.onStatus({ state: "buffering", positionMs: 1_800_000 });
    t.r.onStatus({ state: "playing", positionMs: 1_800_000, durationMs: 6_000_000 });
    t.tick(5_000); t.r.onStatus({ state: "playing", positionMs: 1_805_000 });
    t.tick(6_000); t.r.onStatus({ state: "playing", positionMs: 1_811_000 });
    t.r.onStatus({ state: "paused", positionMs: 1_812_000 });
    expect(t.log).toEqual(["start 1800000 S1 DirectStream", "progress 1811000 S1 DirectStream", "progress 1812000 paused S1 DirectStream"]);
  });
  it("the end reports stop at the runtime once (the server marks it watched)", () => {
    const t = setup();
    t.r.onStatus({ state: "playing", positionMs: 5_990_000, durationMs: 6_000_000 });
    t.r.onStatus({ state: "idle", positionMs: 0, idle: "finished" });
    t.r.onStatus({ state: "idle", positionMs: 0, idle: "finished" });
    t.r.end();
    expect(t.log).toEqual(["start 5990000 S1 DirectStream", "stop 6000000 paused S1 DirectStream"]);
    expect(t.remembered).toEqual(["6000000 ended"]);
  });
  it("stopped on the TV / disconnected: stop where it was; never before it played; sync off: nothing", () => {
    const a = setup();
    a.r.onStatus({ state: "playing", positionMs: 3_000_000 });
    a.r.onStatus({ state: "idle", positionMs: 0, idle: "cancelled" });
    expect(a.log).toEqual(["start 3000000 S1 DirectStream", "stop 3000000 paused S1 DirectStream"]);
    const b = setup();
    b.r.onStatus({ state: "idle", positionMs: 0, idle: "error" });
    b.r.end();
    expect(b.log).toEqual([]);
    const c = setup(false);
    c.r.onStatus({ state: "playing", positionMs: 1000 });
    c.r.end();
    expect(c.log).toEqual([]);
  });
});

describe("Cast: the \"Casting to …\" bar", () => {
  it("shows the device's name as text, whatever is in it", () => {
    const host = document.createElement("div");
    const stop = installCastMini(host);
    setCastStateForDemo({ connectedTo: "Den <b>TV</b> & co", now: { title: "Dune", positionMs: 0, durationMs: 1000, playing: true, buffering: false } });
    const label = host.querySelector(".cm-label")!;
    expect(label.querySelector("span")!.textContent).toBe("CASTING TO DEN <B>TV</B> & CO");
    expect(label.querySelectorAll("svg.cm-mark")).toHaveLength(1);
    expect(label.querySelector("b")).toBeNull();
    setCastStateForDemo({ connectedTo: null, now: null });
    stop();
  });
});
