/** Watch together in the real player screen: the speed is 1× and dimmed, the group's corrections stay out of it, and subtitle timing is this device's own. Fakes only. */
import { afterEach, expect, it, vi } from "vitest";
import type { MediaServerApi } from "../src/api/server";
import { App } from "../src/app";
import type { MediaItem } from "../src/model";
import { playerScreen } from "../src/screens/player";
import { GROUP_SPEED } from "../src/screens/playerSpeed";
import { togetherOf } from "../src/watchTogether/appHub";
import type { PlayerPort } from "../src/watchTogether/hub";

const JF = { kind: "jellyfin" as const, baseUrl: "http://192.168.0.20", token: "t", userId: "u", serverId: "s", serverName: "S", userName: "mia" };
const movie: MediaItem = { key: "jellyfin:s:a1", kind: "jellyfin", serverId: "s", serverName: "S", id: "a1", type: "movie", title: "Paper Lanterns", durationMs: 600_000, providerIds: {}, media: { subtitles: [{ id: "2", codec: "subrip", language: "eng", isDefault: true }] } };
const flush = async () => { for (let i = 0; i < 20; i++) await Promise.resolve(); await new Promise((r) => setTimeout(r, 0)); };

class FakeSocket {
  static last: FakeSocket | null = null;
  static sent: string[] = [];
  onopen: (() => void) | null = null; onmessage: ((m: { data: string }) => void) | null = null; onclose: (() => void) | null = null; onerror: (() => void) | null = null;
  readyState = 1;
  constructor(readonly url: string) { FakeSocket.last = this; setTimeout(() => this.say("ForceKeepAlive", 60), 0); }
  say(MessageType: string, Data: unknown): void { this.onmessage?.({ data: JSON.stringify({ MessageType, Data }) }); }
  send(t: string): void { FakeSocket.sent.push(t); }
  close(): void { /* fake */ }
}

afterEach(() => { vi.unstubAllGlobals(); vi.restoreAllMocks(); });

function mount(startSpeed: number) {
  vi.spyOn(HTMLMediaElement.prototype, "play").mockImplementation(() => Promise.resolve());
  vi.spyOn(HTMLMediaElement.prototype, "load").mockImplementation(() => undefined);
  vi.spyOn(HTMLMediaElement.prototype, "pause").mockImplementation(() => undefined);
  const posts: string[] = [];
  vi.stubGlobal("WebSocket", FakeSocket);
  vi.stubGlobal("fetch", async (u: string, o?: RequestInit) => {
    if (/Users\/Me$/.test(u)) return new Response('{"Policy":{"SyncPlayAccess":"CreateAndJoinGroups"}}', { status: 200 });
    if (/GetUtcTime/.test(u)) { const t = new Date().toISOString(); return new Response(JSON.stringify({ RequestReceptionTime: t, ResponseTransmissionTime: t }), { status: 200 }); }
    if (/SyncPlay/.test(u)) { posts.push(`${u.split("/SyncPlay/")[1]} ${o?.body ?? ""}`); if (/New$/.test(u)) FakeSocket.last!.say("SyncPlayGroupUpdate", { GroupId: "g", Type: "GroupJoined", Data: { GroupId: "g", GroupName: "n", State: "Idle", Participants: ["mia"], LastUpdatedAt: new Date().toISOString() } }); return new Response("[]", { status: 200 }); }
    return new Response("1\n00:00:01,000 --> 00:00:04,000\nHello\n", { status: 200 });
  });
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?nodemo");
  const api = {
    kind: "jellyfin", cfg: JF, directUrl: () => "http://192.168.0.20/direct", hlsUrl: () => "http://192.168.0.20/hls", stopTranscode: async () => undefined,
    playbackExtras: async () => ({ chapters: [], trickplay: null, markers: [] }), nextEpisode: async () => null, thumbSource: () => ({ baseUrl: "", tokenParam: "", token: "" }),
    subtitleUrl: () => "http://192.168.0.20/sub.vtt", item: async () => null,
  } as unknown as MediaServerApi;
  (app as unknown as { apis: () => MediaServerApi[] }).apis = () => [api];
  app.reset({ el: document.createElement("div"), action: () => false });
  const hub = togetherOf(app);
  let port!: PlayerPort;
  const attach = hub.attach.bind(hub);
  hub.attach = (p) => { port = p; attach(p); };
  app.push(playerScreen(app, movie, 0, startSpeed));
  const video = root.querySelector("video") as HTMLVideoElement;
  const chip = root.querySelector('[data-slot="speed"]') as HTMLElement;
  /** Left / Right to the chip, then OK. */
  const press = (slot: string) => {
    const on = () => root.querySelector(`[data-slot="${slot}"]`)!.classList.contains("focused");
    if (!root.querySelector(".osd-on")) app.dispatch("down", false);
    for (const way of ["left", "right"] as const) for (let i = 0; i < 9 && !on(); i++) app.dispatch(way, false);
    expect(on()).toBe(true);
    app.dispatch("ok", false);
  };
  return { app, root, hub, press, video, chip, posts, port: () => port, label: () => chip.querySelector(".pc-label")!.textContent, notice: () => root.querySelector(".p-notice span")!.textContent };
}

it("joining at 1.5× goes back to 1×; the chip is dimmed and says why; corrections never show in it", async () => {
  const t = mount(1.5);
  await flush();
  expect([t.video.playbackRate, t.label()]).toEqual([1.5, "1.5×"]);
  void t.hub.create(movie, () => 0);
  await flush(); await flush();
  expect(t.hub.link).toBe("on");
  expect([t.video.playbackRate, t.video.defaultPlaybackRate, t.label(), t.chip.classList.contains("blocked")]).toEqual([1, 1, "1×", true]);

  t.app.dispatch("faster", false);
  expect([t.video.playbackRate, t.notice()]).toEqual([1, GROUP_SPEED]);
  t.root.querySelector(".p-notice span")!.textContent = "";
  t.press("speed");
  expect([t.root.querySelector(".sleep-panel"), t.notice()]).toEqual([null, GROUP_SPEED]);

  t.port().rate(1.04);
  expect([t.video.playbackRate, t.video.defaultPlaybackRate, t.label(), t.chip.classList.contains("accent")]).toEqual([1.04, 1, "1×", false]);

  t.hub.leave();
  await flush();
  expect([t.video.playbackRate, t.label(), t.chip.classList.contains("blocked")]).toEqual([1, "1×", false]);
  t.port().rate(1.04); // a late one
  expect(t.video.playbackRate).toBe(1);
  t.app.dispatch("faster", false);
  expect([t.video.playbackRate, t.label()]).toEqual([1.25, "1.25×"]);
  t.app.pop();
});

it("subtitle timing stays on this device: nothing about it goes to the group", async () => {
  const t = mount(1);
  await flush();
  void t.hub.create(movie, () => 0);
  await flush(); await flush();
  const before = t.posts.length, sent = FakeSocket.sent.length;
  let now = 0;
  Object.defineProperty(t.video, "currentTime", { get: () => now, set: (v: number) => { now = v; } });
  const cue = () => t.root.querySelector(".sub-cues")!.textContent;
  const at = (s: number) => { now = s; t.video.dispatchEvent(new Event("timeupdate")); };
  t.video.dispatchEvent(new Event("playing"));
  await flush();
  t.press("subs");
  const label = () => Array.from(t.root.querySelectorAll(".track-panel .sheet-row.focused")).pop()?.textContent ?? ""; // (the last: a closed one fades out)
  const pick = (re: RegExp) => { t.app.dispatch("up", false); t.app.dispatch("up", false); t.app.dispatch("up", false); for (let i = 0; i < 5 && !re.test(label()); i++) t.app.dispatch("down", false); expect(label()).toMatch(re); t.app.dispatch("ok", false); };
  pick(/English/);
  await flush();
  at(2);
  expect(cue()).toBe("Hello");
  t.app.dispatch("back", false); // the sheet once more: a subtitle is on now
  await flush();
  t.press("subs");
  pick(/Timing/);
  for (let i = 0; i < 40; i++) t.app.dispatch("right", false); // later and later
  at(2);
  expect(cue()).toBe("");
  expect(t.hub.active).toBe(true);
  expect(t.posts.slice(before).filter((p) => !/^(Ping|Ready|Buffering|Pause|SetNewQueue)/.test(p))).toEqual([]);
  expect(FakeSocket.sent.slice(sent)).toEqual([]);
  t.app.pop();
});
