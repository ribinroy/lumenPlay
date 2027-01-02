/**
 * Subtitles from the title's server (fetch fakes only — never a real server):
 *  - inside the file (MKV / MP4) on the TV web app: <video> never exposes them, so the player
 *    lists the server's streams, fetches text ones and draws them, and burns in the rest;
 *  - the server's own search (Jellyfin / Emby RemoteSearch, Plex on-demand subtitles) —
 *    serverSubtitles.ts + JellyfinApi / PlexApi (Android: core ServerSubtitlesTest).
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import { parseMetadata, PlexApi } from "../src/api/plex";
import type { MediaServerApi } from "../src/api/server";
import { App } from "../src/app";
import type { MediaItem, ServerSubtitle } from "../src/model";
import { PlaybackSession } from "../src/playback";
import { needsBurn } from "../src/policies";
import { P, pickSubtitle, withPref } from "../src/prefs";
import { playerScreen } from "../src/screens/player";
import {
  awaitNewServerSubtitle, loadCues, newServerSubtitle, parseRemoteSubtitles, rankRemoteSubtitles, resultKey, resultTags,
  searchSubtitles, serverTrackLabel, ServerSubtitlesError, textUrl, type OnlineSubtitle,
} from "../src/serverSubtitles";
import { rememberChoice, savedChoice } from "../src/savedSubtitles";
import { parseAss, parseCues, parseSubtitleText, plainCue, srtToVtt } from "../src/subtitleText";

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));
const id = { deviceId: "d", product: "LumenPlay", version: "1", device: "TV" } as never;
const jf = new JellyfinApi({ kind: "jellyfin", baseUrl: "http://jf:8096", token: "tok", userId: "u", serverId: "s", serverName: "J" } as never, id);
const plex = new PlexApi({ kind: "plex", baseUrl: "http://plex:32400", token: "ptok", machineId: "m", serverName: "P" } as never, id);
const jfMovie = { key: "jellyfin:s:m1", kind: "jellyfin", serverId: "s", serverName: "J", id: "m1", mediaSourceId: "src1", type: "movie", title: "T", providerIds: {} } as MediaItem;
const plexMovie = { ...jfMovie, key: "plex:m:9", kind: "plex", id: "9", mediaSourceId: undefined } as MediaItem;

const srt = "1\n00:00:01,000 --> 00:00:04,000\nHello <i>there</i>\n\n2\n00:00:05,000 --> 00:00:06,500\nSecond line\n";

describe("server subtitle URLs (Android JellyfinStreams.subtitle / PlexStreams.externalSubtitle)", () => {
  it("Jellyfin / Emby: any text stream, inside the file or next to it, as WebVTT; pictures: none", () => {
    expect(textUrl(jf, jfMovie, { id: "3", codec: "subrip" })).toBe("http://jf:8096/Videos/m1/src1/Subtitles/3/0/Stream.vtt");
    expect(textUrl(jf, jfMovie, { id: "4", codec: "ass", external: true })).toBe("http://jf:8096/Videos/m1/src1/Subtitles/4/0/Stream.vtt");
    expect(textUrl(jf, { ...jfMovie, mediaSourceId: undefined }, { id: "3", codec: "srt" })).toContain("/Videos/m1/m1/Subtitles/3/0/");
    expect(textUrl(jf, jfMovie, { id: "5", codec: "pgssub" })).toBeNull();
    expect(textUrl(jf, jfMovie, { id: "6", codec: "dvd_subtitle" })).toBeNull();
  });

  it("Plex: external text files by their key; subtitles inside the file and pictures: none (burned in)", () => {
    expect(textUrl(plex, plexMovie, { id: "55", codec: "srt", external: true, path: "/library/streams/55" })).toBe("http://plex:32400/library/streams/55?X-Plex-Token=ptok");
    expect(textUrl(plex, plexMovie, { id: "56", codec: "srt" })).toBeNull();
    expect(textUrl(plex, plexMovie, { id: "57", codec: "pgs", external: true, path: "/library/streams/57" })).toBeNull();
    expect(textUrl(plex, plexMovie, { id: "58", codec: "smi", external: true, path: "/library/streams/58" })).toBeNull();
    expect(textUrl(undefined, plexMovie, { id: "55", codec: "srt", external: true, path: "/library/streams/55" })).toBeNull();
  });

  it("Plex: the stream key and title come from the metadata (only server-relative paths)", () => {
    const p = parseMetadata({ ratingKey: "9", type: "movie", title: "M", Media: [{ Part: [{ key: "/p", Stream: [
      { streamType: 3, id: 55, codec: "srt", languageCode: "eng", key: "/library/streams/55", title: "SDH" },
      { streamType: 3, id: 56, codec: "srt", languageCode: "ger", key: "//evil/x" },
      { streamType: 3, id: 57, codec: "ass", languageCode: "jpn" },
    ] }] }] }, { baseUrl: "http://plex", token: "t", machineId: "m", serverName: "P" })!;
    expect(p.media!.subtitles!.map((s) => [s.id, s.external, s.path, s.title])).toEqual([
      ["55", true, "/library/streams/55", "SDH"], ["56", true, undefined, undefined], ["57", false, undefined, undefined],
    ]);
  });
});

describe("server subtitle rows and burn-in", () => {
  it("labels as Android's (TrackPicker.subtitleLabel): language, one tag", () => {
    expect(serverTrackLabel({ id: "1", codec: "subrip", language: "eng" })).toEqual({ label: "English", tag: "SRT" });
    expect(serverTrackLabel({ id: "2", codec: "pgssub", language: "ger", isForced: true })).toEqual({ label: "German", tag: "Forced" });
    expect(serverTrackLabel({ id: "3", codec: "srt", language: "eng", isHearingImpaired: true, external: true })).toEqual({ label: "English", tag: "SDH" });
    expect(serverTrackLabel({ id: "4", codec: "ass", title: "Signs & Songs" })).toEqual({ label: "Signs & Songs", tag: "ASS" });
    expect(serverTrackLabel({ id: "5", codec: "ass", language: "eng", title: "Commentary" }).tag).toBe("ASS");
    expect(serverTrackLabel({ id: "6", codec: "hdmv_pgs_subtitle" })).toEqual({ label: "Subtitles", tag: "PGS" });
  });

  it("burned when the app can't draw it (PlaybackDecider.canRenderLocally), else by policy", () => {
    const s: ServerSubtitle = { id: "56", codec: "srt" };
    expect(needsBurn(s, "auto")).toBe(false);
    expect(needsBurn(s, "auto", false)).toBe(true); // Plex: text inside the file
    expect(needsBurn(s, "auto", true)).toBe(false);
    expect(needsBurn({ id: "1", codec: "pgssub" }, "auto", true)).toBe(true);
  });

  it("the initial pick reads the server's flags (forced / SDH / picture), not only the label", () => {
    const s = withPref(withPref({} as never, P.SUB_MODE, "always"), P.SUB_LANGUAGES, ["en"]);
    const tracks = [
      { id: "a", label: "English", lang: "eng", selected: false, isHearingImpaired: true },
      { id: "b", label: "English", lang: "eng", selected: false, isImage: true },
      { id: "c", label: "English", lang: "eng", selected: false },
    ];
    expect(pickSubtitle(tracks, "jpn", s, "en")!.id).toBe("c");
  });
});

describe("subtitle text formats", () => {
  it("ASS / SSA dialogue: Format order, commas in the text, \\N breaks, overrides and drawings dropped", () => {
    const ass = [
      "[Script Info]", "Title: x", "", "[Events]",
      "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
      "Dialogue: 0,0:00:02.50,0:00:04.00,Default,,0,0,0,,{\\an8}Hello, world\\NSecond",
      "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,First",
      "Dialogue: 0,0:00:03.00,0:00:05.00,Default,,0,0,0,,{\\p1}m 0 0 l 100 0{\\p0}",
    ].join("\r\n");
    expect(parseAss(ass)).toEqual([
      { startMs: 1000, endMs: 2000, text: "First" },
      { startMs: 2500, endMs: 4000, text: "Hello, world\nSecond" },
    ]);
    expect(parseSubtitleText(ass)).toHaveLength(2);
  });

  it("WebVTT as Jellyfin converts it (header, cue settings) and SRT", () => {
    const vtt = "WEBVTT\n\n00:00:01.000 --> 00:00:02.000 line:90% align:center\nHi\n\n00:01:00.000 --> 00:01:02.000\nBye\n";
    expect(parseSubtitleText(vtt)).toEqual([{ startMs: 1000, endMs: 2000, text: "Hi" }, { startMs: 60000, endMs: 62000, text: "Bye" }]);
    expect(parseSubtitleText(srt)).toHaveLength(2);
  });

  it("tags and overrides go, what is never closed stays", () => {
    expect(plainCue("{\\an8}<i>Hi</i> <font color=red>you</font>")).toBe("Hi you");
    expect(plainCue("<b>One</b> {\\an8 <i")).toBe("One {\\an8 <i");
    expect(srtToVtt("1\n00:00:01,000 --> 00:00:02,000\n{\\an8}<i>Hi</i><font x>!</font>\n")).toContain("\n<i>Hi</i>!\n");
  });

  it("a file made to be slow to read is read in no time", () => {
    const many = (x: string) => new Array(100_000).join(x);
    const line = "[Events]\nFormat: Start, End, Text\nDialogue: 0:00:01.00,0:00:02.00,";
    const t0 = Date.now();
    parseSubtitleText(many("\n"));
    parseCues(`${many("1")} --> 00:00:02,000\nx`);
    parseAss(line + many("{"));
    parseAss(line + many("{\\p"));
    for (const x of ["{\\", "<a", "<"]) plainCue(many(x));
    expect(Date.now() - t0).toBeLessThan(3000); // (each of them took 5 s and more)
  });

  it("loadCues: fetched once, errors and empty files throw", async () => {
    const urls: string[] = [];
    const ok = (body: string, status = 200) => async (u: string) => { urls.push(u); return new Response(body, { status }); };
    expect(await loadCues("http://jf/s.vtt", ok(srt))).toHaveLength(2);
    expect(urls).toEqual(["http://jf/s.vtt"]);
    await expect(loadCues("http://jf/s.vtt", ok("", 404))).rejects.toThrow("HTTP 404");
    await expect(loadCues("http://jf/s.vtt", ok("WEBVTT\n\n"))).rejects.toThrow();
  });
});

describe("PlaybackSession.reopen (switching to / from a burned-in subtitle)", () => {
  function session() {
    const loads: string[] = [];
    const log: string[] = [];
    const api = {
      kind: "jellyfin", cfg: { baseUrl: "http://srv" },
      directUrl: () => "http://srv/direct",
      hlsUrl: (_i: MediaItem, s: string, o?: { burnSubtitle?: string }) => `http://srv/hls?session=${s}&burn=${o && o.burnSubtitle}`,
      stopTranscode: async (s: string) => { log.push(`stop ${s}`); },
      playbackExtras: async () => ({ chapters: [], trickplay: null, markers: [] }),
      nextEpisode: async () => null,
      thumbSource: () => ({ baseUrl: "", tokenParam: "", token: "" }),
    } as unknown as MediaServerApi;
    const s = new PlaybackSession({
      item: jfMovie, api, engine: { load: (u, at) => loads.push(`${u} @${at}`), destroy: () => undefined },
      sync: false, directPlay: true, transcode: true, withCaps: (u) => u, position: () => 0, paused: () => false, say: () => undefined, sessionId: "S",
    });
    return { s, loads, log };
  }

  it("burns in at the current position with a new conversion, then back to the file itself", () => {
    const t = session();
    t.s.open(1000);
    expect(t.loads).toEqual(["http://srv/direct @1000"]);
    t.s.reopen(60_000, "5");
    expect(t.s.burnedSubtitle).toBe("5");
    expect(t.s.method).toBe("Transcode");
    expect(t.loads[1]).toBe("http://srv/hls?session=S&burn=5 @60000");
    t.s.reopen(90_000, "7"); // another picture subtitle: the running conversion ends, a new session id
    expect(t.log).toEqual(["stop S"]);
    expect(t.s.id).toBe("S-1");
    expect(t.loads[2]).toBe("http://srv/hls?session=S-1&burn=7 @90000");
    t.s.reopen(120_000, undefined);
    expect(t.log).toEqual(["stop S", "stop S-1"]);
    expect(t.s.burnedSubtitle).toBeUndefined();
    expect(t.s.method).toBe("DirectPlay");
    expect(t.loads[3]).toBe("http://srv/direct @120000");
  });
});

describe("the player on the TV (<video>): the file's subtitles from the server", () => {
  afterEach(() => { vi.unstubAllGlobals(); vi.restoreAllMocks(); });

  /** A player for [item] on a fake server; <video> without any text track of its own (webOS / MKV). */
  function mount(item: MediaItem, api: MediaServerApi, settings: (s: never) => never = (s) => s) {
    vi.spyOn(HTMLMediaElement.prototype, "play").mockImplementation(() => Promise.resolve());
    vi.spyOn(HTMLMediaElement.prototype, "load").mockImplementation(() => undefined);
    vi.spyOn(HTMLMediaElement.prototype, "pause").mockImplementation(() => undefined);
    const fetched: string[] = [];
    vi.stubGlobal("fetch", async (u: string) => {
      if (/\/Users\/Me$/.test(String(u))) return new Response("{}", { status: 200 }); // may this user watch together? (no subtitle)
      fetched.push(String(u)); return new Response(srt, { status: 200 }); });
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?nodemo");
    app.store.setSettings(settings(app.store.settings() as never));
    (app as unknown as { apis: () => MediaServerApi[] }).apis = () => [api];
    app.reset({ el: document.createElement("div"), action: () => false });
    app.push(playerScreen(app, item, 0));
    const video = root.querySelector("video") as HTMLVideoElement;
    Object.defineProperty(video, "textTracks", { value: [] });
    let now = 0;
    Object.defineProperty(video, "currentTime", { get: () => now, set: (v: number) => { now = v; } });
    return { app, root, video, fetched, at: (s: number) => { now = s; video.dispatchEvent(new Event("timeupdate")); } };
  }

  function fakeServer(kind: "jellyfin" | "plex", subtitles: ServerSubtitle[] | null, real: MediaServerApi) {
    const log: string[] = [];
    const api = {
      kind, cfg: { baseUrl: real.cfg.baseUrl },
      directUrl: () => `${real.cfg.baseUrl}/direct`,
      hlsUrl: (_i: MediaItem, s: string, o?: { burnSubtitle?: string }) => { log.push(`hls burn=${o && o.burnSubtitle}`); return `${real.cfg.baseUrl}/hls?session=${s}`; },
      stopTranscode: async () => undefined,
      playbackExtras: async () => ({ chapters: [], trickplay: null, markers: [] }),
      nextEpisode: async () => null,
      thumbSource: () => ({ baseUrl: "", tokenParam: "", token: "" }),
      subtitleUrl: (i: MediaItem, s: ServerSubtitle) => real.subtitleUrl!(i, s),
      item: async () => { log.push("item"); return subtitles ? { ...plexMovie, media: { subtitles, audioLanguage: "eng" } } : null; },
    } as unknown as MediaServerApi;
    return { api, log };
  }

  const subRows = (root: HTMLElement) => Array.prototype.map.call(root.querySelectorAll(".track-panel .tp-col:last-child .sheet-row"), (r: Element) => r.textContent!.trim()) as string[];

  it("Jellyfin MKV: the embedded subtitles are listed, the preferred one shows (fetched as text, drawn by the app)", async () => {
    const subs: ServerSubtitle[] = [
      { id: "2", codec: "subrip", language: "eng", isDefault: true },
      { id: "3", codec: "pgssub", language: "ger" },
    ];
    const { api } = fakeServer("jellyfin", null, jf);
    const t = mount({ ...jfMovie, media: { subtitles: subs, audioLanguage: "jpn" } }, api,
      (s) => withPref(withPref(s, P.SUB_MODE, "always"), P.SUB_LANGUAGES, ["en"]) as never);
    await wait(10);
    t.video.dispatchEvent(new Event("playing"));
    await wait(10);
    expect(t.fetched).toEqual(["http://jf:8096/Videos/m1/src1/Subtitles/2/0/Stream.vtt"]);
    t.at(2);
    expect(t.root.querySelector(".sub-cues")!.textContent).toBe("Hello there");
    t.at(4.5);
    expect(t.root.querySelector(".sub-cues")!.textContent).toBe("");
    expect(t.root.querySelector(".pchip[data-slot=subs] .pc-label")!.textContent).toBe("English");
    // the sheet: Off, both streams of the file (the picture one burned in), then the online search
    t.app.dispatch("ok", false);
    for (let i = 0; i < 3; i++) t.app.dispatch("right", false); // Play → ⏩ → Audio → Subtitles
    t.app.dispatch("ok", false);
    expect(subRows(t.root).slice(0, 3)).toEqual(["Off", "English  SRT", "German  PGS"]);
    t.app.pop();
  });

  it("picking a picture subtitle burns it in where playback is; Off goes back to the file", async () => {
    const subs: ServerSubtitle[] = [{ id: "3", codec: "pgssub", language: "ger" }];
    const { api, log } = fakeServer("jellyfin", null, jf);
    const t = mount({ ...jfMovie, media: { subtitles: subs } }, api, (s) => withPref(s, P.SUB_MODE, "off") as never);
    await wait(10);
    t.video.dispatchEvent(new Event("playing"));
    expect(t.video.getAttribute("src")).toBe("http://jf:8096/direct");
    t.at(600);
    t.app.dispatch("ok", false);
    for (let i = 0; i < 3; i++) t.app.dispatch("right", false); // Play → ⏩ → Audio → Subtitles
    t.app.dispatch("ok", false); // the sheet, on "Off"
    t.app.dispatch("down", false);
    t.app.dispatch("ok", false); // German (PGS)
    expect(log).toEqual(["hls burn=3"]);
    expect(t.video.getAttribute("src")).toContain("http://jf:8096/hls");
    t.app.dispatch("ok", false); // the sheet again
    t.app.dispatch("up", false);
    t.app.dispatch("ok", false); // Off
    expect(t.video.getAttribute("src")).toBe("http://jf:8096/direct");
    expect(log).toEqual(["hls burn=3"]);
    t.app.pop();
  });

  it("a picture subtitle with conversion off: a notice, nothing applied, nothing remembered (B6)", async () => {
    localStorage.clear();
    const subs: ServerSubtitle[] = [{ id: "3", codec: "pgssub", language: "ger" }];
    const { api, log } = fakeServer("jellyfin", null, jf);
    const t = mount({ ...jfMovie, media: { subtitles: subs } }, api, (s) => withPref(withPref(s, P.SUB_MODE, "off"), P.TRANSCODE, false) as never);
    await wait(10);
    t.video.dispatchEvent(new Event("playing"));
    t.app.dispatch("ok", false);
    for (let i = 0; i < 3; i++) t.app.dispatch("right", false); // Play → ⏩ → Audio → Subtitles
    t.app.dispatch("ok", false); // the sheet, on "Off"
    t.app.dispatch("down", false);
    t.app.dispatch("ok", false); // German (PGS): needs the conversion, which is off
    expect(log).toEqual([]);
    expect(t.root.querySelector(".p-notice")!.textContent).toContain("off in Settings");
    expect(savedChoice(jfMovie.key, "src1")).toBeNull();
    t.app.pop();
    localStorage.clear(); // (conversion back on for the next tests)
  });

  it("Plex from a listing: the stream list is fetched first; a forced subtitle inside the file is burned in", async () => {
    const subs: ServerSubtitle[] = [{ id: "56", codec: "srt", language: "eng", isForced: true }];
    const { api, log } = fakeServer("plex", subs, plex);
    const t = mount({ ...plexMovie, media: { container: "mkv" } }, api, (s) => withPref(s, P.SUB_MODE, "forced") as never);
    await wait(10);
    expect(log).toEqual(["item", "hls burn=56"]);
    t.video.dispatchEvent(new Event("playing"));
    t.app.dispatch("ok", false);
    for (let i = 0; i < 3; i++) t.app.dispatch("right", false); // Play → ⏩ → Audio → Subtitles
    t.app.dispatch("ok", false);
    expect(subRows(t.root)[1]).toBe("English  Forced");
    expect(t.root.querySelectorAll(".track-panel .tp-col:last-child .sheet-row")[1].querySelector(".sr-check.on")).not.toBeNull();
    t.app.pop();
  });

  // ── with the per-title choice and "Show subtitles automatically" (feat/subtitle-server-search-autoshow) ──
  describe("saved choice > Settings > none, on the server's streams", () => {
    afterEach(() => { localStorage.clear(); });
    const subs: ServerSubtitle[] = [
      { id: "2", codec: "subrip", language: "eng" },
      { id: "3", codec: "pgssub", language: "ger" },
    ];

    it("a saved picture subtitle is burned in from the start (one conversion, Settings say off)", async () => {
      rememberChoice(jfMovie.key, "src1", { id: "srv:3", language: "ger", title: "German", at: 1 });
      const { api, log } = fakeServer("jellyfin", null, jf);
      const t = mount({ ...jfMovie, media: { subtitles: subs } }, api, (s) => withPref(s, P.SUB_MODE, "off") as never);
      await wait(10);
      t.video.dispatchEvent(new Event("playing"));
      await wait(10);
      expect(log).toEqual(["hls burn=3"]);
      expect(t.fetched).toEqual([]);
      t.app.pop();
    });

    it("a saved text subtitle is drawn by the app: no conversion, Settings' pick ignored", async () => {
      rememberChoice(jfMovie.key, "src1", { id: "srv:2", language: "eng", title: "English", at: 1 });
      const { api, log } = fakeServer("jellyfin", null, jf);
      const t = mount({ ...jfMovie, media: { subtitles: subs } }, api,
        (s) => withPref(withPref(s, P.SUB_MODE, "always"), P.SUB_LANGUAGES, ["de"]) as never);
      await wait(10);
      t.video.dispatchEvent(new Event("playing"));
      await wait(10);
      expect(log).toEqual([]);
      expect(t.fetched).toEqual(["http://jf:8096/Videos/m1/src1/Subtitles/2/0/Stream.vtt"]);
      expect(t.root.querySelector(".pchip[data-slot=subs] .pc-label")!.textContent).toBe("English");
      t.app.pop();
    });

    it("auto-show on a text subtitle never starts a conversion; off saved beats Settings", async () => {
      const { api, log } = fakeServer("jellyfin", null, jf);
      let t = mount({ ...jfMovie, media: { subtitles: subs } }, api, (s) => withPref(withPref(s, P.SUB_MODE, "preferred"), P.SUB_LANGUAGES, ["en"]) as never);
      await wait(10);
      t.video.dispatchEvent(new Event("playing"));
      await wait(10);
      expect(log).toEqual([]);
      expect(t.root.querySelector(".pchip[data-slot=subs] .pc-label")!.textContent).toBe("English");
      t.app.pop();
      rememberChoice(jfMovie.key, "src1", { off: true, at: 1 });
      t = mount({ ...jfMovie, media: { subtitles: subs } }, api, (s) => withPref(withPref(s, P.SUB_MODE, "always"), P.SUB_LANGUAGES, ["de"]) as never);
      await wait(10);
      t.video.dispatchEvent(new Event("playing"));
      await wait(10);
      expect(log).toEqual([]); // German (PGS) would need burning: the saved "off" wins
      expect(t.fetched).toEqual([]);
      t.app.pop();
    });

    it("a saved sidecar the server lists only now (fresh list on open) is restored when it arrives, listed once", async () => {
      rememberChoice(jfMovie.key, "src1", { id: "srv:5", language: "fre", title: "French", at: 1 });
      const { api } = fakeServer("jellyfin", null, jf);
      let release: () => void = () => undefined;
      const later = new Promise<void>((r) => { release = r; });
      (api as unknown as { subtitleStreams: () => Promise<ServerSubtitle[]> }).subtitleStreams = () => later.then(() => subs.concat([{ id: "5", codec: "srt", language: "fre", external: true }]));
      const t = mount({ ...jfMovie, media: { subtitles: subs } }, api, (s) => withPref(s, P.SUB_MODE, "off") as never);
      await wait(10);
      t.video.dispatchEvent(new Event("playing"));
      await wait(10);
      expect(t.fetched).toEqual([]);
      release();
      await wait(10);
      expect(t.fetched).toEqual(["http://jf:8096/Videos/m1/src1/Subtitles/5/0/Stream.vtt"]);
      t.app.dispatch("ok", false);
      for (let i = 0; i < 3; i++) t.app.dispatch("right", false); // Play → ⏩ → Audio → Subtitles
      t.app.dispatch("ok", false);
      expect(subRows(t.root).filter((r) => r.indexOf("French") === 0)).toEqual(["French  SRT"]);
      t.app.pop();
    });
  });
});

// ── the server's own subtitle search ──────────────────────────────────────────────────────
const reply = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { "Content-Type": "application/json" } });
afterEach(() => { vi.unstubAllGlobals(); });

const cfg = { kind: "jellyfin" as const, baseUrl: "http://192.168.0.20:8096", token: "SECRET", userId: "u1", serverId: "s1", serverName: "Thia", userName: "r" };
const clientId = { product: "LumenPlay", version: "1", deviceName: "TV", deviceId: "d1" };
const item = { key: "jellyfin:s1:item-9", id: "item-9", kind: "jellyfin", mediaSourceId: "src-1", title: "Movie", type: "movie", providerIds: {} } as unknown as MediaItem;

const RESULTS = [
  { ThreeLetterISOLanguageName: "eng", Id: "os-111", ProviderName: "Open Subtitles", Name: "Movie.WEB", Format: "srt", DownloadCount: 120 },
  { ThreeLetterISOLanguageName: "eng", Id: "os-222", ProviderName: "Open Subtitles", Name: "Movie.BluRay", Format: "srt", DownloadCount: 40, IsHashMatch: true, HearingImpaired: true },
  { ThreeLetterISOLanguageName: "eng", Id: "os-333", ProviderName: "Open Subtitles", Name: "Movie AI", Format: "srt", DownloadCount: 900, MachineTranslated: true },
];

describe("server subtitle search (Jellyfin / Emby RemoteSearch)", () => {
  it("parses and ranks: hash match first, machine translation last", () => {
    const r = rankRemoteSubtitles(parseRemoteSubtitles(RESULTS), ["eng"]);
    expect(r.map((x) => x.id)).toEqual(["os-222", "os-111", "os-333"]);
    expect(r[0]).toMatchObject({ language: "eng", provider: "Open Subtitles", release: "Movie.BluRay", hearingImpaired: true, hashMatch: true });
    expect(resultKey(r[0])).toBe("srv:os-222");
    expect(resultTags(r[0])).toContain("Open Subtitles");
    expect(resultTags(r[0])).toContain("Matches this file");
  });

  it("asks the server for each preferred language, with auth in a header", async () => {
    const urls: string[] = [];
    const heads: Array<Record<string, string>> = [];
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      urls.push(url);
      heads.push((init?.headers ?? {}) as Record<string, string>);
      return reply(url.indexOf("/ger") > 0 ? [{ ThreeLetterISOLanguageName: "ger", Id: "g1", Name: "G" }] : [RESULTS[0]]);
    });
    const found = await new JellyfinApi(cfg, clientId).remoteSubtitles(item, ["ger", "en"]);
    expect(urls[0]).toBe("http://192.168.0.20:8096/Items/item-9/RemoteSearch/Subtitles/ger?IsPerfectMatch=false&MediaSourceId=src-1");
    expect(urls[1]).toContain("/Items/item-9/RemoteSearch/Subtitles/eng?");
    expect(urls.join(" ")).not.toContain("SECRET");
    expect(heads[0]["X-Emby-Token"]).toBe("SECRET");
    expect(found.map((r) => r.id)).toEqual(["g1", "os-111"]);
  });

  it("an empty answer = no provider; 401 / 403 = no permission; 500 = failed", async () => {
    const api = new JellyfinApi(cfg, clientId);
    vi.stubGlobal("fetch", async () => reply([]));
    await expect(api.remoteSubtitles(item, ["eng"])).rejects.toMatchObject({
      reason: "NO_PROVIDER", message: "Nothing found on Thia in English. If no title ever finds any, check that the OpenSubtitles plugin is installed and signed in on the server.",
    });
    let calls = 0;
    vi.stubGlobal("fetch", async () => { calls++; return reply({}, 403); });
    await expect(api.remoteSubtitles(item, ["eng", "ger"])).rejects.toMatchObject({ reason: "NO_PERMISSION" });
    expect(calls).toBe(1);
    vi.stubGlobal("fetch", async () => reply({}, 401));
    await expect(api.remoteSubtitles(item, ["eng"])).rejects.toMatchObject({ reason: "NO_PERMISSION" });
    vi.stubGlobal("fetch", async () => reply({}, 500));
    await expect(api.remoteSubtitles(item, ["eng"])).rejects.toMatchObject({ reason: "FAILED" });
    vi.stubGlobal("fetch", async () => { throw new TypeError("network"); });
    await expect(api.remoteSubtitles(item, ["eng"])).rejects.toMatchObject({ reason: "FAILED" });
  });

  it("download: POST to the subtitle's id; refused = no permission", async () => {
    const calls: Array<{ url: string; method?: string }> = [];
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => { calls.push({ url, method: init?.method }); return new Response(null, { status: 204 }); });
    const api = new JellyfinApi(cfg, clientId);
    await api.downloadRemoteSubtitle(item, "open subtitles/1");
    expect(calls[0]).toEqual({ url: "http://192.168.0.20:8096/Items/item-9/RemoteSearch/Subtitles/open%20subtitles%2F1?MediaSourceId=src-1", method: "POST" });
    vi.stubGlobal("fetch", async () => new Response(null, { status: 403 }));
    await expect(api.downloadRemoteSubtitle(item, "x")).rejects.toMatchObject({ reason: "NO_PERMISSION" });
  });

  it("the item's streams now, and a stream's file (the one server-subtitle loader: textUrl + loadCues)", async () => {
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      if (url.indexOf("/Users/u1/Items/item-9") >= 0) return reply({ MediaSources: [{ Id: "other", MediaStreams: [] }, { Id: "src-1", MediaStreams: [{ Type: "Subtitle", Index: 4, Codec: "SRT", Language: "eng", IsExternal: true, Title: "Eng" }] }] });
      if (url === "http://192.168.0.20:8096/Videos/item-9/src-1/Subtitles/4/0/Stream.vtt") {
        // the token travels as a header, never in the subtitle URL
        expect((init!.headers as Record<string, string>)["X-Emby-Token"]).toBe("SECRET");
        return new Response("WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHi\n", { status: 200 });
      }
      return reply({}, 404);
    });
    const api = new JellyfinApi(cfg, clientId);
    const subs = await api.subtitleStreams(item);
    expect(subs).toEqual([{ id: "4", codec: "srt", language: "eng", title: "Eng", isForced: false, isDefault: false, isHearingImpaired: false, external: true }]);
    const url = textUrl(api, item, subs[0]);
    expect(url).toBe("http://192.168.0.20:8096/Videos/item-9/src-1/Subtitles/4/0/Stream.vtt");
    expect(url).not.toContain("SECRET");
    expect((await loadCues(url!, undefined, api.subtitleHeaders()))[0].text).toBe("Hi");
  });
});

describe("the new stream after a server download", () => {
  const s = (id: string, language: string | undefined, external = true): ServerSubtitle => ({ id, codec: "srt", language, external });

  it("survives shifted indexes and prefers the downloaded language", () => {
    const before = [s("2", "eng", false), s("3", "ger")];
    const after = [s("2", "eng", false), s("3", "eng"), s("4", "ger")]; // German moved 3 → 4
    expect(newServerSubtitle(before, after, "eng")?.id).toBe("3");
    expect(newServerSubtitle([], [s("3", "fre"), s("4", "eng")], "en")?.id).toBe("4");
    expect(newServerSubtitle(after, after, "eng")).toBeNull();
  });

  it("polls until the server lists it, then gives up", async () => {
    let calls = 0;
    const got = await awaitNewServerSubtitle([s("3", "ger")], "eng", async () => (++calls < 3 ? [s("3", "ger")] : [s("3", "eng"), s("4", "ger")]), [1, 1, 1], async () => undefined);
    expect(calls).toBe(3);
    expect(got?.added.language).toBe("eng");
    expect(got?.all).toHaveLength(2);
    expect(await awaitNewServerSubtitle([], "eng", async () => [], [1, 1], async () => undefined)).toBeNull();
  });
});

// ── Plex: /library/metadata/{id}/subtitles ─────────────────────────────────────────────────
const plexCfg = { kind: "plex" as const, baseUrl: "http://192.168.0.21:32400", token: "PTOK", machineId: "m1", serverName: "Home" };
const plexItem = { key: "plex:m1:123", id: "123", kind: "plex", partKey: "/library/parts/77/file.mkv", title: "Movie", type: "movie", providerIds: {} } as unknown as MediaItem;
const PLEX_RESULTS = { MediaContainer: { size: 3, Stream: [
  { id: 901, key: "/library/streams/901?provider=os", streamType: 3, codec: "srt", languageCode: "eng", language: "English", title: "Movie.WEB", providerTitle: "OpenSubtitles", score: 80 },
  { id: 902, key: "/library/streams/902?provider=os", streamType: 3, codec: "srt", languageCode: "eng", language: "English", title: "Movie.BluRay", providerTitle: "OpenSubtitles", score: 40, perfectMatch: true, hearingImpaired: true },
  { id: 903, streamType: 3, codec: "srt", languageCode: "eng", title: "no key: skipped" },
] } };

describe("server subtitle search (Plex on-demand subtitles)", () => {
  it("asks in ISO 639-1 with the token in a header; perfect match first", async () => {
    const calls: Array<{ url: string; headers: Record<string, string> }> = [];
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => { calls.push({ url, headers: (init?.headers ?? {}) as Record<string, string> }); return reply(PLEX_RESULTS); });
    const found = await new PlexApi(plexCfg as never, clientId as never).remoteSubtitles(plexItem, ["eng"]);
    expect(calls[0].url).toBe("http://192.168.0.21:32400/library/metadata/123/subtitles?language=en&hearingImpaired=0&forced=0");
    expect(calls[0].headers["X-Plex-Token"]).toBe("PTOK");
    expect(calls[0].url).not.toContain("PTOK");
    expect(found.map((r) => r.id)).toEqual(["/library/streams/902?provider=os", "/library/streams/901?provider=os"]);
    expect(found[0]).toMatchObject({ language: "eng", provider: "OpenSubtitles", release: "Movie.BluRay", hashMatch: true, hearingImpaired: true, downloads: 0 });
    expect(resultTags(found[0])).toBe("OpenSubtitles · Matches this file · SDH");
  });

  it("nothing found: Plex's own wording (no plugin hint); 401 = no permission", async () => {
    const api = new PlexApi(plexCfg as never, clientId as never);
    vi.stubGlobal("fetch", async () => reply({ MediaContainer: { size: 0 } }));
    await expect(api.remoteSubtitles(plexItem, ["ger"])).rejects.toMatchObject({ reason: "NO_PROVIDER", message: "Nothing found on Home in German." });
    vi.stubGlobal("fetch", async () => reply({}, 401));
    await expect(api.remoteSubtitles(plexItem, ["eng"])).rejects.toMatchObject({
      reason: "NO_PERMISSION", message: "Your account on Home isn't allowed to add subtitles. The server's owner can.",
    });
  });

  it("download: PUT the result's key; the part's streams afterwards", async () => {
    const calls: Array<{ url: string; method?: string }> = [];
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      calls.push({ url, method: init?.method });
      if (init?.method === "PUT") return new Response(null, { status: 200 });
      return reply({ MediaContainer: { Metadata: [{ ratingKey: "123", Media: [
        { Part: [{ key: "/library/parts/66/other.mkv", Stream: [{ id: 1, streamType: 3, codec: "srt", languageCode: "fre", key: "/library/streams/1" }] }] },
        { Part: [{ key: "/library/parts/77/file.mkv", Stream: [{ id: 5, streamType: 3, codec: "srt", languageCode: "eng", key: "/library/streams/5" }] }] },
      ] }] } });
    });
    const api = new PlexApi(plexCfg as never, clientId as never);
    await api.downloadRemoteSubtitle(plexItem, "/library/streams/902?provider=os");
    expect(calls[0]).toEqual({ url: "http://192.168.0.21:32400/library/metadata/123/subtitles?key=%2Flibrary%2Fstreams%2F902%3Fprovider%3Dos", method: "PUT" });
    const subs = await api.subtitleStreams(plexItem);
    expect(subs.map((x) => [x.id, x.language, x.external, x.path])).toEqual([["5", "eng", true, "/library/streams/5"]]);
    vi.stubGlobal("fetch", async () => new Response(null, { status: 403 }));
    await expect(api.downloadRemoteSubtitle(plexItem, "k")).rejects.toMatchObject({ reason: "NO_PERMISSION" });
  });
});

describe("always the playing version's own server", () => {
  const found: OnlineSubtitle[] = [{ id: "s1", languageCode: "eng", language: "eng", release: "R", downloads: 1, hearingImpaired: false, machineTranslated: false, foreignPartsOnly: false }];

  it("labels the results with the server's kind", async () => {
    expect(await searchSubtitles("plex", async () => found, ["eng"])).toEqual({ label: "Plex", results: found });
    expect((await searchSubtitles("emby", async () => found, ["eng"])).label).toBe("Emby");
    expect(resultKey(found[0])).toBe("srv:s1");
  });

  it("the server's errors reach the caller (no other source is tried)", async () => {
    await expect(searchSubtitles("jellyfin", async () => { throw new ServerSubtitlesError("no", "NO_PERMISSION"); }, ["eng"])).rejects.toMatchObject({ reason: "NO_PERMISSION" });
  });
});
