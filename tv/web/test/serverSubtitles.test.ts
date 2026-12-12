/**
 * Subtitles through the server (Jellyfin / Emby RemoteSearch) with the OpenSubtitles fallback —
 * serverSubtitles.ts + JellyfinApi, against fetch fakes (Android: core ServerSubtitlesTest).
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import type { MediaItem, ServerSubtitle } from "../src/model";
import { resultKey, resultTags, type OnlineSubtitle } from "../src/opensubtitles";
import { awaitNewServerSubtitle, newServerSubtitle, parseRemoteSubtitles, rankRemoteSubtitles, searchSubtitles, ServerSubtitlesError } from "../src/serverSubtitles";

const reply = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { "Content-Type": "application/json" } });
afterEach(() => { vi.unstubAllGlobals(); });

const cfg = { kind: "jellyfin" as const, baseUrl: "http://192.168.0.20:8096", token: "SECRET", userId: "u1", serverId: "s1", serverName: "Thia", userName: "r" };
const id = { product: "LumenPlay", version: "1", deviceName: "TV", deviceId: "d1" };
const item = { key: "jellyfin:s1:item-9", id: "item-9", kind: "jellyfin", mediaSourceId: "src-1", title: "Movie", type: "movie", providerIds: {} } as unknown as MediaItem;

const RESULTS = [
  { ThreeLetterISOLanguageName: "eng", Id: "os-111", ProviderName: "Open Subtitles", Name: "Movie.WEB", Format: "srt", DownloadCount: 120 },
  { ThreeLetterISOLanguageName: "eng", Id: "os-222", ProviderName: "Open Subtitles", Name: "Movie.BluRay", Format: "srt", DownloadCount: 40, IsHashMatch: true, HearingImpaired: true },
  { ThreeLetterISOLanguageName: "eng", Id: "os-333", ProviderName: "Open Subtitles", Name: "Movie AI", Format: "srt", DownloadCount: 900, MachineTranslated: true },
];

describe("server subtitle search (Jellyfin / Emby RemoteSearch)", () => {
  it("parses and ranks: hash match first, machine translation last", () => {
    const r = rankRemoteSubtitles(parseRemoteSubtitles(RESULTS), ["eng"]);
    expect(r.map((x) => x.serverId)).toEqual(["os-222", "os-111", "os-333"]);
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
    const found = await new JellyfinApi(cfg, id).remoteSubtitles(item, ["ger", "en"]);
    expect(urls[0]).toBe("http://192.168.0.20:8096/Items/item-9/RemoteSearch/Subtitles/ger?IsPerfectMatch=false&MediaSourceId=src-1");
    expect(urls[1]).toContain("/Items/item-9/RemoteSearch/Subtitles/eng?");
    expect(urls.join(" ")).not.toContain("SECRET");
    expect(heads[0]["X-Emby-Token"]).toBe("SECRET");
    expect(found.map((r) => r.serverId)).toEqual(["g1", "os-111"]);
  });

  it("an empty answer = no provider; 401 / 403 = no permission; 500 = failed", async () => {
    const api = new JellyfinApi(cfg, id);
    vi.stubGlobal("fetch", async () => reply([]));
    await expect(api.remoteSubtitles(item, ["eng"])).rejects.toMatchObject({ reason: "NO_PROVIDER" });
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
    const api = new JellyfinApi(cfg, id);
    await api.downloadRemoteSubtitle(item, "open subtitles/1");
    expect(calls[0]).toEqual({ url: "http://192.168.0.20:8096/Items/item-9/RemoteSearch/Subtitles/open%20subtitles%2F1?MediaSourceId=src-1", method: "POST" });
    vi.stubGlobal("fetch", async () => new Response(null, { status: 403 }));
    await expect(api.downloadRemoteSubtitle(item, "x")).rejects.toMatchObject({ reason: "NO_PERMISSION" });
  });

  it("the item's streams now, and a stream's SRT file", async () => {
    vi.stubGlobal("fetch", async (url: string) => {
      if (url.indexOf("/Users/u1/Items/item-9") >= 0) return reply({ MediaSources: [{ Id: "other", MediaStreams: [] }, { Id: "src-1", MediaStreams: [{ Type: "Subtitle", Index: 4, Codec: "SRT", Language: "eng", IsExternal: true, Title: "Eng" }] }] });
      if (url === "http://192.168.0.20:8096/Videos/item-9/src-1/Subtitles/4/0/Stream.srt") return new Response("1\n00:00:01,000 --> 00:00:02,000\nHi\n", { status: 200 });
      return reply({}, 404);
    });
    const api = new JellyfinApi(cfg, id);
    const subs = await api.subtitleStreams(item);
    expect(subs).toEqual([{ id: "4", codec: "srt", language: "eng", title: "Eng", isForced: false, isDefault: false, isHearingImpaired: false, external: true }]);
    expect(await api.subtitleText(item, subs[0])).toContain("Hi");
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

describe("server first, OpenSubtitles as the fallback", () => {
  const os: OnlineSubtitle[] = [{ fileId: 7, languageCode: "en", language: "eng", release: "OS", downloads: 1, hearingImpaired: false, machineTranslated: false, trusted: false, foreignPartsOnly: false }];
  const never = async (): Promise<OnlineSubtitle[]> => { throw new Error("OpenSubtitles asked"); };

  it("uses the server when it has results", async () => {
    const r = await searchSubtitles("Jellyfin", async () => [{ ...os[0], serverId: "s1" }], never, ["eng"]);
    expect(r).toMatchObject({ source: "server", label: "Jellyfin" });
    expect(r.results[0].serverId).toBe("s1");
  });

  it("Plex (no server search) goes straight to OpenSubtitles", async () => {
    expect(await searchSubtitles("Plex", null, async () => os, ["eng"])).toMatchObject({ source: "opensubtitles", label: "OpenSubtitles", results: os });
  });

  for (const reason of ["NO_PROVIDER", "NO_PERMISSION", "FAILED"] as const) {
    it(`falls back when the server can't help: ${reason}`, async () => {
      const r = await searchSubtitles("Jellyfin", async () => { throw new ServerSubtitlesError("no", reason); }, async () => os, ["eng"]);
      expect(r).toMatchObject({ source: "opensubtitles", results: os });
      expect(r.skipped?.reason).toBe(reason);
    });
  }

  it("a real JellyfinApi refusing (403) → OpenSubtitles", async () => {
    vi.stubGlobal("fetch", async () => reply({}, 403));
    const api = new JellyfinApi(cfg, id);
    const r = await searchSubtitles("Jellyfin", (l) => api.remoteSubtitles(item, l), async () => os, ["eng"]);
    expect(r.source).toBe("opensubtitles");
  });

  it("OpenSubtitles' own error reaches the caller", async () => {
    await expect(searchSubtitles("Jellyfin", async () => { throw new ServerSubtitlesError("no", "NO_PROVIDER"); }, async () => { throw new Error("no key"); }, ["eng"])).rejects.toThrow("no key");
  });
});
