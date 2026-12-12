import { describe, expect, it, vi } from "vitest";
import type { MediaServerApi } from "../src/api/server";
import { App, type Screen } from "../src/app";
import { P, withPref } from "../src/prefs";
import { demoPlayable } from "../src/demo";
import { NO_KEY_MESSAGE } from "../src/opensubtitles";
import { playerScreen } from "../src/screens/player";

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));

function mount(search: string, api?: MediaServerApi): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, search);
  if (api) (app as unknown as { apis: () => MediaServerApi[] }).apis = () => [api];
  app.reset({ el: document.createElement("div"), action: () => false });
  const it = demoPlayable("paper-lanterns")!;
  app.push(playerScreen(app, it, it.positionMs ?? 0)); // an explicit start (no resume prompt)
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
    for (let i = 0; i < 3; i++) app.dispatch("right", false); // Play → ⏩ → Audio → Subtitles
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
    vi.spyOn(HTMLMediaElement.prototype, "play").mockImplementation(() => Promise.resolve());
    vi.spyOn(HTMLMediaElement.prototype, "load").mockImplementation(() => undefined);
    // a server without a subtitle search of its own (no built-in OpenSubtitles key in tests)
    const api = {
      kind: demoPlayable("paper-lanterns")!.kind, cfg: { baseUrl: "http://srv" },
      directUrl: () => "http://srv/file", hlsUrl: () => "http://srv/hls", stopTranscode: async () => undefined,
      playbackExtras: async () => ({ chapters: [], trickplay: null, markers: [] }), nextEpisode: async () => null,
      thumbSource: () => ({ baseUrl: "", tokenParam: "", token: "" }),
    } as unknown as MediaServerApi;
    const { app, root } = mount("?nodemo", api);
    await wait(10);
    app.dispatch("down", false); // shows the OSD
    for (let i = 0; i < 3; i++) app.dispatch("right", false); // Play → ⏩ → Audio → Subtitles
    app.dispatch("ok", false);
    const rows = root.querySelectorAll(".track-panel .tp-col:last-child .sheet-row");
    const last = rows[rows.length - 1] as HTMLElement;
    expect(last.textContent).toContain("Needs an API key");
    for (let i = 0; i < 3; i++) app.dispatch("down", false);
    app.dispatch("ok", false);
    await wait(10);
    expect(root.querySelector(".os-msg")!.textContent).toBe(NO_KEY_MESSAGE);
    expect(root.querySelector(".os-panel .sheet-row")!.textContent).toBe("Back");
    app.dispatch("ok", false); // Back → the track sheet, on "Search online…"
    expect(root.querySelector(".track-panel .sheet-row.focused")!.textContent).toContain("Search online…");
    app.pop();
    vi.restoreAllMocks();
  });
});

describe("Settings → Resume (core ResumePolicy)", () => {
  function open(mode: string, startMs?: number): { app: App; root: HTMLElement; player: Screen } {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.store.setSettings(withPref(app.store.settings(), P.RESUME, mode));
    app.reset({ el: document.createElement("div"), action: () => false });
    const it = { ...demoPlayable("paper-lanterns")!, positionMs: 1_800_000 };
    const player = playerScreen(app, it, startMs);
    app.push(player);
    return { app, root, player };
  }

  it("Ask (the default): a resume prompt first; OK resumes, the second row starts over, Back leaves", () => {
    const a = open("ask");
    const rows = a.root.querySelectorAll(".resume-panel .sheet-row");
    expect(Array.from(rows).map((r) => r.textContent)).toEqual(["Resume from 30:00", "Start from the beginning"]);
    expect(rows[0].classList.contains("focused")).toBe(true);
    a.app.dispatch("ok", false);
    expect(a.root.querySelector(".osd-times")!.textContent).toContain("30:00");
    a.app.pop();
    const b = open("ask");
    b.app.dispatch("down", false);
    b.app.dispatch("ok", false);
    expect(b.root.querySelector(".osd-times")!.textContent).toMatch(/^0:0\d/);
    b.app.pop();
    const c = open("ask");
    c.app.dispatch("back", false);
    expect(c.app.top).not.toBe(c.player);
  });

  it("Always resume / Always start over / an explicit start never ask", () => {
    for (const [mode, start] of [["resume", undefined], ["start", undefined], ["ask", 60_000]] as Array<[string, number | undefined]>) {
      const { app, root } = open(mode, start);
      expect(root.querySelector(".resume-panel")).toBeNull();
      app.pop();
    }
  });
});
