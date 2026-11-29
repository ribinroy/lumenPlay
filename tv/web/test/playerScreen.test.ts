import { describe, expect, it } from "vitest";
import { App } from "../src/app";
import { demoPlayable } from "../src/demo";
import { NO_KEY_MESSAGE } from "../src/opensubtitles";
import { playerScreen } from "../src/screens/player";

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));

function mount(search: string): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, search);
  app.reset({ el: document.createElement("div"), action: () => false });
  app.push(playerScreen(app, demoPlayable("paper-lanterns")!));
  return { app, root };
}

describe("Player extras (demo)", () => {
  it("segments the scrubber by chapter, previews with the chapter name, finds + adds subtitles", async () => {
    const { app, root } = mount("?demo");
    await wait(10);
    expect(root.querySelectorAll(".scrub-track .seg")).toHaveLength(6);
    // scrubber focused + a seek: the preview shows the target and its chapter (22 % ≈ 23:45 → chapter 2)
    app.dispatch("up", false);
    app.dispatch("right", false);
    const pv = root.querySelector(".sp-preview") as HTMLElement;
    expect(pv.classList.contains("on")).toBe(true);
    expect(pv.querySelector(".sp-chap")!.textContent).toBe("Chapter 2 · Paper and Flame");
    expect(pv.querySelector(".sp-time")!.textContent).toMatch(/^2\d:\d\d$/);
    // Subtitles chip → the sheet → "Search online…" → results → download
    app.dispatch("down", false);
    for (let i = 0; i < 3; i++) app.dispatch("left", false);
    app.dispatch("ok", false);
    const sheetRows = root.querySelectorAll(".track-panel .tp-col:last-child .sheet-row");
    expect(sheetRows[sheetRows.length - 1].textContent).toContain("Search online…");
    app.dispatch("down", false);
    app.dispatch("ok", false);
    expect(root.querySelector(".os-loading")).not.toBeNull();
    await wait(750);
    expect(root.querySelectorAll(".os-row")).toHaveLength(5);
    expect(root.querySelector(".os-row.focused .os-tags")!.textContent).toContain("Trusted · 24 fps · 18.2k downloads");
    app.dispatch("ok", false);
    expect(root.querySelector(".os-row.focused .os-tags")!.textContent).toContain("Downloading…");
    await wait(650);
    expect(root.querySelector(".p-notice")!.textContent).toBe("Subtitles added — English");
    expect(root.querySelector(".pchip[data-slot=subs] .pc-label")!.textContent).toBe("English");
    // the demo has no media: the app draws the cues
    await wait(600);
    expect((root.querySelector(".sub-cues") as HTMLElement).textContent!.length).toBeGreaterThan(0);
    app.pop();
  });

  it("without any key: the row says so and the sheet points to Settings (never an error)", async () => {
    const { app, root } = mount("?nodemo"); // no servers, no built-in key in tests
    await wait(10);
    app.dispatch("ok", false); // shows the OSD
    for (let i = 0; i < 3; i++) app.dispatch("left", false);
    app.dispatch("ok", false);
    const rows = root.querySelectorAll(".track-panel .tp-col:last-child .sheet-row");
    const last = rows[rows.length - 1] as HTMLElement;
    expect(last.textContent).toContain("Needs an API key · Settings → Subtitles");
    for (let i = 0; i < 3; i++) app.dispatch("down", false);
    app.dispatch("ok", false);
    await wait(10);
    expect(root.querySelector(".os-msg")!.textContent).toBe(NO_KEY_MESSAGE);
    expect(root.querySelector(".os-panel .sheet-row")!.textContent).toBe("Back");
    app.dispatch("ok", false); // Back → the track sheet, on "Search online…"
    expect(root.querySelector(".track-panel .sheet-row.focused")!.textContent).toContain("Search online…");
    app.pop();
  });
});
