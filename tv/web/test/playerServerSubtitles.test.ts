/**
 * The player's "Search online…" (fetch fakes, never a real server): the playing version's server
 * searches (Jellyfin RemoteSearch, Plex on-demand subtitles), downloads the result itself, and the
 * new external stream is fetched, added and selected; a Jellyfin server without a subtitle plugin
 * finds nothing and the sheet says how to fix it.
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import type { MediaItem } from "../src/model";
import { playerScreen } from "../src/screens/player";

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));
const reply = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { "Content-Type": "application/json" } });
const BASE = "http://192.168.0.20:8096";
const PLEX = "http://192.168.0.21:32400";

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

const plexItem = {
  key: "plex:m1:123", id: "123", kind: "plex", serverId: "m1", serverName: "Home", partKey: "/library/parts/77/file.mkv",
  title: "Movie", type: "movie", providerIds: {}, durationMs: 6_000_000, media: { subtitles: [] },
} as unknown as MediaItem;

function mount(plex = false): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?nodemo");
  if (plex) app.store.save({ kind: "plex", baseUrl: PLEX, token: "ptok", machineId: "m1", serverName: "Home" } as never);
  else app.store.save({ kind: "jellyfin", baseUrl: BASE, token: "tok", userId: "u1", serverId: "s1", serverName: "Thia", userName: "r" });
  app.reset({ el: document.createElement("div"), action: () => false });
  app.push(playerScreen(app, plex ? plexItem : item, 0));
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
      if (url === `${BASE}/Videos/item-9/src-1/Subtitles/3/0/Stream.vtt`) return new Response("WEBVTT\n\n00:00:01.000 --> 00:00:04.000\nHello\n", { status: 200 });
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
    expect(root.querySelector(".os-source")!.textContent).toBe("Jellyfin");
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

  it("Jellyfin finds nothing (no subtitle plugin): the sheet says to install it; Search again asks again", async () => {
    let searches = 0;
    vi.stubGlobal("fetch", async (url: string) => {
      if (url.indexOf("/RemoteSearch/Subtitles/") > 0) { searches++; return reply([]); }
      if (url.indexOf("/Users/u1/Items/item-9") > 0) return reply({ MediaSources: [{ Id: "src-1", MediaStreams: [] }] });
      return reply({}, 404);
    });
    const { app, root } = mount();
    await wait(20);
    openSearchRow(app, root);
    for (let i = 0; i < 3; i++) app.dispatch("down", false);
    app.dispatch("ok", false);
    await wait(30);
    expect(root.querySelector(".os-source")!.textContent).toBe("Jellyfin");
    expect(root.querySelector(".os-msg")!.textContent).toContain("check that the OpenSubtitles plugin is installed and signed in on the server");
    expect(root.querySelector(".os-panel .sheet-row")!.textContent).toBe("Search again");
    const before = searches;
    app.dispatch("ok", false);
    await wait(30);
    expect(searches).toBeGreaterThan(before);
    app.pop();
  });

  it("no permission: the server's refusal is shown, no download is tried", async () => {
    vi.stubGlobal("fetch", async (url: string) => {
      if (url.indexOf("/RemoteSearch/Subtitles/") > 0) return reply({}, 403);
      if (url.indexOf("/Users/u1/Items/item-9") > 0) return reply({ MediaSources: [{ Id: "src-1", MediaStreams: [] }] });
      return reply({}, 404);
    });
    const { app, root } = mount();
    await wait(20);
    openSearchRow(app, root);
    for (let i = 0; i < 3; i++) app.dispatch("down", false);
    app.dispatch("ok", false);
    await wait(30);
    expect(root.querySelector(".os-msg")!.textContent).toBe("Your account on Thia isn't allowed to manage subtitles. An administrator can allow it in the server's user settings.");
    app.pop();
  });

  it("Plex: searches and downloads through Plex (PUT), then selects the new sidecar", async () => {
    let downloaded = false;
    const puts: string[] = [];
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      if (url.indexOf("/library/metadata/123/subtitles?language=en") >= 0) {
        return reply({ MediaContainer: { size: 1, Stream: [{ id: 901, key: "/library/streams/901?provider=os", streamType: 3, codec: "srt", languageCode: "eng", title: "Movie.BluRay", providerTitle: "OpenSubtitles", perfectMatch: true }] } });
      }
      if (init?.method === "PUT" && url.indexOf("/library/metadata/123/subtitles?key=") >= 0) { puts.push(url); downloaded = true; return new Response(null, { status: 200 }); }
      if (url.indexOf("/library/metadata/123?") >= 0 || url.endsWith("/library/metadata/123")) {
        return reply({ MediaContainer: { Metadata: [{ ratingKey: "123", type: "movie", title: "Movie", Media: [{ Part: [{ key: "/library/parts/77/file.mkv",
          Stream: downloaded ? [{ id: 5, streamType: 3, codec: "srt", languageCode: "eng", key: "/library/streams/5" }] : [] }] }] }] } });
      }
      if (url.indexOf("/library/streams/5") >= 0) return new Response("1\n00:00:01,000 --> 00:00:04,000\nHello\n", { status: 200 });
      return reply({}, 404);
    });
    const { app, root } = mount(true);
    await wait(20);
    const row = openSearchRow(app, root);
    expect(row.textContent).toContain("Plex");
    for (let i = 0; i < 3; i++) app.dispatch("down", false);
    app.dispatch("ok", false);
    await wait(30);
    expect(root.querySelector(".os-source")!.textContent).toBe("Plex");
    expect(root.querySelector(".os-row .os-tags")!.textContent).toBe("  OpenSubtitles · Matches this file");
    app.dispatch("ok", false);
    await wait(700);
    expect(puts[0]).toBe(`${PLEX}/library/metadata/123/subtitles?key=%2Flibrary%2Fstreams%2F901%3Fprovider%3Dos`);
    expect(root.querySelector(".p-notice")!.textContent).toBe("Subtitles saved on Home — English");
    expect(root.querySelector(".pchip[data-slot=subs] .pc-label")!.textContent).toBe("English");
    app.pop();
  });

  // ── the search sheet's language control ──────────────────────────────────────────────────

  const focused = (root: HTMLElement) => root.querySelector(".pp-layer.in .focused")!.textContent!;
  const chip = (root: HTMLElement) => root.querySelector(".pp-layer.in .os-chip-label")!.textContent;
  /** A Jellyfin whose searches answer when told to; [asked] = the languages asked for, in order. */
  function jellyfin(answer: (lang: string) => Promise<Response> | Response) {
    const asked: string[] = [];
    const state = { downloaded: "" };
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      const m = /\/RemoteSearch\/Subtitles\/([^?]+)/.exec(url);
      if (m && init?.method === "POST") { state.downloaded = "ger"; return new Response(null, { status: 204 }); }
      if (m) { asked.push(m[1]); return answer(m[1]); }
      if (url.indexOf("/Users/u1/Items/item-9") > 0) {
        return reply({ MediaSources: [{ Id: "src-1", MediaStreams: state.downloaded ? [{ Type: "Subtitle", Index: 3, Codec: "srt", Language: state.downloaded, IsExternal: true }] : [] }] });
      }
      if (url.indexOf("/Subtitles/3/0/Stream.vtt") > 0) return new Response("WEBVTT\n\n00:00:01.000 --> 00:00:04.000\nHallo\n", { status: 200 });
      return reply({}, 404);
    });
    return asked;
  }
  const hit = (lang: string) => reply([{ ThreeLetterISOLanguageName: lang, Id: `os-${lang}`, ProviderName: "Open Subtitles", Name: `Movie.${lang}` }]);
  /** The search, opened from the sheet. */
  async function search(app: App, root: HTMLElement): Promise<void> {
    await wait(20);
    openSearchRow(app, root);
    for (let i = 0; i < 3; i++) app.dispatch("down", false);
    app.dispatch("ok", false);
  }
  /** From the language control: the list, down to [name], OK. */
  function pick(app: App, root: HTMLElement, name: string): void {
    app.dispatch("ok", false);
    for (let i = 0; i < 40 && focused(root) !== name; i++) app.dispatch("down", false);
    expect(focused(root)).toBe(name);
    app.dispatch("ok", false);
  }

  it("another language: searched at once, downloaded, selected and remembered; Settings stay as they are", async () => {
    const asked = jellyfin(hit);
    const { app, root } = mount();
    const before = JSON.stringify(app.store.settings());
    await search(app, root);
    await wait(30);
    expect(chip(root)).toBe("English");
    expect(focused(root)).toContain("Movie.eng");
    app.dispatch("up", false);
    expect(focused(root)).toBe("English");
    app.dispatch("ok", false);
    expect(root.querySelectorAll(".pp-layer.in .ol-list .sheet-row")).toHaveLength(33);
    expect(focused(root)).toContain("Preferred languages"); // the row in effect
    app.dispatch("back", false); // Back: the search, its results still there
    expect(root.querySelectorAll(".pp-layer.in .os-row")).toHaveLength(1);
    expect(focused(root)).toBe("English");
    pick(app, root, "German");
    expect(chip(root)).toBe("German");
    await wait(30);
    expect(asked).toEqual(["eng", "ger"]);
    expect(focused(root)).toContain("Movie.ger");
    app.dispatch("ok", false);
    await wait(700);
    expect(root.querySelector(".p-notice")!.textContent).toBe("Subtitles saved on Thia — German");
    expect(root.querySelector(".pchip[data-slot=subs] .pc-label")!.textContent).toBe("German");
    expect(JSON.stringify(app.store.settings())).toBe(before);
    expect(Object.keys(localStorage).map((k) => localStorage.getItem(k)).join()).toMatch(/jellyfin:s1:item-9.*ger/);
    app.pop();
  });

  it("the choice stays while the title plays (first row: back to Settings' languages); a new player starts from Settings", async () => {
    const asked = jellyfin(() => reply([]));
    const a = mount();
    await search(a.app, a.root);
    await wait(30);
    expect(focused(a.root)).toBe("Search again");
    a.app.dispatch("up", false);
    pick(a.app, a.root, "French");
    await wait(30);
    expect(a.root.querySelector(".pp-layer.in .os-msg")!.textContent).toContain("Nothing found on Thia in French.");
    a.app.dispatch("ok", false); // Search again: still French
    await wait(30);
    a.app.dispatch("back", false); // the track sheet, on "Search online…"
    a.app.dispatch("ok", false);
    await wait(30);
    expect(asked).toEqual(["eng", "fre", "fre", "fre"]);
    a.app.dispatch("up", false);
    a.app.dispatch("ok", false);
    for (let i = 0; i < 40; i++) a.app.dispatch("up", false);
    expect(focused(a.root)).toBe("Preferred languages  English");
    a.app.dispatch("ok", false);
    await wait(30);
    expect(asked[4]).toBe("eng");
    a.app.pop();
    const b = mount();
    await search(b.app, b.root);
    expect(chip(b.root)).toBe("English");
    b.app.pop();
  });

  it("while loading: the control is reachable, a new pick replaces the search, the old one's late answer is dropped", async () => {
    let late: (r: Response) => void = () => undefined;
    jellyfin((lang) => (lang === "eng" ? new Promise<Response>((r) => { late = r; }) : hit(lang)));
    const { app, root } = mount();
    await search(app, root);
    expect(root.querySelector(".pp-layer.in .os-loading")).not.toBeNull();
    expect(focused(root)).toBe("English");
    pick(app, root, "Spanish");
    await wait(30);
    expect(focused(root)).toContain("Movie.spa");
    late(hit("eng"));
    await wait(30);
    expect(chip(root)).toBe("Spanish");
    expect(root.querySelector(".pp-layer.in .os-row")!.textContent).toContain("Movie.spa");
    app.pop();
  });

  it("results that arrive under the open language list wait there; no permission keeps the control", async () => {
    let answer: (r: Response) => void = () => undefined;
    jellyfin(() => new Promise<Response>((r) => { answer = r; }));
    const { app, root } = mount();
    await search(app, root);
    app.dispatch("ok", false); // the list, while searching
    answer(reply({}, 403));
    await wait(30);
    expect(root.querySelector(".pp-layer.in .ol-list")).not.toBeNull();
    app.dispatch("back", false);
    expect(root.querySelector(".pp-layer.in .os-msg")!.textContent).toContain("isn't allowed to manage subtitles");
    expect(focused(root)).toBe("English");
    // mouse: the control, then a language
    app.click(root.querySelector(".pp-layer.in .os-chip"));
    app.click(root.querySelectorAll(".pp-layer.in .ol-list .sheet-row")[2]);
    expect(chip(root)).toBe("Arabic");
    app.pop();
  });
});
