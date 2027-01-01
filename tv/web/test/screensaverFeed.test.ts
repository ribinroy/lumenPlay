/** The screensaver's titles from the servers (core ScreensaverFeedTest): batches, start, fallback, Kids, switches. Fakes only. */
import { afterEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import type { Library, Page } from "../src/browse";
import { sourceOf, type HomeSource } from "../src/homeLoad";
import { guardApi, KidsGate } from "../src/kidsGate";
import type { MediaItem, ServerKind } from "../src/model";
import { BATCH, slideOf, type Slide } from "../src/screensaverDeck";
import { ScreensaverFeed, ScreensaverSlides, type Now } from "../src/screensaverFeed";

const title = (kind: ServerKind, id: string): MediaItem =>
  ({ key: `${kind}:s:${id}`, kind, serverId: "s", serverName: "S", id, type: "movie", title: id, year: 2000, providerIds: {}, backdrop: `b:${id}` });
const lib = (kind: ServerKind, id: string, type: Library["type"] = "movies"): Library => ({ kind, serverId: "s", serverName: "S", id, title: id, type });

/** A server whose libraries hold [sizes] titles each, answering random asks; [down] = every call fails. */
function server(kind: ServerKind, sizes: Record<string, number>, down = { yes: false }) {
  const calls: string[] = [];
  const src = {
    kind, serverId: "s",
    libraries: async () => { calls.push("libraries"); if (down.yes) throw new Error("down"); return Object.keys(sizes).map((k) => lib(kind, k)).concat(lib(kind, "music", "other")); },
    randomItems: async (l: Library, size: number, start: number): Promise<Page> => {
      calls.push(`${l.id}:${size}:${start}`);
      if (down.yes) throw new Error("down");
      const all = Array.from({ length: sizes[l.id] }, (_, i) => title(kind, `${l.id}${i}`)).sort(() => Math.random() - 0.5);
      return { items: all.slice(0, size), total: all.length };
    },
  } as unknown as HomeSource;
  return { src, calls, down };
}
const home = [slideOf(title("plex", "home1"))!, slideOf(title("plex", "home2"))!];
const ids = async (s: ScreensaverSlides, n: number): Promise<Array<string | null>> => { const out = []; for (let i = 0; i < n; i++) { out.push((await s.next())?.item.id ?? null); await new Promise((r) => setTimeout(r)); } return out; };
const run = (now: () => Now, own: () => Slide[] = () => home, feed = new ScreensaverFeed()) => ({ feed, slides: new ScreensaverSlides(feed, now, own) });

describe("the screensaver's feed", () => {
  it("starts with a Home title, then only the library; music isn't asked", async () => {
    const a = server("plex", { m: 300 });
    const { slides } = run(() => ({ tag: "x", sources: [a.src] }));
    const got = await ids(slides, 60);
    expect(got[0]).toMatch(/^home/);
    expect(got.slice(1).every((i) => i!.indexOf("m") === 0)).toBe(true);
    expect(new Set(got).size).toBe(60);
    expect(a.calls[0]).toBe("libraries");
    expect(a.calls[1]).toBe(`m:${BATCH}:0`);
    expect(a.calls.filter((c) => c === "libraries").length).toBe(1);
    // light: a small batch at a time, not the library
    expect(a.calls.length).toBeLessThan(8);
    expect(a.calls.some((c) => c.indexOf("music") === 0)).toBe(false);
  });
  it("the next run goes on without Home and without titles that were on", async () => {
    const a = server("plex", { m: 300 });
    const now = () => ({ tag: "x", sources: [a.src] });
    const { feed, slides } = run(now);
    const first = await ids(slides, 30);
    const again = await ids(new ScreensaverSlides(feed, now, () => home), 30);
    expect(again.some((i) => i!.indexOf("home") === 0 || first.indexOf(i) >= 0)).toBe(false);
  });
  it("no server answers: Home's rows; back: the library", async () => {
    vi.spyOn(Date, "now").mockImplementation(() => t);
    let t = 1e9;
    const a = server("plex", { m: 50 }, { yes: true });
    const { slides } = run(() => ({ tag: "x", sources: [a.src] }));
    expect((await ids(slides, 5)).every((i) => i!.indexOf("home") === 0)).toBe(true);
    expect(a.calls).toEqual(["libraries"]); // asked again after a minute only
    a.down.yes = false;
    t += 61_000;
    expect((await ids(slides, 5)).slice(1).every((i) => i!.indexOf("m") === 0)).toBe(true);
  });
  it("nothing anywhere: no slide", async () => { expect(await ids(run(() => ({ tag: "x", sources: [] }), () => []).slides, 2)).toEqual([null, null]); });
  it("another profile or filter: nothing of the old one, a late answer and the slide drawn ahead included", async () => {
    let now: Now;
    let release: (() => void) | null = null;
    const old = server("plex", { old: 200 }), fresh = server("plex", { new: 200 });
    const slow = { ...old.src, randomItems: async (l: Library, n: number, s: number) => { const p = await old.src.randomItems(l, n, s); if (release) await new Promise<void>((r) => { release = r; }); return p; } } as HomeSource;
    now = { tag: "a", sources: [slow] };
    const { slides } = run(() => now, () => []);
    expect((await ids(slides, 3)).every((i) => i!.indexOf("old") === 0)).toBe(true);
    expect((await slides.peek())!.item.id).toMatch(/^old/);
    release = () => undefined;
    await ids(slides, 14); // (an ask is under way, held)
    now = { tag: "b", sources: [fresh.src] };
    const first = slides.next();
    release!();
    expect([(await first)!.item.id].concat(await ids(slides, 20) as string[]).every((i) => i.indexOf("new") === 0)).toBe(true);
  });
  it("a server hidden or offline: its titles go at once, the other's stay", async () => {
    const p = server("plex", { p: 100 }), j = server("jellyfin", { j: 100 });
    let sources = [p.src, j.src];
    const { slides } = run(() => ({ tag: "x", sources }), () => []);
    expect(new Set((await ids(slides, 30)).map((i) => i![0]))).toEqual(new Set(["p", "j"]));
    await slides.peek();
    sources = [j.src];
    expect((await ids(slides, 30)).every((i) => i![0] === "j")).toBe(true);
  });
});

describe("what the servers are asked", () => {
  afterEach(() => vi.unstubAllGlobals());
  const ID = { product: "LumenPlay", version: "1", deviceName: "d", deviceId: "d" };
  const answer = (body: unknown) => {
    const urls: URL[] = [];
    vi.stubGlobal("fetch", vi.fn(async (u: string) => { urls.push(new URL(u)); return new Response(JSON.stringify(body), { status: 200, headers: { "Content-Type": "application/json" } }); }));
    return urls;
  };
  const jf = new JellyfinApi({ kind: "jellyfin", baseUrl: "http://192.168.1.5", token: "t", userId: "u", serverId: "s", serverName: "S", userName: "U" }, ID);
  const px = new PlexApi({ kind: "plex", baseUrl: "http://192.168.1.6", token: "t", machineId: "s", serverName: "S", userName: "U" }, ID);
  const jfItem = (id: string, rating?: string) => ({ Id: id, Name: id, Type: "Movie", ProductionYear: 2000, OfficialRating: rating, BackdropImageTags: ["x"], ImageTags: { Logo: "l" }, ProviderIds: { Imdb: "tt1234567" } });

  it("Jellyfin: shuffled by the server, backdrops only, few fields", async () => {
    const urls = answer({ Items: [jfItem("1")], TotalRecordCount: 812 });
    const p = await sourceOf(jf).randomItems(lib("jellyfin", "L"), 24, 100);
    expect(p).toMatchObject({ total: 812, scanned: 1 });
    expect(p.items[0]).toMatchObject({ id: "1", providerIds: { imdb: "tt1234567" } });
    expect(p.items[0].logo).toBeTruthy();
    const q = urls[0].searchParams;
    expect([q.get("SortBy"), q.get("Limit"), q.get("ParentId"), q.get("IncludeItemTypes"), q.get("ImageTypes"), q.get("StartIndex")]).toEqual(["Random", "24", "L", "Movie", "Backdrop", null]);
    expect(q.get("Fields")).not.toContain("Overview");
  });
  it("Plex: sort=random from a random start, titles of the section's type", async () => {
    const urls = answer({ MediaContainer: { totalSize: 500, size: 1, Metadata: [{ ratingKey: "7", type: "show", title: "T", art: "/a", year: 2001 }] } });
    const p = await sourceOf(px).randomItems(lib("plex", "2", "shows"), 24, 317);
    expect(p).toMatchObject({ total: 500, scanned: 1 });
    const q = urls[0].searchParams;
    expect([urls[0].pathname, q.get("sort"), q.get("type"), q.get("X-Plex-Container-Start"), q.get("X-Plex-Container-Size")]).toEqual(["/library/sections/2/all", "random", "2", "317", "24"]);
  });
  it("Kids: only what the filter allows, more asked at once, the server's counts kept", async () => {
    const urls = answer({ Items: [jfItem("good", "G"), jfItem("bad", "R"), jfItem("none")], TotalRecordCount: 900 });
    const p = await sourceOf(guardApi(jf, new KidsGate({ maxAge: 6, showUnrated: false }))).randomItems(lib("jellyfin", "L"), 24, 0);
    expect(p.items.map((i) => i.id)).toEqual(["good"]);
    expect([p.scanned, p.total, urls[0].searchParams.get("Limit")]).toEqual([3, 900, "200"]);
  });
});
