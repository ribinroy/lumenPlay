import { describe, expect, it } from "vitest";
import { demoSources } from "../src/demoHome";
import { loadHome, trackFailures, type HomeSource } from "../src/homeLoad";
import { emptyHint } from "../src/screens/home";

const opts = { nextUp: {}, watchedAnywhere: false };
const down = (s: HomeSource): HomeSource => {
  const fail = () => Promise.reject(new Error("down"));
  return { ...s, libraries: fail, watching: fail, recentlyAdded: fail, libraryItems: fail, genres: fail, genreItems: fail, collections: fail, favourites: fail } as HomeSource;
};

describe("Home's empty / offline message (Android HomeScreen.EmptyDetails)", () => {
  it("uses Android's copy: offline only when every server failed", () => {
    expect(emptyHint(true)).toBe("Can't reach your server — retrying…");
    expect(emptyHint(false)).toBe("Nothing to show yet");
  });

  it("every server down → offline; one answering → not offline", async () => {
    const [plex, jf] = demoSources();
    const allDown = trackFailures([down(plex), down(jf)]);
    expect(await loadHome(allDown.sources, ["continue_watching", "recently_added", "movies"], opts)).toEqual([]);
    expect(allDown.allFailed()).toBe(true);

    const oneUp = trackFailures([down(plex), jf]);
    await loadHome(oneUp.sources, ["continue_watching", "recently_added", "movies"], opts);
    expect(oneUp.allFailed()).toBe(false);

    const none = trackFailures([]);
    expect(none.allFailed()).toBe(false); // no servers: nothing failed (onboarding handles that)
  });

  it("wrapped sources still answer like the originals", async () => {
    const [plex] = demoSources();
    const t = trackFailures([plex]);
    expect(t.sources[0].kind).toBe("plex");
    expect((await t.sources[0].libraries()).length).toBe((await plex.libraries()).length);
    expect(t.allFailed()).toBe(false);
  });
});
