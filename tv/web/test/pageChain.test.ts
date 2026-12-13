/**
 * Details ↔ person pages (Android ui/nav/ChainNavTest.kt): a page already on the stack is popped
 * back to, and the run of such pages on top is capped by dropping its oldest.
 */
import { describe, expect, it } from "vitest";
import { App, type Screen } from "../src/app";
import { MAX_CHAIN, openPage, personPageKey, planChain } from "../src/pageChain";

const d = (id: string) => [`plex:m1:${id}`];
const p = (id: string) => [personPageKey({ kind: "plex", serverId: "m1", id, name: "N" })];

describe("planChain", () => {
  it("pushes a new page", () => expect(planChain([undefined, d("1")], p("x"))).toEqual({ push: true, runStart: 1, drop: 0 }));
  it("pops back to the same person", () => expect(planChain([undefined, d("1"), p("1"), d("2")], p("1"))).toEqual({ popTo: 2 }));
  it("any copy of the title matches", () => expect(planChain([undefined, ["jellyfin:s1:9", "plex:m1:1"]], ["plex:m1:1"])).toEqual({ popTo: 1 }));
  it("a person and a title with the same id differ", () => expect(planChain([undefined, d("1")], p("1"))).toEqual({ push: true, runStart: 1, drop: 0 }));
  it("caps the run on top", () => {
    const run = Array.from({ length: MAX_CHAIN }, (_, i) => (i % 2 ? p(`${i}`) : d(`${i}`)));
    expect(planChain([undefined, undefined, ...run], d("new"))).toEqual({ push: true, runStart: 2, drop: 1 });
    expect(planChain([undefined, undefined, ...run.slice(1)], d("new"))).toEqual({ push: true, runStart: 2, drop: 0 });
  });
  it("only the run on top counts", () => expect(planChain([undefined, d("a"), d("b"), undefined, p("c")], d("new"))).toEqual({ push: true, runStart: 4, drop: 0 }));
});

describe("openPage", () => {
  const screen = (name: string, keys?: string[]): Screen & { name: string } => ({ name, el: document.createElement("div"), action: () => false, pageKeys: keys });
  const names = (app: App) => app.stackView().map((s) => (s as Screen & { name: string }).name);

  it("Details → person → Details → same person goes back, and a long run keeps the newest pages", () => {
    const app = new App(document.createElement("div"), "?demo");
    app.reset(screen("home"));
    openPage(app, d("1"), () => screen("D1", d("1")));
    openPage(app, p("1"), () => screen("P1", p("1")));
    openPage(app, d("2"), () => screen("D2", d("2")));
    openPage(app, p("1"), () => screen("never", p("1")));
    expect(names(app)).toEqual(["home", "D1", "P1"]);
    for (let i = 2; i <= MAX_CHAIN + 2; i++) openPage(app, d(`${i}`), () => screen(`D${i}`, d(`${i}`)));
    const s = names(app);
    expect(s.length).toBe(1 + MAX_CHAIN);
    expect(s[0]).toBe("home");
    expect(s[s.length - 1]).toBe(`D${MAX_CHAIN + 2}`);
    app.unwatchOffline();
  });
});
