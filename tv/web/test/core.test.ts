import { describe, expect, it } from "vitest";
import { authorization, isEmby, parseItem } from "../src/api/jellyfin";
import { parseMetadata, parseResources } from "../src/api/plex";
import { normalizeUrl, qs } from "../src/http";
import { dedupe, mergeContinue, mergeUpNext } from "../src/library";
import { formatClock, progress, subtitleOf, type MediaItem } from "../src/model";
import { actionOf, detectPlatform, KEY } from "../src/platform";
import { seekStepMs } from "../src/policies";
import { Store, type KV } from "../src/store";
import { next, type Node } from "../src/ui/focus";

const jfCfg = { kind: "jellyfin" as const, baseUrl: "http://jf:8096", serverId: "s1", serverName: "Den" };
const plexCfg = { baseUrl: "http://plex:32400", token: "TOK", machineId: "m1", serverName: "Living Room" };

describe("Jellyfin / Emby", () => {
  it("parses an episode with series art, resume point and provider ids", () => {
    const it = parseItem({
      Id: "e1", Type: "Episode", Name: "Arrival", SeriesName: "Signal Fires", SeriesId: "sr1", SeriesPrimaryImageTag: "st",
      ParentIndexNumber: 1, IndexNumber: 5, RunTimeTicks: 48 * 60_000 * 10_000, ImageTags: { Primary: "pt" },
      UserData: { PlaybackPositionTicks: 12 * 60_000 * 10_000, LastPlayedDate: "2026-11-01T10:00:00Z", Played: false },
      ProviderIds: { Imdb: "tt0000001", Tvdb: "9" }, MediaSources: [{ Id: "ms1" }],
    }, jfCfg)!;
    expect(it.key).toBe("jellyfin:s1:e1");
    expect(it.type).toBe("episode");
    expect(it.season).toBe(1);
    expect(it.episode).toBe(5);
    expect(it.durationMs).toBe(48 * 60_000);
    expect(it.positionMs).toBe(12 * 60_000);
    expect(it.lastPlayedAt).toBe(Date.parse("2026-11-01T10:00:00Z"));
    expect(it.poster).toBe("http://jf:8096/Items/sr1/Images/Primary?maxHeight=420&tag=st&quality=90");
    expect(it.providerIds).toEqual({ imdb: "tt0000001", tvdb: "9" });
    expect(it.mediaSourceId).toBe("ms1");
  });

  it("skips types the app doesn't show", () => {
    expect(parseItem({ Id: "x", Type: "Folder" }, jfCfg)).toBeNull();
    expect(parseItem({ Type: "Movie" }, jfCfg)).toBeNull();
  });

  it("tells Emby from Jellyfin", () => {
    expect(isEmby({ id: "", name: "", product: "Emby Server", version: "4.8.0" })).toBe(true);
    expect(isEmby({ id: "", name: "", product: "Jellyfin Server", version: "10.10.0" })).toBe(false);
    expect(isEmby({ id: "", name: "", product: "", version: "10.8.13" })).toBe(false);
  });

  it("builds the MediaBrowser authorization header without letting values break out", () => {
    const h = authorization({ product: "LumenPlay", version: "0.1", deviceName: 'LG "TV", 55', deviceId: "d1" }, "tok");
    expect(h).toBe('MediaBrowser Client="LumenPlay", Device="LG TV  55", DeviceId="d1", Version="0.1", Token="tok"');
  });
});

describe("Plex", () => {
  it("parses an episode with guids, part key and resume point", () => {
    const m = parseMetadata({
      ratingKey: "7", type: "episode", title: "Pilot", grandparentTitle: "Overland", grandparentRatingKey: "5", parentIndex: 2, index: 3,
      duration: 3_000_000, viewOffset: 600_000, lastViewedAt: 1_700_000_000, grandparentThumb: "/library/metadata/5/thumb/1",
      Guid: [{ id: "imdb://tt0000009" }, { id: "tmdb://42" }], Media: [{ Part: [{ key: "/library/parts/9/file.mkv" }] }],
    }, plexCfg)!;
    expect(m.key).toBe("plex:m1:7");
    expect(m.seriesTitle).toBe("Overland");
    expect(m.season).toBe(2);
    expect(m.positionMs).toBe(600_000);
    expect(m.lastPlayedAt).toBe(1_700_000_000_000);
    expect(m.providerIds).toEqual({ imdb: "tt0000009", tmdb: "42" });
    expect(m.partKey).toBe("/library/parts/9/file.mkv");
    expect(m.poster).toContain("/photo/:/transcode?width=280&height=420");
    expect(m.poster).toContain("X-Plex-Token=TOK");
  });

  it("lists owned servers with LAN connections first and relay last", () => {
    const list = parseResources([
      { name: "Box", provides: "server", clientIdentifier: "m1", accessToken: "t", connections: [
        { uri: "https://relay", relay: true }, { uri: "https://remote", local: false }, { uri: "http://192.168.0.5:32400", local: true }] },
      { name: "Phone", provides: "player", clientIdentifier: "p" },
    ]);
    expect(list).toHaveLength(1);
    expect(list[0].uris).toEqual(["http://192.168.0.5:32400", "https://remote", "https://relay"]);
  });
});

function item(over: Partial<MediaItem>): MediaItem {
  return { key: over.key ?? Math.random().toString(), kind: "jellyfin", serverId: "s", serverName: "S", id: "1", type: "movie", title: "T", providerIds: {}, ...over };
}

describe("merged library", () => {
  it("shows the same movie once (provider ids), first occurrence wins", () => {
    const a = item({ key: "plex:1", kind: "plex", providerIds: { imdb: "tt1" } });
    const b = item({ key: "jf:1", providerIds: { imdb: "tt1", tmdb: "5" } });
    const c = item({ key: "jf:2", providerIds: {} });
    expect(dedupe([a, b, c]).map((i) => i.key)).toEqual(["plex:1", "jf:2"]);
  });

  it("never pairs episodes by show + season + episode alone (TitleIdentity: ids only)", () => {
    const ep = (key: string, kind: "plex" | "jellyfin") => item({ key, kind, serverId: kind, type: "episode", seriesTitle: "Overland", season: 1, episode: 2 });
    expect(dedupe([ep("p", "plex"), ep("j", "jellyfin")])).toHaveLength(2);
  });

  it("orders Continue Watching by last played and drops unstarted items", () => {
    const cw = mergeContinue([
      [item({ key: "a", positionMs: 5, lastPlayedAt: 1 })],
      [item({ key: "b", positionMs: 5, lastPlayedAt: 3 }), item({ key: "c", positionMs: 0, lastPlayedAt: 9 })],
    ]);
    expect(cw.map((i) => i.key)).toEqual(["b", "a"]);
  });

  it("leaves episodes to Up Next: Continue Watching holds movies only", () => {
    const cw = mergeContinue([[item({ key: "m", positionMs: 5, lastPlayedAt: 1 }), item({ key: "e", type: "episode", seriesTitle: "S", positionMs: 5, lastPlayedAt: 3 })]]);
    expect(cw.map((i) => i.key)).toEqual(["m"]);
  });

  it("Up Next leads with a show's episode in progress, the same episode elsewhere merged, the show once", () => {
    const ep = (k: string, e: number, more: Partial<MediaItem> = {}) => item({ key: k, type: "episode", seriesTitle: "S", season: 1, episode: e, providerIds: { tvdb: String(100 + e) }, ...more });
    expect(mergeUpNext([[ep("x", 2), ep("y", 3)]], [[ep("z", 2, { positionMs: 5 })]]).map((i) => i.key)).toEqual(["z"]);
  });
});

describe("focus", () => {
  const n = (row: string, index: number, x: number): Node => ({ row, index, x, w: 100 });
  const nodes = [n("top", 0, 1500), n("a", 0, 0), n("a", 1, 120), n("a", 2, 240), n("b", 0, 0), n("b", 1, 220)];

  it("moves within a row and stops at its edges", () => {
    expect(next(nodes, nodes[1], "right")).toEqual(nodes[2]);
    expect(next(nodes, nodes[1], "left")).toBeNull();
  });

  it("goes to the nearest element of the next row, or the one it remembers", () => {
    expect(next(nodes, nodes[3], "down")).toEqual(nodes[5]);
    expect(next(nodes, nodes[3], "down", { b: 0 })).toEqual(nodes[4]);
    expect(next(nodes, nodes[1], "up")).toEqual(nodes[0]);
    expect(next(nodes, nodes[0], "up")).toBeNull();
  });
});

describe("platform", () => {
  it("detects the TV from the user agent", () => {
    expect(detectPlatform("Mozilla/5.0 (Web0S; Linux/SmartTV) Chrome/79", {} as never)).toBe("webos");
    expect(detectPlatform("Mozilla/5.0 (SMART-TV; Linux; Tizen 6.0) Chrome/76", {} as never)).toBe("tizen");
    expect(detectPlatform("Mozilla/5.0 (Macintosh) Chrome/120", {} as never)).toBe("browser");
  });

  it("maps both TVs' Back keys, and leaves typing keys to the text field", () => {
    expect(actionOf(KEY.BACK_WEBOS)).toBe("back");
    expect(actionOf(KEY.BACK_TIZEN)).toBe("back");
    expect(actionOf(KEY.BACKSPACE)).toBe("back");
    expect(actionOf(KEY.BACKSPACE, true)).toBeNull();
    expect(actionOf(KEY.LEFT, true)).toBeNull();
    expect(actionOf(KEY.DOWN, true)).toBe("down");
    expect(actionOf(KEY.PLAY_PAUSE)).toBe("playpause");
  });
});

describe("player + misc", () => {
  it("speeds up the seek step only after a 3 s hold (core SeekRamp; more in spec/cases/seek-ramp.json, test/seekHold.test.ts)", () => {
    expect([0, 600, 2999, 3000, 4250, 5500].map((held) => seekStepMs(10_000, held, 7_200_000))).toEqual([10_000, 10_000, 10_000, 30_000, 60_000, 120_000]);
    expect(seekStepMs(10_000, 60_000, 7_200_000)).toBe(600_000); // capped at 1/12 of a 2 h film
  });

  it("formats times and progress", () => {
    expect(formatClock(3_725_000)).toBe("1:02:05");
    expect(formatClock(65_000)).toBe("1:05");
    expect(progress(item({ durationMs: 100, positionMs: 25 }))).toBe(0.25);
    expect(subtitleOf(item({ type: "episode", season: 1, episode: 5, title: "Blood" }))).toBe("S1 · E5 · Blood");
  });

  it("normalises server addresses", () => {
    expect(normalizeUrl("192.168.0.20:8096")).toBe("http://192.168.0.20:8096");
    expect(normalizeUrl(" https://jf.example.com/ ")).toBe("https://jf.example.com");
    expect(normalizeUrl("")).toBeNull();
    expect(qs({ a: 1, b: undefined, c: "x y" })).toBe("?a=1&c=x%20y");
  });

  it("stores one sign-in per server kind and ignores malformed entries", () => {
    const m = new Map<string, string>();
    const kv: KV = { getItem: (k) => m.get(k) ?? null, setItem: (k, v) => void m.set(k, v), removeItem: (k) => void m.delete(k) };
    const s = new Store(kv);
    s.save({ kind: "jellyfin", baseUrl: "http://a", token: "1", userId: "u", serverId: "s", serverName: "A", userName: "x" });
    s.save({ kind: "jellyfin", baseUrl: "http://b", token: "2", userId: "u", serverId: "s", serverName: "B", userName: "x" });
    expect(s.servers().map((c) => c.baseUrl)).toEqual(["http://b"]);
    m.set("lumenplay.servers.v1", JSON.stringify([{ kind: "plex", baseUrl: "x" }, ...s.servers()]));
    expect(s.servers()).toHaveLength(1);
    expect(s.deviceId()).toBe(s.deviceId());
  });

  it("browser build: the plex.tv account token lives in sessionStorage only (migrated from localStorage)", () => {
    const local = new Map<string, string>();
    const session = new Map<string, string>();
    const kv = (m: Map<string, string>): KV => ({ getItem: (k) => m.get(k) ?? null, setItem: (k, v) => void m.set(k, v), removeItem: (k) => void m.delete(k) });
    const plex = { kind: "plex" as const, baseUrl: "http://p", token: "srv-tok", machineId: "m", serverName: "P", userName: "u" };
    // an older build stored it with the server in localStorage
    local.set("lumenplay.servers.v1", JSON.stringify([{ ...plex, accountToken: "acct-tok" }]));
    const s = new Store(kv(local), kv(session));
    expect((s.server("plex") as { accountToken?: string }).accountToken).toBe("acct-tok");
    expect(local.get("lumenplay.servers.v1")).not.toContain("acct-tok"); // moved out on first read
    expect(session.get("lumenplay.plexAccountToken")).toBe("acct-tok");
    // saving another server keeps it out of localStorage
    s.save({ kind: "jellyfin", baseUrl: "http://j", token: "jt", userId: "u", serverId: "s", serverName: "J", userName: "x" });
    expect(local.get("lumenplay.servers.v1")).not.toContain("acct-tok");
    // a new sign-in replaces it; the session ending leaves the server token (PlexApi's fallback)
    s.save({ ...plex, accountToken: "acct-2" });
    expect(local.get("lumenplay.servers.v1")).not.toContain("acct-2");
    expect((s.server("plex") as { accountToken?: string }).accountToken).toBe("acct-2");
    session.clear();
    expect("accountToken" in (s.server("plex") as object)).toBe(false);
    expect(s.server("plex")?.token).toBe("srv-tok");
    // sign-out drops it
    s.save({ ...plex, accountToken: "acct-3" });
    s.remove("plex");
    expect(session.has("lumenplay.plexAccountToken")).toBe(false);
  });

  it("TV builds: the account token stays with the server in localStorage", () => {
    const local = new Map<string, string>();
    const s = new Store({ getItem: (k) => local.get(k) ?? null, setItem: (k, v) => void local.set(k, v), removeItem: (k) => void local.delete(k) }, null);
    s.save({ kind: "plex", baseUrl: "http://p", token: "t", machineId: "m", serverName: "P", userName: "u", accountToken: "acct" });
    expect(local.get("lumenplay.servers.v1")).toContain("acct");
    expect((s.server("plex") as { accountToken?: string }).accountToken).toBe("acct");
  });
});
