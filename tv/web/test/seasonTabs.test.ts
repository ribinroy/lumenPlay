/**
 * Details' season tabs (Android SeasonTabsRow; the ordering is replayed from
 * spec/cases/season-tabs.json in sharedSpec.test.ts): the web's tabs from a show's episodes, and
 * the TV page in demo mode — Down lands on the shown season, a focused tab switches the row
 * after a pause (passing over one doesn't), Up from the episodes returns to the shown tab, and a
 * one-season show keeps its plain label.
 */
import { describe, expect, it } from "vitest";
import { App } from "../src/app";
import { demoEpisodes, demoLibrary } from "../src/demo";
import type { MediaItem } from "../src/model";
import { detailsScreen } from "../src/screens/details";
import { initialTab, seasonEpisodes, tabsFromEpisodes } from "../src/seasonTabs";

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

function ep(id: string, season: number, episode: number, played = false): MediaItem {
  return { key: `plex:m1:${id}`, kind: "plex", serverId: "m1", serverName: "S", id, type: "episode", title: id, providerIds: {}, season, episode, seasonId: `sid${season}`, played };
}

const seasonsOf = (show: MediaItem): number => {
  let n = 0;
  while (demoEpisodes({ ...show, type: "episode", season: n + 1, seriesId: show.id }).length) n++;
  return n;
};

describe("tabsFromEpisodes", () => {
  it("one tab per season in order, Specials last, ids from the episodes; unwatched when any episode is", () => {
    const all = [ep("b2", 2, 2), ep("x", 0, 1, true), ep("a1", 1, 1, true), ep("b1", 2, 1, true)];
    const tabs = tabsFromEpisodes(all);
    expect(tabs.map((t) => [t.id, t.label, t.unwatched])).toEqual([["sid1", "Season 1", false], ["sid2", "Season 2", true], ["sid0", "Specials", false]]);
    expect(initialTab(tabs, { ...ep("show", 1, 1), type: "show" })).toBe(1);
    expect(seasonEpisodes(all, tabs[1]).map((e) => e.id)).toEqual(["b1", "b2"]);
  });
});

describe("Details: season tabs (demo)", () => {
  const open = (show: MediaItem) => {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset({ el: document.createElement("div"), action: () => false });
    app.push(detailsScreen(app, show));
    return { root, app };
  };
  const focused = (root: HTMLElement) => root.querySelector(".focused") as HTMLElement | null;
  const firstCode = (root: HTMLElement) => (root.querySelector(".det-episodes .pcard .pc-text span") as HTMLElement | null)?.textContent ?? "";

  it("tabs for a show with several seasons; focus switches the row after a pause; Up returns to the shown tab", async () => {
    const show = demoLibrary("plex").shows.filter((s) => seasonsOf(s) > 1)[0];
    expect(show).toBeTruthy();
    const { root, app } = open(show);
    await tick(30);
    const tabs = root.querySelectorAll(".season-tab");
    expect(tabs.length).toBe(seasonsOf(show));
    expect(tabs[0].textContent).toBe("Season 1");
    expect(tabs[0].classList.contains("selected")).toBe(true);
    expect(root.querySelector(".det-ep-head .det-section")?.textContent).toBe("EPISODES");
    expect(firstCode(root)).toContain("S1");
    // Down from the buttons: the shown season's tab
    for (let i = 0; i < 4 && focused(root)?.getAttribute("data-row") !== "seasons"; i++) app.dispatch("down", false);
    expect(focused(root)?.getAttribute("data-role")).toBe("season0");
    // passing over Season 2 (back within the pause): nothing switches
    app.dispatch("right", false);
    app.dispatch("left", false);
    await tick(260);
    expect(firstCode(root)).toContain("S1");
    // resting on Season 2: the row switches, focus stays on the tab
    app.dispatch("right", false);
    expect(firstCode(root)).toContain("S1");
    await tick(260);
    expect(firstCode(root)).toContain("S2");
    expect(focused(root)?.getAttribute("data-role")).toBe("season1");
    expect(root.querySelector(".season-tab.selected")?.textContent).toBe("Season 2");
    // into the row and back up: the shown season's tab
    app.dispatch("down", false);
    expect(focused(root)?.getAttribute("data-row")).toBe("episodes");
    app.dispatch("up", false);
    expect(focused(root)?.getAttribute("data-role")).toBe("season1");
    // OK on a tab switches at once
    app.dispatch("left", false);
    app.dispatch("ok", false);
    expect(firstCode(root)).toContain("S1");
  });

  it("a one-season show keeps its plain label (Down goes straight to the episodes)", async () => {
    const show = demoLibrary("plex").shows.filter((s) => seasonsOf(s) === 1)[0];
    if (!show) return; // every demo show has more than one season
    const { root, app } = open(show);
    await tick(30);
    expect(root.querySelector(".season-tab")).toBeNull();
    expect(root.querySelector(".det-episodes .det-section")?.textContent).toBe("EPISODES · SEASON 1");
    for (let i = 0; i < 4 && focused(root)?.getAttribute("data-row") !== "episodes"; i++) app.dispatch("down", false);
    expect(focused(root)?.getAttribute("data-row")).toBe("episodes");
  });
});
