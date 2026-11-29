import { afterEach, describe, expect, it } from "vitest";
import { App } from "../src/app";
import { openTab } from "../src/screens/tabs";
import { enableHighlightGate, Focus, highlightHidden, revealHighlight } from "../src/ui/focus";

const tick = (ms: number) => new Promise((r) => setTimeout(r, ms));

/** The focused element of the app's current screen, and its tab (if it's a nav pill). */
function focusedTab(app: App): { tab: string | null; drawn: boolean } {
  const pill = app.top!.el.querySelector<HTMLElement>('[data-row="nav"]');
  const f = pill ? Focus.of(pill)?.element ?? null : null;
  return { tab: f?.getAttribute("data-tab") ?? null, drawn: !!f?.classList.contains("focused") };
}

describe("browser: switching tabs from the top nav", () => {
  afterEach(() => { enableHighlightGate(false); document.body.innerHTML = ""; });

  function setup(): App {
    enableHighlightGate();
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset({ el: document.createElement("div"), action: () => false }); // a stand-in Home
    return app;
  }

  it("the new tab's pill keeps focus (and a visible highlight) after the titles load", async () => {
    const app = setup();
    revealHighlight(); // the user is on the keyboard
    openTab(app, "movies");
    openTab(app, "shows");
    expect(focusedTab(app)).toEqual({ tab: "shows", drawn: true });
    await tick(1500); // demo titles arrive: the grid doesn't take the focus
    expect(focusedTab(app)).toEqual({ tab: "shows", drawn: true });
  });

  it("after a touch (highlight hidden) the pill keeps focus but stays undrawn", async () => {
    const app = setup();
    openTab(app, "shows");
    expect(highlightHidden()).toBe(true);
    await tick(1500);
    expect(focusedTab(app)).toEqual({ tab: "shows", drawn: false });
  });
});
