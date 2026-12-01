/**
 * Settings → Playback / Subtitles the web player now honours (Android PlaybackDecider,
 * PlayerViewModel.statsLine, VideoHost): quality caps on direct play, direct stream, prefer
 * HEVC, the playback info overlay, the subtitle position.
 */
import { describe, expect, it } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import type { MediaServerApi } from "../src/api/server";
import { App } from "../src/app";
import { demoPlayable } from "../src/demo";
import { cueLineFor } from "../src/engine";
import type { MediaItem } from "../src/model";
import { PlaybackSession, type SessionOptions } from "../src/playback";
import { capProblems } from "../src/policies";
import { conversionCaps, P, withPref } from "../src/prefs";
import { playerScreen } from "../src/screens/player";
import type { Settings } from "../src/store";

const movie = {
  key: "jellyfin:s:m1", kind: "jellyfin", serverId: "s", serverName: "Home", id: "m1", type: "movie", title: "T", providerIds: {},
  positionMs: 0, durationMs: 6_000_000, media: { resolution: "4K", height: 2160, bitrateKbps: 60_000 },
} as MediaItem;

function run(over: Partial<SessionOptions>, failFirst = 0) {
  const loads: string[] = [];
  const msgs: string[] = [];
  const api = {
    kind: "jellyfin", cfg: { baseUrl: "http://srv" },
    directUrl: () => "http://srv/direct",
    hlsUrl: (_i: MediaItem, s: string, o?: { directStream?: boolean; preferHevc?: boolean }) => `http://srv/hls?s=${s}&ds=${o?.directStream}&hevc=${o?.preferHevc}`,
    stopTranscode: async () => undefined,
  } as unknown as MediaServerApi;
  const s = new PlaybackSession({
    item: movie, api, engine: { load: (url) => loads.push(url), destroy: () => undefined },
    sync: false, directPlay: true, transcode: true, withCaps: (u) => u, position: () => 0, paused: () => false,
    say: (t) => msgs.push(t), sessionId: "S", ...over,
  });
  s.open(0);
  for (let i = 0; i < failFirst; i++) s.error(true);
  return { s, loads, msgs };
}

describe("quality caps on direct play (PlaybackDecider.capProblems)", () => {
  const base = {} as Settings;
  it("names the caps a file is over", () => {
    const caps = conversionCaps(withPref(base, P.QUALITY_LOCAL, "1080p-20"), true);
    expect(capProblems(movie.media, caps)).toEqual(["Over 20 Mbps limit", "Over 1080p limit"]);
    expect(capProblems({ height: 1088, bitrateKbps: 8_000 }, caps)).toEqual([]); // 1088-line files pass
    expect(capProblems(movie.media, conversionCaps(withPref(base, P.QUALITY_REMOTE, "480p-0.7"), false))).toEqual(["Over 0.7 Mbps limit", "Over 480p limit"]);
    expect(capProblems(movie.media, conversionCaps(base, true))).toEqual([]); // Original: no caps
  });

  it("over a cap the server converts first; the file is the last resort", () => {
    const t = run({ capReasons: ["Over 20 Mbps limit"] });
    expect(t.loads).toEqual(["http://srv/hls?s=S&ds=undefined&hevc=undefined"]);
    expect(t.s.method).toBe("Transcode");
    expect(t.s.reasons).toEqual(["Over 20 Mbps limit"]);
    const f = run({ capReasons: ["Over 20 Mbps limit"] }, 1);
    expect(f.loads[1]).toBe("http://srv/direct");
    expect(f.s.method).toBe("DirectPlay");
  });

  it("over a cap with conversion off: the original file anyway", () => {
    const t = run({ capReasons: ["Over 20 Mbps limit"], transcode: false });
    expect(t.loads).toEqual(["http://srv/direct"]);
  });

  it("passes Direct stream / Prefer HEVC to the conversion", () => {
    const t = run({ directPlay: false, stream: { directStream: false, preferHevc: true } });
    expect(t.loads).toEqual(["http://srv/hls?s=S&ds=false&hevc=true"]);
  });
});

describe("conversion URLs", () => {
  const id = { deviceId: "d", product: "LumenPlay", version: "1", device: "TV" } as never;
  it("Jellyfin: codec order and stream copy follow Settings", () => {
    const api = new JellyfinApi({ kind: "jellyfin", baseUrl: "http://jf", token: "t", userId: "u", serverId: "s", serverName: "J" } as never, id);
    const on = api.hlsUrl(movie, "S");
    expect(on).toContain("VideoCodec=h264%2Chevc");
    expect(on).toContain("AllowVideoStreamCopy=true");
    const off = api.hlsUrl(movie, "S", { directStream: false, preferHevc: true });
    expect(off).toContain("VideoCodec=hevc%2Ch264");
    expect(off).toContain("AllowVideoStreamCopy=false");
    expect(off).toContain("AllowAudioStreamCopy=false");
  });
  it("Plex: directStream follows Settings", () => {
    const api = new PlexApi({ kind: "plex", baseUrl: "http://plex", token: "t", machineId: "m", serverName: "P" } as never, id);
    expect(api.hlsUrl({ ...movie, kind: "plex" }, "S")).toContain("directStream=1");
    expect(api.hlsUrl({ ...movie, kind: "plex" }, "S", { directStream: false })).toContain("directStream=0");
  });
});

describe("subtitle position + playback info (demo player)", () => {
  function mount(s: (b: Settings) => Settings): { app: App; root: HTMLElement } {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.store.setSettings(s(app.store.settings()));
    app.reset({ el: document.createElement("div"), action: () => false });
    const it = demoPlayable("paper-lanterns")!;
    app.push(playerScreen(app, it, 0));
    return { app, root };
  }

  it("Subtitles → Position moves the cues (raised 80 %, top 6 %)", () => {
    expect([cueLineFor("bottom"), cueLineFor("raised"), cueLineFor("top")]).toEqual([null, 80, 6]);
    const { app, root } = mount((b) => withPref(b, P.SUB_POSITION, "top"));
    expect(root.querySelector(".player")!.classList.contains("sub-top")).toBe(true);
    app.pop();
  });

  it("Playback info overlay adds the stats line to the tech row", () => {
    const off = mount((b) => b);
    expect(off.root.querySelector(".osd-stats")).toBeNull();
    off.app.pop();
    const on = mount((b) => withPref(b, P.PLAYBACK_STATS, true));
    expect(on.root.querySelector(".osd-stats")!.textContent).toMatch(/^Direct Play/);
    on.app.pop();
  });
});
