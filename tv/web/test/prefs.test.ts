import { describe, expect, it } from "vitest";
import {
  conversionCaps, cueCss, effectiveLangs, formatTime, get, isLanUrl, labelOf, normalizeLang, P, pickAudio, pickSubtitle,
  resetSettings, withCaps, withPref, type PickTrack,
} from "../src/prefs";
import { countJellyfinLibraries, countPlexLibraries } from "../src/serverHealth";
import type { Settings } from "../src/store";

const base: Settings = { syncProgress: true };

describe("prefs", () => {
  it("reads defaults, validates stored values and snaps ints to the nearest choice", () => {
    expect(get(base, P.SEEK_BACK)).toBe(10);
    expect(get(base, P.SUB_MODE)).toBe("preferred");
    expect(get({ ...base, prefs: { "subs.mode": "bogus", "playback.seek_back": 12, "playback.direct_play": "yes" } }, P.SUB_MODE)).toBe("preferred");
    expect(get({ ...base, prefs: { "playback.seek_back": 12 } }, P.SEEK_BACK)).toBe(10);
    expect(get({ ...base, prefs: { "playback.seek_back": 40 } }, P.SEEK_BACK)).toBe(30);
    expect(get({ ...base, prefs: { "playback.direct_play": "yes" } }, P.DIRECT_PLAY)).toBe(true);
    expect(get({ ...base, prefs: { "audio.languages": ["de", "deu", "xx", "en"] } }, P.AUDIO_LANGUAGES)).toEqual(["ger", "eng"]);
  });

  it("writes immutably, labels values, and keeps card size in its own field", () => {
    const s = withPref(base, P.SEEK_FORWARD, 60);
    expect(base.prefs).toBeUndefined();
    expect(labelOf(s, P.SEEK_FORWARD)).toBe("60 s");
    expect(labelOf(base, P.AUDIO_LANGUAGES)).toBe("TV language");
    expect(labelOf(withPref(base, P.AUDIO_LANGUAGES, ["ger", "eng"]), P.AUDIO_LANGUAGES)).toBe("German, English");
    expect(withPref(base, P.CARD_SIZE, "xl").cardSize).toBe("xl");
    expect(labelOf({ ...base, cardSize: "xl" }, P.CARD_SIZE)).toBe("XL");
  });

  it("resets preferences but keeps server visibility and Home rows", () => {
    const s: Settings = { syncProgress: false, cardSize: "s", prefs: { "subs.mode": "off" }, hidden: ["emby"], homeRows: [{ key: "movies", enabled: true }] };
    expect(resetSettings(s)).toEqual({ syncProgress: true, hidden: ["emby"], homeRows: [{ key: "movies", enabled: true }] });
  });

  it("normalises languages and falls back to the TV language", () => {
    expect(normalizeLang("de-DE")).toBe("ger");
    expect(normalizeLang("fra")).toBe("fre");
    expect(normalizeLang("zz")).toBeNull();
    expect(effectiveLangs([], "en-US")).toEqual(["eng"]);
    expect(effectiveLangs(["ger"], "en-US")).toEqual(["ger"]);
  });

  it("caps conversions by quality and resolution, LAN vs remote", () => {
    expect(isLanUrl("http://192.168.0.20:8096")).toBe(true);
    expect(isLanUrl("http://media.local:32400")).toBe(true);
    expect(isLanUrl("https://jf.example.com")).toBe(false);
    expect(conversionCaps(base, true)).toEqual({ maxKbps: null, maxHeight: null });
    const s = withPref(withPref(base, P.QUALITY_REMOTE, "1080p-8"), P.MAX_RESOLUTION, "720");
    expect(conversionCaps(s, false)).toEqual({ maxKbps: 8000, maxHeight: 720 });
    expect(withCaps("http://x/master.m3u8?a=1", "jellyfin", { maxKbps: 8000, maxHeight: 720 })).toBe("http://x/master.m3u8?a=1&MaxStreamingBitrate=8000000&VideoBitrate=8000000&MaxHeight=720");
    expect(withCaps("http://x/start.m3u8?a=1", "plex", { maxKbps: 4000, maxHeight: null })).toBe("http://x/start.m3u8?a=1&maxVideoBitrate=4000&videoQuality=100");
    expect(withCaps("http://x/y", "plex", { maxKbps: null, maxHeight: null })).toBe("http://x/y");
  });

  it("picks the audio track by language unless Play default track is on", () => {
    const tracks: PickTrack[] = [{ id: "0", label: "English", lang: "eng", selected: true }, { id: "1", label: "German", lang: "de", selected: false }];
    const s = withPref(base, P.AUDIO_LANGUAGES, ["ger"]);
    expect(pickAudio(tracks, s, "en")?.id).toBe("0"); // default track wins by default
    expect(pickAudio(tracks, withPref(s, P.PLAY_DEFAULT_TRACK, false), "en")?.id).toBe("1");
    expect(pickAudio([], s, "en")).toBeNull();
  });

  it("picks subtitles per mode (Preferred language, Smart, Always, Forced only, Off, As the file says)", () => {
    const subs: PickTrack[] = [
      { id: "a", label: "English", lang: "eng", selected: false },
      { id: "b", label: "English (Forced)", lang: "eng", selected: false },
      { id: "c", label: "German", selected: false },
    ];
    // the default, Preferred language: a full track in my language whatever the audio
    expect(pickSubtitle(subs, "eng", base, "en")?.id).toBe("a");
    expect(pickSubtitle(subs, "eng", withPref(base, P.SUB_LANGUAGES, ["ger"]), "en")?.id).toBe("c");
    expect(pickSubtitle(subs, "eng", withPref(base, P.SUB_LANGUAGES, ["fre"]), "en")).toBeNull();
    const smart = withPref(base, P.SUB_MODE, "smart");
    const ger = withPref(smart, P.SUB_LANGUAGES, ["ger"]);
    expect(pickSubtitle(subs, "eng", ger, "en")?.id).toBe("c"); // smart: English audio, German speaker
    expect(pickSubtitle(subs, "ger", ger, "en")).toBeNull(); // smart: understood, no forced German track
    expect(pickSubtitle(subs, "eng", smart, "en")?.id).toBe("b"); // smart, English TV: only the forced track
    // always: a preferred language, else the first track
    expect(pickSubtitle(subs, "eng", withPref(withPref(base, P.SUB_MODE, "always"), P.SUB_LANGUAGES, ["fre"]), "en")?.id).toBe("a");
    expect(pickSubtitle(subs, null, withPref(base, P.SUB_MODE, "always"), "en")?.id).toBe("a");
    expect(pickSubtitle(subs, "eng", withPref(base, P.SUB_MODE, "forced"), "en")?.id).toBe("b");
    expect(pickSubtitle(subs, "eng", withPref(base, P.SUB_MODE, "off"), "en")).toBeNull();
    // as the file says: the pipeline's selected track, else a forced one in the audio language
    expect(pickSubtitle(subs, "eng", withPref(base, P.SUB_MODE, "default"), "en")?.id).toBe("b");
    expect(pickSubtitle(subs.map((t) => ({ ...t, selected: t.id === "c" })), "eng", withPref(base, P.SUB_MODE, "default"), "en")?.id).toBe("c");
  });

  it("styles cues and formats the clock", () => {
    const css = cueCss(withPref(withPref(base, P.SUB_COLOR, "yellow"), P.SUB_BACKGROUND, "50"), ".v");
    expect(css).toContain(".v::cue{");
    expect(css).toContain("color:#ffe14d");
    expect(css).toContain("background-color:rgba(0,0,0,0.5)");
    const d = new Date(2026, 10, 29, 19, 5);
    expect(formatTime(d, "24")).toBe("19:05");
    expect(formatTime(d, "12")).toBe("7:05 PM");
    expect(formatTime(new Date(2026, 10, 29, 0, 7), "12")).toBe("12:07 AM");
  });
});

describe("server health", () => {
  it("counts video libraries", () => {
    expect(countPlexLibraries({ MediaContainer: { Directory: [{ type: "movie" }, { type: "show" }, { type: "artist" }] } })).toBe(2);
    expect(countJellyfinLibraries({ Items: [{ CollectionType: "movies" }, { CollectionType: "music" }, {}] })).toBe(2);
    expect(countPlexLibraries(null)).toBe(0);
  });
});

import { formatTime as fmtTime } from "../src/prefs";
describe("clock (Follow system)", () => {
  it("uses the local hours from Date, never Intl's time zone (TVs report Etc/Unknown and format in UTC)", () => {
    const d = new Date(2026, 10, 29, 2, 56); // local 02:56
    const out = fmtTime(d, "system");
    expect(out === "02:56" || out === "2:56 AM").toBe(true);
  });
});

import { getStr as subStr, migratePrefs, P as SP, PREFS_SCHEMA } from "../src/prefs";
describe("prefs migration (core SettingsCodec v1 → v2)", () => {
  const mode = (m: unknown, schema?: number): [unknown, string] => {
    const s = migratePrefs({ syncProgress: true, prefs: m === undefined ? {} : { "subs.mode": m }, prefsSchema: schema });
    return [(s.prefs ?? {})["subs.mode"], subStr(s, SP.SUB_MODE)];
  };
  it("an old Subtitles \"Always\" becomes Preferred language; other choices and the default stay", () => {
    expect(mode("always")).toEqual([undefined, "preferred"]);
    expect(mode("smart")).toEqual(["smart", "smart"]);
    expect(mode("off")).toEqual(["off", "off"]);
    expect(mode(undefined)).toEqual([undefined, "preferred"]);
  });
  it("runs once: stamped, and a later \"Always\" stays", () => {
    const s = migratePrefs({ syncProgress: true });
    expect(s.prefsSchema).toBe(PREFS_SCHEMA);
    expect(migratePrefs(s)).toBe(s);
    expect(mode("always", PREFS_SCHEMA)).toEqual(["always", "always"]);
  });
});
