import { describe, expect, it } from "vitest";
import { browserCodecs, hlsSession, isHlsUrl, needsHlsJs, withAuth } from "../src/hls";

describe("hls.js wiring (browser build)", () => {
  it("recognises playlist URLs", () => {
    expect(isHlsUrl("http://s:32400/video/:/transcode/universal/start.m3u8?path=x")).toBe(true);
    expect(isHlsUrl("http://s:8096/Videos/1/master.m3u8")).toBe(true);
    expect(isHlsUrl("http://s:8096/Videos/1/stream?static=true")).toBe(false);
    expect(isHlsUrl("http://s/file.m3u8x")).toBe(false);
  });

  it("uses hls.js only without native HLS and with MSE", () => {
    const u = "http://s/master.m3u8";
    expect(needsHlsJs(u, "", true)).toBe(true);
    expect(needsHlsJs(u, "maybe", true)).toBe(false); // Safari, TVs
    expect(needsHlsJs(u, "", false)).toBe(false);
    expect(needsHlsJs("http://s/a.mkv", "", true)).toBe(false);
  });

  it("keeps only the codecs the browser decodes in Jellyfin transcode URLs", () => {
    const u = "http://s/Videos/1/master.m3u8?VideoCodec=h264%2Chevc&AudioCodec=aac%2Cac3%2Ceac3&api_key=t";
    expect(browserCodecs(u, () => false)).toBe("http://s/Videos/1/master.m3u8?VideoCodec=h264&AudioCodec=aac&api_key=t");
    expect(browserCodecs(u, (m) => m.includes("ac-3"))).toContain("AudioCodec=aac%2Cac3&");
    expect(browserCodecs(u, () => true)).toBe(u);
    const plex = "http://s/video/:/transcode/universal/start.m3u8?protocol=hls&X-Plex-Token=t";
    expect(browserCodecs(plex, () => false)).toBe(plex);
  });

  it("adds the start URL's token to same-server requests that lack it", () => {
    const start = "http://s:32400/video/:/transcode/universal/start.m3u8?X-Plex-Token=tok&X-Plex-Client-Identifier=dev";
    expect(withAuth("http://s:32400/video/:/transcode/universal/session/abc/base/index.m3u8", start))
      .toBe("http://s:32400/video/:/transcode/universal/session/abc/base/index.m3u8?X-Plex-Token=tok&X-Plex-Client-Identifier=dev");
    expect(withAuth("http://s:32400/seg.ts?X-Plex-Token=other", start)).toContain("X-Plex-Token=other");
    expect(withAuth("http://cdn.example/seg.ts", start)).toBe("http://cdn.example/seg.ts");
    // Jellyfin (legacy authorization off) reads only ApiKey
    const jf = "http://j:8096/Videos/1/master.m3u8?MediaSourceId=1&ApiKey=tok";
    expect(withAuth("http://j:8096/Videos/1/main.m3u8?MediaSourceId=1", jf)).toBe("http://j:8096/Videos/1/main.m3u8?MediaSourceId=1&ApiKey=tok");
  });

  it("returns null (play normally) when hls.js isn't needed", () => {
    const v = document.createElement("video");
    expect(hlsSession(v, "http://s/a.mp4", () => undefined)).toBeNull();
    expect(hlsSession(v, "http://s/master.m3u8", () => undefined)).toBeNull(); // jsdom: no MediaSource
  });
});
