/**
 * The player's remote keys, as Android's PlayerScreen KeyHandler (demo player, fake clock): OK
 * with the OSD hidden, Back while paused, Up with nothing above, OK on the scrubber, quick
 * presses adding up and landing after the key-up (700 / 120 ms), ⏪ / ⏩ on the controls, the
 * Next key, the track sheet's Left / Right, and the sleep timer's end.
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { demoPlayable } from "../src/demo";
import { actionOf, KB, playerKeyAction, setDesktopKeys } from "../src/platform";
import { playerScreen } from "../src/screens/player";
import { PlaybackSession } from "../src/playback";
import type { MediaItem } from "../src/model";
import type { Engine } from "../src/engine";
import type { MediaServerApi } from "../src/api/server";

const clock = (s: string): number => s.split(":").map(Number).reduce((a, n) => a * 60 + n, 0) * 1000;

function mount(slug = "paper-lanterns", at?: number) {
  vi.useFakeTimers();
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?demo");
  app.reset({ el: document.createElement("div"), action: () => false });
  const item = demoPlayable(slug)!;
  app.push(playerScreen(app, item, at ?? item.positionMs ?? 0));
  vi.advanceTimersByTime(10);
  const player = root.querySelector(".player") as HTMLElement;
  return {
    app, root, item,
    osd: () => player.classList.contains("osd-on"),
    paused: () => root.querySelector(".ib.big")!.classList.contains("paused"),
    pos: () => clock(root.querySelector(".t-pos")!.textContent!),
    preview: () => clock(root.querySelector(".sp-preview .sp-time")!.textContent!),
    focused: () => (root.querySelector(".player [data-slot].focused") as HTMLElement | null)?.getAttribute("data-slot") ?? null,
  };
}

describe("player keys (Android KeyHandler)", () => {
  afterEach(() => { vi.useRealTimers(); document.body.innerHTML = ""; });

  it("OK with the OSD hidden pauses (the OSD shows); Back while paused hides it; OK resumes hidden", () => {
    const t = mount();
    t.app.dispatch("back", false); // playing: the OSD hides
    expect(t.osd()).toBe(false);
    t.app.dispatch("ok", false);
    expect(t.paused()).toBe(true);
    expect(t.osd()).toBe(true);
    t.app.dispatch("back", false); // paused: Back hides the OSD (it doesn't leave)
    expect(t.osd()).toBe(false);
    expect(t.app.depth).toBe(2);
    t.app.dispatch("ok", false); // resumes, the OSD stays hidden (the pulse glyph plays)
    expect(t.osd()).toBe(false);
    expect(t.root.querySelector(".p-pulse")!.classList.contains("go")).toBe(true);
    t.app.dispatch("down", false); // the OSD again: playing
    expect(t.paused()).toBe(false);
    t.app.pop();
  });

  it("Up from the scrubber with nothing above hides the OSD", () => {
    const t = mount();
    t.app.dispatch("up", false); // Play → the scrubber
    expect(t.focused()).toBe("scrub");
    t.app.dispatch("up", false);
    expect(t.osd()).toBe(false);
    t.app.pop();
  });

  it("quick presses add up to one seek, which lands 700 ms after the last key-up", () => {
    const t = mount();
    const start = t.pos();
    t.app.dispatch("up", false);
    t.app.dispatch("right", false);
    t.app.dispatchUp("right");
    vi.advanceTimersByTime(300);
    t.app.dispatch("right", false);
    t.app.dispatchUp("right");
    expect(t.preview()).toBe(start + 20_000); // the target: two steps
    vi.advanceTimersByTime(600);
    expect(t.pos()).toBe(start + 20_000); // (shown as the target while scrubbing)
    vi.advanceTimersByTime(200); // 700 ms after the key-up: one seek
    // landed: the position follows playback from the target
    expect(t.pos()).toBeGreaterThanOrEqual(start + 20_000);
    expect(t.pos()).toBeLessThan(start + 22_000);
    t.app.pop();
  });

  it("OK on the scrubber lands a pending scrub at once", () => {
    const t = mount();
    const start = t.pos();
    t.app.dispatch("up", false);
    t.app.dispatch("left", false);
    t.app.dispatch("ok", false);
    expect(t.paused()).toBe(false); // OK committed the scrub, it didn't pause
    vi.advanceTimersByTime(10);
    expect(t.pos()).toBeLessThanOrEqual(start - 10_000 + 1000);
    t.app.pop();
  });

  it("a held key glides and lands 120 ms after its release", () => {
    const t = mount();
    const start = t.pos();
    t.app.dispatch("up", false);
    t.app.dispatch("right", false);
    for (let i = 0; i < 20; i++) { vi.advanceTimersByTime(50); t.app.dispatch("right", true); } // 1 s of key repeats
    vi.advanceTimersByTime(50);
    t.app.dispatchUp("right");
    const target = t.preview();
    expect(target).toBeGreaterThan(start + 10_000); // the first step + the glide (40 s per s before 3 s)
    expect(target).toBeLessThan(start + 10_000 + 60_000);
    vi.advanceTimersByTime(100);
    expect(Math.abs(t.pos() - target)).toBeLessThanOrEqual(1000); // not landed yet: the target shows
    vi.advanceTimersByTime(60);
    expect(t.pos()).toBeGreaterThanOrEqual(target - 1000);
    t.app.pop();
  });

  it("⏩ on the controls: quick OKs add their steps, one seek", () => {
    const t = mount();
    const start = t.pos();
    t.app.dispatch("right", false); // Play → ⏩
    expect(t.focused()).toBe("fwd");
    t.app.dispatch("ok", false);
    vi.advanceTimersByTime(300);
    t.app.dispatch("ok", false);
    expect(t.pos()).toBe(start + 20_000);
    vi.advanceTimersByTime(800);
    expect(t.pos()).toBeGreaterThanOrEqual(start + 20_000);
    expect(t.pos()).toBeLessThan(start + 22_000);
    t.app.pop();
  });

  it("the remote's Next key plays the next episode", () => {
    const t = mount("northern-static:s1e2");
    expect(t.root.querySelector(".osd-sub")!.textContent).toMatch(/^S1 · E2 · /);
    t.app.dispatch("next", false);
    vi.advanceTimersByTime(10);
    expect(t.root.querySelector(".osd-sub")!.textContent).toMatch(/^S1 · E3 · /);
    t.app.pop();
  });

  it("Next / track keys: Tizen, webOS and keyboard codes map to next", () => {
    expect(actionOf(10233)).toBe("next");
    expect(actionOf(425)).toBe("next");
    expect(actionOf(176)).toBe("next");
  });

  it("the sleep timer's end: the volume fades over the last 10 s, then playback pauses and goes Home", () => {
    const t = mount("paper-lanterns", 0);
    const video = t.root.querySelector("video") as HTMLVideoElement;
    // Sleep chip → the sheet → "30 minutes"
    for (let i = 0; i < 4; i++) t.app.dispatch("left", false); // Play → ⏪ → Quality → Speed → Sleep
    expect(t.focused()).toBe("sleep");
    t.app.dispatch("ok", false);
    t.app.dispatch("down", false);
    t.app.dispatch("down", false);
    t.app.dispatch("ok", false);
    vi.advanceTimersByTime(30 * 60_000 - 5_000); // 5 s left: half way down the fade (t²)
    expect(video.volume).toBeGreaterThan(0.15);
    expect(video.volume).toBeLessThan(0.35);
    expect(t.app.depth).toBe(2);
    vi.advanceTimersByTime(5_000); // run out: paused, the OSD fades, then Home (400 ms)
    expect(t.app.depth).toBe(2);
    vi.advanceTimersByTime(1_500);
    expect(t.app.depth).toBe(1);
  });
});

describe("quality (OSD → Quality)", () => {
  afterEach(() => { vi.useRealTimers(); document.body.innerHTML = ""; });

  it("the chip opens the sheet on the file; a lower step shows on the chip and the tech line, Original goes back", () => {
    const t = mount("paper-lanterns", 0);
    const chip = t.root.querySelector('[data-slot="quality"]') as HTMLElement;
    const label = () => chip.querySelector(".pc-label")!.textContent;
    const file = label();
    for (let i = 0; i < 2; i++) t.app.dispatch("left", false); // Play → ⏪ → Quality
    expect(t.focused()).toBe("quality");
    t.app.dispatch("ok", false);
    const rows = Array.from(t.root.querySelectorAll(".sleep-panel .sheet-row"));
    expect(rows[0].textContent).toContain("Original");
    expect(rows.map((r) => !!r.querySelector(".sr-check.on")).indexOf(true)).toBe(0);
    expect(t.root.querySelector(".sleep-panel .wt-hint")!.textContent).toBe(`Now: Original · ${file}Only for this title and its next episodes`);
    for (let i = 1; i < rows.length; i++) t.app.dispatch("down", false);
    t.app.dispatch("ok", false);
    expect([label(), chip.classList.contains("accent")]).toEqual(["480p", true]);
    expect(t.root.querySelector(".osd-tech")!.textContent).toContain("Transcode");
    vi.advanceTimersByTime(300);
    t.app.dispatch("ok", false); // the sheet again, on the pick
    t.app.dispatch("up", true);
    for (let i = 1; i < rows.length; i++) t.app.dispatch("up", false);
    t.app.dispatch("ok", false);
    expect([label(), chip.classList.contains("accent")]).toEqual([file, false]);
    t.app.pop();
  });
});

describe("playback speed (OSD → Speed)", () => {
  afterEach(() => { vi.useRealTimers(); document.body.innerHTML = ""; });
  const chip = (t: ReturnType<typeof mount>) => t.root.querySelector('[data-slot="speed"]') as HTMLElement;
  const label = (t: ReturnType<typeof mount>) => chip(t).querySelector(".pc-label")!.textContent;

  it("the chip opens the sheet on the current speed; a choice applies at once and shows on the chip", () => {
    const t = mount("paper-lanterns", 0);
    expect(label(t)).toBe("1×");
    expect(chip(t).classList.contains("accent")).toBe(false);
    for (let i = 0; i < 3; i++) t.app.dispatch("left", false); // Play → ⏪ → Quality → Speed
    expect(t.focused()).toBe("speed");
    t.app.dispatch("ok", false);
    const rows = Array.from(t.root.querySelectorAll(".sleep-panel .sheet-row"));
    expect(rows.map((r) => r.querySelector(".sr-check.on") ? 1 : 0)).toEqual([0, 1, 0, 0, 0, 0]);
    for (let i = 0; i < 4; i++) t.app.dispatch("down", false); // → 2×
    t.app.dispatch("ok", false);
    expect(label(t)).toBe("2×");
    expect(chip(t).classList.contains("accent")).toBe(true);
    const p0 = t.pos();
    vi.advanceTimersByTime(10_000);
    t.app.dispatch("down", false); // the OSD again (its times only move while it shows)
    expect(t.pos() - p0).toBeGreaterThanOrEqual(19_000);
    t.app.pop();
  });

  it("< / > step it, say so, and stop at the ends", () => {
    const t = mount("paper-lanterns", 0);
    t.app.dispatch("faster", false);
    expect(label(t)).toBe("1.25×");
    expect(t.root.querySelector(".p-notice")!.textContent).toBe("Speed 1.25×");
    t.app.dispatch("faster", true); // held: one step
    expect(label(t)).toBe("1.25×");
    for (let i = 0; i < 5; i++) t.app.dispatch("slower", false);
    expect(label(t)).toBe("0.75×");
    t.app.pop();
  });

  it("the end-of-title sleep timer runs out with the title, not later", () => {
    const t = mount("paper-lanterns", 0);
    for (let i = 0; i < 4; i++) t.app.dispatch("faster", false); // 2×
    expect(label(t)).toBe("2×");
    for (let i = 0; i < 4; i++) t.app.dispatch("left", false);
    t.app.dispatch("ok", false);
    for (let i = 0; i < 6; i++) t.app.dispatch("down", false); // the last row: end of this title
    t.app.dispatch("ok", false);
    vi.advanceTimersByTime(t.item.durationMs! / 2 + 5_000);
    expect(t.app.depth).toBe(1);
  });
});

describe("Direct Stream (Android PlayMethod.DIRECT_STREAM)", () => {
  function session(media: MediaItem["media"], o: { directStream?: boolean; caps?: string[] } = {}) {
    const engine = { load: () => undefined, name: "html5" } as unknown as Engine;
    const api = { kind: "jellyfin", cfg: { baseUrl: "http://s" }, directUrl: () => "http://s/f", hlsUrl: () => "http://s/hls", stopTranscode: async () => undefined } as unknown as MediaServerApi;
    const s = new PlaybackSession({
      item: { key: "jellyfin:s:1", kind: "jellyfin", serverId: "s", serverName: "s", id: "1", type: "movie", title: "T", media } as MediaItem,
      api, engine, sync: false, directPlay: true, transcode: true, withCaps: (u) => u,
      stream: { directStream: o.directStream !== false }, capReasons: o.caps ?? [],
      position: () => 0, paused: () => false, subtitleIndex: () => undefined, say: () => undefined,
    });
    s.open(0);
    s.error(true); // the TV can't open the file: the server's HLS
    return s;
  }

  it("the server keeps H.264 / HEVC video when allowed; caps or other codecs re-encode", () => {
    expect(session({ videoCodec: "HEVC" }).method).toBe("DirectStream");
    expect(session({ videoCodec: "H.264" }).method).toBe("DirectStream");
    expect(session({ videoCodec: "HEVC" }, { directStream: false }).method).toBe("Transcode");
    expect(session({ videoCodec: "VC1" }).method).toBe("Transcode");
  });
});

describe("computer keyboard in the browser player (platform.ts playerKeyAction)", () => {
  afterEach(() => { setDesktopKeys(false); vi.useRealTimers(); document.body.innerHTML = ""; });

  it("maps Space / K, J / L, M, F and Shift+N; nothing with Ctrl / Cmd / Alt", () => {
    expect(playerKeyAction(KB.SPACE)).toBe("playpause");
    expect(playerKeyAction(KB.K)).toBe("playpause");
    expect(playerKeyAction(KB.J)).toBe("rw");
    expect(playerKeyAction(KB.L)).toBe("ff");
    expect(playerKeyAction(KB.M)).toBe("mute");
    expect(playerKeyAction(KB.F)).toBe("fullscreen");
    expect(playerKeyAction(KB.N)).toBeNull();
    expect(playerKeyAction(KB.N, { shift: true })).toBe("next");
    expect(playerKeyAction(KB.COMMA, { shift: true })).toBe("slower");
    expect(playerKeyAction(KB.PERIOD, { shift: true })).toBe("faster");
    expect(playerKeyAction(KB.COMMA)).toBeNull();
    expect(playerKeyAction(KB.PERIOD, { shift: true, ctrl: true })).toBeNull();
    expect(playerKeyAction(KB.SPACE, { ctrl: true })).toBeNull();
    expect(playerKeyAction(KB.L, { meta: true })).toBeNull();
    expect(playerKeyAction(KB.K, { alt: true })).toBeNull();
    expect(playerKeyAction(65)).toBeNull(); // A: not a shortcut
  });

  it("Space plays / pauses; J / L seek a step back / forward", () => {
    const t = mount();
    const p0 = t.pos();
    t.app.dispatch(playerKeyAction(KB.SPACE)!, false);
    expect(t.paused()).toBe(true);
    t.app.dispatch(playerKeyAction(KB.SPACE)!, false);
    expect(t.paused()).toBe(false);
    t.app.dispatch(playerKeyAction(KB.L)!, false);
    t.app.dispatchUp(playerKeyAction(KB.L)!);
    vi.advanceTimersByTime(800);
    expect(t.pos()).toBeGreaterThanOrEqual(p0 + 10_000);
    const p1 = t.pos();
    t.app.dispatch(playerKeyAction(KB.J)!, false);
    t.app.dispatchUp(playerKeyAction(KB.J)!);
    vi.advanceTimersByTime(800);
    expect(t.pos()).toBeLessThan(p1);
    t.app.pop();
  });

  it("a computer: ← / → seek with the controls up, until ↓ / ↑ move into them (a TV walks them)", () => {
    setDesktopKeys(true);
    const t = mount();
    t.app.dispatch("back", false); // the OSD hides
    t.app.dispatch("ok", false); // pause: the controls come up, focus on Play, no ↑ / ↓ yet
    expect(t.osd()).toBe(true);
    t.app.dispatch("right", false); // seeks instead of moving the focus
    expect(t.focused()).toBe("scrub");
    t.app.dispatchUp("right");
    vi.advanceTimersByTime(800);
    t.app.dispatch("down", false); // into the controls row
    const at = t.focused();
    t.app.dispatch("right", false); // now ← / → walk the controls
    expect(t.focused()).not.toBe("scrub");
    expect(t.focused()).not.toBe(at);
    t.app.pop();
  });

  it("M mutes and unmutes with a notice", () => {
    const t = mount();
    t.app.dispatch("mute", false);
    expect(t.root.querySelector(".player")!.textContent).toContain("Muted");
    vi.advanceTimersByTime(3000);
    t.app.dispatch("mute", false);
    expect(t.root.querySelector(".player")!.textContent).toContain("Sound on");
    t.app.pop();
  });
});
