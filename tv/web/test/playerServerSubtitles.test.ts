/**
 * The player's "Search online…" on a Jellyfin title (fetch fakes, never a real server): the
 * server's search runs first, its result is downloaded BY THE SERVER, the new external stream is
 * fetched, added and selected; a server without a provider falls back to OpenSubtitles.
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import type { MediaItem } from "../src/model";
import { playerScreen } from "../src/screens/player";

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));
const reply = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { "Content-Type": "application/json" } });
const BASE = "http://192.168.0.20:8096";

// jsdom has no media pipeline: playing resolves, loading does nothing
beforeEach(() => {
  vi.spyOn(HTMLMediaElement.prototype, "play").mockImplementation(() => Promise.resolve());
  vi.spyOn(HTMLMediaElement.prototype, "load").mockImplementation(() => undefined);
  vi.spyOn(HTMLMediaElement.prototype, "pause").mockImplementation(() => undefined);
});
afterEach(() => { vi.unstubAllGlobals(); vi.restoreAllMocks(); localStorage.clear(); });

const item = {
  key: "jellyfin:s1:item-9", id: "item-9", kind: "jellyfin", serverId: "s1", serverName: "Thia", mediaSourceId: "src-1",
  title: "Movie", type: "movie", providerIds: {}, durationMs: 6_000_000,
} as unknown as MediaItem;

function mount(): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?nodemo");
  app.store.save({ kind: "jellyfin", baseUrl: BASE, token: "tok", userId: "u1", serverId: "s1", serverName: "Thia", userName: "r" });
  app.reset({ el: document.createElement("div"), action: () => false });
  app.push(playerScreen(app, item, 0));
  return { app, root };
}

/** OSD → Subtitles chip → the sheet's last row ("Search online…"). */
function openSearchRow(app: App, root: HTMLElement): HTMLElement {
  app.dispatch("ok", false);
  for (let i = 0; i < 3; i++) app.dispatch("right", false); // Play → ⏩ → Audio → Subtitles
  app.dispatch("ok", false);
  const rows = root.querySelectorAll(".track-panel .tp-col:last-child .sheet-row");
  return rows[rows.length - 1] as HTMLElement;
}

describe("player: subtitles through the server", () => {
  it("searches and downloads through Jellyfin, then selects the new stream", async () => {
    let downloaded = false;
    const posts: string[] = [];
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      if (url.indexOf("/RemoteSearch/Subtitles/eng") > 0) return reply([{ ThreeLetterISOLanguageName: "eng", Id: "os-1", ProviderName: "Open Subtitles", Name: "Movie.BluRay", DownloadCount: 5 }]);
      if (url.indexOf("/RemoteSearch/Subtitles/os-1") > 0 && init?.method === "POST") { posts.push(url); downloaded = true; return new Response(null, { status: 204 }); }
      if (url.indexOf(`/Users/u1/Items/item-9?Fields=MediaSources`) > 0) {
        return reply({ MediaSources: [{ Id: "src-1", MediaStreams: downloaded ? [{ Type: "Subtitle", Index: 3, Codec: "srt", Language: "eng", IsExternal: true }] : [] }] });
      }
      if (url === `${BASE}/Videos/item-9/src-1/Subtitles/3/0/Stream.vtt?api_key=tok`) return new Response("WEBVTT\n\n00:00:01.000 --> 00:00:04.000\nHello\n", { status: 200 });
      return reply({}, 404);
    });
    const { app, root } = mount();
    await wait(20);
    const row = openSearchRow(app, root);
    expect(row.textContent).toContain("Search online…");
    expect(row.textContent).toContain("Jellyfin"); // asks the server first, no API key needed
    for (let i = 0; i < 3; i++) app.dispatch("down", false);
    app.dispatch("ok", false);
    await wait(30);
    expect(root.querySelector(".os-langs")!.textContent).toContain("· Jellyfin");
    expect(root.querySelectorAll(".os-row")).toHaveLength(1);
    expect(root.querySelector(".os-row .os-tags")!.textContent).toContain("Open Subtitles");
    app.dispatch("ok", false);
    await wait(700); // the first poll finds the stream at once; then its file
    expect(posts[0]).toBe(`${BASE}/Items/item-9/RemoteSearch/Subtitles/os-1?MediaSourceId=src-1`);
    expect(root.querySelector(".p-notice")!.textContent).toBe("Subtitles saved on Thia — English");
    // the new stream is a server row ("srv:3"), selected and drawn by the app (one loader: Stream.vtt)
    expect(root.querySelector(".pchip[data-slot=subs] .pc-label")!.textContent).toBe("English");
    app.pop();
  });

  it("a server without a subtitle provider: OpenSubtitles (here: no key → Settings)", async () => {
    vi.stubGlobal("fetch", async (url: string) => {
      if (url.indexOf("/RemoteSearch/Subtitles/") > 0) return reply([]);
      if (url.indexOf("/Users/u1/Items/item-9") > 0) return reply({ MediaSources: [{ Id: "src-1", MediaStreams: [] }] });
      return reply({}, 404);
    });
    const { app, root } = mount();
    await wait(20);
    openSearchRow(app, root);
    for (let i = 0; i < 3; i++) app.dispatch("down", false);
    app.dispatch("ok", false);
    await wait(30);
    expect(root.querySelector(".os-langs")!.textContent).toContain("· OpenSubtitles");
    expect(root.querySelector(".os-panel .sheet-row")!.textContent).toBe("Back");
    app.pop();
  });
});
