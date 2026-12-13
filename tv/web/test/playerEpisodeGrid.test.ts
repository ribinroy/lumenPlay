import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { demoPlayable } from "../src/demo";
import type { MediaItem } from "../src/model";
import { playerScreen } from "../src/screens/player";
import { gridCols, gridMove, gridSections, setEpisodeGrid } from "../src/screens/playerEpisodeGrid";

function mount(title: string): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?demo");
  app.reset({ el: document.createElement("div"), action: () => false });
  app.push(playerScreen(app, demoPlayable(title)!, 600_000));
  return { app, root };
}
const flush = async () => { await vi.advanceTimersByTimeAsync(0); };
const focused = (root: HTMLElement) => root.querySelector(".egrid .pcard.focused");
const code = (c: Element | null) => (c ? c.querySelector(".pc-text span")!.textContent : null);
const ep = (season: number | undefined, episode: number): MediaItem =>
  ({ id: `s${season}e${episode}`, key: `k${season}-${episode}`, type: "episode", season, episode, title: `E${episode}` } as unknown as MediaItem);

describe("episode grid: layout", () => {
  it("groups the cards by season, in series order, one section each", () => {
    const cards = [ep(1, 1), ep(1, 2), ep(1, 3), ep(2, 1), ep(2, 2), ep(3, 1)];
    expect(gridSections(cards)).toEqual([
      { label: "Season 1", start: 0, count: 3 },
      { label: "Season 2", start: 3, count: 2 },
      { label: "Season 3", start: 5, count: 1 },
    ]);
    expect(gridSections([ep(0, 1), ep(1, 1)]).map((s) => s.label)).toEqual(["Specials", "Season 1"]);
    expect(gridSections([ep(undefined, 1)])[0].label).toBe("Episodes");
  });

  it("arrow moves stay in a season's rows and step between seasons by column", () => {
    // Season 1: 7 cards (rows of 5: 0-4, 5-6); Season 2: 3 cards (7-9)
    const secs = [{ label: "Season 1", start: 0, count: 7 }, { label: "Season 2", start: 7, count: 3 }];
    expect(gridMove(secs, 1, "down", 5)).toBe(6);
    expect(gridMove(secs, 3, "down", 5)).toBe(6); // nothing under it: the season's last card
    expect(gridMove(secs, 6, "down", 5)).toBe(8); // next season, same column
    expect(gridMove(secs, 9, "down", 5)).toBe(9); // the end
    expect(gridMove(secs, 8, "up", 5)).toBe(6); // the previous season's last row, same column
    expect(gridMove(secs, 9, "up", 5)).toBe(6); // (clamped to that row's last card)
    expect(gridMove(secs, 2, "up", 5)).toBe(-1); // past the top: back to the controls
    expect(gridMove(secs, 6, "right", 5)).toBe(7); // left / right run through the list
    expect(gridMove(secs, 0, "left", 5)).toBe(0);
  });

  it("at most 5 columns, fewer in narrow windows", () => {
    expect(gridCols(0)).toBe(5);
    expect(gridCols(1600)).toBe(5);
    expect(gridCols(366)).toBe(2);
    expect(gridCols(100)).toBe(1);
    expect(gridCols(600)).toBe(3);
  });
});

describe("episode grid in the player (browser build, demo)", () => {
  beforeEach(() => { vi.useFakeTimers(); setEpisodeGrid(true); });
  afterEach(() => { setEpisodeGrid(false); vi.useRealTimers(); document.body.innerHTML = ""; });

  it("Down opens it: every season under its heading, the playing episode marked and focused; arrows move in 2D; Up from the top row returns", async () => {
    const { app, root } = mount("northern-static:s1e7");
    await flush();
    const player = root.querySelector(".player") as HTMLElement;
    expect(root.querySelector(".eshelf")).toBeNull(); // no carousel
    app.dispatch("down", false);
    await flush();
    expect(player.classList.contains("shelf-on")).toBe(true);
    const heads = Array.prototype.map.call(root.querySelectorAll(".eg-season .eg-head"), (e: Element) => e.textContent);
    expect(heads.slice(0, 2)).toEqual(["Season 1", "Season 2"]);
    // each season's cards in its own grid, in order
    const s1 = root.querySelectorAll(".eg-season")[0].querySelectorAll(".pcard");
    expect(code(s1[0])).toBe("S1 · E1 · 52m");
    expect(Array.prototype.every.call(s1, (c: Element) => code(c)!.startsWith("S1 "))).toBe(true);
    expect(code(root.querySelectorAll(".eg-season")[1].querySelector(".pcard"))).toBe("S2 · E1 · 52m");
    expect(root.querySelectorAll(".egrid .es-playing").length).toBe(1);
    expect(root.querySelector(".eg-now .es-playing")).not.toBeNull();
    expect(code(focused(root))).toBe("S1 · E7 · 52m");
    expect(root.querySelectorAll(".eg-season")[0].classList.contains("active")).toBe(true);
    // S1 E7 = row 2, column 2 (5 a row): Up → S1 E2; Down from S1 E7 (last row) → Season 2's column 2
    app.dispatch("up", false);
    expect(code(focused(root))).toBe("S1 · E2 · 52m");
    app.dispatch("down", false);
    app.dispatch("down", false);
    expect(code(focused(root))).toBe("S2 · E2 · 52m");
    expect(root.querySelectorAll(".eg-season")[1].classList.contains("active")).toBe(true);
    app.dispatch("up", false);
    app.dispatch("up", false);
    app.dispatch("up", false); // the top row: back to the controls
    expect(player.classList.contains("shelf-on")).toBe(false);
    expect(player.classList.contains("osd-on")).toBe(true);
    // Back closes it too
    app.dispatch("down", false);
    app.dispatch("back", false);
    expect(player.classList.contains("shelf-on")).toBe(false);
    app.top!.destroy!();
  });

  it("hover focuses a card; a click plays it; a click on the playing one just closes", async () => {
    const { app, root } = mount("northern-static:s1e7");
    await flush();
    const first = app.top;
    app.click(root.querySelector(".es-hint"));
    await flush();
    expect(root.querySelector(".player")!.classList.contains("shelf-on")).toBe(true);
    const target = root.querySelectorAll(".eg-season")[1].querySelectorAll(".pcard")[2] as HTMLElement;
    app.pointerMoved(target.querySelector(".pc-text"));
    expect(focused(root)).toBe(target);
    // the playing card: back to it
    app.click(root.querySelector(".eg-now .pcard"));
    expect(app.top).toBe(first);
    expect(root.querySelector(".player")!.classList.contains("shelf-on")).toBe(false);
    app.click(root.querySelector(".es-hint"));
    app.click(root.querySelectorAll(".eg-season")[1].querySelectorAll(".pcard")[2]);
    expect(app.top).not.toBe(first);
    expect(root.querySelector(".osd-sub")!.textContent).toContain("S2 · E3");
    app.top!.destroy!();
  });

  it("scrolling down on the controls reveals the grid; a fresh scroll up at its top returns", async () => {
    const { app, root } = mount("northern-static:s1e7");
    await flush();
    const player = root.querySelector(".player") as HTMLElement;
    expect(player.classList.contains("osd-on")).toBe(true);
    expect(app.wheel(0, 120, player)).toBe(true);
    expect(player.classList.contains("shelf-on")).toBe(true);
    // the same gesture's inertia does nothing more
    await vi.advanceTimersByTimeAsync(50);
    app.wheel(0, -120, player);
    expect(player.classList.contains("shelf-on")).toBe(true);
    // a new gesture up over the grid, at its top: closes
    await vi.advanceTimersByTimeAsync(400);
    const scroll = root.querySelector(".eg-scroll") as HTMLElement;
    const ev = new WheelEvent("wheel", { deltaY: -100, bubbles: true, cancelable: true });
    scroll.dispatchEvent(ev);
    expect(ev.defaultPrevented).toBe(true);
    expect(player.classList.contains("shelf-on")).toBe(false);
    // scrolling down over the grid while open leaves it to the browser (native scroll)
    await vi.advanceTimersByTimeAsync(400);
    app.wheel(0, 120, player);
    await vi.advanceTimersByTimeAsync(400);
    const down = new WheelEvent("wheel", { deltaY: 100, bubbles: true, cancelable: true });
    scroll.dispatchEvent(down);
    expect(down.defaultPrevented).toBe(false);
    expect(player.classList.contains("shelf-on")).toBe(true);
    app.top!.destroy!();
  });

  it("with the controls hidden the wheel doesn't open it; a movie has none", async () => {
    const a = mount("northern-static:s1e7");
    await flush();
    const player = a.root.querySelector(".player") as HTMLElement;
    a.app.dispatch("back", false); // the OSD hides
    expect(player.classList.contains("osd-on")).toBe(false);
    a.app.wheel(0, 120, player);
    expect(player.classList.contains("shelf-on")).toBe(false);
    a.app.top!.destroy!();
    document.body.innerHTML = "";
    const b = mount("paper-lanterns");
    await flush();
    expect(b.root.querySelector(".egrid")).toBeNull();
    expect(b.app.wheel(0, 120, b.root.querySelector(".player"))).toBe(false);
    b.app.top!.destroy!();
  });
});

describe("TV builds: the carousel stays", () => {
  beforeEach(() => { vi.useFakeTimers(); setEpisodeGrid(false); });
  afterEach(() => { vi.useRealTimers(); document.body.innerHTML = ""; });

  it("without the browser grid, Down opens the sideways shelf and the wheel has no player handler", async () => {
    const { app, root } = mount("northern-static:s1e7");
    await flush();
    app.dispatch("down", false);
    expect(root.querySelector(".eshelf")).not.toBeNull();
    expect(root.querySelector(".egrid")).toBeNull();
    expect(root.querySelector(".player")!.classList.contains("eg")).toBe(false);
    expect(app.top!.wheel).toBeUndefined();
    app.top!.destroy!();
  });
});
