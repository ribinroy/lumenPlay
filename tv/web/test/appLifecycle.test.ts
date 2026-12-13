import { describe, expect, it } from "vitest";
import { App, type Screen } from "../src/app";

describe("App in the background", () => {
  it("tells the top screen once on the way out, and once (then enter) on the way back", () => {
    const root = document.createElement("div");
    const app = new App(root, "?demo");
    const log: string[] = [];
    const s: Screen = { el: document.createElement("div"), action: () => false, enter: () => log.push("enter"), hidden: () => log.push("hidden"), shown: () => log.push("shown") };
    app.reset(s);
    log.length = 0;
    app.backgrounded();
    app.backgrounded(); // visibilitychange + pagehide
    app.foregrounded();
    app.foregrounded(); // a visible page told again: only a refresh
    expect(log).toEqual(["hidden", "shown", "enter", "enter"]);
  });

  it("the page closing: the top screen's closing first (its stop report), then hidden once", () => {
    const root = document.createElement("div");
    const app = new App(root, "?demo");
    const log: string[] = [];
    const s: Screen = { el: document.createElement("div"), action: () => false, closing: () => log.push("closing"), hidden: () => log.push("hidden") };
    app.reset(s);
    log.length = 0;
    app.backgrounded(); // visibilitychange → hidden comes first on a real unload
    app.closing(); // then pagehide (not persisted)
    expect(log).toEqual(["hidden", "closing"]);
    log.length = 0;
    const app2 = new App(document.createElement("div"), "?demo");
    app2.reset(s);
    log.length = 0;
    app2.closing();
    expect(log).toEqual(["closing", "hidden"]);
  });
});
