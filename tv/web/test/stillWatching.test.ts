// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { demoPlayable } from "../src/demo";
import { P, withPref } from "../src/prefs";
import { playerScreen } from "../src/screens/player";
import { STILL_CLOSE_MS } from "../src/stillWatching";
import { Store } from "../src/store";

// short episodes: hours of fake timers would take the test minutes
vi.mock("../src/demo", async (load) => {
  const real = await load<typeof import("../src/demo")>();
  const short = <T>(m: T): T => (m ? { ...m, durationMs: 300_000, positionMs: undefined } : m);
  return { ...real, demoPlayable: (id: string) => short(real.demoPlayable(id)), demoNextEpisode: (m: Parameters<typeof real.demoNextEpisode>[0]) => short(real.demoNextEpisode(m)) };
});

/** "Still watching?" in the player, the demo's clock driven by fake timers (the rule itself: sharedSpec). */
describe("Still watching? in the player (demo)", () => {
  beforeEach(() => { vi.useFakeTimers(); });
  afterEach(() => { vi.useRealTimers(); document.body.innerHTML = ""; });

  function mount(after: number): { app: App; root: HTMLElement } {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.store.setSettings(withPref(new Store().settings(), P.STILL_WATCHING, after));
    app.reset({ el: document.createElement("div"), action: () => false });
    const ep = demoPlayable("northern-static:s1e1")!;
    app.push(playerScreen(app, ep, ep.durationMs! - 60_000));
    return { app, root };
  }
  const sub = (root: HTMLElement) => root.querySelector(".osd-sub")!.textContent!;
  const prompt = (root: HTMLElement) => root.querySelector(".pp-layer.in .resume-panel");
  /** Runs on until [done] (half an hour at most). */
  async function until(done: () => boolean): Promise<void> {
    for (let i = 0; i < 1800 && !done(); i++) await vi.advanceTimersByTimeAsync(1000);
    expect(done()).toBe(true);
  }
  const plays = (root: HTMLElement, e: number) => until(() => sub(root).startsWith(`S1 · E${e} · `));

  it("asks after the set number of untouched episodes; Continue starts the next one and counts again", async () => {
    const { app, root } = mount(2);
    await plays(root, 2);
    await plays(root, 3);
    await until(() => !!prompt(root));
    expect(sub(root)).toMatch(/^S1 · E3 · /); // the next one hasn't started
    expect(prompt(root)!.querySelector(".rp-title")!.textContent).toBe("Still watching?");
    expect(prompt(root)!.querySelector(".rp-sub")!.textContent).toMatch(/^Next: S1 · E4 · /);
    const rows = [...prompt(root)!.querySelectorAll(".sheet-row")];
    expect(rows.map((r) => r.textContent)).toEqual(["Continue", "Stop"]);
    expect(rows[0].classList.contains("focused")).toBe(true);
    app.dispatch("ok", false);
    expect(sub(root)).toMatch(/^S1 · E4 · /);
    expect(prompt(root)).toBeNull();
    expect(app.depth).toBe(2);
    app.pop();
  });

  it("any input on the way starts the count again", async () => {
    const { app, root } = mount(2);
    await plays(root, 2);
    await plays(root, 3);
    await vi.advanceTimersByTimeAsync(5000);
    app.dispatch("up", false);
    await plays(root, 4);
    expect(prompt(root)).toBeNull();
    app.pop();
  });

  it("Stop leaves; nobody answering closes the player by itself; Play goes on", async () => {
    const ask = async () => { const m = mount(2); await plays(m.root, 3); await until(() => !!prompt(m.root)); return m; };
    const stop = await ask();
    stop.app.dispatch("down", false);
    stop.app.dispatch("ok", false);
    expect(stop.app.depth).toBe(1);
    const alone = await ask();
    await vi.advanceTimersByTimeAsync(STILL_CLOSE_MS - 2000);
    expect(alone.app.depth).toBe(2);
    await vi.advanceTimersByTimeAsync(3000);
    expect(alone.app.depth).toBe(1);
    const play = await ask();
    play.app.dispatch("play", false);
    expect(sub(play.root)).toMatch(/^S1 · E4 · /);
    play.app.pop();
  });

  it("off: never asks", async () => {
    const { app, root } = mount(0);
    await plays(root, 5);
    expect(prompt(root)).toBeNull();
    app.pop();
  });
});
