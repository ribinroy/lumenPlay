/**
 * YouTube trailers (browser build): the shared pick / order rule over Jellyfin / Emby
 * RemoteTrailers (src/youtubeTrailer.ts — the Android app applies the same rule) and their
 * parsing from an item, against fetch fakes (never a real server).
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi, parseItem } from "../src/api/jellyfin";
import { jellyfinRemoteTrailers, pickYouTubeTrailer, rankYouTubeTrailers, youTubeEmbedUrl, youTubeId } from "../src/youtubeTrailer";

const T = (url: string, name?: string) => ({ url, name });
const ID = "AbCdEfGh_-1";

describe("youTubeId", () => {
  it("watch, youtu.be and embed URLs (any youtube.com subdomain, scheme optional)", () => {
    expect(youTubeId(`https://www.youtube.com/watch?v=${ID}`)).toBe(ID);
    expect(youTubeId(`https://m.youtube.com/watch?v=${ID}`)).toBe(ID);
    expect(youTubeId(`http://youtube.com/watch?v=${ID}`)).toBe(ID);
    expect(youTubeId(`https://music.youtube.com/watch?list=x&v=${ID}&t=10`)).toBe(ID);
    expect(youTubeId(`HTTPS://WWW.YouTube.com/watch?v=${ID}`)).toBe(ID);
    expect(youTubeId(`www.youtube.com/watch?v=${ID}`)).toBe(ID);
    expect(youTubeId(`https://youtu.be/${ID}`)).toBe(ID);
    expect(youTubeId(`https://youtu.be/${ID}?t=42`)).toBe(ID);
    expect(youTubeId(`https://www.youtube.com/embed/${ID}`)).toBe(ID);
    expect(youTubeId(`https://www.youtube.com/embed/${ID}?rel=0`)).toBe(ID);
  });

  it("invalid ids and other sites are ignored", () => {
    expect(youTubeId("https://www.youtube.com/watch?v=short")).toBeNull();
    expect(youTubeId(`https://www.youtube.com/watch?v=${ID}X`)).toBeNull(); // 12 chars
    expect(youTubeId("https://www.youtube.com/watch?v=abc$efghijk")).toBeNull();
    expect(youTubeId(`https://youtu.be/${ID}X`)).toBeNull();
    expect(youTubeId(`https://www.youtube.com/channel/${ID}`)).toBeNull();
    expect(youTubeId(`https://www.youtube.com/watch?x=${ID}`)).toBeNull();
    expect(youTubeId(`https://notyoutube.com/watch?v=${ID}`)).toBeNull();
    expect(youTubeId(`https://youtube.com.evil.example/watch?v=${ID}`)).toBeNull();
    expect(youTubeId(`https://vimeo.com/${ID}`)).toBeNull();
    expect(youTubeId("")).toBeNull();
  });
});

describe("pick + order", () => {
  const u = (n: number) => `https://www.youtube.com/watch?v=video${String(n).padStart(6, "0")}`;

  it("rank: official > final > trailer (not teaser) > teaser > first; ties keep list order", () => {
    expect(pickYouTubeTrailer([T(u(1), "Teaser"), T(u(2), "Trailer 2"), T(u(3), "Final Trailer"), T(u(4), "OFFICIAL TRAILER"), T(u(5), "Official Trailer 2")])).toBe("video000004");
    expect(pickYouTubeTrailer([T(u(1), "Teaser"), T(u(2), "Trailer 2"), T(u(3), "final trailer")])).toBe("video000003");
    expect(pickYouTubeTrailer([T(u(1), "Teaser Trailer"), T(u(2), "Clip"), T(u(3), "Trailer 1"), T(u(4), "Trailer 2")])).toBe("video000003");
    expect(pickYouTubeTrailer([T(u(1), "Clip"), T(u(2), "Teaser Trailer"), T(u(3), "Teaser 2")])).toBe("video000002");
    expect(pickYouTubeTrailer([T(u(1), "Clip"), T(u(2)), T(u(3), "Featurette")])).toBe("video000001");
  });

  it("the promo-first list (a real server's shape) → Final Trailer", () => {
    const list = [
      T(u(1), "Tickets on sale now!"),
      T(u(2), "In Theaters May 2"),
      T("https://example.com/not-youtube", "Official Trailer"), // not a candidate
      T(u(3), "Final Trailer"),
      T(u(4), "Teaser Trailer"),
      T(u(5), "Buy It on Digital July 1"),
    ];
    expect(pickYouTubeTrailer(list)).toBe("video000003");
  });

  it("the list: the pick first, then the rest in list order, one per video id", () => {
    const list = [
      T(u(1), "Tickets on sale now!"),
      T(u(2), "Teaser Trailer"),
      T(u(3), "Final Trailer"),
      T(`https://youtu.be/video000001`, "Tickets (again)"), // same video as #1
      T(u(4), "Clip"),
      T(`https://www.youtube.com/embed/video000003`, "Final Trailer (embed)"), // the pick again
      T("https://www.youtube.com/watch?v=bad", "Official Trailer"),
    ];
    expect(rankYouTubeTrailers(list)).toEqual([
      { id: "video000003", name: "Final Trailer" },
      { id: "video000001", name: "Tickets on sale now!" },
      { id: "video000002", name: "Teaser Trailer" },
      { id: "video000004", name: "Clip" },
    ]);
  });

  it("nothing usable → none", () => {
    expect(rankYouTubeTrailers([])).toEqual([]);
    expect(pickYouTubeTrailer([])).toBeNull();
    expect(pickYouTubeTrailer([T("https://vimeo.com/1", "Official Trailer")])).toBeNull();
  });

  it("the embed URL", () => {
    expect(youTubeEmbedUrl(ID)).toBe(`https://www.youtube-nocookie.com/embed/${ID}?autoplay=1&rel=0&modestbranding=1&playsinline=1`);
  });
});

describe("Jellyfin / Emby RemoteTrailers", () => {
  const cfg = { kind: "jellyfin" as const, baseUrl: "http://jf:8096", serverId: "s1", serverName: "Media Room" };
  const REMOTE = [
    { Url: "https://www.youtube.com/watch?v=promo000001", Name: "Tickets on sale now!" },
    { Url: "https://www.youtube.com/watch?v=final000001", Name: "Final Trailer" },
    { Name: "no url" },
    { Url: "https://www.youtube.com/watch?v=tease000001", Name: "Teaser Trailer" },
  ];

  it("parses entries (malformed skipped)", () => {
    expect(jellyfinRemoteTrailers(REMOTE)).toEqual([
      { url: "https://www.youtube.com/watch?v=promo000001", name: "Tickets on sale now!" },
      { url: "https://www.youtube.com/watch?v=final000001", name: "Final Trailer" },
      { url: "https://www.youtube.com/watch?v=tease000001", name: "Teaser Trailer" },
    ]);
    expect(jellyfinRemoteTrailers(undefined)).toEqual([]);
    expect(jellyfinRemoteTrailers([null, 3, { Url: 5 }])).toEqual([]);
  });

  it("parseItem: the ranked list on the item (Emby too); none → unset", () => {
    const it = parseItem({ Id: "m1", Name: "Example Movie", Type: "Movie", RemoteTrailers: REMOTE }, cfg)!;
    expect(it.youtubeTrailers!.map((t) => t.id)).toEqual(["final000001", "promo000001", "tease000001"]);
    const emby = parseItem({ Id: "m1", Name: "Example Movie", Type: "Movie", RemoteTrailers: REMOTE }, { ...cfg, kind: "emby" })!;
    expect(emby.youtubeTrailers![0].id).toBe("final000001");
    expect(parseItem({ Id: "m2", Name: "X", Type: "Movie", RemoteTrailers: [] }, cfg)!.youtubeTrailers).toBeUndefined();
    expect(parseItem({ Id: "m3", Name: "X", Type: "Movie" }, cfg)!.youtubeTrailers).toBeUndefined();
  });

  afterEach(() => vi.unstubAllGlobals());

  it("the details call asks for RemoteTrailers", async () => {
    const urls: string[] = [];
    vi.stubGlobal("fetch", (u: string) => {
      urls.push(u);
      return Promise.resolve(new Response(JSON.stringify({ Id: "m1", Name: "Example Movie", Type: "Movie", RemoteTrailers: REMOTE }), { status: 200, headers: { "Content-Type": "application/json" } }));
    });
    const api = new JellyfinApi({ ...cfg, token: "jtok", userId: "u1", userName: "u" }, { deviceId: "d", product: "LumenPlay", version: "1", deviceName: "TV" });
    const it = await api.item("m1");
    expect(new URL(urls[0]).searchParams.get("Fields")).toContain("RemoteTrailers");
    expect(it!.youtubeTrailers![0].id).toBe("final000001");
  });
});
