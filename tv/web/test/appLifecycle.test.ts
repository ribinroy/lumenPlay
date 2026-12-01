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
});
