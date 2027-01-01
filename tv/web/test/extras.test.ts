/**
 * Details' "Extras" (Android :core library/Extras.kt): each server's calls and fields against fetch
 * fakes (never a real server), and the row in demo mode. The merge: spec/cases/extras.json.
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import { App } from "../src/app";
import { demoLibrary } from "../src/demo";
import { extraLine, loadExtras, type ExtrasSource } from "../src/extras";
import type { MediaItem } from "../src/model";
import { detailsScreen } from "../src/screens/details";
import { focusableAt } from "../src/ui/pointer";

const id = { deviceId: "dev-1", product: "LumenPlay", version: "1", deviceName: "TV" };
const plexCfg = { kind: "plex" as const, baseUrl: "http://plex:32400", token: "ptok", machineId: "m1", serverName: "Home Server", userName: "u" };
const jfCfg = { kind: "jellyfin" as const, baseUrl: "http://jf:8096", token: "jtok", userId: "u1", serverId: "s1", serverName: "Media Room", userName: "u" };
const copy = (kind: "plex" | "jellyfin", serverId: string, itemId: string): MediaItem =>
  ({ key: `${kind}:${serverId}:${itemId}`, kind, serverId, serverName: "S", id: itemId, type: "movie", title: "Example Movie", backdrop: `art:${itemId}`, providerIds: {} });
const versions = [copy("plex", "m1", "101"), copy("jellyfin", "s1", "j1")];

const file = (key: string) => [{ Part: [{ key }] }];
const ROUTES: Record<string, unknown> = {
  "/library/metadata/101/extras": { MediaContainer: { size: 4, Metadata: [
    { ratingKey: "500", type: "clip", subtype: "trailer", extraType: 1, title: "Trailer", duration: 120000, Media: file("/p/0") },
    { ratingKey: "501", type: "clip", subtype: "behindTheScenes", title: "Making Of", duration: 600000, viewOffset: 9000, viewCount: 1, thumb: "/t/501", Media: file("/p/1") },
    { ratingKey: "502", type: "clip", subtype: "deletedScene", title: "The Pier", duration: 90000, Media: file("/p/2") },
    { ratingKey: "503", type: "clip", subtype: "interview", title: "No file" },
  ] } },
  "/Users/u1/Items/j1/SpecialFeatures": [
    { Id: "f1", Name: "Making of", Type: "Video", ExtraType: "BehindTheScenes", RunTimeTicks: 6_010_000_000 },
    { Id: "f2", Name: "The Director", Type: "Video", ExtraType: "Interview", RunTimeTicks: 2_000_000_000, UserData: { Played: true, PlaybackPositionTicks: 50_000_000 } },
    { Id: "f3", Name: "Sample", Type: "Video", ExtraType: "Sample", RunTimeTicks: 300_000_000 },
  ],
  "/Users/u1/Items/j1/LocalTrailers": [{ Id: "t1", Name: "Teaser", Type: "Trailer", RunTimeTicks: 600_000_000 }],
};
function fakeFetch(without: string[] = []): string[] {
  const calls: string[] = [];
  vi.stubGlobal("fetch", (u: string, init: RequestInit = {}) => {
    const path = new URL(u).pathname;
    calls.push(`${init.method ?? "GET"} ${path}`);
    const body = without.indexOf(path) >= 0 ? undefined : ROUTES[path];
    return Promise.resolve(new Response(JSON.stringify(body ?? {}), { status: body === undefined ? 404 : 200, headers: { "Content-Type": "application/json" } }));
  });
  return calls;
}
const apis = (): ExtrasSource[] => [new PlexApi(plexCfg, id), new JellyfinApi(jfCfg, id)];
afterEach(() => vi.unstubAllGlobals());

describe("Extras: the servers", () => {
  it("asks every server that has the title (GETs) and merges; each plays like a trailer, from the start", async () => {
    const calls = fakeFetch();
    const out = await loadExtras(versions, apis());
    expect(out.map((e) => [e.item.title, e.kind])).toEqual([["Making Of", "behind"], ["The Pier", "deleted"], ["The Director", "interview"], ["Trailer", "trailer"], ["Teaser", "trailer"]]);
    expect(out.every((e) => e.item.type === "other" && e.item.positionMs === undefined && !e.item.played)).toBe(true);
    expect(out[0].item.partKey).toBe("/p/1");
    expect(extraLine(out[0])).toBe("Behind the scenes · 10:00");
    expect(out[0].item.thumb).toContain("/photo/");
    expect(out[1].item.thumb).toBe("art:101"); // no picture of its own: the title's
    expect(calls.sort()).toEqual(Object.keys(ROUTES).map((p) => `GET ${p}`).sort());
  });

  it("a failing server or list leaves the rest; a slow one is dropped; an episode asks nobody", async () => {
    fakeFetch(["/library/metadata/101/extras", "/Users/u1/Items/j1/LocalTrailers"]);
    expect((await loadExtras(versions, apis())).map((e) => e.item.title)).toEqual(["Making of", "The Director"]);
    fakeFetch(Object.keys(ROUTES));
    expect(await loadExtras(versions, apis())).toEqual([]);
    expect(await loadExtras(versions, [{ kind: "plex", extras: () => new Promise(() => undefined) }], 20)).toEqual([]);
    const calls = fakeFetch();
    expect(await loadExtras([{ ...versions[0], type: "episode" }], apis())).toEqual([]);
    expect(calls).toEqual([]);
  });
});

describe("Extras: the row (demo)", () => {
  const open = async (title: string): Promise<{ app: App; root: HTMLElement }> => {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset({ el: document.createElement("div"), action: () => false });
    const copies = (["plex", "jellyfin"] as const).map((k) => demoLibrary(k).movies.filter((m) => m.title === title)[0]).filter(Boolean);
    app.push(detailsScreen(app, { ...copies[0], versions: copies }));
    await new Promise((r) => setTimeout(r, 30));
    return { app, root };
  };

  it("merged over both servers, by kind; OK plays one, Back returns to its card", async () => {
    const { app, root } = await open("The Glass Orchard");
    const cards = Array.from(root.querySelectorAll(".det-extras .pcard")) as HTMLElement[];
    expect(cards.map((c) => c.querySelector(".pc-text b")?.textContent)).toEqual(["Building the Greenhouse", "Glass and Light", "The Letters We Cut", "A Conversation in the Orchard", "Official Trailer", "Teaser"]);
    expect(cards[0].querySelector(".pc-text span")?.textContent).toBe("Behind the scenes · 12:24");
    const hit = focusableAt(cards[2]);
    hit?.focus.set(hit.el, true);
    app.dispatch("ok", false);
    expect(root.querySelector(".player")).not.toBeNull();
    for (let i = 0; i < 3 && root.querySelector(".player"); i++) app.dispatch("back", false);
    expect(root.querySelector(".player")).toBeNull();
    expect(root.querySelector(".det-extras .pcard.focused .pc-text b")?.textContent).toBe("The Letters We Cut");
  });

  it("no row when there are none", async () => {
    const { root } = await open("Northbound");
    expect(root.querySelector(".det-similar")).not.toBeNull();
    expect(root.querySelector(".det-extras")).toBeNull();
  });
});
