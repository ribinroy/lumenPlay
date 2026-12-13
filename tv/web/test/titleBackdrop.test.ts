// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { MediaItem } from "../src/model";
import { backdropOf, DEBOUNCE_MS, SHIFT, sizedArt, slideOf, STALE_MS, TitleBackdrop } from "../src/ui/titleBackdrop";

const item = (o: Partial<MediaItem>): MediaItem => ({ key: "k", kind: "plex", serverId: "s", serverName: "S", id: "1", type: "movie", title: "T", providerIds: {}, ...o });

describe("backdrop art", () => {
  it("takes the item's backdrop, else another version's, never the poster", () => {
    expect(backdropOf(item({ backdrop: "a", poster: "p" }))).toBe("a");
    expect(backdropOf(item({ poster: "p", versions: [item({ poster: "p" }), item({ backdrop: "b" })] }))).toBe("b");
    expect(backdropOf(item({ poster: "p" }))).toBeUndefined();
    expect(backdropOf(null)).toBeUndefined();
  });
  it("asks Plex's photo transcoder for the box size (the inner url untouched)", () => {
    const u = "http://pms:32400/photo/:/transcode?width=1920&height=1080&minSize=1&upscale=1&url=%2Flibrary%2Fmetadata%2F1%2Fart%3Fwidth%3D9&X-Plex-Token=t";
    expect(sizedArt(u, 1280, 720)).toBe("http://pms:32400/photo/:/transcode?width=1280&height=720&minSize=1&upscale=1&url=%2Flibrary%2Fmetadata%2F1%2Fart%3Fwidth%3D9&X-Plex-Token=t");
  });
  it("asks Jellyfin / Emby for maxWidth + maxHeight", () => {
    expect(sizedArt("http://jf/Items/abc/Images/Backdrop?maxHeight=1080&tag=x&quality=90", 1280, 720))
      .toBe("http://jf/Items/abc/Images/Backdrop?maxWidth=1280&maxHeight=720&tag=x&quality=90");
    expect(sizedArt("http://jf/Items/abc/Images/Backdrop/0?tag=x", 1280, 720)).toBe("http://jf/Items/abc/Images/Backdrop/0?maxHeight=720&maxWidth=1280&tag=x");
  });
  it("leaves other urls alone", () => {
    expect(sizedArt("https://metadata-static.plex.tv/a.jpg", 1280, 720)).toBe("https://metadata-static.plex.tv/a.jpg");
    expect(sizedArt(undefined, 1, 1)).toBeUndefined();
  });
});

/** Real <img> elements (jsdom never loads them): the test fires onload itself. */
const made: HTMLImageElement[] = [];
function FakeImage(): HTMLImageElement { const el = document.createElement("img"); made.push(el); return el; }

describe("TitleBackdrop", () => {
  const realImage = globalThis.Image;
  beforeEach(() => {
    vi.useFakeTimers();
    made.length = 0;
    (globalThis as unknown as { Image: unknown }).Image = FakeImage;
    vi.stubGlobal("requestAnimationFrame", (f: () => void) => setTimeout(f, 0));
  });
  afterEach(() => {
    (globalThis as unknown as { Image: unknown }).Image = realImage;
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });
  const load = async (i: HTMLImageElement) => {
    if (i.onload) (i.onload as () => void)();
    await Promise.resolve(); await Promise.resolve();
  };
  const layers = (bd: TitleBackdrop) => Array.prototype.slice.call(bd.el.querySelectorAll(".title-bd-layer")) as HTMLElement[];

  it("loads only after focus settles, and only the latest title", async () => {
    const bd = new TitleBackdrop();
    bd.set(item({ key: "a", backdrop: "http://x/a.jpg" }));
    vi.advanceTimersByTime(DEBOUNCE_MS - 50);
    bd.set(item({ key: "b", backdrop: "http://x/b.jpg" }));
    vi.advanceTimersByTime(DEBOUNCE_MS - 50);
    expect(made.length).toBe(0); // still moving: nothing requested
    vi.advanceTimersByTime(60);
    expect(made.map((i) => i.src)).toEqual(["http://x/b.jpg"]);
    await load(made[0]);
    expect(layers(bd).map((l) => (l.firstChild as HTMLImageElement).src)).toEqual(["http://x/b.jpg"]);
    bd.destroy();
  });

  it("ignores a load that finishes after focus moved on", async () => {
    const bd = new TitleBackdrop();
    bd.set(item({ key: "a", backdrop: "http://x/a.jpg" }));
    vi.advanceTimersByTime(DEBOUNCE_MS);
    bd.set(item({ key: "b", backdrop: "http://x/b.jpg" }));
    await load(made[0]); // a arrives late
    expect(layers(bd).length).toBe(0);
    vi.advanceTimersByTime(DEBOUNCE_MS);
    await load(made[1]);
    expect(layers(bd).map((l) => (l.firstChild as HTMLImageElement).src)).toEqual(["http://x/b.jpg"]);
    bd.destroy();
  });

  it("fades the old backdrop out for a title without one, or a slow load", async () => {
    const bd = new TitleBackdrop();
    bd.set(item({ key: "a", backdrop: "http://x/a.jpg" }));
    vi.advanceTimersByTime(DEBOUNCE_MS);
    await load(made[0]);
    const [a] = layers(bd);
    bd.set(item({ key: "n" }));
    vi.advanceTimersByTime(DEBOUNCE_MS);
    expect(a.classList.contains("out")).toBe(true);

    bd.set(item({ key: "c", backdrop: "http://x/c.jpg" }));
    vi.advanceTimersByTime(DEBOUNCE_MS);
    await load(made[1]);
    const c = layers(bd).filter((l) => !l.classList.contains("out"))[0];
    bd.set(item({ key: "s", backdrop: "http://x/slow.jpg" }));
    vi.advanceTimersByTime(DEBOUNCE_MS + STALE_MS - 10);
    expect(c.classList.contains("out")).toBe(false); // still waiting for the new one
    vi.advanceTimersByTime(20);
    expect(c.classList.contains("out")).toBe(true); // too slow: the old one leaves meanwhile
    await load(made[2]);
    expect(layers(bd).filter((l) => !l.classList.contains("out")).map((l) => (l.firstChild as HTMLImageElement).src)).toEqual(["http://x/slow.jpg"]);
    bd.destroy();
  });

  it("slides with the move, like the details block: in from that side, the old one out to the other", async () => {
    const bd = new TitleBackdrop();
    const settle = () => vi.advanceTimersByTime(DEBOUNCE_MS);
    bd.set(item({ key: "a", backdrop: "http://x/a.jpg" }), [1, 0]); // moving right
    settle();
    await load(made[0]);
    const [a] = layers(bd);
    expect(a.style.transform).toBe(`translate3d(${SHIFT}px, 0px, 0px)`); // starts on the right…
    vi.advanceTimersByTime(1); // (two animation frames)
    expect(a.classList.contains("in")).toBe(true);
    expect(a.style.transform).toBe(""); // …and slides home

    bd.set(item({ key: "b", backdrop: "http://x/b.jpg" }), [-1, 0]); // moving left
    settle();
    await load(made[1]);
    const b = layers(bd).filter((l) => l !== a)[0];
    expect(b.style.transform).toBe(`translate3d(${-SHIFT}px, 0px, 0px)`); // in from the left
    expect(a.classList.contains("out")).toBe(true);
    expect(a.style.transform).toBe(`translate3d(${SHIFT}px, 0px, 0px)`); // the old one leaves right

    bd.set(item({ key: "c", backdrop: "http://x/c.jpg" }), [0, 1]); // a row down
    settle();
    await load(made[2]);
    const c = layers(bd).filter((l) => l !== a && l !== b)[0];
    expect(c.style.transform).toBe(`translate3d(0px, ${SHIFT}px, 0px)`);
    expect(b.style.transform).toBe(`translate3d(0px, ${-SHIFT}px, 0px)`);
    bd.destroy();
  });

  it("lite mode: the cross-fade only", async () => {
    document.documentElement.classList.add("lite");
    try {
      const bd = new TitleBackdrop();
      bd.set(item({ key: "a", backdrop: "http://x/a.jpg" }), [1, 0]);
      vi.advanceTimersByTime(DEBOUNCE_MS);
      await load(made[0]);
      expect(layers(bd)[0].style.transform).toBe("");
      bd.destroy();
    } finally {
      document.documentElement.classList.remove("lite");
    }
  });
});

describe("slideOf", () => {
  it("one axis per move (horizontal wins), mirrored for the leaving layer", () => {
    expect(slideOf([1, 0], true)).toEqual([SHIFT, 0]);
    expect(slideOf([1, 0], false)).toEqual([-SHIFT, 0]);
    expect(slideOf([-1, 1], true)).toEqual([-SHIFT, 0]);
    expect(slideOf([0, -1], true)).toEqual([0, -SHIFT]);
    expect(slideOf([0, 0], false)).toEqual([0, 0]);
  });
});
