/**
 * Another quality while watching (OSD → Quality), against a fake server and a stubbed <video>:
 * the same file converted from where it is, the old conversion ended, one start report; a server
 * that can't convert → what played before, with a message; the pick goes on to the next episode.
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { asExtra } from "../src/extras";
import type { MediaItem } from "../src/model";
import { playerScreen } from "../src/screens/player";
import { playerSubtitles } from "../src/screens/playerSubtitles";
import { audioPick, pickedLanguages, rememberLanguage } from "../src/showLanguage";

const wait = (ms = 0) => new Promise((r) => setTimeout(r, ms));
const BASE = "http://192.168.0.20:8096";
let calls: Array<{ method: string; url: URL; body: string }>;
let at: number; // the <video>'s position, s
let isPaused: boolean;
let apps: App[] = [];

beforeEach(() => {
  calls = []; at = 0; isPaused = false;
  const proto = HTMLMediaElement.prototype;
  vi.spyOn(proto, "play").mockImplementation(() => { isPaused = false; return Promise.resolve(); });
  vi.spyOn(proto, "pause").mockImplementation(() => { isPaused = true; });
  vi.spyOn(proto, "load").mockImplementation(() => { at = 0; });
  vi.spyOn(proto, "paused", "get").mockImplementation(() => isPaused);
  vi.spyOn(proto, "currentTime", "get").mockImplementation(() => at);
  vi.spyOn(proto, "currentTime", "set").mockImplementation((s: number) => { at = s; });
  vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
    calls.push({ method: init?.method ?? "GET", url: new URL(url), body: String(init?.body ?? "") });
    const u = new URL(url);
    const n = Number((u.searchParams.get("StartItemId") ?? "ep-1").slice(3)) + 1; // the show goes on for ever
    const next = u.pathname === "/Shows/show/Episodes" ? [{ Id: `ep-${n}`, Name: `Part ${n}`, Type: "Episode", SeriesId: "show", SeriesName: "Show", ParentIndexNumber: 1, IndexNumber: n, RunTimeTicks: 3e10, UserData: {},
      MediaSources: [{ Id: `src-${n}`, Bitrate: 30_000_000, Container: "mkv", MediaStreams: [{ Type: "Video", Codec: "h264", Width: 1920, Height: 1080, Index: 0 },
        { Type: "Audio", Codec: "aac", Language: "eng", IsDefault: true, Index: 1 }, { Type: "Audio", Codec: "aac", Language: "ger", Index: 2 }] }] }] : [];
    return new Response(JSON.stringify({ Items: next }), { status: 200, headers: { "Content-Type": "application/json" } });
  });
});
afterEach(() => { for (const a of apps) a.popToRoot(); apps = []; vi.unstubAllGlobals(); vi.restoreAllMocks(); localStorage.clear(); document.body.innerHTML = ""; });

// as Chrome and Firefox: <video> can't switch the file's audio, the server sends the track wanted
const own = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, "audioTracks");
beforeEach(() => { delete (HTMLMediaElement.prototype as { audioTracks?: unknown }).audioTracks; });
afterEach(() => { if (own) Object.defineProperty(HTMLMediaElement.prototype, "audioTracks", own); });

const episode = (n: number, over: Partial<MediaItem> = {}): MediaItem => ({
  key: `jellyfin:s1:ep-${n}`, id: `ep-${n}`, kind: "jellyfin", serverId: "s1", serverName: "Thia", mediaSourceId: `src-${n}`,
  title: `Part ${n}`, type: "episode", seriesId: "show", seriesTitle: "Show", season: 1, episode: n, providerIds: {}, durationMs: 3_000_000,
  media: { resolution: "4K", height: 2160, bitrateKbps: 40_500, videoCodec: "HEVC", subtitles: [], audioStreams: [{ id: "1", codec: "aac", language: "en", isDefault: true }, { id: "2", codec: "aac", language: "de" }] },
  ...over,
} as unknown as MediaItem);

async function mount(item = episode(1), prefs: Record<string, string | boolean | number> = {}) {
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?nodemo");
  apps.push(app);
  app.store.save({ kind: "jellyfin", baseUrl: BASE, token: "tok", userId: "u1", serverId: "s1", serverName: "Thia", userName: "r" });
  app.store.setSettings({ ...app.store.settings(), prefs });
  app.reset({ el: document.createElement("div"), action: () => false });
  app.push(playerScreen(app, item, 0));
  await wait();
  const q = (s: string) => root.querySelector(s) as HTMLElement;
  const video = () => q("video") as HTMLVideoElement;
  return {
    app, video,
    src: () => new URL(video().src),
    frames: () => video().dispatchEvent(new Event("playing")),
    fail: () => video().dispatchEvent(new Event("error")),
    chip: () => q('[data-slot="quality"]'),
    label: () => q('[data-slot="quality"] .pc-label').textContent,
    notice: () => q(".p-notice").textContent,
    /** Pick the sheet's row that starts with [text]. */
    pick(text: string) {
      app.click(q('[data-slot="quality"]'));
      const row = Array.from(root.querySelectorAll(".pp-layer.in .sleep-panel .sheet-row")).filter((r) => r.textContent!.indexOf(text) >= 0)[0];
      app.click(row);
    },
  };
}
const ended = () => calls.filter((c) => c.method === "DELETE" && c.url.pathname === "/Videos/ActiveEncodings").map((c) => c.url.searchParams.get("PlaySessionId"));
const starts = () => calls.filter((c) => c.url.pathname === "/Sessions/Playing").length;

describe("quality in the player", () => {
  it("converts the same file from where it is; the next pick ends that conversion; one start report", async () => {
    const t = await mount();
    t.frames();
    expect(t.label()).toBe("4K");
    at = 600;
    t.pick("1080p · 8 Mbps");
    const u = t.src();
    expect(u.pathname).toBe("/Videos/ep-1/master.m3u8");
    expect([u.searchParams.get("MediaSourceId"), u.searchParams.get("VideoBitrate"), u.searchParams.get("MaxHeight"), u.searchParams.get("AudioStreamIndex")]).toEqual(["src-1", "8000000", "1080", "1"]);
    expect(t.label()).toBe("1080p");
    t.video().dispatchEvent(new Event("loadedmetadata"));
    expect(at).toBe(600);
    t.frames();
    at = 660;
    t.pick("480p · 1.5 Mbps");
    expect(ended()).toEqual([u.searchParams.get("PlaySessionId")]);
    const second = t.src().searchParams.get("PlaySessionId");
    expect(second).not.toBe(u.searchParams.get("PlaySessionId"));
    t.frames();
    t.pick("Original");
    expect(ended()[1]).toBe(second);
    expect(t.src().pathname).not.toContain("master.m3u8");
    t.frames();
    expect([t.label(), starts()]).toEqual(["4K", 1]);
  });

  it("leaving while the new stream opens keeps the position", async () => {
    const t = await mount();
    t.frames();
    at = 600;
    t.pick("1080p · 8 Mbps");
    t.app.pop();
    const stop = calls.filter((c) => c.url.pathname === "/Sessions/Playing/Stopped")[0];
    expect(JSON.parse(stop.body).PositionTicks).toBe(600 * 10_000_000);
  });

  it("a paused film stays paused", async () => {
    const t = await mount();
    t.frames();
    isPaused = true;
    t.pick("720p · 4 Mbps");
    t.frames();
    expect(isPaused).toBe(true);
  });

  it("the server can't convert: what played goes on where it was, with a message", async () => {
    const t = await mount();
    t.frames();
    at = 600;
    t.pick("1080p · 8 Mbps");
    t.fail();
    expect(t.src().pathname).not.toContain("master.m3u8");
    expect(t.notice()).toBe("The server can't convert this to 1080p · 8 Mbps. Back to: Original · 4K");
    expect(t.label()).toBe("4K");
    t.video().dispatchEvent(new Event("loadedmetadata"));
    expect(at).toBe(600);
  });

  it("the show's next episode opens in the picked quality; the Settings stay as they were", async () => {
    const t = await mount();
    t.frames();
    t.pick("720p · 4 Mbps");
    t.frames();
    await wait(20);
    t.app.dispatch("next", false);
    await wait(20);
    expect([t.src().pathname, t.src().searchParams.get("VideoBitrate")]).toEqual(["/Videos/ep-2/master.m3u8", "4000000"]);
    expect(t.app.store.settings().prefs ?? {}).toEqual({});
  });

  it("Settings' limit stays the top; no control with conversion off or for a trailer", async () => {
    const limited = await mount(episode(1), { "playback.quality_local": "1080p-8" });
    expect(limited.src().searchParams.get("VideoBitrate")).toBe("8000000");
    limited.frames();
    limited.app.click(limited.chip());
    expect(Array.from(document.querySelectorAll(".sleep-panel .sheet-row")).map((r) => r.textContent)[0]).toBe("Settings limit  1080p · 8 Mbps");
    const off = await mount(episode(1), { "playback.transcode": false });
    expect(off.chip().style.display).toBe("none");
    const trailer = await mount(episode(1, { type: "other" } as never));
    expect(trailer.chip().style.display).toBe("none");
  });
});

describe("with the language per show and \"Still watching?\"", () => {
  const GERMAN = audioPick({ id: "2", language: "de" } as never);
  const query = (t: Awaited<ReturnType<typeof mount>>) => { const q = t.src().searchParams; return [t.src().pathname, q.get("VideoBitrate"), q.get("AudioStreamIndex")]; };
  const prompt = () => document.querySelector(".pp-layer.in .resume-panel .rp-title");
  /** The episode plays to its end, untouched. */
  async function runsOut(t: Awaited<ReturnType<typeof mount>>) { t.frames(); await wait(20); t.video().dispatchEvent(new Event("ended")); await wait(20); }

  it("a stream reopened in another quality keeps the language picked for the show", async () => {
    rememberLanguage(episode(9), { audio: GERMAN });
    const t = await mount();
    expect(t.src().searchParams.get("AudioStreamIndex")).toBe("2");
    t.frames();
    t.pick("1080p · 8 Mbps");
    expect(query(t)).toEqual(["/Videos/ep-1/master.m3u8", "8000000", "2"]);
    t.frames();
    t.pick("Original"); // the file's own track is English: the server still sends the German one
    expect(t.src().searchParams.get("AudioStreamIndex")).toBe("2");
    expect(pickedLanguages(episode(1)).audio).toMatchObject({ language: GERMAN.language });
  });

  it("both go on from episode to episode, through the question too; the reopened stream is no episode of its own", async () => {
    rememberLanguage(episode(9), { audio: GERMAN });
    const t = await mount(episode(1), { "playback.still_watching": 2 });
    t.frames();
    t.pick("720p · 4 Mbps");
    await runsOut(t); // (its stream opened twice)
    expect(query(t)).toEqual(["/Videos/ep-2/master.m3u8", "4000000", "2"]);
    await runsOut(t);
    expect(query(t)).toEqual(["/Videos/ep-3/master.m3u8", "4000000", "2"]);
    expect(prompt()).toBeNull();
    await runsOut(t);
    expect(prompt()!.textContent).toBe("Still watching?");
    expect(t.src().pathname).toBe("/Videos/ep-3/master.m3u8");
    t.app.dispatch("ok", false);
    await wait(20);
    expect(query(t)).toEqual(["/Videos/ep-4/master.m3u8", "4000000", "2"]);
  });
});

describe("an extra counts as a trailer", () => {
  it("no Quality, no \"Still watching?\", nothing next; a language picked there isn't kept for the show", async () => {
    const extra = asExtra(episode(7, { title: "The Director" }), "interview", episode(1)).item;
    const t = await mount(extra, { "playback.still_watching": 2 });
    t.frames();
    await wait(20);
    expect(t.chip().style.display).toBe("none");
    t.app.click(document.querySelector('[data-slot="audio"]') as HTMLElement);
    t.app.click(Array.from(document.querySelectorAll(".pp-layer.in .sheet-row")).filter((r) => /German|Deutsch/.test(r.textContent!))[0] as HTMLElement);
    expect(t.src().searchParams.get("AudioStreamIndex")).toBe("2"); // played…
    expect([pickedLanguages(extra), pickedLanguages(episode(1))]).toEqual([{}, {}]); // …not remembered
    t.frames();
    t.video().dispatchEvent(new Event("ended"));
    expect([t.app.depth, document.querySelector(".resume-panel")]).toEqual([1, null]);
    expect(calls.filter((c) => c.url.pathname.indexOf("/Sessions/") === 0 || c.url.pathname.indexOf("/Episodes") >= 0)).toEqual([]);
  });
});

describe("the subtitle shown goes along (Samsung: the pipeline's own tracks)", () => {
  const make = (codec: string) => {
    const picked: Array<string | null> = [];
    let sel: string | null = "7";
    let list = ["6", "7"];
    const engine = { name: "avplay", shiftsSubtitles: true, setSubtitleOffset() {}, tracks: (k: string) => (k === "text" ? list.map((id) => ({ id, label: id, selected: id === sel })) : []), selectTrack(_k: string, id: string | null) { sel = id; picked.push(id); } };
    const session = { method: "DirectPlay", burned: false, burnedSubtitle: undefined as string | undefined, started: true, report() {}, reopen() {} };
    const api = { kind: "jellyfin", cfg: {}, subtitleUrl: (_i: unknown, s: { id: string; codec: string }) => `${BASE}/sub/${s.id}.vtt` };
    const item = episode(1, { media: { subtitles: [{ id: "2", codec: "srt", language: "en" }, { id: "3", codec, language: "de" }] } } as never);
    const subs = playerSubtitles({ app: { demo: false, store: {} }, item, api, engine, prefs: {}, session, cues: { set() {}, paint() {} }, notice: { show() {} }, gotAudio() {}, realPos: () => 0, paintChips() {}, gone: () => false } as never);
    return { subs, session, picked, shown: () => subs.textTracks().filter((t) => t.selected).map((t) => t.id), tracks: (l: string[]) => { list = l; } };
  };

  it("a text track: the app draws the server's copy during the conversion, the file's own shows again after it", () => {
    const t = make("srt");
    expect(t.subs.keepForReopen(false)).toBeUndefined();
    t.session.method = "Transcode"; t.tracks([]);
    expect([t.shown(), t.subs.drawing()]).toEqual([["srv:3"], true]);
    expect(t.subs.keepForReopen(true)).toBeUndefined();
    t.session.method = "DirectPlay"; t.tracks(["6", "7"]);
    t.subs.reopened();
    expect([t.shown(), t.subs.drawing()]).toEqual([["7"], false]);
  });

  it("a picture format: burned in by the conversion, not any more once the file plays", () => {
    const t = make("pgs");
    expect(t.subs.keepForReopen(false)).toBe("3");
    Object.assign(t.session, { method: "Transcode", burned: true, burnedSubtitle: "3" }); t.tracks([]);
    expect(t.shown()).toEqual(["srv:3"]);
    expect(t.subs.keepForReopen(false)).toBe("3");
    expect(t.subs.keepForReopen(true)).toBeUndefined();
    Object.assign(t.session, { method: "DirectPlay", burned: false, burnedSubtitle: undefined }); t.tracks(["6", "7"]);
    t.subs.reopened();
    expect(t.picked[t.picked.length - 1]).toBe("7");
  });
});
