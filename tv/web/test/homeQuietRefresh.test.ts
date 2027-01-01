/** A Home refresh is only visible where something changed: what stays isn't taken out of the page, rebuilt or re-animated. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Row } from "../src/library";
import type { MediaItem } from "../src/model";

type Step = (rows: Row[], done: boolean, info?: { pending: string[]; settled: boolean }) => void;
const load = vi.hoisted(() => ({ step: null as unknown, finish: null as unknown }));
vi.mock("../src/homeLoad", async (orig) => ({
  ...(await orig<object>()),
  loadHome: (_s: unknown, _k: unknown, _o: unknown, step: unknown) => new Promise((r) => { load.step = step; load.finish = r; }),
}));
import { App } from "../src/app";
import { homeScreen } from "../src/screens/home";

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));
const t = (id: string, extra: Partial<MediaItem> = {}): MediaItem =>
  ({ key: `plex:p:${id}`, kind: "plex", serverId: "p", serverName: "P", id, type: "movie", title: id, providerIds: {}, poster: `http://x/${id}.jpg`, backdrop: `http://x/${id}-b.jpg`, ...extra });
const home = (): Row[] => [
  { id: "continue_watching", title: "Continue Watching", style: "landscape", items: [t("a", { positionMs: 1000, durationMs: 9000 }), t("b", { positionMs: 1000, durationMs: 9000 })] },
  { id: "recently_added", title: "Recently Added", style: "portrait", items: ["c", "d", "e", "f"].map((x) => t(x)) },
  { id: "movies", title: "Movies", style: "portrait", items: ["g", "h"].map((x) => t(x)) },
] as Row[];

let root: HTMLElement, app: App, touched: string[], watch: MutationObserver;
const rowEls = () => Array.prototype.slice.call(root.querySelectorAll(".home .row")) as HTMLElement[];
const cardsOf = (r: number) => Array.prototype.slice.call(rowEls()[r].querySelectorAll(".pcard")) as HTMLElement[];
const names = (r: number) => cardsOf(r).map((c) => (c.querySelector(".pc-text b") as HTMLElement).textContent);
/** Rows and cards added to / taken out of the page since the last call. */
const changes = () => { note(watch.takeRecords()); const x = touched; touched = []; return x; };
const note = (ms: MutationRecord[]) => ms.forEach((m) => {
  const say = (n: Node, how: string) => { const c = (n as HTMLElement).classList; if (c && (c.contains("row") || c.contains("pcard"))) touched.push(`${how} ${c.contains("row") ? "row" : "card"}`); };
  m.addedNodes.forEach((n) => say(n, "+"));
  m.removedNodes.forEach((n) => say(n, "-"));
});
const step = (rows: Row[]) => (load.step as Step)(rows, false, { pending: [], settled: false });

beforeEach(async () => {
  root = document.createElement("div");
  document.body.appendChild(root);
  app = new App(root, "?demo");
  app.reset(homeScreen(app));
  await tick(20);
  step(home());
  touched = [];
  watch = new MutationObserver(note);
  watch.observe(root, { childList: true, subtree: true });
});
afterEach(() => { watch.disconnect(); root.remove(); try { localStorage.clear(); } catch { /* none */ } });

describe("Home refresh", () => {
  it("the same rows again: nothing is touched", () => {
    step(home());
    expect(changes()).toEqual([]);
  });

  it("one title's progress changed: its card is redrawn in place, artwork kept; no other row or card moves", () => {
    const before = [0, 1, 2].map(cardsOf);
    const art = before[0][1].querySelector(".pc-art");
    const next = home();
    next[0].items[1] = t("b", { positionMs: 6000, durationMs: 9000 });
    step(next);
    expect(changes()).toEqual([]);
    expect([0, 1, 2].map(cardsOf)).toEqual(before);
    expect(before[0][1].querySelector(".pc-art")).toBe(art);
    expect((before[0][1].querySelector(".pc-bar i") as HTMLElement).style.width).toBe("66.67%");
  });

  it("a new title comes in alone: the others keep their cards, and only it is added", () => {
    const before = cardsOf(1);
    const next = home();
    next[1].items = [t("new"), ...next[1].items.slice(0, 3)];
    step(next);
    expect(changes().sort()).toEqual(["+ card", "- card"]);
    expect(names(1)).toEqual(["new", "c", "d", "e"]);
    expect(cardsOf(1).slice(1)).toEqual(before.slice(0, 3));
  });

  it("focus stays on its card when titles come in before it, and OK / left / right go by the new order", () => {
    app.dispatch("down", false);
    app.dispatch("right", false);
    const on = root.querySelector(".home .pcard.focused");
    expect(on).toBe(cardsOf(1)[1]);
    const next = home();
    next[1].items = [t("new"), ...next[1].items];
    step(next);
    expect(root.querySelector(".home .pcard.focused")).toBe(on);
    expect(cardsOf(1)[2]).toBe(on);
    app.dispatch("left", false);
    expect(root.querySelector(".home .pcard.focused")).toBe(cardsOf(1)[1]);
  });

  it("a row that leaves takes only itself out", () => {
    const next = home();
    next.splice(1, 1);
    step(next);
    expect(changes()).toEqual(["- row"]);
    expect(rowEls().length).toBe(2);
  });

  it("the entrance plays once: a card moved later doesn't play it again", () => {
    const c = cardsOf(1)[3];
    expect(c.classList.contains("pc-enter")).toBe(true);
    c.dispatchEvent(new Event("animationend", { bubbles: true }));
    expect(c.classList.contains("pc-enter")).toBe(false);
  });
});
