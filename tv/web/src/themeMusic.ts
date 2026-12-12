/**
 * Theme music on Details (Settings → Display → Theme music, off by default), as on Android
 * (data/ThemeMusic.kt + ui/details/ThemeMusicEffect.kt): ONE shared <audio> element, quiet
 * (35 %), faded in and out, never looped. A Details screen on top of the stack [want]s its
 * title's theme; when it stops being on top (navigated away, another title) it [leave]s, which
 * fades out after a short grace. The theme of a show keeps playing — no restart — when the next
 * Details is the same show (episode / season pages share the show's key, api/themeSongs.ts
 * themeKey). The player screen silences it ([stopForPlayback] / [unblock]).
 *
 * Web differences: the app going to the background stops it at once ([suspend]; a hidden page's
 * timers are throttled or frozen, so a fade can't be trusted there) — back in front, Details
 * starts it again, as Android's ON_RESUME does. Browsers may refuse to start audio before the
 * user pressed a key or clicked: nothing starts until then ([gesture]; on a TV the remote always
 * came first) and a refused play() is dropped quietly. Where a page can't set an audio element's
 * volume (iOS Safari), there is no theme at all rather than one at full volume.
 */
import type { App } from "./app";
import type { MediaItem } from "./model";
import { resolveTheme, themeKey } from "./api/themeSongs";
import { inLibrary } from "./library";
import { themeMusic as themeMusicOn } from "./prefs";

export const TARGET_VOLUME = 0.35;
export const SETTLE_MS = 900;
export const FADE_IN_MS = 1500;
export const FADE_OUT_MS = 900;
export const FADE_PLAYBACK_MS = 250;
export const LEAVE_GRACE_MS = 450;
const STEP_MS = 40;

export interface ThemeDeps {
  /** The theme's URL for [item] (null: none). */
  resolve(item: MediaItem): Promise<string | null>;
  /** The shared audio element (created on first use). */
  audio(): HTMLAudioElement;
}

export class ThemeMusic {
  private el: HTMLAudioElement | null = null;
  private playing = false;
  private key: string | null = null;
  private startTimer: ReturnType<typeof setTimeout> | null = null;
  private fadeTimer: ReturnType<typeof setTimeout> | null = null;
  private leaveTimer: ReturnType<typeof setTimeout> | null = null;
  /** Bumped to drop a pending resolve / fade-out continuation. */
  private startGen = 0;
  private leaveGen = 0;
  private blocked = false;
  /** A Details that wanted its theme while the player was up (retried on [unblock]). */
  private pending: MediaItem | null = null;
  /** A user key / click happened (browsers' autoplay rule). */
  private activated = false;
  /** A resolved theme waiting for the first key / click. */
  private armed: { key: string; url: string } | null = null;

  constructor(private deps: ThemeDeps) {}

  /** Details for [item] is on top: play (or keep playing) its theme. */
  want(item: MediaItem): void {
    if (this.blocked) { this.pending = item; return; }
    this.pending = null;
    const k = themeKey(item);
    this.cancelLeave();
    if (k === this.key) {
      // same show: keep going (fade back up if a leave had started fading it)
      if (this.playing) this.fadeTo(TARGET_VOLUME, FADE_IN_MS / 2);
      return;
    }
    this.stopNow();
    this.key = k;
    const gen = this.startGen;
    this.startTimer = setTimeout(() => {
      this.startTimer = null;
      // let the page's entry animation and loads settle first
      this.deps.resolve(item).then((url) => {
        if (!url || gen !== this.startGen || this.key !== k || this.blocked) return;
        if (!this.activated) { this.armed = { key: k, url }; return; }
        this.start(url);
      }, () => undefined);
    }, SETTLE_MS);
  }

  /** Details for [item] stopped being on top: fade out after a short grace (the next page may be the same show). */
  leave(item: MediaItem): void {
    const k = themeKey(item);
    if (this.pending && themeKey(this.pending) === k) this.pending = null;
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
    if (!this.playing) { this.stopNow(); return; }
    const gen = this.leaveGen;
    this.fadeTo(0, FADE_PLAYBACK_MS, () => { if (gen === this.leaveGen) this.stopNow(); });
  }

  unblock(): void {
    this.blocked = false;
    const p = this.pending;
    if (p) { this.pending = null; this.want(p); }
  }

  /** The app went to the background: silent at once (its Details wants it again when back). */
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
    if (a && a.key === this.key && !this.playing && !this.blocked) this.start(a.url);
  }

  /** For tests: playing now, and the continuity key. */
  get state(): { playing: boolean; key: string | null; volume: number } {
    return { playing: this.playing, key: this.key, volume: this.el ? this.el.volume : 0 };
  }

  private start(url: string): void {
    const a = this.audio();
    if (!a) return;
    a.loop = false;
    a.volume = 0;
    a.src = url;
    this.playing = true;
    try {
      const p = a.play() as Promise<void> | undefined;
      // autoplay refused / no such file: quietly no theme
      if (p && typeof p.then === "function") p.then(undefined, () => { if (this.el === a && a.getAttribute("src") === url) this.release(); });
    } catch { this.release(); return; }
    this.fadeTo(TARGET_VOLUME, FADE_IN_MS);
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
    const over = () => { if (this.playing) this.release(); };
    a.addEventListener("ended", over);
    a.addEventListener("error", over);
    this.el = a;
    return a;
  }

  private release(): void {
    this.playing = false;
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
  }

  private cancelLeave(): void {
    if (this.leaveTimer) { clearTimeout(this.leaveTimer); this.leaveTimer = null; }
    this.leaveGen++;
  }

  /** Ease-in-out volume ramp in 40 ms steps; false = nothing playing. [done] runs at its end (not if another fade replaced it). */
  private fadeTo(target: number, ms: number, done?: () => void): boolean {
    const a = this.el;
    if (!this.playing || !a) return false;
    if (this.fadeTimer) { clearTimeout(this.fadeTimer); this.fadeTimer = null; }
    const from = a.volume;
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
        a.volume = target;
        if (done) done();
      }, STEP_MS);
    };
    step();
    return true;
  }
}

/**
 * Wires theme music into the app: the top screen's [Screen.themeItem] (Details) wants its theme
 * while Settings → Theme music is on; a screen that [Screen.playsVideo] silences it; the app
 * going to the background stops it. Demo mode plays nothing (as Android), except a preview
 * `?demo&theme=<audio url>`, which also turns the setting on.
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
    if (next) music.want(next);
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
    resolve: (item) => {
      if (app.demo) return Promise.resolve(demoTheme);
      if (!inLibrary(item)) return Promise.resolve(null);
      const cfg = app.store.server(item.kind);
      if (!cfg || (cfg.kind === "plex" ? cfg.machineId : cfg.serverId) !== item.serverId) return Promise.resolve(null);
      return resolveTheme(cfg, app.identity, item);
    },
    audio: () => shared || (shared = new Audio()),
  };
}
