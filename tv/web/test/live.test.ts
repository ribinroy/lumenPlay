/** Live TV: the shared cases (spec/cases/live-guide.json, live-tuner.json), the guide cache and the server's API against a fake fetch. */
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { LiveTvApi, TUNE_FAILED, type LiveStream } from "../src/live/api";
import * as g from "../src/live/guide";
import { GuideStore, MAX_WINDOWS } from "../src/live/guideStore";
import { oneLine } from "../src/live/text";
import { LiveTuner } from "../src/live/tuner";

/* eslint-disable @typescript-eslint/no-explicit-any */
type J = any;
const load = (topic: string): J => JSON.parse(readFileSync(join(process.cwd(), "..", "..", "spec", "cases", `${topic}.json`), "utf8"));
const MIN = 60_000;
const programs = (rows: J[]): g.LiveProgram[] => rows.map(([a, b, t]) => ({ id: t, channelId: "c", title: t, startMs: a * MIN, endMs: b * MIN }));
const channel = (id: string, more: Partial<g.LiveChannel> = {}): g.LiveChannel => ({ key: `jellyfin:s:${id}`, kind: "jellyfin", serverId: "s", serverName: "S", id, name: id, favorite: false, ...more });

describe("spec/cases/live-guide.json", () => {
  const spec = load("live-guide");
  const each = (section: string, run: (k: J) => void) => { for (const k of spec[section]) it(`${section}: ${k.name}`, () => run(k)); };
  each("sortChannels", (k) => expect(g.sortChannels(k.channels.map(([n, name, favorite]: J) => channel(name, { number: n ?? undefined, favorite }))).map((c) => c.name)).toEqual(k.expect));
  each("cells", (k) => expect(g.cells(programs(k.programs), k.from * MIN, k.to * MIN).map((c) => [c.startMs / MIN, c.endMs / MIN, c.program ? c.program.title : null])).toEqual(k.expect));
  each("nowNext", (k) => { const r = g.nowNext(programs(k.programs), k.now * MIN); expect([r.now?.title ?? null, r.next?.title ?? null]).toEqual(k.expect); });
  each("floorStep", (k) => expect(g.floorStep(Date.parse(k.at), k.offsetMin * MIN)).toBe(Date.parse(k.expect)));
  each("windows", (k) => expect(g.windows(k.firstRow, k.lastRow, k.from * MIN, k.to * MIN, k.rows).map((w) => `${w.page}/${w.block}`)).toEqual(k.expect));
  each("topRow", (k) => expect(g.topRow(k.row, k.top, k.visible, k.rows)).toBe(k.expect));
  each("zap", (k) => expect(g.zap(k.index, k.step, k.rows)).toBe(k.expect));
  each("buffer", (k) => expect([g.isLive(k.position, k.end), g.seekLive(k.position, k.delta, k.end)]).toEqual([k.isLive, k.seek]));
  each("bar", (k) => {
    const p = k.program ? { id: "p", channelId: "c", title: "P", startMs: k.program[0], endMs: k.program[1] } : null;
    const b = g.liveBar(p, k.position, k.end, k.now);
    expect(b.from).toBeCloseTo(k.from, 3); expect(b.position).toBeCloseTo(k.pos, 3); expect(b.live).toBeCloseTo(k.live, 3);
    expect(Math.abs(g.barTarget(p, k.touch, k.end, k.now) - k.target)).toBeLessThanOrEqual(50);
  });
  const m = spec.move;
  const rows = m.rows.map((r: J) => g.cells(programs(r), m.min * MIN, m.max * MIN));
  for (const k of m.cases) it(`move: ${k.name}`, () => {
    const [row, a, v] = k.focus;
    const f = g.moveFocus(k.move, { row, anchorMs: a * MIN, viewMs: v * MIN }, (i) => rows[i], rows.length, m.min * MIN, m.max * MIN, m.span * MIN);
    expect(f && [f.row, f.anchorMs / MIN, f.viewMs / MIN]).toEqual(k.expect);
  });
});

describe("spec/cases/live-tuner.json", () => {
  beforeEach(() => { vi.useFakeTimers(); });
  afterEach(() => { vi.useRealTimers(); });
  const spec = load("live-tuner");
  const wait = (ms: number) => new Promise<void>((r) => setTimeout(r, ms));
  for (const k of spec.cases) it(k.name, async () => {
    const t0 = Date.now();
    const log: string[] = [];
    const t = new LiveTuner<string, string>(
      async (w) => { log.push(`${Date.now() - t0} open ${w}`); await wait(spec.openMs); if ((k.fails ?? []).includes(w)) throw new Error("no"); return w; },
      async (s) => { log.push(`${Date.now() - t0} close ${s}`); await wait(spec.closeMs); },
    );
    for (const [at, w] of k.want) setTimeout(() => t.want(w), at);
    await vi.advanceTimersByTimeAsync(60_000);
    const s = t.state;
    expect([log, s.at === "idle" ? "idle" : s.at === "open" ? `open ${s.stream}` : `${s.at} ${s.want}`]).toEqual([k.log, k.end]);
  });

  it("the page goes while an open is under way: closed when it answers after all", async () => {
    const closed: string[] = [];
    const t = new LiveTuner<string, string>(async (w) => { await wait(100); return w; }, async (s) => { closed.push(s); });
    t.want("A"); await vi.advanceTimersByTimeAsync(50);
    expect(t.drop()).toBeNull();
    await vi.advanceTimersByTimeAsync(100);
    expect(closed).toEqual(["A"]);
    t.want("B"); await vi.advanceTimersByTimeAsync(200);
    expect(t.drop()).toBe("B");
    await vi.advanceTimersByTimeAsync(200);
    expect(closed, "a dropped stream is the caller's to close").toEqual(["A"]);
  });
});

describe("GuideStore (core GuideStoreTest)", () => {
  beforeEach(() => { vi.useFakeTimers(); });
  afterEach(() => { vi.useRealTimers(); });
  const channels = (n: number) => Array.from({ length: n }, (_x, i) => channel(`c${i}`));
  const make = () => {
    const asked: string[] = [];
    const o = { answers: true, asked, store: new GuideStore(() => Date.now(), async (list, from, to) => {
      asked.push(`${list[0].id}+${list.length}@${from / g.BLOCK_MS}`);
      await new Promise((r) => setTimeout(r, 100));
      if (!o.answers) return null;
      const out: Record<string, g.LiveProgram[]> = {};
      for (const c of list) out[c.key] = [{ id: `p${from}`, channelId: c.id, title: "T", startMs: from, endMs: to + MIN }];
      return out;
    }) };
    return o;
  };
  const w = (page: number, block: number) => ({ page, block });
  const idle = () => vi.advanceTimersByTimeAsync(5000);

  it("loads windows once and merges them", async () => {
    const { store: s, asked } = make(); s.setChannels(channels(25));
    s.need([w(0, 0), w(0, 1), w(1, 0), w(2, 0)]);
    expect(s.loaded(3, 0)).toBe(false);
    await idle();
    expect(asked).toEqual(["c0+20@0", "c0+20@1", "c20+5@0"]);
    expect(s.programs(3)).toHaveLength(2);
    expect([s.loaded(3, 0), s.loaded(24, 0), s.loaded(24, g.BLOCK_MS)]).toEqual([true, true, false]);
    const v = s.version;
    s.need([w(0, 0)]); await idle();
    expect([asked.length, s.version]).toEqual([3, v]);
  });
  it("racing past loads only where it stops", async () => {
    const { store: s, asked } = make(); s.setChannels(channels(400));
    for (let p = 0; p <= 15; p++) s.need([w(p, 0)]);
    await idle();
    expect(asked).toEqual(["c0+20@0", "c20+20@0", "c300+20@0"]);
  });
  it("keeps the last windows", async () => {
    const { store: s } = make(); s.setChannels(channels(20));
    s.need(Array.from({ length: MAX_WINDOWS + 1 }, (_x, i) => w(0, i))); await idle();
    expect(s.programs(0)).toHaveLength(MAX_WINDOWS);
    expect(s.loaded(0, 0)).toBe(false);
  });
  it("a failed window is asked again later", async () => {
    const o = make(); const s = o.store; s.setChannels(channels(5)); o.answers = false;
    s.need([w(0, 0)]); await idle(); s.need([w(0, 0)]); await idle();
    expect(o.asked).toHaveLength(1);
    o.answers = true; await vi.advanceTimersByTimeAsync(31_000); s.need([w(0, 0)]); await idle();
    expect([o.asked.length, s.programs(0).length]).toEqual([2, 1]);
  });
  it("new channels drop answers for the old ones", async () => {
    const { store: s } = make(); s.setChannels(channels(20)); s.need([w(0, 0)]);
    s.setChannels(channels(10)); await idle();
    expect(s.programs(0)).toEqual([]);
  });
});

describe("LiveTvApi (core LiveTvClientTest)", () => {
  const cfg = { kind: "jellyfin" as const, baseUrl: "http://jf.local:8096", token: "tok", userId: "u1", serverId: "s", serverName: "S", userName: "U" };
  const id = { product: "LumenPlay", version: "1", deviceName: "Browser", deviceId: "dev" };
  let seen: Array<{ at: string; url: URL; body: J; init: RequestInit }>;
  let answers: Record<string, [number, J]>;
  const answer = (at: string, body: J = "", status = 200) => { answers[at] = [status, body]; };
  const calls = () => seen.map((s) => s.at);
  const last = (at: string) => seen.filter((s) => s.at === at).slice(-1)[0];
  const api = (kind: "jellyfin" | "emby" = "jellyfin") => new LiveTvApi({ ...cfg, kind }, id);
  const c1 = channel("c1");
  const playback = (url: string | null = "/videos/c1/master.m3u8?DeviceId=dev&api_key=tok&PlaySessionId=ps&LiveStreamId=ls&AllowVideoStreamCopy=true&AudioStreamIndex=1") => ({
    PlaySessionId: "ps", MediaSources: [{ Id: "m1", LiveStreamId: "ls", ...(url ? { TranscodingUrl: url } : {}), MediaStreams: [
      { Type: "Video", Codec: "h264", Index: 0 }, { Type: "Audio", Codec: "aac", Index: 1, Language: "eng" }, { Type: "Audio", Codec: "aac", Index: 2, Language: "deu" }, { Type: "Audio", Codec: "mp2", Index: -1 }] }],
  });

  beforeEach(() => {
    seen = []; answers = {};
    vi.stubGlobal("fetch", async (u: string, init: RequestInit = {}) => {
      const url = new URL(u);
      const at = `${init.method ?? "GET"} ${url.pathname}`;
      seen.push({ at, url, init, body: init.body ? JSON.parse(String(init.body)) : null });
      const [status, body] = answers[at] ?? [404, ""];
      return new Response(status === 204 ? null : typeof body === "string" ? body : JSON.stringify(body), { status });
    });
  });
  afterEach(() => { vi.unstubAllGlobals(); vi.useRealTimers(); });

  it("is offered only with the right and with channels", async () => {
    answer("GET /Users/u1", { Policy: { EnableLiveTvAccess: false } });
    expect(await api().available()).toBe(false);
    expect(calls(), "channels aren't even asked for").toEqual(["GET /Users/u1"]);
    answer("GET /Users/u1", { Policy: { EnableLiveTvAccess: true } });
    answer("GET /LiveTv/Channels", { Items: [], TotalRecordCount: 0 });
    expect(await api().available()).toBe(false);
    answer("GET /LiveTv/Channels", { Items: [{ Id: "c1", Name: "One" }], TotalRecordCount: 12 });
    expect(await api().available()).toBe(true);
    answer("GET /LiveTv/Channels", "", 500);
    await expect(api().available(), "unknown isn't 'no'").rejects.toBeTruthy();
  });
  it("channels sorted, without radio", async () => {
    answer("GET /LiveTv/Channels", { TotalRecordCount: 4, Items: [
      { Id: "a", Name: "Ten", ChannelNumber: "10", ImageTags: { Primary: "t" } }, { Id: "r", Name: "Radio", ChannelType: "Radio" },
      { Id: "b", Name: "Two", Number: "2" }, { Id: "c", Name: "Fav", ChannelNumber: "30", UserData: { IsFavorite: true } }] });
    const list = await api().channels();
    expect(list.map((c) => c.name)).toEqual(["Fav", "Two", "Ten"]);
    expect(list[2].logo).toContain("/Items/a/Images/Primary");
    expect(last("GET /LiveTv/Channels").url.search).not.toContain("tok");
  });
  it("programmes of a window", async () => {
    answer("GET /LiveTv/Programs", { Items: [{ Id: "p", ChannelId: "c1", Name: "News", StartDate: "2026-12-31T20:00:00.0000000Z", EndDate: "2026-12-31T20:30:00.0000000Z" }, { Id: "bad", ChannelId: "c1", Name: "No times" }] });
    const p = await api().programs(["c1", "c2"], 1_798_747_200_000, 1_798_758_000_000);
    expect(p.map((x) => [x.title, x.startMs, x.endMs - x.startMs])).toEqual([["News", 1_798_747_200_000, 30 * MIN]]);
    const q = last("GET /LiveTv/Programs").url.searchParams;
    expect([q.get("ChannelIds"), q.get("MinEndDate"), q.get("MaxStartDate")]).toEqual(["c1,c2", "2026-12-31T20:00:00.000Z", "2026-12-31T23:00:00.000Z"]);
  });
  it("opens, reports the start as paused and without a position", async () => {
    answer("POST /Items/c1/PlaybackInfo", playback()); answer("POST /Sessions/Playing", "", 204);
    const s = await api().open(c1, { hevc: true, ac3: true, eac3: true });
    const u = new URL(s.url);
    expect([u.origin, u.searchParams.get("LiveStreamId"), u.searchParams.get("ApiKey"), u.searchParams.get("api_key")]).toEqual(["http://jf.local:8096", "ls", "tok", null]);
    expect(s.audio.map((a) => a.id)).toEqual(["1", "2"]);
    const ask = last("POST /Items/c1/PlaybackInfo");
    expect([ask.body.AutoOpenLiveStream, ask.body.DeviceProfile.TranscodingProfiles[0].VideoCodec, ask.url.searchParams.get("AutoOpenLiveStream")]).toEqual([true, "h264,hevc", null]);
    expect(last("POST /Sessions/Playing").body).toMatchObject({ LiveStreamId: "ls", PlaySessionId: "ps", IsPaused: true });
    expect(last("POST /Sessions/Playing").body).not.toHaveProperty("PositionTicks");
    await api("emby").open(c1);
    expect(last("POST /Items/c1/PlaybackInfo").url.searchParams.get("AutoOpenLiveStream")).toBe("true");
  });
  it("explains a busy tuner and a refusal", async () => {
    answer("POST /Items/c1/PlaybackInfo", "Error processing request.", 500);
    await expect(api().open(c1)).rejects.toThrow(TUNE_FAILED);
    answer("POST /Items/c1/PlaybackInfo", { MediaSources: [], ErrorCode: "RateLimitExceeded" });
    await expect(api().open(c1)).rejects.toThrow("Too many streams are open for this account.");
  });
  it("gives back an opened stream it cannot play", async () => {
    answer("POST /Sessions/Playing/Stopped", "", 204);
    for (const url of [null, "http://elsewhere.example/videos/c1/master.m3u8"]) {
      seen = [];
      answer("POST /Items/c1/PlaybackInfo", playback(url));
      await expect(api().open(c1)).rejects.toBeTruthy();
      expect(calls()).toContain("POST /Sessions/Playing/Stopped");
      expect(calls()).not.toContain("POST /LiveStreams/Close");
      expect(last("POST /Sessions/Playing/Stopped").body.LiveStreamId).toBe("ls");
    }
  });
  it("releases exactly once; the direct close only when the stop report failed", async () => {
    vi.useFakeTimers();
    const s: LiveStream = { channel: c1, url: "http://jf.local:8096/x.m3u8", mediaSourceId: "m1", playSessionId: "ps", liveStreamId: "ls", audio: [], subtitles: [] };
    const release = async () => { const p = api().release(s); await vi.advanceTimersByTimeAsync(10_000); await p; };
    answer("POST /Sessions/Playing/Stopped", "", 204); answer("POST /LiveStreams/Close", "", 204);
    await release();
    expect(calls().sort()).toEqual(["DELETE /Videos/ActiveEncodings", "POST /Sessions/Playing/Stopped"]);
    seen = []; answer("POST /Sessions/Playing/Stopped", "", 500);
    await release();
    expect(calls().filter((c) => c === "POST /LiveStreams/Close")).toHaveLength(1);
    seen = []; answer("POST /LiveStreams/Close", "", 500);
    await release();
    expect(calls().filter((c) => c === "POST /LiveStreams/Close"), "tries again, then gives up").toHaveLength(3);
    seen = []; api().closing(s);
    const c = last("POST /LiveStreams/Close");
    expect([c.url.searchParams.get("LiveStreamId"), c.init.keepalive, c.init.body, Object.keys((c.init.headers as object) ?? {})]).toEqual(["ls", true, undefined, []]);
  });
  it("another track keeps the tuner", async () => {
    answer("POST /Items/c1/PlaybackInfo", playback()); answer("POST /Sessions/Playing", "", 204);
    const s = await api().open(c1);
    const n = await api().switchTracks(s, "2", "5", "ps2");
    const q = new URL(n.url).searchParams;
    expect(["AudioStreamIndex", "SubtitleStreamIndex", "SubtitleMethod", "PlaySessionId", "LiveStreamId", "AllowVideoStreamCopy"].map((k) => q.getAll(k).join())).toEqual(["2", "5", "Encode", "ps2", "ls", "false"]);
    expect(calls().filter((c) => /PlaybackInfo/.test(c))).toHaveLength(1);
  });
  it("Home's On now", async () => {
    answer("GET /Users/u1", { Policy: { EnableLiveTvAccess: true } });
    answer("GET /LiveTv/Channels", { Items: [{ Id: "c1", Name: "One", ChannelNumber: "1", CurrentProgram: { Id: "p", Name: "News", StartDate: "2020-01-01T00:00:00Z", EndDate: "2020-01-01T01:00:00Z" } }] });
    const list = await api().onNow();
    const item = g.channelItem(list[0], Date.now());
    expect([list.length, item.type, item.title, item.seriesTitle, item.positionMs]).toEqual([1, "channel", "News", "1  One", 3_600_000]);
    answer("GET /Users/u1", { Policy: { EnableLiveTvAccess: false } });
    expect(await api().onNow()).toEqual([]);
  });
});

describe("a programme's description", () => {
  it("on one line, in no time whatever the guide holds", () => {
    expect(oneLine("One  two \n\n  three\r\nfour")).toBe("One  two three four");
    const blanks = new Array(100_000).join(" ");
    const t0 = Date.now();
    expect(oneLine(`${blanks}x`)).toBe(`${blanks}x`);
    expect(Date.now() - t0).toBeLessThan(1000);
  });
});
