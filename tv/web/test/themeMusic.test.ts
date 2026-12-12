/**
 * Theme music on Details (Android data/ThemeMusic.kt + ThemeMusicEffect.kt): settle, quiet
 * fade-in, the same show keeps playing, fade-out after a grace when leaving, quick fade for the
 * player, silence while it is up, stop at once in the background, no start before a user
 * gesture, refused play() dropped quietly. A fake <audio> element and fake timers; no network.
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App, type Screen } from "../src/app";
import type { MediaItem } from "../src/model";
import { P, withPref } from "../src/prefs";
import { FADE_IN_MS, FADE_OUT_MS, FADE_PLAYBACK_MS, installThemeMusic, LEAVE_GRACE_MS, SETTLE_MS, TARGET_VOLUME, ThemeMusic, type ThemeDeps } from "../src/themeMusic";

class FakeAudio {
  volume = 1; loop = true; preload = "";
  attrs: Record<string, string> = {};
  plays = 0; paused = true;
  playResult: () => Promise<void> = () => Promise.resolve();
  private ls: Record<string, Array<() => void>> = {};
  set src(v: string) { this.attrs.src = v; }
  get src(): string { return this.attrs.src ?? ""; }
  getAttribute(k: string): string | null { return k in this.attrs ? this.attrs[k] : null; }
  removeAttribute(k: string): void { delete this.attrs[k]; }
  play(): Promise<void> { this.plays++; this.paused = false; return this.playResult(); }
  pause(): void { this.paused = true; }
  load(): void { /* */ }
  addEventListener(t: string, f: () => void): void { (this.ls[t] = this.ls[t] || []).push(f); }
  fire(t: string): void { (this.ls[t] || []).forEach((f) => f()); }
}

function ep(id: string, seriesId: string | undefined, type: MediaItem["type"] = "episode"): MediaItem {
  return { key: `plex:m1:${id}`, kind: "plex", serverId: "m1", serverName: "S", id, type, title: id, seriesId, providerIds: {} };
}
const show = ep("10", undefined, "show");
const episode = ep("12", "10");
const movie = ep("20", undefined, "movie");

function setup(url: string | null = "http://plex/theme.mp3") {
  const audio = new FakeAudio();
  const resolve = vi.fn((_: MediaItem) => Promise.resolve(url));
  const deps: ThemeDeps = { resolve, audio: () => audio as unknown as HTMLAudioElement };
  return { audio, resolve, deps };
}

/** Advance fake time and let resolved promises run. */
async function tick(ms: number): Promise<void> { await vi.advanceTimersByTimeAsync(ms); }

describe("ThemeMusic", () => {
  beforeEach(() => { vi.useFakeTimers(); });
  afterEach(() => { vi.useRealTimers(); });

  it("starts after the settle delay, quietly, faded in, never looped", async () => {
    const { audio, resolve, deps } = setup();
    const m = new ThemeMusic(deps);
    m.gesture();
    m.want(show);
    await tick(SETTLE_MS - 10);
    expect(resolve).not.toHaveBeenCalled();
    await tick(20);
    expect(audio.plays).toBe(1);
    expect(audio.loop).toBe(false);
    expect(audio.src).toBe("http://plex/theme.mp3");
    expect(audio.volume).toBeLessThan(0.1);
    await tick(FADE_IN_MS / 2);
    expect(audio.volume).toBeGreaterThan(0.1);
    expect(audio.volume).toBeLessThan(TARGET_VOLUME);
    await tick(FADE_IN_MS);
    expect(audio.volume).toBeCloseTo(TARGET_VOLUME, 5);
  });

  it("the same show keeps playing (no restart) across its show / episode pages", async () => {
    const { audio, resolve, deps } = setup();
    const m = new ThemeMusic(deps);
    m.gesture();
    m.want(show);
    await tick(SETTLE_MS + FADE_IN_MS + 100);
    m.leave(show);
    m.want(episode);
    await tick(LEAVE_GRACE_MS + FADE_OUT_MS + 500);
    expect(resolve).toHaveBeenCalledTimes(1);
    expect(audio.plays).toBe(1);
    expect(m.state.playing).toBe(true);
    expect(audio.volume).toBeCloseTo(TARGET_VOLUME, 5);
  });

  it("leaving fades out after a grace, then stops", async () => {
    const { audio, deps } = setup();
    const m = new ThemeMusic(deps);
    m.gesture();
    m.want(movie);
    await tick(SETTLE_MS + FADE_IN_MS + 100);
    m.leave(movie);
    await tick(LEAVE_GRACE_MS - 10);
    expect(audio.volume).toBeCloseTo(TARGET_VOLUME, 5);
    await tick(FADE_OUT_MS / 2);
    expect(audio.volume).toBeLessThan(TARGET_VOLUME);
    await tick(FADE_OUT_MS);
    expect(m.state).toEqual({ playing: false, key: null, volume: 0 });
    expect(audio.paused).toBe(true);
    expect(audio.getAttribute("src")).toBeNull();
  });

  it("another title stops the old theme at once and starts its own after the settle delay", async () => {
    const { audio, resolve, deps } = setup();
    const m = new ThemeMusic(deps);
    m.gesture();
    m.want(show);
    await tick(SETTLE_MS + 50);
    m.leave(show);
    m.want(movie);
    expect(audio.paused).toBe(true);
    await tick(SETTLE_MS + 50);
    expect(resolve).toHaveBeenCalledTimes(2);
    expect(m.state.key).toBe("plex:m1:20");
    expect(m.state.playing).toBe(true);
  });

  it("the player fades it out quickly and keeps it silent until it closes", async () => {
    const { resolve, deps } = setup();
    const m = new ThemeMusic(deps);
    m.gesture();
    m.want(show);
    await tick(SETTLE_MS + FADE_IN_MS + 100);
    m.stopForPlayback(true);
    await tick(FADE_PLAYBACK_MS + 50);
    expect(m.state.playing).toBe(false);
    m.want(show); // Details wanting while the player is up: waits
    await tick(SETTLE_MS * 2);
    expect(resolve).toHaveBeenCalledTimes(1);
    m.unblock(); // the player closed, Details is back: the theme starts again
    await tick(SETTLE_MS + 50);
    expect(resolve).toHaveBeenCalledTimes(2);
    expect(m.state.playing).toBe(true);
  });

  it("a page left before its theme started plays nothing", async () => {
    const { audio, deps } = setup();
    const m = new ThemeMusic(deps);
    m.gesture();
    m.want(movie);
    await tick(100);
    m.leave(movie);
    await tick(SETTLE_MS + LEAVE_GRACE_MS + 100);
    expect(audio.plays).toBe(0);
    expect(m.state.key).toBeNull();
  });

  it("waits for a user key / click before playing (browser autoplay rules)", async () => {
    const { audio, deps } = setup();
    const m = new ThemeMusic(deps);
    m.want(show);
    await tick(SETTLE_MS + 50);
    expect(audio.plays).toBe(0);
    m.gesture();
    expect(audio.plays).toBe(1);
  });

  it("a refused play() is dropped quietly; an ended theme isn't restarted on the same show", async () => {
    const { audio, deps } = setup();
    audio.playResult = () => Promise.reject(new Error("NotAllowedError"));
    const m = new ThemeMusic(deps);
    m.gesture();
    m.want(show);
    await tick(SETTLE_MS + 50);
    expect(m.state.playing).toBe(false);
    expect(audio.getAttribute("src")).toBeNull();

    audio.playResult = () => Promise.resolve();
    m.want(movie);
    await tick(SETTLE_MS + 50);
    expect(m.state.playing).toBe(true);
    audio.fire("ended");
    expect(m.state.playing).toBe(false);
    m.want(movie);
    await tick(SETTLE_MS + 50);
    expect(audio.plays).toBe(2); // no restart
  });

  it("no theme where the page can't set the volume (iOS Safari)", async () => {
    const { audio, deps } = setup();
    Object.defineProperty(audio, "volume", { get: () => 1, set: () => undefined });
    const m = new ThemeMusic(deps);
    m.gesture();
    m.want(show);
    await tick(SETTLE_MS + 50);
    expect(audio.plays).toBe(0);
  });

  it("no theme: nothing plays", async () => {
    const { audio, deps } = setup(null);
    const m = new ThemeMusic(deps);
    m.gesture();
    m.want(show);
    await tick(SETTLE_MS + 50);
    expect(audio.plays).toBe(0);
  });
});

describe("installThemeMusic (the app's screens)", () => {
  beforeEach(() => { vi.useFakeTimers(); localStorage.clear(); });
  afterEach(() => { vi.useRealTimers(); localStorage.clear(); });

  const screen = (extra: Partial<Screen> = {}): Screen => ({ el: document.createElement("div"), action: () => false, ...extra });
  const details = (item: MediaItem) => screen({ themeItem: () => item });

  function appWith(on: boolean) {
    const app = new App(document.createElement("div"), "");
    if (on) app.store.setSettings(withPref(app.store.settings(), P.THEME_MUSIC, true));
    const s = setup();
    const m = installThemeMusic(app, "", s.deps);
    m.gesture();
    app.reset(screen()); // Home
    return { app, m, ...s };
  }

  it("off (the default): Details plays nothing", async () => {
    const { app, resolve } = appWith(false);
    app.push(details(show));
    await tick(SETTLE_MS + 100);
    expect(resolve).not.toHaveBeenCalled();
  });

  it("on: Details plays; the same show's next Details keeps it; Back to Home fades it out", async () => {
    const { app, m, resolve } = appWith(true);
    app.push(details(show));
    await tick(SETTLE_MS + FADE_IN_MS + 100);
    expect(m.state.playing).toBe(true);
    app.push(details(episode));
    await tick(LEAVE_GRACE_MS + FADE_OUT_MS + 100);
    expect(m.state.playing).toBe(true);
    expect(resolve).toHaveBeenCalledTimes(1);
    app.pop();
    app.pop();
    await tick(LEAVE_GRACE_MS + FADE_OUT_MS + 100);
    expect(m.state.playing).toBe(false);
  });

  it("the player silences it; back on Details it starts again", async () => {
    const { app, m, resolve } = appWith(true);
    app.push(details(movie));
    await tick(SETTLE_MS + FADE_IN_MS + 100);
    app.push(screen({ playsVideo: true }));
    await tick(FADE_PLAYBACK_MS + 50);
    expect(m.state.playing).toBe(false);
    app.pop();
    await tick(SETTLE_MS + 100);
    expect(resolve).toHaveBeenCalledTimes(2);
    expect(m.state.playing).toBe(true);
  });

  it("the app going to the background stops it at once; back in front, Details plays again", async () => {
    const { app, m } = appWith(true);
    app.push(details(show));
    await tick(SETTLE_MS + FADE_IN_MS + 100);
    app.backgrounded();
    expect(m.state.playing).toBe(false);
    app.foregrounded();
    await tick(SETTLE_MS + 100);
    expect(m.state.playing).toBe(true);
  });

  it("Details switching to another server's copy restarts with that copy's theme", async () => {
    const { app, m, resolve } = appWith(true);
    let current: MediaItem = movie;
    app.push(screen({ themeItem: () => current }));
    await tick(SETTLE_MS + 100);
    current = { ...movie, kind: "jellyfin", serverId: "j1", key: "jellyfin:j1:20" };
    app.topChanged();
    await tick(SETTLE_MS + 100);
    expect(resolve).toHaveBeenCalledTimes(2);
    expect(m.state.key).toBe("jellyfin:j1:20");
  });
});
