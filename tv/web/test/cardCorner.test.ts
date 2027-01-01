// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { MediaItem } from "../src/model";

let hearted = false;
let changed: () => void = () => undefined;
vi.mock("../src/favoritesStore", () => ({
  isFavorite: () => hearted, onFavorites: (f: () => void) => { changed = f; return () => undefined; },
  onFavoritesActive: () => undefined, toggleFavorite: () => Promise.resolve(null),
}));

import { card } from "../src/screens/cards";
import { setServerMarksSource } from "../src/serverMarks";

const item = (x: Partial<MediaItem> = {}): MediaItem =>
  ({ key: "plex:p:1", kind: "plex", serverId: "p", serverName: "P", id: "1", type: "movie", title: "Paper Lanterns", alsoOn: ["jellyfin"], ...x }) as MediaItem;
const line = (c: HTMLElement) => Array.from(c.querySelector(".pc-top")!.children).map((x) => x.className.split(" ")[0]);
const make = (x?: Partial<MediaItem>) => card(item(x), "r", false, 167, 250, -1);

describe("a card's top line: lead left, the heart in the right corner, the server marks beside it", () => {
  beforeEach(() => setServerMarksSource(() => ["plex", "jellyfin"]));
  afterEach(() => { hearted = false; setServerMarksSource(null); document.body.innerHTML = ""; });

  it("the heart comes before the marks (both float right: it takes the corner)", () => {
    expect(line(make({ played: true }))).toEqual(["pc-watched", "pc-badges"]);
    hearted = true;
    expect(line(make({ played: true }))).toEqual(["pc-watched", "pc-fav", "pc-badges"]);
    expect(line(make({ addedAt: Date.now() - 1000 }))).toEqual(["pc-new", "pc-fav", "pc-badges"]);
  });

  it("with one server: only the heart", () => {
    setServerMarksSource(() => ["plex"]);
    hearted = true;
    expect(line(make({ alsoOn: [] }))).toEqual(["pc-fav"]);
  });

  it("a favorite set or taken back on screen: the heart comes and goes, the lead and marks stay", () => {
    const c = make({ unwatched: 3 });
    document.body.appendChild(c);
    const marks = c.querySelector(".pc-badges");
    hearted = true; changed();
    expect(line(c)).toEqual(["pc-count", "pc-fav", "pc-badges"]);
    expect(c.querySelector(".pc-badges")).toBe(marks);
    expect(c.querySelector(".pc-fav-in")).not.toBeNull();
    hearted = false; changed();
    expect(line(c)).toEqual(["pc-count", "pc-badges"]);
  });
});
