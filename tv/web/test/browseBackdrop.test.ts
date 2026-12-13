// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { browseScreen } from "../src/screens/browse";
import { homeScreen } from "../src/screens/home";

// jsdom has no canvas: the demo art becomes a plain marker url, so the backdrop has something to load
vi.mock("../src/demoArt", async (orig) => ({
  ...(await orig<typeof import("../src/demoArt")>()),
  demoArt: (kind: string, slug: string, w: number, h: number) => `data:${kind}/${slug}/${w}x${h}`,
}));

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

function demoApp(): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  return { app: new App(root, "?demo"), root };
}

describe("Movies / Shows / Favorites grids (demo): Home's title backdrop", () => {
  /** Real <img> elements (jsdom never loads them): the test fires onload itself. */
  const made: HTMLImageElement[] = [];
  const realImage = globalThis.Image;
  beforeEach(() => {
    made.length = 0;
    (globalThis as unknown as { Image: unknown }).Image = function FakeImage(): HTMLImageElement { const el = document.createElement("img"); made.push(el); return el; };
  });
  afterEach(() => { (globalThis as unknown as { Image: unknown }).Image = realImage; });
  const loadLast = async () => {
    const img = made[made.length - 1];
    if (img && img.onload) (img.onload as () => void)();
    await tick(0);
  };
  const live = (root: HTMLElement) =>
    Array.prototype.filter.call(root.querySelectorAll(".browse .title-bd .title-bd-layer"), (l: Element) => !l.classList.contains("out")) as HTMLElement[];

  for (const kind of ["movies", "shows", "favorites"] as const) {
    it(`${kind}: the backdrop sits behind the details block`, () => {
      const { app, root } = demoApp();
      app.reset({ el: document.createElement("div"), action: () => false });
      app.push(browseScreen(app, kind));
      const bd = root.querySelector(".browse > .title-bd");
      expect(bd).not.toBeNull();
      const kids = Array.prototype.slice.call((bd as HTMLElement).parentElement?.children) as Element[];
      expect(kids.indexOf(bd as Element)).toBeLessThan(kids.indexOf(root.querySelector(".browse > .details") as Element));
      app.dispatch("back", false);
    });
  }

  it("follows the focused poster and slides with the move (right, then left)", async () => {
    const { app, root } = demoApp();
    app.reset({ el: document.createElement("div"), action: () => false });
    app.push(browseScreen(app, "movies"));
    await tick(50); // titles in, the first poster focused
    await tick(260); // focus settles: the backdrop loads
    await loadLast();
    expect(live(root)).toHaveLength(1);
    const first = (live(root)[0].firstChild as HTMLImageElement).src;

    app.dispatch("right", false);
    await tick(260);
    await loadLast();
    const right = live(root);
    expect(right).toHaveLength(1);
    expect((right[0].firstChild as HTMLImageElement).src).not.toBe(first);
    // in from the right, the details block's side (caught before its first frame)
    expect(right[0].style.transform).toBe("translate3d(24px, 0px, 0px)");

    app.dispatch("left", false);
    await tick(260);
    await loadLast();
    const left = live(root);
    expect((left[0].firstChild as HTMLImageElement).src).toBe(first);
    expect(left[0].style.transform).toBe("translate3d(-24px, 0px, 0px)");
    // the one we left slides out to the right
    expect(right[0].classList.contains("out")).toBe(true);
    expect(right[0].style.transform).toBe("translate3d(24px, 0px, 0px)");

    // Up to the chips: the details fall back to the summary and the backdrop leaves too
    app.dispatch("up", false);
    await tick(260);
    expect(live(root)).toHaveLength(0);
    app.dispatch("back", false);
  });

  it("Home: the same backdrop slides with the move too", async () => {
    const { app, root } = demoApp();
    app.reset(homeScreen(app));
    await tick(500); // rows in, a card focused
    await tick(260);
    await loadLast();
    const homeLive = () => Array.prototype.filter.call(root.querySelectorAll(".home > .title-bd .title-bd-layer"), (l: Element) => !l.classList.contains("out")) as HTMLElement[];
    const before = homeLive();
    app.dispatch("right", false);
    await tick(260);
    await loadLast();
    const now = homeLive();
    expect(now).toHaveLength(1);
    expect(now[0]).not.toBe(before[0]);
    expect(now[0].style.transform).toBe("translate3d(24px, 0px, 0px)");
    app.dispatch("left", false);
    await tick(260);
    await loadLast();
    expect(homeLive()[0].style.transform).toBe("translate3d(-24px, 0px, 0px)");
  });
});
