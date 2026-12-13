import { afterEach, describe, expect, it, vi } from "vitest";
import type { MediaServerApi } from "../src/api/server";
import { App } from "../src/app";
import { demoPlayable } from "../src/demo";
import { playerScreen } from "../src/screens/player";

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));

afterEach(() => { vi.restoreAllMocks(); document.body.innerHTML = ""; });

/** The player on a fake server that logs its reports, the first frames shown. */
async function playing(): Promise<{ app: App; log: string[] }> {
  vi.spyOn(HTMLMediaElement.prototype, "play").mockImplementation(() => Promise.resolve());
  vi.spyOn(HTMLMediaElement.prototype, "pause").mockImplementation(() => undefined);
  vi.spyOn(HTMLMediaElement.prototype, "load").mockImplementation(() => undefined);
  const item = demoPlayable("paper-lanterns")!;
  const log: string[] = [];
  const api = {
    kind: item.kind, cfg: { baseUrl: "http://srv" },
    directUrl: () => "http://srv/file", hlsUrl: () => "http://srv/hls", stopTranscode: async (s: string) => { log.push(`stopTranscode ${s}`); },
    playbackExtras: async () => ({ chapters: [], trickplay: null, markers: [] }), nextEpisode: async () => null,
    thumbSource: () => ({ baseUrl: "", tokenParam: "", token: "" }),
    report: async (event: string, _i: unknown, _p: number, _paused: boolean, _s: string, _m: string, keepalive?: boolean) => { log.push(`${event}${keepalive ? " keepalive" : ""}`); },
  } as unknown as MediaServerApi;
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?nodemo");
  (app as unknown as { apis: () => MediaServerApi[] }).apis = () => [api];
  app.reset({ el: document.createElement("div"), action: () => false });
  app.push(playerScreen(app, item, 60_000));
  await wait(10);
  root.querySelector("video")!.dispatchEvent(new Event("playing"));
  return { app, log };
}

describe("Player: the app closing vs going to the background", () => {
  it("the page closing (pagehide, not persisted): a keepalive stop report, nothing after it", async () => {
    const { app, log } = await playing();
    expect(log).toEqual(["start"]);
    app.closing();
    app.closing();
    app.pop(); // the player goes later (if the page lingered): no second stop
    expect(log).toEqual(["start", "stop keepalive"]);
  });

  it("a mere background (visibility hidden): a keepalive progress report, the stop only when the player goes", async () => {
    const { app, log } = await playing();
    app.backgrounded();
    expect(log).toEqual(["start", "progress keepalive"]);
    app.foregrounded();
    app.pop();
    expect(log).toEqual(["start", "progress keepalive", "stop keepalive"]);
  });
});
