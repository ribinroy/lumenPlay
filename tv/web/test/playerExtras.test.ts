import { describe, expect, it } from "vitest";
import { chapterLabel, jellyfinChapters, normalizeChapters, plexChapters, segments } from "../src/chapters";
import { compactCount, resultTags, type OnlineSubtitle } from "../src/serverSubtitles";
import { cleanCue, cuesAt, parseCues, srtToVtt } from "../src/subtitleText";
import { bifFrameAt, bifHeader, bifIndex, bifIndexBytes, bifRange, bifWindow, embyTrickplay, jellyfinTrickplay, plexTrickplay, Thumbnails } from "../src/trickplay";
import { savedFor } from "../src/savedSubtitles";
import { Store } from "../src/store";

// ── BIF ────────────────────────────────────────────────────────────────────────────────────
/** A BIF with [frames] JPEG-ish payloads, [interval] ms apart. */
function makeBif(frames: Uint8Array[], interval = 10_000): Uint8Array {
  const header = 64, table = (frames.length + 1) * 8;
  const total = header + table + frames.reduce((a, f) => a + f.length, 0);
  const b = new Uint8Array(total);
  const dv = new DataView(b.buffer);
  [0x89, 0x42, 0x49, 0x46, 0x0d, 0x0a, 0x1a, 0x0a].forEach((x, i) => (b[i] = x));
  dv.setUint32(12, frames.length, true);
  dv.setUint32(16, interval, true);
  let off = header + table;
  frames.forEach((f, i) => {
    dv.setUint32(header + i * 8, i, true);
    dv.setUint32(header + i * 8 + 4, off, true);
    b.set(f, off);
    off += f.length;
  });
  dv.setUint32(header + frames.length * 8, 0xffffffff, true);
  dv.setUint32(header + frames.length * 8 + 4, off, true);
  return b;
}
const frame = (n: number, len = 5) => new Uint8Array(len).fill(n);

describe("BIF parser", () => {
  const bif = makeBif([frame(1), frame(2, 7), frame(3), frame(4, 3)], 5000);
  it("reads the header and the index", () => {
    const h = bifHeader(bif)!;
    expect(h).toEqual({ count: 4, intervalMs: 5000 });
    expect(bifIndexBytes(h)).toBe(64 + 5 * 8);
    const idx = bifIndex(bif, h)!;
    expect(idx.timestamps).toEqual([0, 5000, 10000, 15000]);
    expect(bifRange(idx, 1)).toEqual([64 + 40 + 5, 64 + 40 + 11]);
    expect(Array.from(bif.subarray(bifRange(idx, 3)![0], bifRange(idx, 3)![1] + 1))).toEqual([4, 4, 4]);
    expect(bifRange(idx, 4)).toBeNull();
  });
  it("finds the frame for a position", () => {
    const idx = bifIndex(bif, bifHeader(bif)!)!;
    expect([0, 4999, 5000, 12000, 99_000].map((p) => bifFrameAt(idx, p))).toEqual([0, 0, 1, 2, 3]);
  });
  it("rejects bad files", () => {
    expect(bifHeader(new Uint8Array(10))).toBeNull();
    const bad = bif.slice();
    bad[1] = 0;
    expect(bifHeader(bad)).toBeNull();
    expect(bifIndex(bif.subarray(0, 70), bifHeader(bif)!)).toBeNull();
  });
  it("windows neighbouring frames within a byte budget", () => {
    const idx = bifIndex(bif, bifHeader(bif)!)!;
    expect(bifWindow(idx, 2)).toEqual([0, 3]);
    expect(bifWindow(idx, 2, 10, 30, 12)).toEqual([1, 2]); // trims the side with more frames first (Android)
    expect(bifWindow(idx, 1, 10, 30, 7)).toEqual([1, 1]);
  });
});

describe("trick-play sources", () => {
  it("Jellyfin: the smallest tile set ≥ 240 px for the media source", () => {
    const item = { Trickplay: { src1: { "160": { Width: 160, Height: 90, ThumbnailCount: 10 }, "320": { Width: 320, Height: 180, TileWidth: 10, TileHeight: 10, ThumbnailCount: 648, Interval: 10000 }, "640": { Width: 640, Height: 360, ThumbnailCount: 648 } } } };
    expect(jellyfinTrickplay(item, "it", "src1")).toMatchObject({ type: "tiles", width: 320, height: 180, count: 648, intervalMs: 10000, tileWidth: 10 });
    expect(jellyfinTrickplay({}, "it")).toBeNull();
  });
  it("Plex: the Part's sd index; Emby: index.bif", () => {
    expect(plexTrickplay({ id: 42, indexes: "sd" })).toEqual({ type: "bif", path: "/library/parts/42/indexes/sd" });
    expect(plexTrickplay({ id: 42 })).toBeNull();
    expect(embyTrickplay("9", "m 1")).toEqual({ type: "bif", path: "/Videos/9/index.bif?width=320&MediaSourceId=m%201" });
  });
});

function fakeResponse(body: Uint8Array, status = 200, headers: Record<string, string> = {}): Response {
  return {
    ok: status >= 200 && status < 300, status,
    headers: { get: (k: string) => headers[k.toLowerCase()] ?? (k.toLowerCase() === "content-length" ? String(body.length) : null) },
    arrayBuffer: async () => body.slice().buffer,
    text: async () => new TextDecoder().decode(body),
  } as unknown as Response;
}

describe("Thumbnails (BIF loading)", () => {
  const bif = makeBif(Array.from({ length: 50 }, (_, i) => frame(i, 20)), 10_000);
  const src = { baseUrl: "http://srv:32400", tokenParam: "X-Plex-Token", token: "T" };
  let urls = 0;
  const mk = () => `blob:${++urls}`;
  const settle = () => new Promise((r) => setTimeout(r, 0));

  it("fetches the index, then a ranged window of frames (token in the query)", async () => {
    const calls: string[] = [];
    const fetchFn = async (u: string, init?: { headers?: Record<string, string> }) => {
      const range = init?.headers?.Range;
      calls.push(`${u} ${range ?? "-"}`);
      const [a, b] = range!.replace("bytes=", "").split("-").map(Number);
      return fakeResponse(bif.subarray(a, b + 1), 206);
    };
    const t = Thumbnails.create(src, { type: "bif", path: "/library/parts/1/indexes/sd" }, [], fetchFn, mk, () => undefined)!;
    let loaded = 0;
    t.onLoad = () => loaded++;
    t.request(125_000);
    for (let i = 0; i < 10; i++) await settle();
    expect(loaded).toBe(1);
    expect(calls[0]).toBe("http://srv:32400/library/parts/1/indexes/sd?X-Plex-Token=T bytes=0-63");
    expect(calls.length).toBe(3);
    expect(t.keyFor(125_000)).toBe(12);
    expect(t.cached(125_000)).not.toBeNull();
    expect(t.cached(20_000)).not.toBeNull(); // in the window (10 behind)
    expect(t.nearest(490_000)).not.toBeNull();
  });

  it("keeps the whole file when the server ignores Range (≤ 8 MB), and never asks again", async () => {
    let n = 0;
    const fetchFn = async () => { n++; return fakeResponse(bif, 200); };
    const t = Thumbnails.create(src, { type: "bif", path: "/x" }, [], fetchFn, mk, () => undefined)!;
    t.request(300_000);
    for (let i = 0; i < 10; i++) await settle();
    expect(t.cached(300_000)).not.toBeNull();
    t.request(10_000);
    for (let i = 0; i < 10; i++) await settle();
    expect(t.cached(10_000)).not.toBeNull();
    expect(n).toBe(1);
  });

  it("falls back to one whole-file GET when a Range request can't be sent (CORS)", async () => {
    const seen: string[] = [];
    const fetchFn = async (_u: string, init?: { headers?: Record<string, string> }) => {
      if (init && init.headers && init.headers.Range) { seen.push("range"); throw new TypeError("Failed to fetch"); }
      seen.push("whole");
      return fakeResponse(bif, 200);
    };
    const t = Thumbnails.create(src, { type: "bif", path: "/x" }, [], fetchFn, mk, () => undefined)!;
    t.request(50_000);
    for (let i = 0; i < 10; i++) await settle();
    expect(seen).toEqual(["range", "whole"]);
    expect(t.cached(50_000)).not.toBeNull();
  });

  it("refuses a whole file over 8 MB", async () => {
    const fetchFn = async () => fakeResponse(bif, 200, { "content-length": String(9 * 1024 * 1024) });
    const t = Thumbnails.create(src, { type: "bif", path: "/x" }, [], fetchFn, mk, () => undefined)!;
    t.request(0);
    for (let i = 0; i < 10; i++) await settle();
    expect(t.cached(0)).toBeNull();
  });

  it("Jellyfin tiles: a tile of the sheet, cropped by CSS", async () => {
    // jsdom loads no images: a sheet "loads" as soon as its src is set
    const g = globalThis as unknown as { Image: unknown };
    const RealImage = g.Image;
    g.Image = class { onload: (() => void) | null = null; set src(_v: string) { setTimeout(() => this.onload && this.onload(), 0); } };
    const info = { type: "tiles" as const, itemId: "I", mediaSourceId: "S", width: 320, height: 180, tileWidth: 10, tileHeight: 10, count: 250, intervalMs: 10_000 };
    const t = Thumbnails.create({ baseUrl: "http://jf:8096", tokenParam: "api_key", token: "K" }, info, [])!;
    t.request(1_234_000); // frame 123 → sheet 1, tile 23
    for (let i = 0; i < 10; i++) await settle();
    const f = t.cached(1_234_000)!;
    expect(f.url).toBe("http://jf:8096/Videos/I/Trickplay/320/1.jpg?MediaSourceId=S&api_key=K");
    expect(f.tile).toEqual({ col: 3, row: 2, cols: 10, w: 320, h: 180 });
    expect(t.cached(1_000_000)!.tile).toMatchObject({ col: 0, row: 0 }); // the whole sheet came with it
    g.Image = RealImage;
  });

  it("no previews without a source or chapter images", () => {
    expect(Thumbnails.create(src, null, [{ startMs: 0, endMs: 5 }, { startMs: 5, endMs: 9 }])).toBeNull();
  });
});

// ── chapters ───────────────────────────────────────────────────────────────────────────────
describe("chapters", () => {
  it("Jellyfin / Emby: ticks → ms, ends filled, Emby markers skipped", () => {
    const item = {
      Id: "x",
      Chapters: [
        { Name: "The Pier", StartPositionTicks: 0, ImageTag: "t" },
        { Name: "IntroStart", StartPositionTicks: 300_000_000, MarkerType: "IntroStart" },
        { Name: "Paper and Flame", StartPositionTicks: 14 * 60_000 * 10_000, MarkerType: "Chapter" },
        { Name: "Fifty Lanterns", StartPositionTicks: 52 * 60_000 * 10_000 },
      ],
    };
    const c = jellyfinChapters(item, 108 * 60_000);
    expect(c.map((x) => [x.title, x.startMs, x.endMs])).toEqual([
      ["The Pier", 0, 14 * 60_000], ["Paper and Flame", 14 * 60_000, 52 * 60_000], ["Fifty Lanterns", 52 * 60_000, 108 * 60_000],
    ]);
    expect(c[0].thumb).toBe("/Items/x/Images/Chapter/0");
  });
  it("Plex: tag + offsets", () => {
    const c = plexChapters({ Chapter: [{ tag: "B", startTimeOffset: 60_000, endTimeOffset: 120_000 }, { tag: "A", startTimeOffset: 0, endTimeOffset: 60_000, thumb: "/library/media/1/chapterImages/1" }] }, 120_000);
    expect(c.map((x) => x.title)).toEqual(["A", "B"]);
    expect(c[0].thumb).toBe("/library/media/1/chapterImages/1");
  });
  it("one chapter (or none) means no segmentation", () => {
    expect(normalizeChapters([{ startMs: 0, endMs: -1 }], 1000)).toEqual([]);
    expect(plexChapters({}, 100)).toEqual([]);
    expect(segments([], 1000)).toEqual([[0, 1]]);
  });
  it("segments cover the whole bar: a late first chapter, holes, an early end, starts past the end", () => {
    expect(segments([{ startMs: 150, endMs: 300 }, { startMs: 300, endMs: 500 }], 1000)).toEqual([[0, 0.15], [0.15, 0.3], [0.3, 1]]);
    expect(segments([{ startMs: 0, endMs: 100 }, { startMs: 400, endMs: 600 }], 1000)).toEqual([[0, 0.4], [0.4, 1]]);
    expect(segments([{ startMs: 250, endMs: 500 }, { startMs: 250, endMs: 600 }, { startMs: 1200, endMs: 1300 }], 1000)).toEqual([[0, 0.25], [0.25, 1]]);
    expect(segments([{ startMs: 0, endMs: 5 }, { startMs: 5, endMs: 9 }], 0)).toEqual([[0, 1]]);
  });
  it("segments as fractions; labels with names", () => {
    const c = normalizeChapters([{ title: "The Pier", startMs: 0, endMs: -1 }, { title: "Chapter 2", startMs: 250, endMs: -1 }, { title: "Low Tide", startMs: 500, endMs: -1 }], 1000);
    expect(segments(c, 1000)).toEqual([[0, 0.25], [0.25, 0.5], [0.5, 1]]);
    expect(chapterLabel(c, 100)).toBe("Chapter 1 · The Pier");
    expect(chapterLabel(c, 300)).toBe("Chapter 2");
    expect(chapterLabel(c, 900)).toBe("Chapter 3 · Low Tide");
    expect(chapterLabel([], 5)).toBeNull();
  });
});

// ── subtitles ──────────────────────────────────────────────────────────────────────────────
describe("SRT → WebVTT", () => {
  const srt = "﻿1\r\n00:00:04,000 --> 00:00:07,400\r\nEvery summer, the same pier.\r\n\r\n2\r\n00:01:02,5 --> 00:01:05,000\r\n{\\an8}<i>You're late.</i>\r\n<font color=\"#fff\">The ferry's lit.</font>\r\n\r\n3\r\nbroken\r\n\r\n4\r\n01:00:00,000 --> 00:59:00,000\r\nbackwards\r\n";
  it("converts timing, keeps i/b/u, drops SSA overrides and font tags", () => {
    expect(srtToVtt(srt)).toBe("WEBVTT\n\n00:00:04.000 --> 00:00:07.400\nEvery summer, the same pier.\n\n00:01:02.500 --> 00:01:05.000\n<i>You're late.</i>\nThe ferry's lit.\n");
  });
  it("parses cues and finds the ones showing", () => {
    const c = parseCues(srt);
    expect(c.length).toBe(2);
    expect(cuesAt(c, 5000).map((x) => x.text)).toEqual(["Every summer, the same pier."]);
    expect(cuesAt(c, 8000)).toEqual([]);
    expect(cuesAt(c, 63_000).length).toBe(1);
    expect(cleanCue("a --> b")).toBe("a → b");
  });
});

describe("saved subtitles (files earlier versions downloaded; read-only)", () => {
  it("lists a title's files, newest first", () => {
    const m = new Map<string, string>();
    const kv = { getItem: (k: string) => m.get(k) ?? null, setItem: (k: string, v: string) => void m.set(k, v), removeItem: (k: string) => void m.delete(k) };
    m.set("lumenplay.subtitles.v1", JSON.stringify([0, 1, 2, 3, 4].map((i) => ({ id: String(i), itemKey: i % 2 ? "a" : "b", lang: "eng", release: "r", hi: false, text: "x", at: i }))));
    expect(savedFor("a", kv).map((s) => s.id)).toEqual(["3", "1"]);
    expect(savedFor("b", kv).length).toBe(3);
    expect(savedFor("c", kv)).toEqual([]);
    m.set("lumenplay.subtitles.v1", "not json");
    expect(savedFor("a", kv)).toEqual([]);
  });
});

// ── the server's subtitle search results ─────────────────────────────────────────────────────
describe("subtitle search results", () => {
  const r = (o: Partial<OnlineSubtitle>): OnlineSubtitle => ({ id: "x", languageCode: "eng", language: "eng", release: "R", downloads: 0, hearingImpaired: false, machineTranslated: false, foreignPartsOnly: false, ...o });

  it("tag line: provider, match, SDH, AI, fps, downloads (none when the server gives no count)", () => {
    expect(resultTags(r({ provider: "Open Subtitles", fps: 23.976, downloads: 18234 }))).toBe("Open Subtitles · 23.976 fps · 18.2k downloads");
    expect(resultTags(r({ provider: "OpenSubtitles", hashMatch: true, hearingImpaired: true }))).toBe("OpenSubtitles · Matches this file · SDH");
    expect(resultTags(r({ machineTranslated: true, downloads: 99_999 }))).toBe("AI translated · 100k downloads");
    expect(compactCount(1_250_000)).toBe("1.3M");
    expect(compactCount(999)).toBe("999");
  });

  it("an older build's stored OpenSubtitles key / sign-in is deleted", () => {
    const m = new Map<string, string>();
    const kv = { getItem: (k: string) => m.get(k) ?? null, setItem: (k: string, v: string) => void m.set(k, v), removeItem: (k: string) => void m.delete(k) };
    kv.setItem("lumenplay.settings.v1", JSON.stringify({ syncProgress: false, osAccount: { apiKey: "K", username: "u", token: "T" } }));
    const st = new Store(kv);
    expect("osAccount" in st.settings()).toBe(false);
    expect(st.settings().syncProgress).toBe(false);
    expect(m.get("lumenplay.settings.v1")).not.toContain("osAccount");
  });
});
