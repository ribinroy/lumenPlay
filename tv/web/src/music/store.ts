/**
 * Music in the app: which servers offer it, the one player, and everything that may keep it quiet.
 * One per app, as long as the page lives.
 */
import { Twins } from "./twins";
import { preferredSource } from "../prefs";
import type { App } from "../app";
import { JellyfinApi } from "../api/jellyfin";
import { PlexApi } from "../api/plex";
import { BROWSER_BUILD } from "../buildTarget";
import { cleartextAllowed } from "../http";
import { forgetHearts, redraw } from "./heartBook";
import { SongFeed } from "./feed";
import { Keeper, type Memory } from "./keeper";
import type { Owner } from "./saved";
import { kidsActive } from "../kidsState";
import { onServersChanged } from "../libraryEvents";
import { nobodyPicked, profileKey, profileSuffix } from "../profileScope";
import { DemoHearts, DemoMusic } from "./demo";
import { JellyfinMusic } from "./jellyfin";
import type { MusicRef, Track } from "./model";
import { MusicPlayer, VOLUME_KEY } from "./player";
import { PlexMusic } from "./plex";
import type { MusicSource } from "./source";

/**
 * THE music switch: none while Kids is watching — songs carry no rating to go by — nor before
 * somebody is picked at launch. [Music] then
 * offers, lists and plays nothing and ends what is on; the tab, the pages, the routes, the bar and
 * the keys only reflect it. A Kids setup that can't be read counts as Kids watching (kidsState.ts).
 */
export function musicBlocked(): boolean { return kidsActive() || nobodyPicked(); }

const RETRY_MS = 30_000;
const RETRY_MAX_MS = 10 * 60_000;

export class Music {
  readonly player: MusicPlayer;
  keeper: Keeper | null = null;
  /** The long list of songs, and Shuffle all. */
  readonly feed: SongFeed;
  /** The same songs on the other servers. */
  readonly twins = new Twins({ sources: () => this.sources, joined: (l) => { redraw(); if (this.keeper && this.player.queue.entries.some((e) => l.indexOf(e.track) >= 0)) this.keeper.learnt(); } });
  private users = "";
  private offering: MusicSource[] = [];
  private listeners: Array<() => void> = [];
  private generation = 0;
  private retry: ReturnType<typeof setTimeout> | undefined;
  private told = false;

  constructor(private app: App) {
    let memory: Memory | null = null;
    try {
      const s = window.localStorage, end = app.demo ? ".demo" : ""; // the demo's songs never mix with the real ones
      // the volume is the TV's, the queue each person's own
      const at = (k: string): string => (k === VOLUME_KEY ? k + end : profileKey(k + end));
      memory = { getItem: (k) => s.getItem(at(k)), setItem: (k, v) => s.setItem(at(k), v), removeItem: (k) => s.removeItem(at(k)) };
      window.addEventListener("storage", (e) => { const own = profileSuffix(), tail = end + own;
        if (this.keeper && e.key && e.key.slice(-tail.length || undefined) === (tail || e.key)) this.keeper.heard(tail ? e.key.slice(0, -tail.length) : e.key); });
    } catch { /* none */ }
    this.player = new MusicPlayer({
      audio: () => new Audio(),
      sources: (t) => this.holding(t),
      blocked: () => musicBlocked() || !!(app.top && app.top.playsVideo),
      reports: () => app.store.settings().syncProgress !== false,
      ahead: BROWSER_BUILD,
      memory,
    });
    this.player.listen((e) => { if (e === "track") this.twins.want(this.player.track, true); });
    this.feed = new SongFeed({ player: this.player, sources: () => this.sources, first: () => { const w = preferredSource(this.app.store.settings()); return w === "best" ? null : w; }, memory });
    if (memory) this.keeper = new Keeper({ player: this.player, memory, owners: () => this.owners(), art: (t) => { const p = t.pic, s = p && this.offering.filter((x) => `${x.kind}:${x.serverId}` === p.from)[0]; return p && s ? s.picture(p.path) : undefined; } });
  }

  /** The servers signed in and shown, whether they answer or not. */
  private owners(): Owner[] {
    if (this.app.demo) return [{ kind: "plex", serverId: "demo-plex", user: "demo" }, { kind: "jellyfin", serverId: "demo-jellyfin", user: "demo" }];
    const hidden = this.app.store.settings().hidden || [];
    return this.app.store.servers().filter((c) => hidden.indexOf(c.kind) < 0).map((c) => ({ kind: c.kind, serverId: c.kind === "plex" ? c.machineId : c.serverId, user: c.kind === "plex" ? c.userName : c.userId }));
  }

  /** The servers with music this user can see; none while [musicBlocked]. */
  get sources(): MusicSource[] { return musicBlocked() ? [] : this.offering; }
  get active(): boolean { return this.sources.length > 0; }
  source(ref: MusicRef): MusicSource | undefined { return this.sources.filter((s) => s.kind === ref.kind && s.serverId === ref.serverId)[0]; }
  private holding(t: Track): MusicSource[] { return this.ranked(t.refs).map((r) => this.source(r)).filter((s): s is MusicSource => !!s); }
  /** The copies with the preferred server's first (Settings → Servers "Same title on both servers"; "best": as they came). */
  ranked(refs: MusicRef[]): MusicRef[] {
    const want = preferredSource(this.app.store.settings());
    if (want === "best") return refs;
    const first = (r: MusicRef): boolean => (r.kind === "plex") === (want === "plex");
    return refs.filter(first).concat(refs.filter((r) => !first(r)));
  }

  /** Someone else is about to watch: what plays ends and stays in the queue of who leaves. */
  handOver(): void { if (this.keeper) this.keeper.suspend(); else this.player.stop(); }

  /** [active] changed. */
  listen(fn: () => void): () => void { this.listeners.push(fn); return () => { this.listeners = this.listeners.filter((x) => x !== fn); }; }
  private offer(next: MusicSource[]): void {
    const names = (l: MusicSource[]): string => l.map((s) => `${s.kind}:${s.serverId}`).join();
    if (names(next) !== names(this.offering)) this.twins.forget();
    this.offering = next;
    this.twins.want(this.player.track, true);
    const t = this.player.track;
    // Kids took over, or its server is away: what plays ends, and is kept for when that is over
    if (t && !this.holding(t).length) { if (this.keeper) this.keeper.suspend(); else this.player.stop(); }
    if (this.keeper && this.sources.length && this.keeper.restore((x) => this.holding(x).length > 0)) {
      const all = this.player.queue.entries.map((e) => e.track);
      for (const s of this.sources) {
        const ids = ([] as string[]).concat(...all.map((x) => x.refs.filter((r) => r.kind === s.kind && r.serverId === s.serverId).map((r) => r.id))).filter((x, i, l) => l.indexOf(x) === i);
        if (ids.length && s.hearts) void s.hearts(ids).catch(() => undefined);
      }
    }
    if (this.active === this.told) return;
    this.told = this.active;
    for (const f of this.listeners.slice()) f();
  }

  /** Ask the servers (again: they, or who's watching, changed). One that didn't answer is asked again later. */
  check(): void {
    const mine = ++this.generation;
    if (this.retry) clearTimeout(this.retry);
    const own = this.owners(), users = JSON.stringify(own);
    if (users !== this.users) {
      // signed out, hidden, or someone else signed in: their songs and hearts go
      if (this.users) { forgetHearts(); this.player.restrict((r) => own.some((o) => o.kind === r.kind && o.serverId === r.serverId) && this.users.indexOf(JSON.stringify(own.filter((o) => o.kind === r.kind && o.serverId === r.serverId)[0])) >= 0); }
      this.users = users;
      if (this.keeper) this.keeper.prune();
    }
    if (musicBlocked()) { this.offer([]); return; }
    if (this.app.demo) { this.offer(this.offering.length ? this.offering : [new DemoMusic("plex", "Home Server"), new DemoHearts("jellyfin", "Media Room")]); return; }
    const id = this.app.identity;
    const all: MusicSource[] = [];
    for (const a of this.app.apis()) {
      if (!cleartextAllowed(a.cfg.baseUrl)) continue; // pictures and songs carry the sign-in in their address
      const s = a instanceof JellyfinApi ? new JellyfinMusic(a, id) : a instanceof PlexApi ? new PlexMusic(a, id) : null;
      if (s) all.push(s);
    }
    const before = this.offering;
    const known = (s: MusicSource): boolean => before.some((o) => o.kind === s.kind && o.serverId === s.serverId);
    const keep = all.filter(known);
    this.offer(keep);
    const ask = (wait: number): void => {
      void Promise.all(all.map((s) => s.available().then((x): boolean | null => x, () => null))).then((got) => {
        if (mine !== this.generation) return;
        this.offer(all.filter((s, i) => (got[i] === null ? known(s) : got[i])));
        if (got.some((x) => x === null)) this.retry = setTimeout(() => ask(Math.min(wait * 2, RETRY_MAX_MS)), wait);
      });
    };
    if (all.length) ask(RETRY_MS);
  }
}

const holders = new WeakMap<App, Music>();
export function music(app: App): Music {
  let m = holders.get(app);
  if (!m) { m = new Music(app); holders.set(app, m); }
  return m;
}
/** Some server offers music to its user (the nav tab). */
export function musicActive(app: App): boolean { const m = holders.get(app); return !!m && m.active; }

export interface ThemeHold { stopForPlayback(block: boolean): void; unblock(): void }

/** Wire it in: the servers' answers, what silences it, the theme music it silences, the system's media controls. */
export function installMusic(app: App, theme: ThemeHold, changed: (on: boolean) => void): Music {
  const m = music(app), p = m.player;
  m.listen(() => changed(m.active));
  onServersChanged(() => m.check());
  const video = (): boolean => !!(app.top && app.top.playsVideo);
  app.watch((e) => {
    if (video()) { if (p.on) p.yieldTo(!BROWSER_BUILD); return; }
    // the TVs stop an app's sound when it leaves the screen; a browser tab plays on
    if (e === "hidden" && !BROWSER_BUILD) p.yieldTo(true);
  });
  app.onClosing(() => { p.leaving(); if (m.keeper) m.keeper.leaving(); });
  app.watch((e) => { if (e === "hidden" && m.keeper) m.keeper.place(); });
  let held = false;
  p.listen((e) => {
    if (e !== "state") return;
    if (p.on && !held) { held = true; theme.stopForPlayback(true); }
    if (!p.on && held) { held = false; if (!video()) theme.unblock(); }
  });
  m.check();
  return m;
}
