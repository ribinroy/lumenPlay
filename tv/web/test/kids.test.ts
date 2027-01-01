/** The Kids profile: the shared cases (spec/cases/kids.json, also core KidsSpecTest), the gate, the state, and every way a title opens. Fakes only. */
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App, type Screen } from "../src/app";
import { JellyfinApi } from "../src/api/jellyfin";
import { PlexApi } from "../src/api/plex";
import { LibraryPager, type Page } from "../src/browse";
import { castState, castTitle, clearCastError } from "../src/cast";
import { demoEpisodes, demoFavorites, demoLibrary, demoPlayable, demoRemoteTrailers, demoRows, demoShowEpisodes, demoSimilar } from "../src/demo";
import { demoSearchSources } from "../src/demoBrowse";
import { demoSources } from "../src/demoHome";
import { canMatchTitle, matchServices } from "../src/identify";
import { ageLabel, DEFAULT_KIDS_AGE, decodeTries, filterAllows, KIDS_AGES, KIDS_COPY, minAge, remainingMs, waitAfter, waitText } from "../src/kids";
import { guardApi, guardedMethods, isKidsBlocked, KidsGate } from "../src/kidsGate";
import { hashPin, pbkdf2Js, validPin, verifyPin } from "../src/kidsPin";
import {
  changeKidsPin, checkKidsPin, kidsActive, kidsConfig, kidsGate, kidsLocked, kidsTag, kidsWaitMs, KIDS_KEY, KIDS_TRIES_KEY, lockKidsSettings, memoryKids,
  openKidsSettings, removeKids, setKidsActive, setKidsFilter, setUpKids, useKids, type KidsKV,
} from "../src/kidsState";
import { canDeleteTitle, deleteServices } from "../src/mediaDelete";
import type { MediaItem } from "../src/model";
import { demoTitle } from "../src/demo";
import { collectionScreen } from "../src/screens/collection";
import { detailsScreen } from "../src/screens/details";
import { homeScreen } from "../src/screens/home";
import { installKids, kidsPinScreen, switchKids } from "../src/screens/kids";
import { whoIsWatchingScreen } from "../src/screens/whoIsWatching";
import { welcomeScreen } from "../src/screens/onboarding";
import { playerScreen } from "../src/screens/player";
import { settingsScreen } from "../src/screens/settings";
import { openTab } from "../src/screens/tabs";
import { youtubeTrailerScreen } from "../src/screens/youtubeTrailer";
import { togetherOf } from "../src/watchTogether/appHub";
import { ThemeMusic, type ThemeDeps } from "../src/themeMusic";
import type { Library } from "../src/browse";

/* eslint-disable @typescript-eslint/no-explicit-any */
const spec = JSON.parse(readFileSync(join(process.cwd(), "..", "..", "spec", "cases", "kids.json"), "utf8")) as any;
const it0 = (id: string, rating?: string, o: Partial<MediaItem> = {}): MediaItem =>
  ({ key: `plex:s:${id}`, kind: "plex", serverId: "s", serverName: "S", id, type: "movie", title: id, rating, providerIds: {}, ...o });
const PLEX = { kind: "plex" as const, baseUrl: "http://plex.test", token: "t", machineId: "s", serverName: "S", userName: "U" };
const JF = { kind: "jellyfin" as const, baseUrl: "http://jf.test", token: "t", userId: "u", serverId: "s", serverName: "S", userName: "U" };
const ID = { product: "LumenPlay", version: "1", deviceName: "d", deviceId: "d" };
const flush = async () => { for (let i = 0; i < 30; i++) await Promise.resolve(); await new Promise((r) => setTimeout(r, 0)); };

describe("spec/cases/kids.json", () => {
  it("rating strings → minimum age, never guessed low", () => {
    for (const r of spec.ratings) for (const s of r.of) expect([s, minAge(s)]).toEqual([s, r.age]);
  });
  it("the filter", () => {
    for (const f of spec.filter) {
      for (const s of f.shows) expect([f, s, filterAllows({ maxAge: f.maxAge, showUnrated: f.unrated }, s)]).toEqual([f, s, true]);
      for (const s of f.hides) expect([f, s, filterAllows({ maxAge: f.maxAge, showUnrated: f.unrated }, s)]).toEqual([f, s, false]);
    }
    expect(KIDS_AGES).toEqual(spec.ages);
    expect(DEFAULT_KIDS_AGE).toBe(spec.defaultAge);
    for (const a of Object.keys(spec.ageLabels)) expect(ageLabel(Number(a))).toBe(spec.ageLabels[a]);
  });
  it("waits after wrong PINs", () => {
    for (const n of Object.keys(spec.waits)) expect([n, waitAfter(Number(n))]).toEqual([n, spec.waits[n]]);
    for (const c of spec.remaining) expect([c.name, remainingMs(c.tries, c.now)]).toEqual([c.name, c.ms]);
    for (const ms of Object.keys(spec.waitText)) expect(waitText(Number(ms))).toBe(spec.waitText[ms]);
    expect(waitAfter(decodeTries("{broken").fails)).toBeGreaterThan(0);
  });
  it("the PIN record, with Web Crypto and without", async () => {
    for (const p of spec.pins.valid) expect(validPin(p)).toBe(true);
    for (const p of spec.pins.invalid) expect(validPin(p)).toBe(false);
    const h = spec.hash;
    const salt = Uint8Array.from(h.salt.match(/../g).map((x: string) => parseInt(x, 16)));
    expect(await hashPin(h.pin, salt, h.iterations)).toBe(h.record);
    expect(await verifyPin(h.pin, h.record)).toBe(true);
    expect(await verifyPin("2581", h.record)).toBe(false);
    for (const r of spec.badRecords) expect([r, await verifyPin(h.pin, r)]).toEqual([r, false]);
    const js = await pbkdf2Js(Uint8Array.from("2580", (c) => c.charCodeAt(0)), salt, h.iterations);
    expect(Array.from(js, (x) => (x < 16 ? "0" : "") + x.toString(16)).join("")).toBe(h.record.split("$")[3]);
  });
  it("plain http (no crypto.subtle): the same record form, fewer rounds", async () => {
    vi.stubGlobal("crypto", { getRandomValues: (a: Uint8Array) => a.fill(7) });
    try {
      const r = await hashPin("1234");
      expect(r).toMatch(/^pbkdf2-sha256\$20000\$/);
      expect(await verifyPin("1234", r)).toBe(true);
      expect(await verifyPin("4321", r)).toBe(false);
    } finally { vi.unstubAllGlobals(); }
  });
  it("the words", () => { for (const k of Object.keys(spec.copy)) if (typeof (KIDS_COPY as any)[k] === "string") expect((KIDS_COPY as any)[k]).toBe(spec.copy[k]); });
});

/** A fake server behind PlexApi / JellyfinApi: the methods answer from [data]. */
function fake<A extends PlexApi | JellyfinApi>(api: A, data: Record<string, (...a: any[]) => any>): A {
  for (const k of Object.keys(data)) (api as any)[k] = vi.fn(async (...a: any[]) => data[k](...a));
  return api;
}

describe("the wrapped API", () => {
  const good = it0("good", "G"), bad = it0("bad", "R"), none = it0("none");
  const ep = (id: string, rating: string | undefined, show: string) => it0(id, rating, { type: "episode", seriesId: show });
  const show = (id: string, rating?: string) => it0(id, rating, { type: "show" });
  const gate = () => new KidsGate({ maxAge: 6, showUnrated: false });
  const ids = (l: MediaItem[]) => l.map((x) => x.id);

  it("has a rule for every method of both APIs", () => {
    const known = guardedMethods();
    const internal = ["constructor", "browsePage", "officialRatings", "findUhdShows", "get", "items", "listPage", "headers", "extrasOf"];
    for (const c of [PlexApi, JellyfinApi]) {
      for (const m of Object.getOwnPropertyNames(c.prototype)) if (internal.indexOf(m) < 0) expect(known, `${c.name}.${m}`).toContain(m);
    }
  });
  it("a method without a rule answers with a failure", async () => {
    const a = guardApi(fake(new PlexApi(PLEX, ID), { brandNew: () => [bad] }), gate()) as any;
    await expect(a.brandNew()).rejects.toMatchObject({ kidsBlocked: true });
    expect(a instanceof PlexApi).toBe(true);
  });
  it("missing episodes (no rating to go by) aren't listed", async () => {
    const a = guardApi(fake(new JellyfinApi(JF, ID), { missingEpisodes: () => [{ title: "Not for kids" }], knownSeasons: () => [{ id: "s9" }] }), gate()) as any;
    expect(await a.missingEpisodes("s1")).toEqual([]);
    expect(await a.knownSeasons("show")).toEqual([]);
  });
  it("every list of titles is filtered", async () => {
    const all = [good, bad, none];
    const names = ["onDeck", "children", "episodes", "shelfEpisodes", "similar", "personTitles", "byGuids", "favorites", "collectionItems"];
    const a = guardApi(fake(new PlexApi(PLEX, ID), Object.fromEntries(names.map((n) => [n, () => all]))), gate()) as any;
    for (const n of names) expect([n, ids(await a[n](good, 10))]).toEqual([n, ["good"]]);
    const jn = ["resume", "nextUp", "children", "boxSetItems", "favourites", "byAnyProviderIds", "movies"];
    const j = guardApi(fake(new JellyfinApi(JF, ID), Object.fromEntries(jn.map((n) => [n, () => all]))), gate()) as any;
    for (const n of jn) if (j[n]) expect([n, ids(await j[n](10))]).toEqual([n, ["good"]]);
  });
  it("search, watchlist, recently added", async () => {
    const a = guardApi(fake(new PlexApi(PLEX, ID), {
      search: () => ({ items: [bad, good, none], people: [] }),
      watchlist: () => [{ item: bad }, { item: good }],
      // a show card folded from a new episode carries the episode's rating
      recentlyAdded: () => [good, bad, show("adult", "TV-Y"), show("kid", "TV-MA")],
      item: (id: string) => (id === "adult" ? show("adult", "TV-MA") : show("kid", "TV-Y")),
    }), gate());
    expect(ids((await a.search("x")).items)).toEqual(["good"]);
    expect((await a.watchlist()).map((e) => e.item.id)).toEqual(["good"]);
    expect(ids(await a.recentlyAdded(10))).toEqual(["good", "kid"]);
  });
  it("episodes without a rating take their show's; an unknown show = unrated", async () => {
    const a = guardApi(fake(new PlexApi(PLEX, ID), {
      onDeck: () => [ep("e1", undefined, "kid"), ep("e2", undefined, "adult"), ep("e3", undefined, "gone"), ep("e4", "R", "kid"), ep("e5", undefined, "kid")],
      item: (id: string) => { if (id === "gone") throw new Error("404"); return show(id, id === "kid" ? "TV-Y" : "TV-MA"); },
    }), gate());
    const got = await a.onDeck(10);
    expect(ids(got)).toEqual(["e1", "e5"]);
    expect(got[0].rating).toBe("TV-Y");
  });
  it("a title by id, its trailer, the first and the next episode", async () => {
    const a = guardApi(fake(new PlexApi(PLEX, ID), {
      item: (id: string) => (id === "good" ? good : bad),
      trailer: () => it0("trail", undefined, { type: "other" }),
      episodes: () => [ep("e1", "R", "x"), ep("e2", "G", "x")],
      nextEpisode: () => ep("e3", "R", "x"),
    }), gate());
    expect((await a.item("good"))!.id).toBe("good");
    await expect(a.item("bad")).rejects.toSatisfy(isKidsBlocked);
    expect(await a.trailer(bad)).toBeNull();
    expect((await a.trailer(good))!.id).toBe("trail");
    // extras, as the trailer: the title decides, and only its own may play
    const g = gate();
    const x = (id: string) => it0(id, undefined, { type: "other" });
    const e = guardApi(fake(new PlexApi(PLEX, ID), { extras: (i: MediaItem) => [{ item: x(`extra-${i.id}`), kind: "interview" }] }), g);
    expect(await e.extras(bad)).toEqual([]);
    expect((await e.extras(good)).map((i) => i.item.id)).toEqual(["extra-good"]);
    expect([g.allows(x("extra-good")), g.allows(x("extra-bad"))]).toEqual([true, false]);
    expect((await a.firstEpisode(show("x", "G")))!.id).toBe("e2");
    expect(await a.nextEpisode(ep("e2", "G", "x"))).toBeNull();
    expect(() => a.hlsUrl(bad, "s")).toThrow(KIDS_COPY.BLOCKED);
    expect(() => a.directUrl(bad)).toThrow(KIDS_COPY.BLOCKED);
  });
  it("collections: only with something allowed inside", async () => {
    const col = (id: string) => it0(id, undefined, { type: "collection" });
    const g = gate();
    const a = guardApi(fake(new PlexApi(PLEX, ID), { collections: () => [col("a"), col("b")], collectionItems: (id: string) => (id === "a" ? [bad] : [bad, good]) }), g);
    expect(ids(await a.collections("1"))).toEqual(["b"]);
    expect(ids(await a.collectionItems("b"))).toEqual(["good"]);
    expect(g.allows(col("a"))).toBe(false);
    expect(g.allows(col("never-checked"))).toBe(false);
  });
  it("Home rows fill up from later pages", async () => {
    const pageOf = (start: number, size: number): Page => {
      const items: MediaItem[] = [];
      for (let i = start; i < Math.min(500, start + size); i++) items.push(it0(`m${i}`, i % 50 === 49 ? "G" : "R"));
      return { items, total: 500, scanned: items.length };
    };
    const p = guardApi(fake(new PlexApi(PLEX, ID), { libraryItems: (_s: string, start: number, size: number) => pageOf(start, size) }), gate());
    expect(ids((await p.libraryItems("1", 0, 5, undefined)).items)).toEqual(["m49", "m99", "m149", "m199", "m249"]);
    const j = guardApi(fake(new JellyfinApi(JF, ID), { browse: (_l: Library, _s: string, _g: null, start: number, size: number) => pageOf(start, size) }), gate());
    expect(ids(await j.libraryRow({} as Library, "PremiereDate,SortName", 3))).toEqual(["m49", "m99", "m149"]);
    expect((j as any).browse).toBeTypeOf("function");
  });
  it("a grid goes on past pages with nothing to show, and ends", async () => {
    const total = 300;
    const fetch = vi.fn(async (_s: string, _o: string, _g: null, start: number, size: number): Promise<Page> => {
      const items: MediaItem[] = [];
      for (let i = start; i < Math.min(total, start + size); i++) items.push(it0(`m${i}`, i === 250 ? "G" : "R"));
      return { items, total, scanned: items.length };
    });
    const a = guardApi(fake(new PlexApi(PLEX, ID), { browse: fetch as any }), gate());
    const pager = new LibraryPager([{ id: "x", fetch: (s, n) => a.browse("1", "added", null, s, n) }], () => 0);
    expect(ids(await pager.loadMore(54))).toEqual(["m250"]);
    expect(pager.exhausted).toBe(true);
    expect(fetch).toHaveBeenCalledTimes(5);
  });
  it("a merged title keeps only its allowed copies", () => {
    const g = gate(), jf = { ...good, key: "jellyfin:j:1", kind: "jellyfin" as const };
    expect(g.title({ ...bad, versions: [bad, jf] })).toMatchObject({ key: jf.key, versions: undefined });
    expect(g.title({ ...bad, versions: [bad, none] })).toBeNull();
    expect(g.title(good)).toBe(good);
  });
});

describe("the state", () => {
  let kv: KidsKV;
  let t = 0;
  beforeEach(() => { kv = memoryKids(); t = 1_000_000; useKids(kv, () => t); });
  afterEach(() => useKids(null));
  const restart = () => useKids(kv, () => t);

  it("stays on after a restart, and stores no PIN", async () => {
    await setUpKids({ maxAge: 12, showUnrated: false }, "4711");
    expect(kidsGate()).toBeNull();
    setKidsActive(true);
    restart();
    expect(kidsActive()).toBe(true);
    expect(kidsGate()!.filter.maxAge).toBe(12);
    expect(kidsTag()).toBe("|kids:12:0");
    expect(kv.getItem(KIDS_KEY)).not.toContain("4711");
  });
  it("wrong PINs: five free tries, then a wait that survives a restart; the right PIN starts over", async () => {
    await setUpKids({ maxAge: 6, showUnrated: false }, "4711");
    for (let i = 0; i < 4; i++) expect(await checkKidsPin("0000")).toEqual({ result: "wrong", waitMs: 0 });
    expect(await checkKidsPin("0000")).toEqual({ result: "wrong", waitMs: 30_000 });
    restart();
    expect((await checkKidsPin("4711")).result).toBe("wait");
    t += 30_000;
    expect((await checkKidsPin("0000")).waitMs).toBe(60_000);
    t += 60_000;
    expect((await checkKidsPin("4711")).result).toBe("ok");
    expect(kidsWaitMs()).toBe(0);
    expect(decodeTries(kv.getItem(KIDS_TRIES_KEY)).fails).toBe(0);
  });
  it("a setup that can't be read is on, strict and opens for no PIN", async () => {
    kv.setItem(KIDS_KEY, "{nope");
    restart();
    expect(kidsActive()).toBe(true);
    expect(kidsGate()!.filter).toEqual({ maxAge: 0, showUnrated: false });
    expect((await checkKidsPin("0000")).result).toBe("wrong");
    setKidsActive(false);
    expect(kidsActive()).toBe(true);
    removeKids();
    expect(kidsActive()).toBe(false);
  });
  it("the filter and the PIN change", async () => {
    await setUpKids({ maxAge: 6, showUnrated: false }, "4711");
    setKidsActive(true);
    const g = kidsGate();
    openKidsSettings();
    setKidsFilter({ maxAge: 9, showUnrated: true });
    expect(kidsGate()).not.toBe(g);
    await changeKidsPin("1111");
    expect((await checkKidsPin("4711")).result).toBe("wrong");
    expect((await checkKidsPin("1111")).result).toBe("ok");
    expect(lockKidsSettings()).toBe(true);
    expect(kidsLocked()).toBe(true);
  });
});

describe("every way in (demo: Kids up to 12)", () => {
  let app: App;
  const bad = () => it0("x", "R");
  const text = (s: Screen | undefined) => (s ? s.el.textContent ?? "" : "");
  const allowedOnly = (l: MediaItem[]) => { for (const i of l) expect([i.title, (minAge(i.rating) ?? 99) <= 12]).toEqual([i.title, true]); };
  /** A demo title Kids hides, as the grown-ups' profile finds it. */
  function hidden(type: "movie" | "show"): MediaItem {
    setKidsActive(false);
    const l = demoLibrary("plex");
    const t = (type === "movie" ? l.movies : l.shows).filter((x) => (minAge(x.rating) ?? 99) > 12 && (type === "movie" || demoEpisodes(x).length > 0))[0];
    setKidsActive(true);
    expect(t).toBeTruthy();
    return t;
  }
  async function pin(p: string): Promise<void> {
    for (const c of p.split("")) window.dispatchEvent(new KeyboardEvent("keydown", { keyCode: 48 + Number(c), cancelable: true } as KeyboardEventInit));
    await vi.waitFor(() => { expect(document.querySelector(".kpin-pad.shut")).toBeNull(); });
    await flush();
  }
  beforeEach(async () => {
    document.body.innerHTML = '<div id="app"></div>';
    useKids(memoryKids());
    await setUpKids({ maxAge: 12, showUnrated: false }, "4711");
    lockKidsSettings();
    setKidsActive(true);
    app = new App(document.getElementById("app") as HTMLElement, "?demo");
    installKids(app);
    app.reset(homeScreen(app));
  });
  afterEach(() => { app.reset({ el: document.createElement("div"), action: () => true }); useKids(null); });

  it("App.apis() wraps every server", () => {
    const real = new App(document.createElement("div"), "");
    real.store.save(PLEX);
    try {
      expect(real.apis().length).toBe(1);
      expect(() => real.apis()[0].hlsUrl(bad(), "s")).toThrow(KIDS_COPY.BLOCKED);
    } finally { real.store.remove("plex"); }
  });
  it("Home rows, screensaver, grids, search, person, similar, favorites, collections, the shelf", async () => {
    const rows = demoRows();
    expect(rows.some((r) => r.items.length > 0)).toBe(true);
    for (const r of rows) allowedOnly(r.items);
    for (const k of ["plex", "jellyfin"] as const) {
      const lib = demoLibrary(k);
      allowedOnly(lib.movies.concat(lib.shows, ...Object.keys(lib.episodes).map((s) => lib.episodes[s])));
      allowedOnly(demoFavorites(k));
    }
    for (const s of demoSearchSources()) { allowedOnly((await s.search("the", 50)).items); allowedOnly(await s.personTitles({ kind: "plex", serverId: "demo-plex", id: "Mara Ellison", name: "Mara Ellison" })); }
    for (const s of demoSources()) {
      const w = await s.watching({});
      allowedOnly(w.cw.concat(w.next, await s.recentlyAdded(), await s.favourites()));
      for (const l of (await s.libraries()).filter((x) => x.type !== "other")) { const r = (await s.randomItems(l, 24, 0)).items; expect(r.length).toBeGreaterThan(0); allowedOnly(r); } // the screensaver
      allowedOnly((await s.watchlist()).map((e) => e.item));
      for (const c of await s.collections([])) { const items = await s.collectionItems(c); expect(items.length).toBeGreaterThan(0); allowedOnly(items); }
    }
    const lib = demoLibrary("plex");
    allowedOnly(demoSimilar(lib.movies[0], 20));
    const blocked = hidden("show");
    expect(demoEpisodes(blocked)).toEqual([]);
    expect(demoShowEpisodes({ ...blocked, type: "episode", seriesId: blocked.id })).toEqual([]);
    expect(demoPlayable("glass-orchard")).toBeUndefined();
    expect(demoRemoteTrailers({ ...bad(), backdrop: "demo:backdrop/kite-season" })).toEqual([]);
  });
  it("Details, collection, player, YouTube trailers: the last guard", () => {
    for (const s of [detailsScreen(app, bad()), collectionScreen(app, { ...bad(), type: "collection" }), playerScreen(app, bad()), youtubeTrailerScreen(app, it0("g", "G"), [])]) {
      expect(text(s)).toContain(KIDS_COPY.BLOCKED);
      s.destroy?.();
    }
    const ok = demoLibrary("jellyfin").movies[0];
    const d = detailsScreen(app, ok);
    expect(text(d)).not.toContain(KIDS_COPY.BLOCKED);
    d.destroy?.();
  });
  it("Watch together: no banner, button, chip, list or link in Kids; in a group, Kids leaves it", async () => {
    window.history.replaceState(null, "", "?demo&together=1");
    try {
      const own = new App(document.getElementById("app") as HTMLElement, "?demo");
      const hub = togetherOf(own);
      const movie = demoLibrary("jellyfin").movies.filter((m) => (minAge(m.rating) ?? 99) <= 12)[0];
      const see = async (): Promise<Record<string, boolean>> => {
        await hub.refresh();
        own.reset(homeScreen(own));
        await flush();
        await hub.refresh();
        await vi.waitFor(() => { expect(document.querySelector(".home")).toBeTruthy(); });
        const out: Record<string, boolean> = { banner: !!document.querySelector(".signout-banner.wt.on"), list: hub.groups.length > 0 };
        const d = detailsScreen(own, movie);
        await flush();
        out.details = !!d.el.querySelector('[data-role="together"]');
        d.destroy?.();
        own.push(playerScreen(own, movie, 0, 1, { together: true })); // what Details' button and any link open
        await flush();
        out.chip = (own.top!.el.querySelector('[data-slot="together"]') as HTMLElement).style.display !== "none";
        out.group = hub.active;
        return out;
      };
      expect(await see()).toEqual({ banner: false, list: false, details: false, chip: false, group: false });
      setKidsActive(false);
      expect(await see()).toEqual({ banner: true, list: true, details: true, chip: true, group: true });
      setKidsActive(true);
      expect(hub.active).toBe(false);
      expect((own.top!.el.querySelector('[data-slot="together"]') as HTMLElement).style.display).toBe("none");
      setKidsActive(false);
      await flush();
      expect(hub.active).toBe(false);
      own.reset({ el: document.createElement("div"), action: () => true });
    } finally { window.history.replaceState(null, "", "/"); }
  });
  it("Watch together: a real server isn't asked and no WebSocket is opened in Kids", async () => {
    const sockets: string[] = [], asked: string[] = [];
    vi.stubGlobal("WebSocket", class { constructor(u: string) { sockets.push(u); } close(): void { /* fake */ } });
    vi.stubGlobal("fetch", async (u: string) => { asked.push(String(u)); return new Response(/Users\/Me$/.test(String(u)) ? '{"Policy":{"SyncPlayAccess":"CreateAndJoinGroups"}}' : "[]", { status: 200 }); });
    const real = new App(document.createElement("div"), "");
    const LAN = { ...JF, baseUrl: "http://192.168.0.20" };
    real.store.save(LAN);
    try {
      const hub = togetherOf(real);
      const movie = it0("m", "G", { kind: "jellyfin", key: "jellyfin:s:m" });
      hub.watch(true);
      await hub.refresh();
      await hub.create(movie, () => 0);
      await hub.join({ cfg: LAN, info: { id: "g", name: "n", state: "Playing", people: [], updatedAt: 0 } });
      await flush();
      expect([asked, sockets]).toEqual([[], []]);
      setKidsActive(false); // (and it all works without Kids)
      await hub.refresh();
      void hub.create(movie, () => 0);
      await flush();
      expect(asked.some((u) => /SyncPlay\/List/.test(u))).toBe(true);
      expect(sockets.length).toBe(1);
      hub.watch(false);
      hub.leave();
    } finally { real.store.remove("jellyfin"); vi.unstubAllGlobals(); }
  });
  it("a link by id", () => {
    const m = hidden("movie");
    expect(demoTitle("plex", m.id)).toBeNull();
    setKidsActive(false);
    expect(demoTitle("plex", m.id)!.title).toBe(m.title);
  });
  it("casting and theme music", async () => {
    await castTitle(bad(), 0, undefined, false);
    expect(castState().error).toBe(KIDS_COPY.BLOCKED);
    clearCastError();
    const resolve = vi.fn(async () => null);
    new ThemeMusic({ resolve } as unknown as ThemeDeps).want(bad(), 0);
    await flush();
    expect(resolve).not.toHaveBeenCalled();
  });
  it("Identify and Delete are gone", () => {
    const t = demoLibrary("plex").movies[0];
    expect(matchServices(app)).toEqual([]);
    expect(deleteServices(app)).toEqual([]);
    expect(canMatchTitle(app, t)).toBe(false);
    expect(canDeleteTitle(t)).toBe(false);
  });
  it("Settings asks for the PIN each time, and closes when the app goes to the background", async () => {
    openTab(app, "settings");
    expect(text(app.top)).toContain(KIDS_COPY.ENTER);
    await pin("0000");
    expect(text(app.top)).toContain(KIDS_COPY.WRONG);
    await pin("4711");
    expect(app.top!.el.classList.contains("settings-screen")).toBe(true);
    app.backgrounded();
    expect(app.depth).toBe(1);
    app.foregrounded();
    openTab(app, "settings");
    expect(text(app.top)).toContain(KIDS_COPY.ENTER);
    app.dispatch("back", false);
    expect(app.depth).toBe(1);
  });
  it("the sign-in is behind the PIN, also over a Settings page still waiting for it", async () => {
    app.push(settingsScreen(app, "servers"));
    app.push(welcomeScreen(app, true));
    expect(text(app.top)).toContain(KIDS_COPY.ENTER);
    await pin("4711");
    expect(app.top!.el.classList.contains("onb")).toBe(true);
    app.pop();
    await flush();
    expect(app.top!.el.classList.contains("settings-screen")).toBe(true);
    app.pop();
    expect(kidsLocked()).toBe(true);
  });
  it("leaving Kids needs the PIN; going back in doesn't", async () => {
    openTab(app, "profiles");
    app.dispatch("left", false);
    app.dispatch("ok", false);
    expect(text(app.top)).toContain(KIDS_COPY.ENTER);
    expect(kidsActive()).toBe(true);
    await pin("4711");
    expect(kidsActive()).toBe(false);
    expect(app.depth).toBe(1);
    const who = whoIsWatchingScreen(app);
    app.push(who);
    app.dispatch("right", false);
    app.dispatch("ok", false);
    expect(kidsActive()).toBe(true);
  });
  it("forgotten PIN: Kids goes with the sign-ins", async () => {
    app.push(kidsPinScreen(app, { choose: false, onPin: () => undefined }));
    const click = (label: string) => app.click(Array.from(app.top!.el.querySelectorAll(".kpin-key")).filter((k) => k.textContent === label)[0]);
    click(KIDS_COPY.FORGOT);
    expect(text(app.top)).toContain(KIDS_COPY.FORGOT_TEXT);
    click("Cancel");
    expect(kidsActive()).toBe(true);
    click(KIDS_COPY.FORGOT);
    click(KIDS_COPY.FORGOT_ACTION);
    expect(kidsConfig()).toBeNull();
    expect(app.top!.el.classList.contains("onb")).toBe(true);
  });
  it("set up in Settings: the PIN twice; the digits never show", async () => {
    removeKids();
    app.push(settingsScreen(app, "kids"));
    const row = (id: string) => app.top!.el.querySelector(`[data-row="${id}"]`) as HTMLElement;
    expect(row("kids:pin")).toBeNull();
    app.click(row("kids:on"));
    expect(text(app.top)).toContain(KIDS_COPY.CHOOSE);
    const before = text(app.top);
    await pin("12");
    expect(text(app.top)).toBe(before);
    expect(app.top!.el.querySelectorAll(".kpin-dots .on").length).toBe(2);
    await pin("34");
    expect(text(app.top)).toContain(KIDS_COPY.AGAIN);
    await pin("1235");
    expect(text(app.top)).toContain(KIDS_COPY.MISMATCH);
    await pin("1234");
    await pin("1234");
    await vi.waitFor(() => { expect(kidsConfig()).not.toBeNull(); expect(app.top!.el.classList.contains("settings-screen")).toBe(true); });
    expect(kidsConfig()!.filter).toEqual({ maxAge: 6, showUnrated: false });
    expect(row("kids:pin")).not.toBeNull();
    app.pop();
    // set up: changing it later asks for the PIN, on or off
    app.push(settingsScreen(app, "kids"));
    app.click(row("kids:unrated"));
    expect(text(app.top)).toContain(KIDS_COPY.ENTER);
    expect(kidsConfig()!.filter.showUnrated).toBe(false);
  });
  it("switching clears the last Home and starts at the root", () => {
    localStorage.setItem("lp.homeCache", "x");
    app.push(detailsScreen(app, demoLibrary("jellyfin").movies[0]));
    switchKids(app, false);
    expect(localStorage.getItem("lp.homeCache")).toBeNull();
    expect(app.depth).toBe(1);
  });
});
