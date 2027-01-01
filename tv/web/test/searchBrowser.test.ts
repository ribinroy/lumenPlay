import { readFileSync } from "fs";
import { join } from "path";
import { describe, expect, it, vi } from "vitest";

// The browser build (desktop): Search is a full-width search field under the top nav — no
// on-screen keyboard (the webOS / Tizen packages keep it: screens.test.ts).
vi.mock("../src/buildTarget", () => ({ BROWSER_BUILD: true, BROWSER_OR_TEST: true, DEMO_BUILD: true }));

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

async function open() {
  const { App } = await import("../src/app");
  const { searchScreen } = await import("../src/screens/search");
  const { Focus } = await import("../src/ui/focus");
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?demo");
  app.reset({ el: document.createElement("div"), action: () => false });
  app.push(searchScreen(app));
  const screen = root.querySelector(".search") as HTMLElement;
  const input = root.querySelector(".squery-input") as HTMLInputElement;
  const field = root.querySelector(".squery-box") as HTMLElement;
  const focused = () => Focus.of(field)?.element ?? null;
  const type = (text: string) => { input.value = text; input.dispatchEvent(new Event("input")); };
  return { app, root, screen, input, field, focused, type };
}

describe("Search, browser build: full-width field", () => {
  it("renders no keyboard grid; the field sits right under the nav with the cursor in it", async () => {
    const { root, screen, input, field } = await open();
    expect(screen.classList.contains("sfull")).toBe(true);
    expect(root.querySelectorAll(".skey")).toHaveLength(0);
    expect(root.querySelectorAll(".skb-row")).toHaveLength(0);
    // nav, then the field (search icon · input · ×), then the results
    const kids = Array.prototype.slice.call(screen.children) as HTMLElement[];
    const at = (cls: string) => kids.findIndex((k) => k.classList.contains(cls));
    expect(at("topnav")).toBeLessThan(at("squery"));
    expect(at("squery")).toBeLessThan(at("sresults"));
    expect(field.querySelector(".sfield-icon")).not.toBeNull();
    expect(field.querySelector(".sclear")).not.toBeNull();
    expect(input.placeholder).toBe("Search movies, shows, people");
    expect(document.activeElement).toBe(input); // focused on open: type at once
    expect(screen.classList.contains("ime")).toBe(true);
    // full width: the stage's gutters on both sides, the results across the whole stage
    const css = readFileSync(join(__dirname, "../src/styles/browser.css"), "utf8");
    expect(css).toMatch(/\.sfull \.squery \{ left: var\(--s-edge-x\); right: var\(--s-edge-x\); width: auto;/);
    expect(css).toMatch(/\.sfull \.sresults \{ left: 0; top: 228px; width: var\(--s-canvas-w\);/);
  });

  it("typing updates the results live; Enter / Down go into them, Back / Up return to the field, Esc clears then leaves", async () => {
    const { app, root, input, field, focused, type } = await open();
    await tick(10);
    type("gl");
    expect(root.querySelector(".sclear")?.classList.contains("on")).toBe(true);
    await tick(600);
    const heads = () => Array.prototype.map.call(root.querySelectorAll(".srow .row-head b"), (b: Element) => b.textContent);
    expect(heads()).toEqual(["Movies", "Shows", "Episodes", "Not in your library"]);
    // Enter → the first result
    input.dispatchEvent(new KeyboardEvent("keydown", { keyCode: 13, bubbles: true }));
    expect(document.activeElement).not.toBe(input);
    expect(focused()?.classList.contains("pcard")).toBe(true);
    // Back from the results → the field (not typing); OK → typing again
    app.dispatch("back", false);
    expect(focused()).toBe(field);
    expect(document.activeElement).not.toBe(input);
    app.dispatch("ok", false);
    expect(document.activeElement).toBe(input);
    // Down while typing → the results; Up from the first row → the field
    app.dispatch("down", false);
    expect(focused()?.classList.contains("pcard")).toBe(true);
    app.dispatch("up", false);
    expect(focused()).toBe(field);
    // Esc in the field: clears first, then leaves Search
    app.dispatch("ok", false);
    app.dispatch("back", false);
    expect(input.value).toBe("");
    expect(root.querySelector(".search")).not.toBeNull();
    app.dispatch("back", false);
    expect(root.querySelector(".search")).toBeNull();
  });

  it("mouse: a click on a result opens it; recent searches are chips under the empty field", async () => {
    const { app, root, input, focused, type } = await open();
    await tick(10);
    type("ma");
    await tick(600);
    app.click(root.querySelector(".ptile")); // a person → their page
    await tick(50);
    expect(root.querySelector(".person-screen .pp-name")?.textContent).toBe("Mara Ellison");
    app.dispatch("back", false); // Back: the search again
    expect(root.querySelector(".person-screen")).toBeNull();
    // empty the field with the ×: the recent search comes back as a chip
    app.click(root.querySelector(".sclear"));
    expect(input.value).toBe("");
    expect(document.activeElement).toBe(input);
    const chips = root.querySelectorAll(".srecent-row");
    expect(chips).toHaveLength(1);
    expect(chips[0].getAttribute("data-row")).toBe("rc");
    expect(chips[0].textContent).toBe("ma");
    app.dispatch("down", false); // field → the chip
    expect(focused()).toBe(chips[0]);
    app.dispatch("ok", false);
    expect(input.value).toBe("ma");
  });

  it("the nav's search icon, '/' and Ctrl / Cmd + K put the cursor in the field with its text selected", async () => {
    const { app, root, input, type } = await open();
    await tick(10);
    type("glass");
    await tick(600);
    app.dispatch("down", false);
    expect(document.activeElement).not.toBe(input);
    const pill = root.querySelector('.nav-pill[data-tab="search"]');
    app.click(pill);
    expect(document.activeElement).toBe(input);
    expect([input.selectionStart, input.selectionEnd]).toEqual([0, 5]);
    app.dispatch("down", false);
    document.dispatchEvent(new KeyboardEvent("keydown", { key: "/", keyCode: 191, bubbles: true }));
    expect(document.activeElement).toBe(input);
    app.dispatch("down", false);
    document.dispatchEvent(new KeyboardEvent("keydown", { key: "k", keyCode: 75, ctrlKey: true, bubbles: true }));
    expect(document.activeElement).toBe(input);
    expect([input.selectionStart, input.selectionEnd]).toEqual([0, 5]);
  });

  it("opening Search from another screen (the nav's icon) puts the cursor in the field at once", async () => {
    const { App } = await import("../src/app");
    const { openTab } = await import("../src/screens/tabs");
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset({ el: document.createElement("div"), action: () => false });
    openTab(app, "search");
    // synchronously, still inside the click (a phone opens its keyboard)
    expect(document.activeElement).toBe(root.querySelector(".squery-input"));
  });
});
