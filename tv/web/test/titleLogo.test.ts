/**
 * Title logos: the parsers' logo URLs (Jellyfin own / series logo, Plex clearLogo as a PNG), the
 * Resume listing asking for Logo images (fetch fake), and the name → logo swap (only once the
 * image has loaded and decoded, never for a title that left). The pure rules are replayed from
 * spec/cases/title-logo.json (sharedSpec.test.ts).
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi, parseItem } from "../src/api/jellyfin";
import { parseMetadata } from "../src/api/plex";
import type { MediaItem } from "../src/model";
import { LOGO_WAIT_MS, prefetchLogos, PREFETCH_AHEAD, titleOrLogo } from "../src/ui/titleLogo";
import { isDarkLogo, luma, meanLuma } from "../src/titleLogo";
import { h } from "../src/ui/dom";

const jf = { kind: "jellyfin" as const, baseUrl: "http://jf:8096", serverId: "s1", serverName: "Den" };
const plex = { baseUrl: "http://plex:32400", token: "ptok", machineId: "m1", serverName: "Home Server" };
const item = (o: Partial<MediaItem>): MediaItem => ({ key: "k", kind: "plex", serverId: "m1", serverName: "S", id: "1", type: "movie", title: "T", providerIds: {}, ...o });

afterEach(() => { vi.unstubAllGlobals(); document.body.innerHTML = ""; });

describe("parsers", () => {
  it("Jellyfin: a movie's own logo, an episode's series logo, none", () => {
    const m = parseItem({ Id: "m1", Type: "Movie", Name: "Film", ImageTags: { Primary: "p", Logo: "lm" } }, jf)!;
    const u = new URL(m.logo!);
    expect(u.pathname).toBe("/Items/m1/Images/Logo");
    expect(u.searchParams.get("tag")).toBe("lm");
    const e = parseItem({ Id: "e1", Type: "Episode", Name: "Ep", SeriesId: "s9", ParentLogoItemId: "s9", ParentLogoImageTag: "ls" }, jf)!;
    expect(new URL(e.logo!).pathname).toBe("/Items/s9/Images/Logo");
    expect(parseItem({ Id: "m2", Type: "Movie", Name: "Plain" }, jf)!.logo).toBeUndefined();
  });

  it("Plex: the Image clearLogo through the transcoder as a PNG; none without it", () => {
    const m = parseMetadata({ ratingKey: "10", type: "movie", title: "Film", Image: [{ type: "clearLogo", url: "/library/metadata/10/clearLogo/17" }] }, plex)!;
    const u = new URL(m.logo!);
    expect(u.pathname).toBe("/photo/:/transcode");
    expect(u.searchParams.get("format")).toBe("png");
    expect(u.searchParams.get("url")).toBe("/library/metadata/10/clearLogo/17");
    expect(parseMetadata({ ratingKey: "11", type: "movie", title: "Plain" }, plex)!.logo).toBeUndefined();
  });

  it("Jellyfin Resume asks for Logo images too (EnableImageTypes)", async () => {
    const urls: string[] = [];
    vi.stubGlobal("fetch", (url: string) => { urls.push(url); return Promise.resolve(new Response(JSON.stringify({ Items: [] }), { status: 200 })); });
    const api = new JellyfinApi({ ...jf, token: "t", userId: "u1", userName: "u" } as never, { product: "LumenPlay", version: "0", deviceName: "t", deviceId: "d" });
    await api.resume(5);
    expect(new URL(urls[0]).searchParams.get("EnableImageTypes")!.split(",")).toContain("Logo");
  });
});

/** Images the component created (jsdom never loads them: each test decides when one "loads"). */
let created: HTMLImageElement[] = [];
/** Loads [img] (natural size 400×100); its decode() resolves when the returned function is called. */
function load(img: HTMLImageElement): () => void {
  let done!: () => void;
  const decoded = new Promise<void>((r) => { done = r; });
  Object.defineProperty(img, "naturalWidth", { value: 400 });
  img.decode = () => decoded;
  (img.onload as () => void)();
  return done;
}

describe("dark-logo check (core TitleLogo.isDark)", () => {
  it("averages the visible pixels' luminance; dark below .3", () => {
    expect(luma(255, 255, 255)).toBeCloseTo(1);
    expect(isDarkLogo(meanLuma([30, 40, 60, 255, 0, 0, 0, 0]))).toBe(true); // navy (+ a transparent pixel)
    expect(isDarkLogo(meanLuma([230, 200, 120, 255]))).toBe(false);         // gold
    expect(isDarkLogo(meanLuma([0, 0, 0, 0]))).toBe(false);                  // nothing visible
  });
});

describe("titleOrLogo", () => {
  const tick = () => new Promise((r) => setTimeout(r, 0));
  function setup(versions: MediaItem[], parent: Element = document.body) {
    created = [];
    vi.stubGlobal("Image", function () { const i = document.createElement("img"); created.push(i); return i; });
    const text = h("div", { class: "hero-title", text: "The Film" });
    const wrap = titleOrLogo(versions, "The Film", text);
    parent.appendChild(wrap);
    return { wrap, text };
  }

  it("no logo: just the name", () => {
    const { wrap } = setup([item({})]);
    expect(wrap.querySelector("img")).toBeNull();
    expect(created.length).toBe(0);
  });

  it("shows the name until the logo has loaded AND decoded, then fades to it (name kept, alt set)", async () => {
    const { wrap, text } = setup([item({ logo: "http://plex:32400/logo-a.png" })]);
    expect(wrap.querySelector("img")).toBeNull();
    const decode = load(created[0]);
    await tick();
    expect(wrap.querySelector("img")).toBeNull(); // loaded but not decoded yet
    decode();
    await tick();
    const img = wrap.querySelector("img")!;
    expect(img.alt).toBe("The Film");
    expect(wrap.className).toContain("tl-on");
    expect(text.textContent).toBe("The Film");
    expect(text.getAttribute("aria-hidden")).toBe("true");
  });

  it("a title with a logo shows no name while the logo loads; the ready logo shows at once (no fade)", async () => {
    const { wrap } = setup([item({ logo: "http://plex:32400/logo-e.png" })]);
    expect(wrap.className).toContain("tl-wait");
    load(created[0])(); await tick();
    expect(wrap.className).toContain("tl-now");
    expect(wrap.className).not.toContain("tl-wait");
  });

  it("the name stays hidden for a slow logo (still waiting after 1 s)", async () => {
    vi.useFakeTimers();
    try {
      const { wrap } = setup([item({ logo: "http://plex:32400/logo-s.png" })]);
      vi.advanceTimersByTime(1000);
      expect(wrap.className).toContain("tl-wait");
    } finally { vi.useRealTimers(); }
  });

  it("a logo that fails shows the name at once", async () => {
    const { wrap } = setup([item({ logo: "http://plex:32400/logo-x.png" })]);
    created[0].onerror!(new Event("error")); await tick(); // CORS retry
    created[created.length - 1].onerror!(new Event("error")); await tick();
    expect(wrap.className).not.toContain("tl-wait");
    expect(wrap.querySelector("img")).toBeNull();
  });

  it("past the wait the name shows; a late logo then swaps in animated", async () => {
    vi.useFakeTimers();
    const { wrap } = setup([item({ logo: "http://plex:32400/logo-f.png" })]);
    vi.advanceTimersByTime(LOGO_WAIT_MS + 30);
    vi.useRealTimers();
    expect(wrap.className).not.toContain("tl-wait");
    load(created[0])(); await tick();
    expect(wrap.querySelector("img")).not.toBeNull();
    expect(wrap.className).toContain("tl-on");
    expect(wrap.className).not.toContain("tl-now");
  });

  it("takes another copy's logo when the primary has none", async () => {
    setup([item({}), item({ key: "j", kind: "jellyfin", logo: "http://jf:8096/Items/x/Images/Logo?tag=t" })]);
    expect(created[0].src).toBe("http://jf:8096/Items/x/Images/Logo?tag=t");
  });

  it("a stale load (the title left, or is leaving) never swaps", async () => {
    const a = setup([item({ logo: "http://plex:32400/logo-b.png" })]);
    a.wrap.parentNode!.removeChild(a.wrap);
    load(created[0])(); await tick();
    expect(a.wrap.querySelector("img")).toBeNull();
    const out = h("div", { class: "details-content out" });
    document.body.appendChild(out);
    const b = setup([item({ logo: "http://plex:32400/logo-c.png" })], out);
    load(created[0])(); await tick();
    expect(b.wrap.querySelector("img")).toBeNull();
  });

  it("a logo decoded before shows at once, without the fade", async () => {
    const first = setup([item({ logo: "http://plex:32400/logo-d.png" })]);
    load(created[0])(); await tick();
    expect(first.wrap.querySelector("img")).not.toBeNull();
    const again = setup([item({ logo: "http://plex:32400/logo-d.png" })]);
    expect(again.wrap.querySelector("img")).not.toBeNull();
    expect(again.wrap.className).toContain("tl-now");
    expect(created.length).toBe(0);
  });

  it("Home preloads the next cards' logos in the direction of travel, each only once", async () => {
    const row = [0, 1, 2, 3, 4, 5].map((n) => item({ key: `k${n}`, logo: `http://plex:32400/pre-${n}.png` }));
    created.length = 0;
    vi.stubGlobal("Image", function () { const i = document.createElement("img"); created.push(i); return i; });
    prefetchLogos(row, 1, 1);
    expect(created.map((c) => c.src)).toEqual(["http://plex:32400/pre-2.png", "http://plex:32400/pre-3.png", "http://plex:32400/pre-4.png"]);
    expect(PREFETCH_AHEAD).toBe(3);
    prefetchLogos(row, 2, 1); // 3 and 4 already loading: only 5 is new
    expect(created.map((c) => c.src).slice(3)).toEqual(["http://plex:32400/pre-5.png"]);
    created.length = 0;
    prefetchLogos(row, 1, -1); // moving left: card 0
    expect(created.map((c) => c.src)).toEqual(["http://plex:32400/pre-0.png"]);
    created.length = 0;
    const grid = [...Array(12).keys()].map((n) => item({ key: `g${n}`, logo: `http://plex:32400/grid-${n}.png` }));
    prefetchLogos(grid, 1, 3); // a 3-column grid, moving down: the cards below in that column
    expect(created.map((c) => c.src)).toEqual(["http://plex:32400/grid-4.png", "http://plex:32400/grid-7.png", "http://plex:32400/grid-10.png"]);
  });
});

