/** Watch together: the shared cases (spec/cases/watch-together.json, Android's WatchTogetherSpecTest) and the hub over a fake server. */
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { afterEach, describe, expect, it, vi } from "vitest";
import { groupAccess, parseMessage, type GroupMessage } from "../src/watchTogether/protocol";
import { TimeSync } from "../src/watchTogether/timeSync";
import { DriftMonitor } from "../src/watchTogether/drift";
import { GroupSession } from "../src/watchTogether/session";
import { SyncPlayClient, type SocketEvents } from "../src/watchTogether/client";
import { groupName, TogetherHub, TOGETHER, type GroupClient, type PlayerPort } from "../src/watchTogether/hub";
import type { MediaItem } from "../src/model";
import type { JellyfinLikeConfig } from "../src/store";

/* eslint-disable @typescript-eslint/no-explicit-any */
type J = any;
const c: J = JSON.parse(readFileSync(join(process.cwd(), "..", "..", "spec", "cases", "watch-together.json"), "utf8"));

describe("spec/cases/watch-together.json", () => {
  for (const k of c.messages) it(`message ${k.text.slice(0, 60)}`, () => expect(parseMessage(k.text)).toEqual(k.expect));
  for (const k of c.access) it(`access ${JSON.stringify(k.user.Policy)}`, () => expect(groupAccess(k.user)).toEqual(k.expect));
  c.timeSync.forEach((k: J, i: number) => it(`timeSync ${i}`, () => {
    const s = new TimeSync();
    k.trips.forEach((t: number[]) => s.add(t[0], t[1], t[2], t[3]));
    expect({ offset: s.offset, ping: s.ping, nextMs: s.nextMs }).toEqual(k.expect);
  }));
  for (const k of c.drift) it(`drift: ${k.name}`, () => {
    const d = new DriftMonitor();
    d.restart(0);
    for (const [now, behind, want] of k.samples) {
      const over = d.rateOver(now);
      const x = d.sample(now, behind, k.canRate);
      expect([now, x ? (x.kind === "rate" ? { rate: x.rate } : x.kind === "seek" ? { seek: x.leadMs } : "wait") : over ? "over" : null]).toEqual([now, want]);
    }
  });
  for (const k of c.session) it(`session: ${k.name}`, () => {
    const s = new GroupSession();
    s.offset = k.offset;
    k.steps.forEach((st: J, i: number) => {
      if (st.message) { const m = parseMessage(JSON.stringify(st.message)); if (m) s.message(m, st.now); }
      else if (st.asked) s.asked(st.asked, st.now);
      else if (st.lost) s.lost();
      else { const out = s.step(st.view, st.now); expect({ i, out, phase: s.phase, wake: s.wakeAt() }).toEqual({ i, out: st.expect, phase: st.phase, wake: st.wake }); }
    });
  });
});

/** A TV player as measured on webOS 6: a seek lands on the keyframe before the asked position, which it only admits 200 ms later. */
describe("a TV whose seeks land on keyframes", () => {
  function run(gop: number, startBehind: number) {
    const s = new GroupSession(), log: string[] = [];
    const id = "c".repeat(32);
    const T0 = 1_000_000, POS = 508_800;
    let pos = POS - startBehind, playing = true, claimed = null as { ms: number; until: number } | null;
    Object.assign(s as J, { queue: { items: [{ itemId: id, playlistItemId: "p1" }], index: 0 }, phase: "play", running: true, posMs: POS, at: T0, startedAt: T0, seenPlaying: true });
    s.drift.restart(T0);
    const gaps: number[] = [];
    for (let now = T0; now < T0 + 60_000; now += 50) {
      if (playing) pos += 50;
      const shown: number = claimed && now < claimed.until ? claimed.ms : pos;
      for (const e of s.step({ itemId: id, posMs: shown, durationMs: 7_200_000, playing, ready: true, canRate: false, snaps: true }, now)) {
        log.push(e.do);
        if (e.do === "seek") { claimed = { ms: e.posMs, until: now + 200 }; pos = Math.floor(e.posMs / gop) * gop; }
        if (e.do === "pause") playing = false;
        if (e.do === "play") playing = true;
      }
      gaps.push(Math.abs(s.expected(now) - pos));
    }
    return { log, playing, end: Math.max(...gaps.slice(-400)) };
  }
  for (const gop of [2000, 5000, 10_000]) for (const behind of [450, 1400, 3000]) it(`keyframes every ${gop / 1000} s, ${behind} ms behind: in step, and then left alone`, () => {
    const r = run(gop, behind);
    expect(r.playing).toBe(true);
    expect(r.end).toBeLessThan(300);
    expect(r.log.filter((x) => x === "seek").length).toBeLessThanOrEqual(3);
    expect(r.log.filter((x) => x === "ask")).toEqual([]);
  });
  it("ahead of the group: waits for it, no jump", () => {
    const r = run(10_000, -1500);
    expect(r.log).toEqual(["pause", "play"]);
    expect(r.end).toBeLessThan(100);
  });
});

const CFG: JellyfinLikeConfig = { kind: "jellyfin", baseUrl: "http://192.168.1.5:8096", token: "tok", userId: "u", serverId: "s", serverName: "S", userName: "mia" };
const ID = { product: "LumenPlay", version: "0", deviceName: "TV", deviceId: "dev" };
const movie: MediaItem = { key: "jellyfin:s:a1", kind: "jellyfin", serverId: "s", serverName: "S", id: "a1", type: "movie", title: "Paper Lanterns", providerIds: {} };

class FakeWs {
  sent: string[] = []; onmessage: J; onclose: J; onerror: J; closed = false;
  constructor(readonly url: string) {}
  send(t: string): void { this.sent.push(t); }
  close(): void { this.closed = true; }
}

describe("the socket", () => {
  afterEach(() => { vi.useRealTimers(); });
  const events = () => { const log: string[] = []; const ev: SocketEvents = { open: () => log.push("open"), message: (m) => log.push(m.type), down: () => log.push("down") }; return { log, ev }; };

  it("is open on the server's first word, keeps alive at half its timeout, and is dead when nothing comes back", () => {
    vi.useFakeTimers();
    let ws!: FakeWs;
    const { log, ev } = events();
    new SyncPlayClient(CFG, ID, (u) => (ws = new FakeWs(u)) as J).connect(ev);
    expect(ws.url).toBe("ws://192.168.1.5:8096/socket?ApiKey=tok&deviceId=dev");
    ws.onmessage({ data: '{"MessageType":"ForceKeepAlive","Data":60}' });
    expect(log).toEqual(["open"]);
    vi.advanceTimersByTime(30_000);
    expect(ws.sent).toEqual(['{"MessageType":"KeepAlive"}']);
    ws.onmessage({ data: '{"MessageType":"KeepAlive"}' });
    vi.advanceTimersByTime(29_000);
    expect(log).toEqual(["open"]);
    vi.advanceTimersByTime(12_000); // the next KeepAlive stays unanswered
    expect(log).toEqual(["open", "down"]);
    expect(ws.closed).toBe(true);
  });

  it("never carries the token over plain ws:// to a public host", () => {
    vi.useFakeTimers();
    const make = vi.fn();
    const { log, ev } = events();
    new SyncPlayClient({ ...CFG, baseUrl: "http://jf.example.com" }, ID, make as J).connect(ev);
    vi.advanceTimersByTime(1);
    expect(make).not.toHaveBeenCalled();
    expect(log).toEqual(["down"]);
  });

  it("https servers get wss://", () => {
    let url = "";
    new SyncPlayClient({ ...CFG, baseUrl: "https://jf.example.com/base" }, ID, ((u: string) => { url = u; return new FakeWs(u); }) as J).connect(events().ev).close();
    expect(url.indexOf("wss://jf.example.com/base/socket?")).toBe(0);
  });
});

describe("the hub", () => {
  afterEach(() => { vi.useRealTimers(); });
  function setup(o: { access?: J; joinFails?: boolean; blocked?: () => boolean; onList?: () => void } = {}) {
    vi.useFakeTimers();
    const calls: string[] = [], said: string[] = [];
    let ev!: SocketEvents;
    const say = (m: GroupMessage) => ev.message(m);
    const joined = () => say({ type: "joined", info: { id: "g", name: "n", state: "Idle", people: ["mia"], updatedAt: Date.now() - 1 } });
    const ok = (s: string) => { calls.push(s); return Promise.resolve(); };
    const client: GroupClient = {
      cfg: CFG, access: () => Promise.resolve(o.access ?? { create: true, join: true }), list: () => { calls.push("list"); if (o.onList) o.onList(); return Promise.resolve([{ id: "g", name: "n", state: "Playing", people: ["jo"], updatedAt: 0 }]); },
      time: () => Promise.resolve([Date.now(), Date.now()]), create: (n) => { joined(); return ok(`create ${n}`); },
      join: (id) => { if (o.joinFails) say({ type: "error", error: "gone" }); else joined(); return ok(`join ${id}`); },
      leave: () => ok("leave"), setQueue: (ids, ms) => ok(`queue ${ids} ${ms}`), setItem: (i) => ok(`item ${i}`), next: (i) => ok(`next ${i}`), pause: () => ok("pause"), unpause: () => ok("unpause"),
      seek: (ms) => ok(`seek ${ms}`), ping: () => ok("ping"), report: (w, _t, ms, playing) => ok(`${w} ${ms} ${playing}`), episodesFrom: (_s, e) => Promise.resolve([e, "e2"]),
      connect: (e) => { ev = e; calls.push("connect"); setTimeout(() => e.open(), 1); return { close: () => calls.push("close") }; },
    };
    const view = { posMs: 5000, durationMs: 600_000, playing: true, ready: true, canRate: true };
    const port: PlayerPort = {
      item: movie, view: () => ({ ...view }), play: () => { view.playing = true; calls.push("▶"); }, pause: () => { view.playing = false; calls.push("‖"); },
      seek: (ms) => { view.posMs = ms; calls.push(`→${ms}`); }, rate: (r) => calls.push(`×${r}`), notice: (t) => said.push(t), open: (i) => calls.push(`open ${i.id}`), close: () => calls.push("close player"),
    };
    const hub = new TogetherHub({ identity: ID, servers: () => [CFG], client: () => client, item: (_c, id) => Promise.resolve({ ...movie, id }), openPlayer: (i, ms) => calls.push(`player ${i.id} ${ms}`), say: (t) => said.push(t), blocked: o.blocked ?? (() => false) }, () => Date.now());
    const queue = (i = 0) => say({ type: "queue", queue: { reason: "NewPlaylist", updatedAt: Date.now(), items: [{ itemId: "a1", playlistItemId: "p1" }, { itemId: "a2", playlistItemId: "p2" }], index: i, startMs: 5000 } });
    const go = (ms: number) => vi.advanceTimersByTimeAsync(ms);
    return { hub, calls, said, port, view, say, queue, go, down: () => ev.down() };
  }

  it("creates a group for what plays, and its play / pause / seek / next go to the group", async () => {
    const t = setup();
    t.hub.attach(t.port);
    void t.hub.create(movie, () => 5000);
    await t.go(10);
    expect(t.calls).toEqual(["connect", "create mia · Paper Lanterns", "queue a1 5000"]);
    expect(t.hub.link).toBe("on");
    t.queue();
    await t.go(300);
    expect(t.calls.slice(3)).toEqual(["‖", "Ready 5000 false"]);
    t.calls.length = 0;
    t.hub.toggle(); // (it waits: play starts it without the others)
    t.hub.seek(9000);
    t.hub.next();
    void t.hub.playItem({ ...movie, id: "a2" });
    void t.hub.playItem({ ...movie, id: "zz" });
    await Promise.resolve(); await Promise.resolve();
    expect(t.calls).toEqual(["unpause", "seek 9000", "next p1", "item p2", "queue zz 0"]);
    t.hub.detach(t.port); // the player closed
    await t.go(1);
    expect(t.calls.slice(5)).toEqual(["leave", "close"]);
    expect(t.hub.active).toBe(false);
  });

  it("joins an open group: the player opens on the group's title; a dropped connection joins again", async () => {
    const t = setup();
    await t.hub.refresh();
    expect(t.hub.groups.length).toBe(1);
    void t.hub.join(t.hub.groups[0]);
    await t.go(10);
    t.queue();
    await t.go(10);
    expect(t.calls).toEqual(["list", "connect", "join g", "player a1 5000"]);
    t.hub.attach(t.port);
    await t.go(1200);
    t.calls.length = 0;
    t.down();
    expect(t.hub.link).toBe("reconnecting");
    expect(t.said).toEqual([TOGETHER.lost]);
    expect(t.hub.toggle()).toBe(true); // no request while away
    expect(t.calls.filter((x) => x === "pause" || x === "unpause")).toEqual([]);
    await t.go(600);
    expect(t.calls).toContain("join g");
    expect(t.hub.link).toBe("on");
    expect(t.said[t.said.length - 1]).toBe(TOGETHER.back);
  });

  it("a group that is gone: says so, and playback goes on alone", async () => {
    const t = setup({ joinFails: true });
    t.hub.attach(t.port);
    void t.hub.join({ cfg: CFG, info: { id: "g", name: "n", state: "Playing", people: [], updatedAt: 0 } });
    await t.go(10);
    expect(t.hub.active).toBe(false);
    expect(t.said).toEqual([TOGETHER.joinFailed]);
    expect(t.calls).not.toContain("‖");
  });

  it("a user who may not join isn't offered groups (nor is the list asked for)", async () => {
    const t = setup({ access: { create: false, join: false } });
    await t.hub.refresh();
    expect(t.hub.groups).toEqual([]);
    expect(t.calls).toEqual([]);
  });

  it("looks the groups up only while a page that offers them is in front", async () => {
    const t = setup();
    t.hub.watch(true);
    await t.go(61_000);
    const n = t.calls.length;
    expect(n).toBe(3);
    t.hub.watch(false);
    await t.go(120_000);
    expect(t.calls.length).toBe(n);
  });

  it("a group without a title gets what is opened here; until then the player is on its own", async () => {
    const t = setup();
    void t.hub.join({ cfg: CFG, info: { id: "g", name: "n", state: "Idle", people: [], updatedAt: 0 } });
    await t.go(10);
    expect(t.said).toEqual([TOGETHER.idle]);
    t.view.ready = false;
    t.hub.attach(t.port);
    expect(t.hub.toggle()).toBe(false);
    expect(t.hub.seek(1)).toBe(false);
    t.view.ready = true;
    await t.go(500);
    expect(t.calls).toEqual(["connect", "join g", "queue a1 5000"]);
    t.queue();
    await t.go(300);
    expect(t.hub.seek(1000)).toBe(true);
  });

  // ── Kids ──
  const OPEN = { cfg: CFG, info: { id: "g", name: "n", state: "Playing" as const, people: [], updatedAt: 0 } };

  it("in Kids there is no Watch together: nothing is asked for or connected, whatever is tried", async () => {
    const t = setup({ blocked: () => true });
    await t.hub.prime();
    await t.hub.refresh();
    t.hub.watch(true);
    void t.hub.create(movie, () => 0);
    void t.hub.join(OPEN);
    t.hub.attach(t.port);
    expect([t.hub.toggle(), t.hub.seek(1), t.hub.next(), t.hub.playItem({ ...movie, id: "a2" })]).toEqual([false, false, false, false]);
    await t.go(120_000);
    t.hub.watch(false);
    t.hub.detach(t.port);
    await t.go(10);
    expect(t.calls).toEqual([]);
    expect(t.said).toEqual([]);
    expect([t.hub.active, t.hub.groups, t.hub.people, t.hub.access("s")]).toEqual([false, [], [], { create: false, join: false }]);
  });

  it("switching to Kids leaves the group; leaving Kids offers groups again, but doesn't go back in", async () => {
    let on = false;
    const t = setup({ blocked: () => on });
    t.hub.attach(t.port);
    await t.hub.refresh();
    void t.hub.join(t.hub.groups[0]);
    await t.go(10);
    t.queue();
    await t.go(300);
    expect(t.hub.active).toBe(true);
    t.calls.length = 0;
    on = true;
    t.hub.blockChanged();
    await t.go(10);
    expect(t.calls.filter((x) => x !== "‖")).toEqual(["leave", "×1", "close"]);
    expect([t.hub.active, t.hub.groups]).toEqual([false, []]);
    t.calls.length = 0;
    t.queue(); // a late word from the server
    t.down();
    await t.go(200_000);
    on = false;
    t.hub.blockChanged();
    await t.go(200_000);
    expect(t.calls).toEqual([]);
    expect(t.hub.active).toBe(false);
    await t.hub.refresh();
    expect(t.hub.groups.length).toBe(1);
  });

  it("Kids starting before anyone says so stops the next step; during a rejoin, while starting and while the list is asked for too", async () => {
    let on = false;
    const a = setup({ blocked: () => on });
    void a.hub.join(OPEN);
    await a.go(10);
    a.calls.length = 0;
    on = true; // (no blockChanged: the check itself holds)
    a.queue();
    await a.go(10);
    expect(a.calls).toEqual(["leave", "close"]);

    on = false;
    const b = setup({ blocked: () => on });
    void b.hub.join(OPEN);
    await b.go(10);
    b.down();
    await b.go(100);
    b.calls.length = 0;
    on = true;
    b.hub.blockChanged();
    await b.go(200_000);
    expect(b.calls.filter((x) => x === "connect" || /^join/.test(x))).toEqual([]);

    on = false;
    const c2 = setup({ blocked: () => on });
    void c2.hub.create(movie, () => 0);
    on = true;
    c2.hub.blockChanged();
    await c2.go(20_000);
    expect(c2.calls.filter((x) => /^(create|queue)/.test(x))).toEqual([]);

    on = false;
    const d = setup({ blocked: () => on, onList: () => { on = true; } });
    await d.hub.refresh();
    expect(d.hub.groups).toEqual([]);
  });

  it("names the group after who and what, clipped", () => {
    expect(groupName("mia", { ...movie, type: "episode", title: "Pilot", seriesTitle: "Northern Static" })).toBe("mia · Northern Static");
    expect(groupName("mia", { ...movie, title: "x".repeat(90) }).length).toBe(60);
  });
});
