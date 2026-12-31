/**
 * The subtitle picked for a title is remembered (off included) and restored when the title opens
 * again — savedSubtitles.ts storage, and the player end to end on a Jellyfin title (fetch fakes;
 * the <video>'s text tracks faked, jsdom has none). Android: SubtitleChoiceBook / TrackPicker.
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import type { MediaItem } from "../src/model";
import { choiceKey, rememberChoice, savedChoice } from "../src/savedSubtitles";
import { playerScreen } from "../src/screens/player";
import type { KV } from "../src/store";

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));
const reply = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { "Content-Type": "application/json" } });

function memKv(): KV & { data: Record<string, string> } {
  const data: Record<string, string> = {};
  return { data, getItem: (k: string) => (k in data ? data[k] : null), setItem: (k: string, v: string) => { data[k] = v; }, removeItem: (k: string) => { delete data[k]; } } as KV & { data: Record<string, string> };
}

describe("saved subtitle choices (storage)", () => {
  it("per title and version; another version's choice as the fallback; off kept as a choice", () => {
    const kv = memKv();
    expect(savedChoice("jellyfin:s:1", "a", kv)).toBeNull();
    rememberChoice("jellyfin:s:1", "a", { id: "3", language: "eng", at: 10 }, kv);
    rememberChoice("jellyfin:s:1", "b", { off: true, at: 20 }, kv);
    expect(savedChoice("jellyfin:s:1", "a", kv)).toEqual({ choice: { id: "3", language: "eng", at: 10 }, sameSource: true });
    expect(savedChoice("jellyfin:s:1", "b", kv)).toEqual({ choice: { off: true, at: 20 }, sameSource: true });
    // a third version: the newest choice of the title, its ids not trusted
    expect(savedChoice("jellyfin:s:1", "c", kv)).toEqual({ choice: { off: true, at: 20 }, sameSource: false });
    expect(savedChoice("jellyfin:s:10", "a", kv)).toBeNull(); // not a prefix match on another title
    expect(choiceKey("plex:p:9", null)).toBe("plex:p:9|");
  });

  it("keeps the most recent 300", () => {
    const kv = memKv();
    for (let i = 0; i < 305; i++) rememberChoice(`k:${i}`, null, { off: true, at: i }, kv);
    const all = JSON.parse(kv.data["lumenplay.subtitleChoices.v1"]);
    expect(Object.keys(all)).toHaveLength(300);
    expect(all["k:0|"]).toBeUndefined();
    expect(all["k:304|"]).toBeDefined();
  });

  it("unreadable storage never throws", () => {
    const kv = memKv();
    kv.data["lumenplay.subtitleChoices.v1"] = "{oops";
    expect(savedChoice("a", "b", kv)).toBeNull();
    rememberChoice("a", "b", { off: true, at: 1 }, kv);
    expect(savedChoice("a", "b", kv)?.choice.off).toBe(true);
  });
});

// ── the player ─────────────────────────────────────────────────────────────────────────────
const BASE = "http://192.168.0.20:8096";
const item = {
  key: "jellyfin:s1:item-9", id: "item-9", kind: "jellyfin", serverId: "s1", serverName: "Thia", mediaSourceId: "src-1",
  title: "Movie", type: "movie", providerIds: {}, durationMs: 6_000_000,
  media: { audioLanguage: "eng", subtitles: [{ id: "2", codec: "srt", language: "eng" }, { id: "3", codec: "srt", language: "ger" }] },
} as unknown as MediaItem;

interface FakeTrack { kind: string; label: string; language: string; mode: string; oncuechange?: unknown; cues?: unknown[]; activeCues?: unknown[] }

beforeEach(() => {
  vi.spyOn(HTMLMediaElement.prototype, "play").mockImplementation(() => Promise.resolve());
  vi.spyOn(HTMLMediaElement.prototype, "load").mockImplementation(() => undefined);
  vi.spyOn(HTMLMediaElement.prototype, "pause").mockImplementation(() => undefined);
});
afterEach(() => { vi.unstubAllGlobals(); vi.restoreAllMocks(); localStorage.clear(); });

/** A player on [item] whose <video> lists English + German embedded subtitles; reports are logged. */
async function open(): Promise<{ app: App; root: HTMLElement; tracks: FakeTrack[]; reports: Array<Record<string, unknown>> }> {
  const reports: Array<Record<string, unknown>> = [];
  vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
    if (url.indexOf("/Sessions/Playing") >= 0) { reports.push(JSON.parse(String(init?.body))); return new Response(null, { status: 204 }); }
    if (url.indexOf("/Users/u1/Items/item-9?Fields=MediaSources") >= 0) {
      return reply({ MediaSources: [{ Id: "src-1", MediaStreams: [{ Type: "Subtitle", Index: 2, Codec: "srt", Language: "eng" }, { Type: "Subtitle", Index: 3, Codec: "srt", Language: "ger" }] }] });
    }
    return reply({}, 404);
  });
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?nodemo");
  app.store.save({ kind: "jellyfin", baseUrl: BASE, token: "tok", userId: "u1", serverId: "s1", serverName: "Thia", userName: "r" });
  app.reset({ el: document.createElement("div"), action: () => false });
  app.push(playerScreen(app, item, 0));
  const video = root.querySelector("video") as HTMLVideoElement;
  const tracks: FakeTrack[] = [
    { kind: "subtitles", label: "English", language: "eng", mode: "disabled" },
    { kind: "subtitles", label: "Deutsch", language: "ger", mode: "disabled" },
  ];
  Object.defineProperty(video, "textTracks", { value: tracks, configurable: true });
  await wait(20);
  video.dispatchEvent(new Event("playing")); // first frames: the track prefs apply
  await wait(5);
  return { app, root, tracks, reports };
}

/** OSD → Subtitles chip → the sheet; returns its rows ("Off", tracks…, "Timing" with one on, "Search online…"). */
function sheet(app: App, root: HTMLElement): HTMLElement[] {
  app.dispatch("ok", false);
  for (let i = 0; i < 3; i++) app.dispatch("right", false); // Play → ⏩ → Audio → Subtitles
  app.dispatch("ok", false);
  return Array.prototype.slice.call(root.querySelectorAll(".track-panel .tp-col:last-child .sheet-row"));
}

describe("player: the subtitle picked for a title comes back", () => {
  it("with nothing saved, Settings decide (Preferred language, the TV's English: English)", async () => {
    const { app, tracks, reports } = await open();
    expect(tracks.map((t) => t.mode)).toEqual(["hidden", "disabled"]);
    expect(reports[0].SubtitleStreamIndex).toBe(2);
    app.pop();
  });

  it("a pick is remembered, shown again on the next open, and reported with its server index", async () => {
    let p = await open();
    const rows = sheet(p.app, p.root);
    expect(rows.map((r) => r.querySelector(".sr-label")!.textContent)).toEqual(["Off", "English", "Deutsch", "Timing", "Search online…"]);
    // the sheet opens on the track shown (English, picked by Settings): one down is Deutsch
    p.app.dispatch("down", false);
    p.app.dispatch("ok", false); // Deutsch
    expect(p.tracks.map((t) => t.mode)).toEqual(["disabled", "hidden"]);
    const saved = savedChoice(item.key, "src-1");
    expect(saved?.choice).toMatchObject({ id: "1", language: "ger", title: "Deutsch" });
    await wait(5);
    // the pick went to Jellyfin at once: SubtitleStreamIndex = the server's index of the German stream
    expect(p.reports[p.reports.length - 1].SubtitleStreamIndex).toBe(3);
    p.app.pop();
    p = await open(); // the title again (the app restarted: only storage carries over)
    expect(p.tracks.map((t) => t.mode)).toEqual(["disabled", "hidden"]);
    expect(p.reports[0].SubtitleStreamIndex).toBe(3); // the start report says so too
    p.app.pop();
  });

  it("Timing: shifts the subtitle on screen at once, per track, and comes back with the title", async () => {
    let p = await open();
    const video = p.root.querySelector("video") as HTMLVideoElement;
    video.currentTime = 10;
    p.tracks[0].cues = [{ startTime: 5, endTime: 9.95, text: "before" }, { startTime: 10.05, endTime: 12, text: "next" }];
    p.tracks[0].activeCues = [];
    const cue = () => (p.root.querySelector(".sub-cues")!.textContent ?? "").trim();
    const rows = sheet(p.app, p.root);
    expect(rows[3].textContent).toContain("In sync");
    p.app.dispatch("down", false); p.app.dispatch("down", false); // English → Deutsch → Timing
    p.app.dispatch("ok", false);
    const panel = () => p.root.querySelector(".pp-layer.in .timing-panel, .timing-panel") as HTMLElement | null;
    expect(panel()).not.toBeNull();
    expect(p.root.querySelector(".player")!.classList.contains("timing-on")).toBe(true);
    p.app.dispatch("right", false);
    expect(panel()!.textContent).toContain("+0.1 s");
    expect(cue()).toBe("before"); // later: the one just over is due again
    p.app.dispatch("left", false); p.app.dispatch("left", false);
    expect(panel()!.textContent).toContain("−0.1 s");
    expect(cue()).toBe("next"); // earlier: the next one already
    p.app.dispatch("back", false); // to the sheet, on the Timing row
    await wait(200); // (the panels before it have faded out)
    expect(p.root.querySelector(".player")!.classList.contains("timing-on")).toBe(false);
    expect(p.root.querySelector(".track-panel .sheet-row.focused")!.textContent).toContain("−0.1 s");
    p.app.dispatch("up", false);
    p.app.dispatch("ok", false); // Deutsch: its own offset, none
    await wait(200);
    p.app.dispatch("ok", false); // (the controls are still up, on the Subtitles chip)
    expect(p.root.querySelectorAll(".tp-col:last-child .sheet-row")[3].textContent).toContain("In sync");
    p.app.dispatch("up", false);
    p.app.dispatch("ok", false); // English again
    expect(savedChoice(item.key, "src-1")?.choice).toMatchObject({ id: "0", offsets: [{ id: "0", language: "eng", ms: -100 }] });
    p.app.pop();
    p = await open();
    expect(sheet(p.app, p.root)[3].textContent).toContain("−0.1 s");
    p.app.pop();
  });

  it("Timing: a change is saved when the player closes, Reset forgets it, OK leaves", async () => {
    let p = await open();
    sheet(p.app, p.root);
    p.app.dispatch("down", false); p.app.dispatch("down", false); p.app.dispatch("ok", false);
    p.app.dispatch("right", false);
    p.app.dispatch("ok", false); // done
    expect(p.root.querySelector(".player")!.classList.contains("timing-on")).toBe(false);
    p.app.pop(); // at once: before the delayed save
    expect(savedChoice(item.key, "src-1")?.choice.offsets?.[0].ms).toBe(100);
    p = await open();
    sheet(p.app, p.root);
    p.app.dispatch("down", false); p.app.dispatch("down", false); p.app.dispatch("ok", false);
    p.app.dispatch("down", false); p.app.dispatch("ok", false); // Reset
    expect(p.root.querySelector(".timing-panel")!.textContent).toContain("In sync");
    p.app.pop();
    expect(savedChoice(item.key, "src-1")?.choice.offsets).toBeUndefined();
  });

  it("\"Off\" is a choice too: it beats Settings that would show one", async () => {
    rememberChoice(item.key, "src-1", { off: true, at: 1 });
    const p = await open();
    expect(p.tracks.map((t) => t.mode)).toEqual(["disabled", "disabled"]);
    expect(p.reports[0].SubtitleStreamIndex).toBe(-1);
    p.app.pop();
  });

  it("restores by language when the stream moved (indexes shifted)", async () => {
    rememberChoice(item.key, "src-1", { id: "0", language: "ger", title: "Deutsch", at: 1 }); // was first, now second
    const p = await open();
    expect(p.tracks.map((t) => t.mode)).toEqual(["disabled", "hidden"]);
    p.app.pop();
  });
});
