/**
 * Theme music (Settings → Display → Theme music, on by default) on Details and on Home's
 * focused card — a port of Android's core ThemeController (core/playback/ThemeController.kt:
 * same constants, same tests) with ONE shared <audio> element as its output: quiet (35 % on Details, 10 % on Home),
 * faded in and out, never looped.
 *  - A screen on top [want]s a title's theme: Details after [SETTLE_MS], Home's focused card
 *    after [HOME_DWELL_MS] of focus resting there (each move restarts the wait — the debounce).
 *  - The same key (a show and its seasons / episodes, api/themeSongs.ts themeKey) keeps playing,
 *    no restart: card → card of one show, Home → that title's Details.
 *  - The song's natural end fades out over its last [END_FADE_MS] (never a hard cut).
 *  - Another key fades the current theme out while the new one waits.
 *  - [leave]: the screen went away — fade out after a short grace.
 *  - [stopForPlayback]: the player opens — a quick fade, silent until [unblock].
 *  - Lookups are cached per key ("no theme" included, network failures not); one at a time: a
 *    new want aborts the pending one.
 *
 * Web differences: the app going to the background stops it at once ([suspend]; a hidden page's
 * timers are throttled or frozen, so a fade can't be trusted there) — back in front, the screen
 * wants it again, as Android's ON_RESUME does. Browsers may refuse to start audio before the
 * user pressed a key or clicked: nothing starts until then ([gesture]; on a TV the remote always
 * came first) and a refused play() is dropped quietly. Where a page can't set an audio element's
 * volume (iOS Safari), there is no theme at all rather than one at full volume.
 */
import { kidsGate } from "./kidsState";
import type { App } from "./app";
import type { MediaItem } from "./model";
import { resolveTheme, themeKey } from "./api/themeSongs";
import { inLibrary } from "./library";
import { themeMusic as themeMusicOn } from "./prefs";

/** Details' theme volume. */
export const TARGET_VOLUME = 0.35;
/** Home's (the focused card) theme volume: quieter while browsing. */
export const HOME_VOLUME = 0.1;
export const SETTLE_MS = 900;
export const HOME_DWELL_MS = 1000;
export const FADE_IN_MS = 1500;
export const FADE_OUT_MS = 900;
export const FADE_PLAYBACK_MS = 250;
export const END_FADE_MS = 3000;
export const END_POLL_MS = 200;
export const LEAVE_GRACE_MS = 450;
export const STEP_MS = 40;
export const CACHE_SIZE = 200;

export interface ThemeDeps {
  /** The theme's URL for [item] (null: none); rejects on a network failure / [signal] abort. */
  resolve(item: MediaItem, signal?: AbortSignal): Promise<string | null>;
  /** The shared audio element (created on first use). */
  audio(): HTMLAudioElement;
}

type Timer = ReturnType<typeof setTimeout>;

export class ThemeMusic {
  private el: HTMLAudioElement | null = null;
  private key: string | null = null;
  /** The key of what the audio element plays (may differ from [key] while it fades out). */
  private playingKey: string | null = null;
  private startTimer: Timer | null = null;
  private fadeTimer: Timer | null = null;
  private leaveTimer: Timer | null = null;
  private endTimer: Timer | null = null;
  /** The song's own end is fading it out: a want of the same show doesn't fade it back up. */
  private ending = false;
  /** The running fade's target (null: none). */
  private fadeTarget: number | null = null;
  /** Bumped to drop a pending start / fade-out continuation. */
  private startGen = 0;
  private leaveGen = 0;
  private lookupAbort: AbortController | null = null;
  private blocked = false;
  /** A screen that wanted its theme while the player was up (retried on [unblock]). */
  private pending: { item: MediaItem; delayMs: number; volume: number } | null = null;
  /** The volume the current screen wants ([TARGET_VOLUME] on Details, [HOME_VOLUME] on Home). */
  private volume = TARGET_VOLUME;
  /** A user key / click happened (browsers' autoplay rule). */
  private activated = false;
  /** A resolved theme waiting for the first key / click. */
  private armed: { key: string; url: string } | null = null;
  /** key → theme URL or null (no theme); a Map keeps insertion order: the oldest goes first. */
  private cache = new Map<string, string | null>();

  constructor(private deps: ThemeDeps) {}

  /** A screen shows [item]: play (or keep playing) its theme, starting after [delayMs]. */
  want(item: MediaItem, delayMs: number = SETTLE_MS, volume: number = TARGET_VOLUME): void {
    const g = kidsGate();
    if (g && !g.allows(item)) return;
    if (this.blocked) { this.pending = { item, delayMs, volume }; return; }
    this.pending = null;
    this.volume = volume;
    const k = themeKey(item);
    this.cancelLeave();
    if (k === this.key) {
      // same show: keep going (fade back up if a leave had started fading it)
      if (this.playingKey === k && !this.ending) this.fadeTo(volume, FADE_IN_MS / 2);
      return;
    }
    this.cancelStart();
    this.armed = null;
    this.key = k;
    if (this.playingKey === k) { if (!this.ending) this.fadeTo(volume, FADE_IN_MS / 2); return; } // back to the one fading out
    if (this.playingKey) this.fadeTo(0, FADE_OUT_MS, () => { if (this.playingKey !== this.key) this.release(); });
    const gen = this.startGen;
    this.startTimer = setTimeout(() => {
      this.startTimer = null;
      // focus rests / the page settles first
      void this.lookup(k, item).then((url) => {
        if (!url || gen !== this.startGen || this.key !== k || this.blocked) return;
        if (!this.activated) { this.armed = { key: k, url }; return; }
        this.start(k, url);
      });
    }, delayMs);
  }

  /** The screen showing [item] went away: fade out after a short grace (the next one may be the same show). */
  leave(item: MediaItem): void {
    const k = themeKey(item);
    if (this.pending && themeKey(this.pending.item) === k) this.pending = null;
    if (k !== this.key) return;
    this.cancelLeave();
    const gen = this.leaveGen;
    this.leaveTimer = setTimeout(() => {
      this.leaveTimer = null;
      this.cancelStart();
      if (!this.fadeTo(0, FADE_OUT_MS, () => { if (gen === this.leaveGen) this.stopNow(); })) this.stopNow();
    }, LEAVE_GRACE_MS);
  }

  /** Playback is starting: fade out quickly. With [block] (the player is up) stay silent until [unblock]. */
  stopForPlayback(block: boolean): void {
    if (block) this.blocked = true;
    this.pending = null;
    this.cancelLeave();
    this.cancelStart();
    if (!this.playingKey) { this.stopNow(); return; }
    const gen = this.leaveGen;
    this.fadeTo(0, FADE_PLAYBACK_MS, () => { if (gen === this.leaveGen) this.stopNow(); });
  }

  unblock(): void {
    this.blocked = false;
    const p = this.pending;
    if (p) { this.pending = null; this.want(p.item, p.delayMs, p.volume); }
  }

  /** The app went to the background: silent at once (its screen wants it again when back). */
  suspend(): void {
    this.pending = null;
    this.cancelLeave();
    this.stopNow();
  }

  /** A user key / click: a theme that waited for one may start. */
  gesture(): void {
    if (this.activated) return;
    this.activated = true;
    const a = this.armed;
    this.armed = null;
    if (a && a.key === this.key && !this.playingKey && !this.blocked) this.start(a.key, a.url);
  }

  /** For tests: playing now, the continuity key, the volume. */
  get state(): { playing: boolean; key: string | null; volume: number } {
    return { playing: this.playingKey !== null, key: this.key, volume: this.el ? this.el.volume : 0 };
  }

  /** The cached answer for [k], else one lookup (aborted by the next [cancelStart]). Never rejects. */
  private lookup(k: string, item: MediaItem): Promise<string | null> {
    if (this.cache.has(k)) {
      const v = this.cache.get(k) as string | null;
      this.cache.delete(k); // most recently used: last
      this.cache.set(k, v);
      return Promise.resolve(v);
    }
    const ctrl = typeof AbortController !== "undefined" ? new AbortController() : null;
    this.lookupAbort = ctrl;
    const done = () => { if (this.lookupAbort === ctrl) this.lookupAbort = null; };
    let p: Promise<string | null>;
    try { p = this.deps.resolve(item, ctrl ? ctrl.signal : undefined); } catch { done(); return Promise.resolve(null); }
    return p.then((url) => {
      done();
      if (ctrl && ctrl.signal.aborted) return null;
      this.cache.set(k, url);
      if (this.cache.size > CACHE_SIZE) this.cache.delete(this.cache.keys().next().value as string);
      return url;
    }, () => { done(); return null; }); // network / aborted: ask again next time
  }

  private start(k: string, url: string): void {
    this.release(); // whatever still fades out
    const a = this.audio();
    if (!a) return;
    a.loop = false;
    a.volume = 0;
    a.src = url;
    this.playingKey = k;
    try {
      const p = a.play() as Promise<void> | undefined;
      // autoplay refused / no such file: quietly no theme
      if (p && typeof p.then === "function") p.then(undefined, () => { if (this.playingKey === k && a.getAttribute("src") === url) this.release(); });
    } catch { this.release(); return; }
    this.fadeTo(this.volume, FADE_IN_MS);
    this.watchEnd(k);
  }

  /** Fade the song out over its last [END_FADE_MS]; its "ended" event then frees the element. */
  private watchEnd(k: string): void {
    if (this.endTimer) clearTimeout(this.endTimer);
    const poll = () => {
      this.endTimer = null;
      const a = this.el;
      if (this.playingKey !== k || !a) return;
      const d = a.duration;
      const left = isFinite(d) && d > 0 ? Math.max(0, (d - a.currentTime) * 1000) : null;
      if (left !== null && left <= END_FADE_MS) {
        this.ending = true;
        // a leave / playback fade owns the volume
        if (!this.leaveTimer && this.fadeTarget !== 0) this.fadeTo(0, Math.max(STEP_MS, left));
        return;
      }
      this.endTimer = setTimeout(poll, END_POLL_MS);
    };
    this.endTimer = setTimeout(poll, END_POLL_MS);
  }

  /** The shared element, or null where a page can't set its volume (iOS Safari: it would play at full volume). */
  private audio(): HTMLAudioElement | null {
    if (this.el) return this.el;
    let a: HTMLAudioElement;
    try { a = this.deps.audio(); } catch { return null; }
    try { a.volume = 0.5; } catch { /* */ }
    if (Math.abs(a.volume - 0.5) > 0.01) return null;
    a.preload = "auto";
    // ended (no loop) / failed: the theme is over; the key stays, so the same show doesn't restart it
    const over = () => { if (this.playingKey) this.release(); };
    a.addEventListener("ended", over);
    a.addEventListener("error", over);
    this.el = a;
    return a;
  }

  private release(): void {
    this.playingKey = null;
    this.ending = false;
    this.fadeTarget = null;
    if (this.endTimer) { clearTimeout(this.endTimer); this.endTimer = null; }
    if (this.fadeTimer) { clearTimeout(this.fadeTimer); this.fadeTimer = null; }
    const a = this.el;
    if (!a) return;
    try { a.pause(); } catch { /* */ }
    if (a.getAttribute("src") !== null) {
      a.removeAttribute("src");
      try { a.load(); } catch { /* */ } // drops the connection / decoder
    }
  }

  private stopNow(): void {
    this.cancelStart();
    this.armed = null;
    this.release();
    this.key = null;
  }

  private cancelStart(): void {
    if (this.startTimer) { clearTimeout(this.startTimer); this.startTimer = null; }
    this.startGen++;
    const c = this.lookupAbort;
    this.lookupAbort = null;
    if (c) c.abort(); // the stale lookup's request ends here
  }

  private cancelLeave(): void {
    if (this.leaveTimer) { clearTimeout(this.leaveTimer); this.leaveTimer = null; }
    this.leaveGen++;
  }

  /** Ease-in-out volume ramp in 40 ms steps; false = nothing playing. [done] runs at its end (not if another fade replaced it). */
  private fadeTo(target: number, ms: number, done?: () => void): boolean {
    const a = this.el;
    if (!this.playingKey || !a) return false;
    if (this.fadeTimer) { clearTimeout(this.fadeTimer); this.fadeTimer = null; }
    const from = a.volume;
    this.fadeTarget = target;
    const steps = Math.max(1, Math.floor(ms / STEP_MS));
    let i = 0;
    const step = () => {
      i++;
      const t = i / steps;
      const e = t * t * (3 - 2 * t);
      a.volume = Math.min(1, Math.max(0, from + (target - from) * e));
      if (i < steps) { this.fadeTimer = setTimeout(step, STEP_MS); return; }
      this.fadeTimer = setTimeout(() => {
        this.fadeTimer = null;
        this.fadeTarget = null;
        a.volume = target;
        if (done) done();
      }, STEP_MS);
    };
    step();
    return true;
  }
}

/**
 * Wires theme music into the app: the top screen's [Screen.themeItem] (Details; Home's focused
 * card, after its [Screen.themeDelayMs]) wants its theme while Settings → Theme music is on; a
 * screen that [Screen.playsVideo] silences it; the app going to the background stops it. Demo
 * mode plays nothing (as Android), except a preview `?demo&theme=<audio url>`, which also turns
 * the setting on.
 */
export function installThemeMusic(app: App, search: string = location.search, deps?: ThemeDeps): ThemeMusic {
  const demoTheme = app.demo ? new URLSearchParams(search).get("theme") : null;
  const music = new ThemeMusic(deps || appDeps(app, demoTheme));
  let shown: MediaItem | null = null;
  let videoUp = false;
  let away = false;

  const sync = () => {
    if (away) return;
    const top = app.top;
    const playsVideo = !!(top && top.playsVideo);
    const on = !!demoTheme || themeMusicOn(app.store.settings());
    const next = !playsVideo && on && top && top.themeItem ? top.themeItem() : null;
    if (shown && (!next || themeKey(next) !== themeKey(shown))) music.leave(shown);
    if (playsVideo && !videoUp) { videoUp = true; music.stopForPlayback(true); }
    if (!playsVideo && videoUp) { videoUp = false; music.unblock(); }
    if (next && top) music.want(next, top.themeDelayMs || SETTLE_MS, top.themeVolume || TARGET_VOLUME);
    shown = next;
  };

  app.watch((e) => {
    if (e === "hidden") { away = true; shown = null; music.suspend(); return; }
    if (e === "shown") away = false;
    sync();
  });
  // browsers start audio only after a user gesture (a TV's remote always came first)
  const gesture = () => music.gesture();
  for (const t of ["keydown", "mousedown", "pointerdown", "touchstart"]) document.addEventListener(t, gesture, { capture: true, passive: true });
  return music;
}

function appDeps(app: App, demoTheme: string | null): ThemeDeps {
  let shared: HTMLAudioElement | null = null;
  return {
    resolve: (item, signal) => {
      if (app.demo) return Promise.resolve(demoTheme);
      if (!inLibrary(item)) return Promise.resolve(null);
      const cfg = app.store.server(item.kind);
      if (!cfg || (cfg.kind === "plex" ? cfg.machineId : cfg.serverId) !== item.serverId) return Promise.resolve(null);
      return resolveTheme(cfg, app.identity, item, signal);
    },
    audio: () => shared || (shared = new Audio()),
  };
}
