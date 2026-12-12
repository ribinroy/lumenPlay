import { afterEach, describe, expect, it } from "vitest";
import { App } from "../src/app";
import { demoSources } from "../src/demoHome";
import { HttpError } from "../src/http";
import { loadHome, onlineRows, trackFailures, type HomeSource } from "../src/homeLoad";
import type { MediaItem } from "../src/model";
import { invalidateServerMarks, serverMarks } from "../src/serverMarks";
import {
  failed, isOffline, offlineKinds, onlineItem, onlineItems, onOfflineChange, reachable, resetOffline, retain, unreachable,
} from "../src/serverOffline";

const opts = { nextUp: {}, watchedAnywhere: false };
const KEYS = ["continue_watching", "recently_added", "movies"];
const failing = (s: HomeSource, e: () => Error): HomeSource => {
  const fail = () => Promise.reject(e());
  return { ...s, libraries: fail, watching: fail, recentlyAdded: fail, libraryItems: fail, genres: fail, genreItems: fail, collections: fail, favourites: fail } as HomeSource;
};
const kindsIn = (rows: { items: MediaItem[] }[]) => {
  const out: string[] = [];
  for (const r of rows) for (const it of r.items) for (const v of it.versions ?? [it]) if (out.indexOf(v.kind) < 0) out.push(v.kind);
  return out.sort();
};
const movie = (kind: "plex" | "jellyfin", id: string): MediaItem =>
  ({ key: `${kind}:${id}`, id, kind, serverId: kind, type: "movie", title: "Dune", providerIds: {} } as unknown as MediaItem);

afterEach(() => { resetOffline(); try { localStorage.clear(); } catch { /* none */ } });

describe("server offline (Android core ServerHealth)", () => {
  it("only a network error or a timeout means offline; an HTTP answer means up", () => {
    expect(unreachable(new TypeError("Failed to fetch"))).toBe(true);
    expect(unreachable(new HttpError(0, "timeout"))).toBe(true);
    expect(unreachable(new HttpError(401, "HTTP 401"))).toBe(false);
    expect(unreachable(new HttpError(500, "HTTP 500"))).toBe(false);
    expect(unreachable(new SyntaxError("bad json"))).toBe(false);
  });

  it("offline until the next success; signed out = no longer tracked", () => {
    const heard: boolean[] = [];
    const off = onOfflineChange((_, back) => heard.push(back));
    failed("plex", new HttpError(401, "no"));
    expect(isOffline("plex")).toBe(false);
    failed("plex", new TypeError("Failed to fetch"));
    expect(offlineKinds()).toEqual(["plex"]);
    reachable("plex");
    expect(isOffline("plex")).toBe(false);
    failed("jellyfin", new HttpError(0, "timeout"));
    retain(["plex"]);
    expect(offlineKinds()).toEqual([]);
    off();
    expect(heard).toEqual([false, true, false, false]);
  });

  it("Home: a server down → its titles leave the rows; back → they return", async () => {
    const [plex, jf] = demoSources();
    const down = trackFailures([failing(plex, () => new TypeError("Failed to fetch")), jf]);
    const rows = await loadHome(down.sources, KEYS, opts);
    expect(isOffline("plex")).toBe(true);
    expect(kindsIn(onlineRows(rows))).toEqual(["jellyfin"]);

    // the rows Home already shows (loaded while Plex was up) lose Plex's titles too
    const before = await loadHome([plex, jf], KEYS, opts);
    expect(kindsIn(before)).toEqual(["jellyfin", "plex"]);
    expect(kindsIn(onlineRows(before))).toEqual(["jellyfin"]);

    // Plex answers again
    const up = trackFailures([plex, jf]);
    const again = await loadHome(up.sources, KEYS, opts);
    expect(isOffline("plex")).toBe(false);
    expect(onlineRows(again)).toBe(again); // nothing offline: the same rows
    expect(kindsIn(again)).toEqual(["jellyfin", "plex"]);
  });

  it("Home: an HTTP error (401) doesn't make a server offline", async () => {
    const [plex, jf] = demoSources();
    const t = trackFailures([failing(plex, () => new HttpError(401, "HTTP 401")), jf]);
    await loadHome(t.sources, KEYS, opts);
    expect(isOffline("plex")).toBe(false);
  });

  it("a merged title keeps its online copy; a title only on the offline server goes", () => {
    const both = { ...movie("plex", "p1"), versions: [movie("plex", "p1"), movie("jellyfin", "j1")], alsoOn: ["jellyfin"] } as MediaItem;
    const plexOnly = movie("plex", "p2");
    const jfOnly = movie("jellyfin", "j3");
    const list = [both, plexOnly, jfOnly];
    expect(onlineItems(list, [])).toBe(list);
    const shown = onlineItems(list, ["plex"]);
    expect(shown.map((t) => t.id)).toEqual(["j1", "j3"]);
    expect(shown[0].versions).toBeUndefined(); // one copy left: no version picker
    expect(onlineItem(plexOnly, ["plex"])).toBeNull();
    expect(onlineItem(both, ["jellyfin"])).toEqual({ ...movie("plex", "p1"), versions: undefined, alsoOn: undefined });
  });

  it("the App leaves an offline server out of its sources and the server-mark count", () => {
    const app = new App(document.createElement("div"), "");
    app.store.save({ kind: "plex", baseUrl: "http://192.0.2.1:32400", token: "t", machineId: "m", serverName: "P", userName: "u" });
    app.store.save({ kind: "jellyfin", baseUrl: "http://192.0.2.2:8096", token: "t", userId: "u", serverId: "s", serverName: "J", userName: "u" });
    invalidateServerMarks();
    expect(serverMarks()).toBe(true);
    failed("plex", new TypeError("Failed to fetch"));
    expect(app.apis().map((a) => a.kind)).toEqual(["jellyfin"]);
    expect(app.allApis().map((a) => a.kind).sort()).toEqual(["jellyfin", "plex"]);
    expect(app.connectedKinds()).toEqual(["jellyfin"]);
    expect(serverMarks()).toBe(false); // one online server: no per-title marks
    reachable("plex");
    expect(serverMarks()).toBe(true);
    expect(app.store.servers().length).toBe(2); // Settings → Servers still lists both
    app.unwatchOffline();
  });
});
