/**
 * Details' Trailer button: the trailer each server names for a title (Android
 * PlexLibrarySource / JellyfinLibrarySource.trailer) — Plex `primaryExtraKey`, else its first
 * trailer extra (extraType 1); Jellyfin / Emby LocalTrailers — against fetch fakes (never a real
 * server). The trailer plays as type "other": playback.test.ts checks it never reports.
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import type { MediaItem } from "../src/model";
import { App } from "../src/app";
import { demoLibrary } from "../src/demo";
import { detailsScreen } from "../src/screens/details";

const id = { deviceId: "dev-1", product: "LumenPlay", version: "1", deviceName: "TV" };
const plexCfg = { kind: "plex" as const, baseUrl: "http://plex:32400", token: "ptok", machineId: "m1", serverName: "Home Server", userName: "u" };
const jfCfg = { kind: "jellyfin" as const, baseUrl: "http://jf:8096", token: "jtok", userId: "u1", serverId: "s1", serverName: "Media Room", userName: "u" };

const movie = (kind: MediaItem["kind"], itemId: string): MediaItem =>
  ({ key: `${kind}:x:${itemId}`, kind, serverId: "x", serverName: "S", id: itemId, type: "movie", title: "Example Movie", providerIds: {} }) as MediaItem;

const meta = (o: Record<string, unknown>) => ({ MediaContainer: { size: 1, Metadata: [o] } });
const CLIP = { ratingKey: "502", type: "clip", subtype: "trailer", extraType: 1, title: "Trailer", duration: 150000, Media: [{ Part: [{ key: "/library/parts/9/file.mkv" }] }] };

/** fetch → [paths]; answers by path from [routes] (missing = 404). */
function fakeFetch(routes: Record<string, unknown>): string[] {
  const paths: string[] = [];
  vi.stubGlobal("fetch", (u: string, init: RequestInit = {}) => {
    const url = new URL(u);
    paths.push(`${init.method ?? "GET"} ${url.pathname}`);
    const body = routes[url.pathname];
    return Promise.resolve(new Response(JSON.stringify(body ?? {}), { status: body === undefined ? 404 : 200, headers: { "Content-Type": "application/json" } }));
  });
  return paths;
}

afterEach(() => vi.unstubAllGlobals());

describe("Trailer lookup", () => {
  it("Plex: the primaryExtraKey extra, played as type other", async () => {
    const paths = fakeFetch({ "/library/metadata/101": meta({ ratingKey: "101", type: "movie", title: "Example Movie", primaryExtraKey: "/library/metadata/777" }), "/library/metadata/777": meta({ ...CLIP, ratingKey: "777" }) });
    const t = await new PlexApi(plexCfg, id).trailer(movie("plex", "101"));
    expect(t && t.id).toBe("777");
    expect(t && t.type).toBe("other");
    expect(paths).toEqual(["GET /library/metadata/101", "GET /library/metadata/777"]);
  });

  it("Plex: right after item() (Details), the trailer reuses its primaryExtraKey: one metadata GET, not two", async () => {
    const paths = fakeFetch({ "/library/metadata/101": meta({ ratingKey: "101", type: "movie", title: "Example Movie", primaryExtraKey: "/library/metadata/777" }), "/library/metadata/777": meta({ ...CLIP, ratingKey: "777" }) });
    const api = new PlexApi(plexCfg, id);
    const full = await api.item("101");
    const t = await new PlexApi(plexCfg, id).trailer(full!); // Details asks a fresh api per call
    expect(t && t.id).toBe("777");
    expect(paths).toEqual(["GET /library/metadata/101", "GET /library/metadata/777"]);
    // taken once: a second lookup asks the server again
    await api.trailer(full!);
    expect(paths.filter((p) => p === "GET /library/metadata/101")).toHaveLength(2);
  });

  it("Plex: no primaryExtraKey → the first trailer extra (a local -trailer file)", async () => {
    const paths = fakeFetch({
      "/library/metadata/101": meta({ ratingKey: "101", type: "movie", title: "Example Movie" }),
      "/library/metadata/101/extras": { MediaContainer: { size: 2, Metadata: [{ ratingKey: "501", type: "clip", subtype: "behindTheScenes", extraType: 5 }, CLIP] } },
      "/library/metadata/502": meta(CLIP),
    });
    const t = await new PlexApi(plexCfg, id).trailer(movie("plex", "101"));
    expect(t && t.id).toBe("502");
    expect(t && t.type).toBe("other");
    expect(paths.every((p) => p.startsWith("GET "))).toBe(true);
  });

  it("Plex: no extras → none", async () => {
    fakeFetch({ "/library/metadata/101": meta({ ratingKey: "101", type: "movie", title: "Example Movie" }), "/library/metadata/101/extras": { MediaContainer: { size: 0 } } });
    expect(await new PlexApi(plexCfg, id).trailer(movie("plex", "101"))).toBeNull();
  });

  it("Jellyfin / Emby: the first LocalTrailer, played as type other; none → null", async () => {
    fakeFetch({ "/Users/u1/Items/m1/LocalTrailers": [{ Id: "t1", Name: "Trailer", Type: "Trailer", RunTimeTicks: 1_500_000_000 }], "/Users/u1/Items/m2/LocalTrailers": [] });
    const api = new JellyfinApi(jfCfg, id);
    const t = await api.trailer(movie("jellyfin", "m1"));
    expect(t && t.id).toBe("t1");
    expect(t && t.type).toBe("other");
    expect(await api.trailer(movie("jellyfin", "m2"))).toBeNull();
  });

  it("TV builds: a title with only YouTube trailers has no Trailer button (browser build only)", () => {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset({ el: document.createElement("div"), action: () => false });
    const kite = demoLibrary("jellyfin").movies.filter((m) => m.title === "Kite Season")[0];
    app.push(detailsScreen(app, { ...kite, youtubeTrailers: [{ id: "final000001", name: "Final Trailer" }] }));
    expect(root.querySelector('[data-role="play"]')).not.toBeNull();
    expect(root.querySelector('[data-role="trailer"]')).toBeNull();
    app.pop();
  });
});
