import { readFileSync } from "node:fs";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Track } from "../src/music/model";
import { MusicPlayer, type PlayState } from "../src/music/player";
import type { MusicSource } from "../src/music/source";
import { musicSilences, shouldChime, VOLUMES } from "../src/navSound";

describe("navigation chime (as Android's NavSound)", () => {
  it("sounds only for a user move within 400 ms, at most every 90 ms, and only when on", () => {
    expect(shouldChime(true, 1000, 900, 0)).toBe(true);
    expect(shouldChime(true, 1000, 500, 0)).toBe(false); // no arrow pressed lately (load / programmatic focus)
    expect(shouldChime(true, 1000, 990, 950)).toBe(false); // key repeat faster than 90 ms
    expect(shouldChime(true, 1000, 990, 910)).toBe(true);
    expect(shouldChime(false, 1000, 990, 0)).toBe(false);
  });

  it("uses Android's volume levels", () => {
    expect(VOLUMES).toEqual({ low: 0.3, medium: 0.55, high: 0.85 });
  });
});

describe("music and the chime: the shared cases", () => {
  const { cases } = JSON.parse(readFileSync(join(__dirname, "../../../spec/cases/nav-sound.json"), "utf8")) as { cases: Array<{ name: string; state: PlayState; muted: boolean; expect: boolean }> };
  for (const c of cases) it(c.name, () => expect(musicSilences(c.state, c.muted)).toBe(c.expect));
});

describe("music and the chime, as heard", () => {
  class FakeAudio {
    src = ""; volume = 1; muted = false; preload = ""; currentTime = 0; duration = 100; ended = false;
    onplaying: (() => void) | null = null; onwaiting: (() => void) | null = null; onended: (() => void) | null = null;
    play(): Promise<void> { if (this.onplaying) this.onplaying(); return Promise.resolve(); }
    pause(): void { /* */ } load(): void { /* */ } removeAttribute(): void { /* */ } addEventListener(): void { /* */ }
  }
  let started = 0, stopped = 0, live: Array<{ onended?: () => void }> = [];
  /** How fast the device plays: 1 = as it should. */
  let speed = 1, context: FakeContext;
  class FakeContext {
    state = "running"; destination = {}; private at = performance.now(); private was = 0;
    constructor() { context = this; }
    get currentTime(): number { const t = performance.now(); if (this.state === "running") this.was += ((t - this.at) / 1000) * speed; this.at = t; return this.was; }
    suspend(): Promise<void> { void this.currentTime; this.state = "suspended"; return Promise.resolve(); }
    resume(): Promise<void> { void this.currentTime; this.state = "running"; return Promise.resolve(); }
    decodeAudioData(_: ArrayBuffer, ok: (b: unknown) => void): void { ok({}); }
    createGain(): unknown { return { gain: { value: 0 }, connect: () => undefined }; }
    createBufferSource(): unknown { const s = { connect: () => undefined, start: () => { started++; }, stop: () => { stopped++; }, onended: undefined }; live.push(s); return s; }
  }
  class FakeXhr {
    status = 200; response = new ArrayBuffer(1); onload: (() => void) | null = null;
    open(): void { /* */ } send(): void { if (this.onload) this.onload(); }
  }
  const songs = ["a", "b", "c"].map((id): Track => ({ type: "track", refs: [{ kind: "plex", serverId: "s", id }], title: id, artist: "A", album: "B", durationMs: 100_000 }));
  const source = { kind: "plex", serverId: "s", stream: (t: Track) => Promise.resolve({ url: t.title, converted: false }), available: () => Promise.resolve(true) } as unknown as MusicSource;
  const flush = async (): Promise<void> => { for (let i = 0; i < 30; i++) await Promise.resolve(); };

  let nav: typeof import("../src/navSound"), p: MusicPlayer, els: FakeAudio[];
  /** One arrow press that moves the focus: did it sound? */
  const heard = (): boolean => { const n = started; vi.advanceTimersByTime(1000); nav.markUserMove(); nav.navChime(); return started > n; };

  beforeEach(async () => {
    vi.resetModules(); // the sound's own state starts anew
    vi.useFakeTimers({ now: 1_000_000 });
    vi.stubGlobal("AudioContext", FakeContext); vi.stubGlobal("XMLHttpRequest", FakeXhr);
    started = stopped = 0; els = []; live = [];
    nav = await import("../src/navSound");
    p = new MusicPlayer({ audio: () => { const a = new FakeAudio(); els.push(a); return a as unknown as HTMLAudioElement; }, sources: () => [source], blocked: () => false, reports: () => false, ahead: false });
    nav.followMusic(p);
    speed = 1;
  });
  /** Arrow presses for [ms]; how many sounded? */
  const moving = (ms: number): number => { const n = started; for (let t = 0; t < ms; t += 250) { nav.markUserMove(); nav.navChime(); vi.advanceTimersByTime(250); } return started - n; };
  afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals(); });

  it("silent while it plays or buffers, back when it is paused or stopped", async () => {
    moving(2000);
    expect(heard()).toBe(true);
    p.play(songs, 0, false);
    expect(heard()).toBe(false); // starting
    await flush();
    expect([p.state, heard()]).toEqual(["playing", false]);
    els[0].onwaiting!();
    expect([p.state, heard()]).toEqual(["loading", false]);
    p.pause();
    expect(heard()).toBe(true);
    p.resume();
    expect(heard()).toBe(false);
    p.stop();
    expect(heard()).toBe(true);
  });
  it("a song change lets none through, at any moment of it", async () => {
    moving(2000);
    p.play(songs, 0, false);
    await flush();
    const slips: string[] = [];
    p.listen((e) => { if (heard()) slips.push(e); });
    p.next(); await flush();
    p.prev(); await flush();
    els.forEach((a) => a.onended && a.onended()); await flush();
    p.jump(2); await flush();
    p.play(songs, 1, false); await flush();
    expect([p.state, slips]).toEqual(["playing", []]);
  });
  it("muted, by either way of muting or the volume at 0: back; with the sound on again: silent", async () => {
    moving(2000);
    p.play(songs, 0, false);
    await flush();
    p.hush(true); expect(heard()).toBe(true);
    p.hush(false); expect(heard()).toBe(false);
    p.setVolume(0.5, true); expect(heard()).toBe(true);
    p.setVolume(0); expect(heard()).toBe(true);
    p.setVolume(0.5); expect(heard()).toBe(false);
  });
  it("one still waiting or sounding when the music starts is ended", () => {
    moving(2000);
    vi.advanceTimersByTime(5000); live.forEach((s) => s.onended && s.onended()); live = [];
    heard();
    expect(stopped).toBe(0);
    p.play(songs, 0, false);
    expect(stopped).toBe(1);
  });
  it("the setting stays the user's: off is off without music too", () => {
    moving(2000);
    nav.configureNavSound(false, "medium");
    expect(heard()).toBe(false);
    p.play(songs, 0, false); p.stop();
    expect(heard()).toBe(false);
  });

  it("quiet until the output is known to run right, then from the next move on", () => {
    expect(moving(1000)).toBe(0);
    expect(moving(2000)).toBeGreaterThan(4);
  });
  it("a slow output: no chime, one under way ends, and Settings says why; back after it has recovered", () => {
    moving(2000);
    expect(nav.soundTrouble()).toBeNull();
    const told: Array<string | null> = [];
    nav.soundTrouble(() => told.push(nav.soundTrouble()));
    speed = 0.618;
    moving(2500);
    expect(stopped).toBeGreaterThan(0);
    expect(moving(5000)).toBe(0);
    expect(told).toEqual(["This TV's sound output is running slow right now. Restarting the TV usually helps."]);
    speed = 1;
    moving(4000);
    expect(moving(1000)).toBeGreaterThan(0);
    expect(told[1]).toBeNull();
  });
  it("without a move the context sleeps and nothing is measured; the next move's chime sounds", () => {
    moving(2000);
    vi.advanceTimersByTime(11_000);
    expect([context.state, vi.getTimerCount()]).toEqual(["suspended", 0]);
    expect(moving(250)).toBe(1);
    expect(context.state).toBe("running");
  });
  it("back from being hidden it is measured anew", () => {
    moving(2000);
    const hide = (on: boolean): void => { Object.defineProperty(document, "hidden", { value: on, configurable: true }); document.dispatchEvent(new Event("visibilitychange")); };
    hide(true); hide(false);
    expect(moving(1000)).toBe(0);
    expect(moving(2000)).toBeGreaterThan(0);
  });
  it("the sample in Settings waits for the first measurement, and is not played on a slow output", () => {
    nav.previewChime("low");
    expect(started).toBe(0);
    vi.advanceTimersByTime(2000);
    expect(started).toBe(1);
    speed = 0.618;
    vi.advanceTimersByTime(3000);
    nav.previewChime("low");
    vi.advanceTimersByTime(3000);
    expect(started).toBe(1);
  });
});
