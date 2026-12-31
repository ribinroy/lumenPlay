// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from "vitest";
import { audioTrackLabel, fileDefaultAudio, jellyfinAudioStreams, plexAudioStreams } from "../src/audioTracks";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import type { Engine, Track } from "../src/engine";
import type { MediaItem, ServerAudio } from "../src/model";
import { PlaybackSession } from "../src/playback";
import { P } from "../src/prefs";
import { playerAudio } from "../src/screens/playerAudio";
import type { Settings } from "../src/store";

const plex = plexAudioStreams([
  { streamType: 1, id: 1 },
  { streamType: 2, id: 11, codec: "eac3", channels: 6, languageCode: "mal", language: "മലയാളം", default: true, selected: true },
  { streamType: 2, id: 12, codec: "dca", profile: "ma", channels: 8, languageCode: "eng" },
  { streamType: 2, id: 13, codec: "truehd", channels: 8, languageCode: "eng", displayTitle: "English (TRUEHD Atmos 7.1)" },
  { streamType: 2, id: 14, codec: "aac", channels: 2, title: "Commentary" },
]);

describe("the server's audio streams (Android TrackPicker.audioLabel)", () => {
  it("Plex: language + channels, codec by name, Atmos", () => {
    expect(plex.map((t, i) => audioTrackLabel(t, i))).toEqual([
      { label: "Malayalam 5.1", tag: "E-AC3" }, { label: "English 7.1", tag: "DTS-HD" },
      { label: "English 7.1", tag: "TrueHD Atmos" }, { label: "Commentary Stereo", tag: "AAC" },
    ]);
  });
  it("Jellyfin / Emby: the same, the default flagged", () => {
    const a = jellyfinAudioStreams([{ Type: "Video", Index: 0 }, { Type: "Audio", Index: 1, Codec: "ac3", Channels: 1, Language: "ger" }, { Type: "Audio", Index: 2, Codec: "flac", IsDefault: true }]);
    expect(a.map((t, i) => audioTrackLabel(t, i))).toEqual([{ label: "German Mono", tag: "AC3" }, { label: "Track 2", tag: "FLAC" }]);
    expect(fileDefaultAudio(a)!.id).toBe("2");
  });
  it("the conversion asks for the track by the server's own parameter", () => {
    const item = { id: "9", kind: "plex", mediaSourceId: "s" } as MediaItem;
    const id = { deviceId: "d", product: "p" } as never;
    expect(new URL(new PlexApi({ kind: "plex", baseUrl: "http://p", token: "t" } as never, id).hlsUrl(item, "x", { audioStream: "12" })).searchParams.get("audioStreamID")).toBe("12");
    const jf = new JellyfinApi({ kind: "jellyfin", baseUrl: "http://j", token: "t", userId: "u" } as never, id);
    expect(new URL(jf.hlsUrl(item, "x", { audioStream: "2" })).searchParams.get("AudioStreamIndex")).toBe("2");
    expect(new URL(jf.hlsUrl(item, "x")).searchParams.has("AudioStreamIndex")).toBe(false);
  });
});

/** A player's audio over a fake pipeline ([own]: its audio tracks; null = Chrome, none exposed). */
function setup(streams: ServerAudio[], own: number | null, prefs: Record<string, unknown> = {}) {
  const loads: string[] = [];
  let sel = 0;
  const engine = {
    switchesAudio: own !== null,
    tracks: (): Track[] => Array.from({ length: own ?? 0 }, (_, i) => ({ id: String(i), label: "Surround", selected: i === sel })),
    selectTrack: (_k: string, id: string) => { sel = Number(id); },
    load: (u: string, at: number) => { loads.push(`${u}@${at}`); }, destroy: () => undefined,
  } as unknown as Engine;
  const item = { id: "1", kind: "plex", type: "movie", media: { audioStreams: streams, videoCodec: "H.264" } } as unknown as MediaItem;
  const api = { directUrl: () => "file", hlsUrl: (_i: MediaItem, _s: string, o?: { audioStream?: string; burnSubtitle?: string }) => `hls a=${o?.audioStream} b=${o?.burnSubtitle}`, stopTranscode: async () => undefined } as never;
  const say: string[] = [];
  const settings = { syncProgress: false, prefs } as unknown as Settings;
  const session = new PlaybackSession({ item, api, engine, sync: false, directPlay: true, transcode: true, withCaps: (u) => u, stream: { directStream: true }, position: () => 0, paused: () => false, say: () => undefined });
  const audio = playerAudio({ item, api, engine, prefs: settings, session, realPos: () => 60_000, notice: (t) => { say.push(t); }, paintChips: () => undefined });
  const start = () => { audio.prepare(); session.open(0); audio.apply(); };
  return { audio, session, loads, say, start, picked: () => audio.tracks().filter((t) => t.selected).map((t) => t.id) };
}

describe("the player's audio tracks", () => {
  afterEach(() => { vi.restoreAllMocks(); });

  it("Chrome: every track listed, the file's default playing; a pick reopens there with that track, and back to the file", () => {
    const t = setup(plex, null);
    t.start();
    expect(t.loads).toEqual(["file@0"]); // never converted for the device's language alone
    expect(t.audio.tracks()).toHaveLength(4);
    expect(t.picked()).toEqual(["11"]);
    t.audio.select("12");
    expect(t.loads[1]).toBe("hls a=12 b=undefined@60000");
    expect(t.session.method).toBe("DirectStream"); // the picture is copied, not re-encoded
    expect(t.picked()).toEqual(["12"]);
    t.audio.select("11");
    expect(t.loads[2]).toBe("file@60000");
    expect(t.picked()).toEqual(["11"]);
  });

  it("LG / Samsung: switches inside the file, no reload; the server's names", () => {
    const t = setup(plex, 4, { [P.AUDIO_LANGUAGES.key]: ["mal"] });
    t.start();
    t.audio.select("13");
    expect(t.loads).toEqual(["file@0"]);
    expect(t.picked()).toEqual(["13"]);
    expect(t.audio.tracks()[2].label).toBe("English 7.1");
  });

  it("a pipeline that lists other tracks than the file has: the server sends the pick", () => {
    const t = setup(plex, 2);
    t.start();
    t.audio.select("14");
    expect(t.loads[1]).toContain("a=14");
  });

  it("a burned-in subtitle stays when the audio changes", () => {
    const t = setup(plex, null);
    t.start();
    t.session.reopen(1000, "5");
    t.audio.select("12");
    expect(t.loads[2]).toBe("hls a=12 b=5@60000");
  });
});
