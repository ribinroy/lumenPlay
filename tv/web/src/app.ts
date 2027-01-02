/** App shell: shared context + a screen stack (Back pops; Back on the root exits the app). */
import { stageW } from "./ui/stage";
import { invalidateServerMarks, setServerMarksSource } from "./serverMarks";
import { checkServer } from "./serverHealth";
import { isOffline, isServerOffline, onOfflineChange, PROBE_EVERY_MS, PROBE_TIMEOUT_MS, retain } from "./serverOffline";
import { forceSignedOut, isSignedOut, onSignedOutChange, RECHECK_EVERY_MS, RECHECK_TIMEOUT_MS, setAuthServers, signedOutKeys } from "./serverAuth";
import { onServersChanged } from "./libraryEvents";
import type { Identity } from "./api/jellyfin";
import { BROWSER_OR_TEST, DEMO_BUILD } from "./buildTarget";
import { apiFor, type Api } from "./library";
import { deviceName, exitApp, type Action } from "./platform";
import { configKey, Store, type ServerConfig } from "./store";
import { guardApi } from "./kidsGate";
import { kidsGate } from "./kidsState";
import { clear } from "./ui/dom";
import { Focus, hideHighlight } from "./ui/focus";
import { focusableAt } from "./ui/pointer";
import type { MediaItem, ServerKind } from "./model";
import type { NowRow } from "./music/nowRow";

/** tv/web/package.json's "version", injected by vite.config.ts (the release workflow sets it from the tag). */
declare const __LP_VERSION__: string;
export const VERSION: string = typeof __LP_VERSION__ !== "undefined" ? __LP_VERSION__ : "0.0.0";

export interface Screen {
  el: HTMLElement;
  /** Handle a remote action; false = not handled (Back then pops the screen). */
  action(a: Action, repeat: boolean): boolean;
  /** A remote key came up (only screens that tell a press from a hold: the player's seek keys). */
  keyUp?(a: Action): void;
  /**
   * Browser build: a page-level Back — the browser's Back button / phone Back gesture (src/router.ts)
   * or the on-screen "‹ Back" button (src/mobile/index.ts) — where it must mean more than the Back
   * key: the player leaves even with its controls up (the Back key hides them first, as a remote
   * does). True = handled; unset / false = the same as the Back key ([action] "back").
   */
  pageBack?(): boolean;
  /** Shown (again): e.g. Home refreshes resume points after the player. */
  enter?(): void;
  /** Removed for good. */
  destroy?(): void;
  /**
   * Comes and goes over the page below, which stays in sight meanwhile (Now playing). [enter]: it was pushed;
   * [leave]: Back closed it ([destroy] was called, the page below is there again). Each says when it is [done].
   */
  over?: { enter(done: () => void): void; leave(done: () => void): void };
  /**
   * The app went to the background or is closing (visibilitychange → hidden, pagehide): e.g. the
   * player pauses, reports where it is and releases the TV's decoder. May be called twice.
   */
  hidden?(): void;
  /**
   * The page is really unloading (pagehide that won't be kept in the back/forward cache: the TV
   * closed the app, the tab closed) — before [hidden]: e.g. the player sends its stop report.
   */
  closing?(): void;
  /** Back from the background (before [enter]): e.g. the player takes its decoder back. */
  shown?(): void;
  /** The pointer moved (Magic Remote / mouse) over [target]: e.g. the player shows its OSD. [at] = where. */
  pointerMove?(target: Element | null, at?: PointerAt): void;
  /** A click on [target] for screens with their own focus (the player's slots): true = handled. */
  pointerClick?(target: Element, at?: PointerAt): boolean;
  /**
   * Browser build, mouse / trackpad (ui/pointer.ts webPointer): scroll what is under [target] by
   * [dx] / [dy] stage pixels, as a web page would — focus does not move. True = handled; false
   * = nothing here scrolls (a menu is open): the wheel does nothing. Sheets' lists scroll
   * natively and never get here (ui/pointer.ts nativeScroller).
   */
  wheel?(dx: number, dy: number, target: Element | null): boolean;
  /** A long press on [el] (hold OK / Magic Remote long click): true = handled (its click is dropped). */
  longPress?(el: HTMLElement): boolean;
  /** The screensaver may start while this screen is shown and idle (Home; never the player). */
  screensaver?: boolean;
  /**
   * Browser build: this screen's URL route (src/routes.ts; "" = Home). Unset = the URL of the
   * screen below (sign-in panes). Screens may change it while shown (Settings' section).
   */
  route?: string;
  /** Browser build: the name a title's page shows in the tab title (Details, collection, player; src/routes.ts tabTitle). */
  tabName?: string;
  /** Details / Home (the focused card): the title whose theme music plays while this screen is on top (src/themeMusic.ts). */
  themeItem?(): MediaItem | null;
  /** How long [themeItem] must stay before its theme starts (Home's focused card: 1 s); unset = Details' settle delay. */
  themeDelayMs?: number;
  /** [themeItem]'s theme volume (Home's focused card: quieter); unset = Details' volume. */
  themeVolume?: number;
  /** Home / Details: an open Watch together group may be offered here (src/watchTogether). */
  offersGroups?: boolean;
  /** Live TV's screens: CH + / CH − / last channel (and Page Up / Down) reach [action]. */
  channelKeys?: boolean;
  /** The player: theme music stays silent while this screen is on top (src/themeMusic.ts). */
  playsVideo?: boolean;
  /** Now playing: the page is the music's controls itself, so the now-playing bar hides (src/music/bar.ts). */
  ownsMusic?: boolean;
  /**
   * Details: the keys of the title's copies; a person page: its personPageKey. Opening such a
   * page again pops back to it, and a run of them is capped (src/pageChain.ts).
   */
  pageKeys?: string[];
  /** One of the menu's own pages (Home, Movies, Shows, Favorites, Music, Search): Back goes to the mini player first (src/music/miniBack.ts). */
  tabPage?: boolean;
  /** The Music page on TVs: its row with what plays, in the mini player's stead while it is on screen (src/music/nowRow.ts). */
  nowRow?: NowRow;
  /** A page that moves inside one focused element (the TV guide): whether the last Down found nothing below. */
  atFoot?(): boolean;
  /** Settings, the sign-in and the PIN page in front of them: behind the Kids PIN (screens/kids.ts installKids). */
  kidsGuarded?: boolean;
  /** "Who's watching?" at launch: nothing opens over it or instead of it before somebody is picked. */
  gates?: boolean;
}

/** What [App.watch] hears: the stack / the top screen changed, the app went to / came back from the background. */
export type AppEvent = "stack" | "hidden" | "shown";

/** Where the pointer is (the mouse event's client position). */
export interface PointerAt { clientX: number; clientY: number }

export class App {
  readonly store = new Store();
  readonly identity: Identity;
  /** `?demo`: fictional servers and titles (browser preview, screenshots); nothing is stored. */
  readonly demo: boolean;
  private stack: Screen[] = [];
  /** Browser build: told after every stack change (src/router.ts keeps the URL / history in step). */
  changed?: (stack: readonly Screen[]) => void;

  constructor(private root: HTMLElement, search: string = location.search) {
    this.demo = DEMO_BUILD && /[?&]demo\b/.test(search);
    this.identity = { product: "LumenPlay", version: VERSION, deviceName: deviceName(), deviceId: this.store.deviceId() };
    // per-title server marks only with 2+ servers connected (demo: Plex + Jellyfin; `&servers=jellyfin` previews one)
    const demoKinds = !DEMO_BUILD ? [] : (new URLSearchParams(search).get("servers") || "plex,jellyfin").split(",") as ServerKind[];
    setServerMarksSource(() => DEMO_BUILD && this.demo ? demoKinds.filter((k) => !isOffline(k)) : this.connectedKinds());
    // a server found offline / back: the marks recount, and while one is offline a probe asks it
    // every 30 s (Android AppGraph): an answer brings it back, its titles return
    this.unwatchOffline = onOfflineChange(() => { invalidateServerMarks(); this.probe(); });
    // a revoked sign-in (serverAuth.ts): the signed-in servers' addresses + tokens tell which
    // answers are whose (a new token = signed in again); while one is signed out, one light
    // re-check every few minutes (Settings → Servers' check counts too)
    if (DEMO_BUILD && this.demo) {
      // `?demo&signedout=jellyfin`: that demo server is signed out (Android `--es demo_signed_out jellyfin`)
      const so = new URLSearchParams(search).get("signedout");
      if (so) forceSignedOut(so.split(",").map((k) => `${k}:demo-${k}`));
    } else {
      this.syncAuth();
      onServersChanged(() => this.syncAuth());
    }
    this.unwatchAuth = onSignedOutChange(() => this.recheck());
    this.recheck();
  }

  /** Stops following server health (tests build many Apps). */
  readonly unwatchOffline: () => void;
  /** Stops following sign-outs (tests). */
  readonly unwatchAuth: () => void;

  /** serverAuth.ts learns the signed-in servers (addresses, tokens). */
  private syncAuth(): void {
    setAuthServers(this.store.servers().map((c) => ({ key: configKey(c), kind: c.kind, baseUrl: c.baseUrl, token: c.token })));
  }

  private recheckTimer: ReturnType<typeof setTimeout> | null = null;
  /** While a server is signed out: its libraries call every RECHECK_EVERY_MS (a 2xx brings it back). */
  private recheck(): void {
    if (this.recheckTimer || this.demo || !signedOutKeys().length) return;
    this.recheckTimer = setTimeout(() => {
      this.recheckTimer = null;
      const out = this.store.servers().filter((c) => isSignedOut(configKey(c)));
      void Promise.all(out.map((c) => checkServer(c, this.identity, RECHECK_TIMEOUT_MS))).then(() => this.recheck(), () => this.recheck());
    }, RECHECK_EVERY_MS);
  }

  private probeTimer: ReturnType<typeof setTimeout> | null = null;
  private probe(): void {
    if (this.probeTimer || this.demo || !this.store.servers().some((c) => isServerOffline(configKey(c)))) return;
    this.probeTimer = setTimeout(() => {
      this.probeTimer = null;
      retain(this.store.servers().map(configKey));
      const off = this.store.servers().filter((c) => isServerOffline(configKey(c)));
      // (checkServer tells serverOffline what it found; still offline → the next probe)
      void Promise.all(off.map((c) => checkServer(c, this.identity, PROBE_TIMEOUT_MS))).then(() => this.probe(), () => this.probe());
    }, PROBE_EVERY_MS);
  }

  /**
   * The kinds signed in and shown (Settings → Servers → Show in LumenPlay). A server found
   * offline counts as not connected: per-title marks need two online ones.
   */
  connectedKinds(): ServerKind[] { const hidden = this.store.settings().hidden ?? []; return this.store.servers().map((c) => c.kind).filter((k) => hidden.indexOf(k) < 0 && !isOffline(k)); }

  /**
   * The servers to load from: signed in and shown (Settings → Servers → Show in LumenPlay).
   * Servers found offline are left out: their titles leave every listing until they are back
   * (serverOffline.ts).
   */
  apis(): Api[] { return this.allApis().filter((a) => !isOffline(a.kind)); }

  /**
   * Shown servers, offline ones too: Home's load, which is how one is found offline / back. Not
   * signed-out ones (serverAuth.ts): nothing polls them but the re-check / Settings' check.
   */
  allApis(): Api[] { const hidden = this.store.settings().hidden ?? []; return this.store.servers().filter((c) => hidden.indexOf(c.kind) < 0 && !isSignedOut(configKey(c))).map((c) => this.apiOf(c)); }

  /** Kids is watching: the API answers with allowed titles only (kidsGate.ts, the one place this is decided). */
  private apiOf(c: ServerConfig): Api { const g = kidsGate(), a = apiFor(c, this.identity); return g ? guardApi(a, g) : a; }

  /** "Who's watching?" comes before Home (also under its PIN or sign-in page). */
  get gated(): boolean { const s = this.stackView()[0]; return !!s && s.gates === true; }

  get configured(): boolean { return this.demo || this.store.servers().length > 0; }

  get top(): Screen | undefined { return this.stack[this.stack.length - 1]; }

  /** Push [s]; [drop]: first remove [drop.count] screens from index [drop.from] (src/pageChain.ts caps a run of pages). */
  push(s: Screen, drop?: { from: number; count: number }): void {
    if (drop && drop.count > 0 && drop.from > 0) {
      for (const old of this.stack.splice(drop.from, drop.count)) old.destroy?.();
    }
    const below = this.top, over = s.over;
    this.stack.push(s);
    this.show(over && below ? below.el : null);
    if (over) over.enter(() => { if (below) this.unshow(below.el); });
  }
  /** [el] was only still there for a move. */
  private unshow(el: HTMLElement): void { if (el.parentNode === this.root && !(this.top && this.top.el === el)) this.root.removeChild(el); }

  /** Replace the whole stack (e.g. onboarding → Home). */
  reset(s: Screen): void {
    for (const old of this.stack) old.destroy?.();
    this.stack = [s];
    this.show();
  }

  /** The stack, bottom first (browser build: src/router.ts). */
  stackView(): readonly Screen[] { return this.stack; }

  /** Screens on the stack (1 = only the root). */
  get depth(): number { return this.stack.length; }

  /** Swap the top screen for [s] (top-nav tab switches: Back still returns to Home). */
  replaceTop(s: Screen): void {
    if (this.stack.length <= 1) { this.push(s); return; }
    this.stack.pop()?.destroy?.();
    this.stack.push(s);
    this.show();
  }

  /** Back to the root screen (Home), or out of the app when this is the root (the sleep timer). */
  popToRoot(): void {
    if (this.stack.length <= 1) { exitApp(); return; }
    while (this.stack.length > 1) this.stack.pop()?.destroy?.();
    this.show();
  }

  /** Back to the [i]-th screen, in one step; [shown] false: another is about to come over it. */
  popTo(i: number, shown = true): void {
    if (i < 0 || i >= this.stack.length - 1) return;
    while (this.stack.length > i + 1) this.stack.pop()?.destroy?.();
    if (shown) this.show();
  }

  pop(): void {
    if (this.stack.length <= 1) { exitApp(); return; }
    const gone = this.stack.pop();
    gone?.destroy?.();
    const over = gone && gone.over;
    this.show(over && gone ? gone.el : null);
    if (over && gone) over.leave(() => this.unshow(gone.el));
  }

  private docked: HTMLElement | null = null;
  /** [el] stays on the stage whatever screen is shown, over it (the now-playing bar, the update card). */
  dock(el: HTMLElement): void { if (!this.docked) this.root.appendChild(this.docked = document.createElement("div")); this.docked.appendChild(el); }
  /** Where the focus is: in what is docked, else in the screen on top. */
  get inHand(): HTMLElement | null { return this.docked && this.docked.querySelector(".focused") ? this.docked : this.top ? this.top.el : null; }
  /** The docked bar's keys while it has the focus; false = the screen's. */
  dockKeys?: (a: Action, repeat?: boolean) => boolean;
  /** Before Down goes to the screen; what it gives is called after: if nothing moved, what is docked comes next. */
  dockDown?: () => (() => void) | null;
  /** Back, when the screen had nothing of its own to close; true = it stays (src/music/miniBack.ts). */
  dockBack?: () => boolean;

  /** [stays]: the other page of a move: under a new one, over the one that comes back. */
  private show(stays: HTMLElement | null = null): void {
    const s = this.top;
    if (!s) return;
    const docked = this.docked;
    const kept = stays && stays.parentNode === this.root ? stays : null;
    // the page below may be there still (Back on the way in): it isn't touched then
    if (docked || kept) for (let n = this.root.firstChild; n;) { const after = n.nextSibling; if (n !== docked && n !== kept && n !== s.el) this.root.removeChild(n); n = after; }
    else clear(this.root);
    const back = !!kept && this.stack.every((x) => x.el !== kept);
    if (!kept || !back || s.el.parentNode !== this.root) this.root.insertBefore(s.el, back ? kept : docked);
    if (BROWSER_OR_TEST) hideHighlight(); // browser: a new screen shows no focus until a key is pressed
    s.enter?.();
    if (BROWSER_OR_TEST && this.changed) this.changed(this.stack);
    this.notify("stack");
  }

  private watchers: Array<(e: AppEvent) => void> = [];
  /** Hear stack changes and background / foreground switches (src/themeMusic.ts). */
  watch(fn: (e: AppEvent) => void): void { this.watchers.push(fn); }
  private notify(e: AppEvent): void { for (const w of this.watchers) w(e); }
  /** The top screen changed what it shows (Details: another version of the title). */
  topChanged(): void { this.notify("stack"); }

  /** The app went to the background / is closing (main.ts: visibilitychange, pagehide). */
  backgrounded(): void { if (this.away) return; this.away = true; this.top?.hidden?.(); this.notify("hidden"); }

  /**
   * The page is going for good (main.ts: pagehide, not persisted): the top screen's last word
   * (the player's stop report), then [backgrounded]. A page kept in the back/forward cache only
   * backgrounds.
   */
  closing(): void { this.top?.closing?.(); for (const f of this.closers) f(); this.backgrounded(); }
  private closers: Array<() => void> = [];
  /** Hear the page going for good (a last request). */
  onClosing(fn: () => void): void { this.closers.push(fn); }

  /** Back in front: the top screen takes its resources back, then refreshes (enter). */
  foregrounded(): void {
    const was = this.away;
    this.away = false;
    if (was) this.top?.shown?.();
    this.top?.enter?.();
    if (was) this.notify("shown");
  }

  private away = false;

  /** Pointer moved over the app (ui/pointer.ts). */
  pointerMoved(target: Element | null = null, at?: PointerAt): void { this.top?.pointerMove?.(target, at); }

  /**
   * Wheel / trackpad scroll in the browser build (ui/pointer.ts): [dx] / [dy] in screen pixels,
   * handed to the top screen in stage pixels (the 1920×1080 stage — wider in a wide browser window, ui/stage.ts — is scaled to the window).
   */
  wheel(dx: number, dy: number, target: Element | null): boolean {
    const s = this.top;
    if (!s || !s.wheel) return false;
    const w = this.root.getBoundingClientRect().width;
    const k = w > 0 ? stageW() / w : 1;
    return s.wheel(dx * k, dy * k, target && s.el.contains(target) ? target : null);
  }

  /**
   * Pointer click (ui/pointer.ts) = OK: focus what was clicked (through the screen's Focus engine,
   * so a sheet's input gets focused and the TV keyboard opens), then the screen's "ok". Empty
   * space on a screen with focusable elements does nothing; a screen without any (the player)
   * takes the click as OK.
   */
  click(target: EventTarget | null, at?: PointerAt): void {
    const s = this.top;
    if (!s || !(target instanceof Element) || !s.el.contains(target)) return;
    if (s.pointerClick && s.pointerClick(target, at)) return;
    const hit = focusableAt(target);
    if (hit) hit.focus.set(hit.el, true);
    else if (Focus.of(target)) return;
    this.dispatch("ok", false);
  }

  /** Pointer long press (ui/pointer.ts) on a focusable [el]: focus it, then the screen's long press. */
  longPress(el: HTMLElement): boolean {
    const s = this.top;
    if (!s || !s.longPress || !s.el.contains(el)) return false;
    const hit = focusableAt(el);
    if (!hit) return false;
    hit.focus.set(hit.el, true);
    return s.longPress(hit.el);
  }

  dispatch(a: Action, repeat: boolean): void {
    const s = this.top;
    if (!s) return;
    if (this.dockKeys && this.dockKeys(a, repeat)) return;
    const after = a === "down" && !repeat && this.dockDown ? this.dockDown() : null;
    const done = s.action(a, repeat);
    if (after) after();
    if (done || a !== "back" || repeat || this.dockBack && this.dockBack()) return;
    this.pop();
  }

  /** A page-level Back (browser Back button / on-screen Back): see [Screen.pageBack]. */
  pageBack(): void {
    const s = this.top;
    if (!s) return;
    if (s.pageBack && s.pageBack()) return;
    this.dispatch("back", false);
  }

  /** A remote key came up (the player: a seek hold ends and lands). */
  dispatchUp(a: Action): void {
    const s = this.top;
    if (s && s.keyUp) s.keyUp(a);
  }
}
