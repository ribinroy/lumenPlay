/**
 * Live TV across the Jellyfin / Emby servers (Android data/LiveTv.kt): who offers it ([LiveTv.active]
 * — the nav tab, the Home row's switch), the channels, the guide, and the one tuner. One per app,
 * and as long as the page: the tuner has to be given back after the player's screen is gone.
 */
import { DEMO_BUILD } from "../buildTarget";
import type { App } from "../app";
import { JellyfinApi } from "../api/jellyfin";
import { onServersChanged } from "../libraryEvents";
import { kidsActive } from "../kidsState";
import { serverKey } from "../model";
import { LiveTvApi, type LiveStream } from "./api";
import { demoChannels, demoPrograms } from "./demo";
import { PAGE_MS, sortChannels, windows, type LiveChannel } from "./guide";
import { GuideStore, type Programs } from "./guideStore";
import { LiveTuner } from "./tuner";

const RETRY_MS = 30_000;
const RETRY_MAX_MS = 10 * 60_000;
const CHANNELS_FRESH_MS = 10 * 60_000;
const DAY_MS = 24 * 60 * 60_000;
const DEFAULT_AHEAD_MS = 3 * DAY_MS;
const MIN_AHEAD_MS = DAY_MS / 2;
const MAX_AHEAD_MS = 7 * DAY_MS;

/** What changed: who offers Live TV, the channel list, the loaded guide, the tuner's state. */
export type LiveEvent = "active" | "channels" | "guide" | "tuner";

const serverOf = (c: LiveChannel): string => serverKey(c.kind, c.serverId);

/**
 * THE Live TV switch: none while Kids is watching — a channel changes programme while it plays, and
 * guides often have no ratings. [LiveTv] offers, lists and tunes nothing then, and ends what is on;
 * the tab, the screens, the routes and the Home row only reflect it.
 */
export function liveTvBlocked(): boolean { return kidsActive(); }

/** Home's "On now" of one server (homeLoad.ts, the demo's): nothing while Live TV is [liveTvBlocked]. */
export function onNowChannels(read: () => Promise<LiveChannel[]>): Promise<LiveChannel[]> {
  return liveTvBlocked() ? Promise.resolve([]) : read().then((l) => (liveTvBlocked() ? [] : l));
}

export class LiveTv {
  /** null = not loaded yet. */
  channels: LiveChannel[] | null = null;
  /** The last read of the channels failed, and there are none to show. */
  failed = false;
  /** Where the guide ends. */
  guideEndMs = 0;
  /** The channel on now and the one before it ("last channel"), by key; kept while the app runs. */
  current: string | null = null;
  previous: string | null = null;

  readonly guide: GuideStore;
  /** The one live stream; the player only ever says what it wants. */
  readonly tuner: LiveTuner<LiveChannel, LiveStream>;

  /** The servers that offer Live TV to their signed-in user. */
  private sessions: LiveTvApi[] = [];
  /** Every server seen, also one that left meanwhile: its stream still has to be closed. */
  private byServer: Record<string, LiveTvApi> = {};
  private listeners: Array<(e: LiveEvent) => void> = [];
  /** Who opened each stream: it is reported and closed in their name. */
  private openers = new WeakMap<LiveStream, LiveTvApi>();
  private loading = false;
  /** The read of the channels under way. */
  private reading: object | null = null;
  private loadedAt = 0;
  private generation = 0;
  private retry: ReturnType<typeof setTimeout> | undefined;
  /** The player holding the tuner: one that closes late can't take it from the next. */
  private owner: unknown = null;

  constructor(private app: App, private demo: boolean = app.demo) {
    this.guide = new GuideStore(Date.now, (rows, from, to) => this.loadWindow(rows, from, to), () => this.tell("guide"));
    this.tuner = new LiveTuner<LiveChannel, LiveStream>((c) => this.openStream(c), (s) => this.opener(s)!.release(s), () => this.tell("tuner"));
  }

  /** What was last told of [active]. */
  private told = false;

  get active(): boolean { return !liveTvBlocked() && ((DEMO_BUILD && this.demo) || this.sessions.length > 0); }

  listen(fn: (e: LiveEvent) => void): () => void {
    this.listeners.push(fn);
    return () => { this.listeners = this.listeners.filter((x) => x !== fn); };
  }
  private tell(e: LiveEvent): void { for (const f of this.listeners.slice()) f(e); }

  private api(c: LiveChannel): LiveTvApi | undefined { return this.byServer[serverOf(c)]; }

  private opener(s: LiveStream): LiveTvApi | undefined { return this.openers.get(s) || this.api(s.channel); }
  private opened(api: LiveTvApi, s: LiveStream): LiveStream { this.openers.set(s, api); return s; }

  /** Someone else is about to watch: the tuner goes back, and nothing of who leaves is remembered. */
  handOver(): void { this.generation++; this.reading = null; this.loading = false; this.shut(); }

  // ── who offers it ──

  /** Ask the servers (again: they, or a sign-in, changed). A server that didn't answer is asked again later. */
  check(): void {
    const mine = ++this.generation;
    if (this.retry) clearTimeout(this.retry);
    if (liveTvBlocked()) { this.shut(); return; }
    if (DEMO_BUILD && this.demo) { this.tellActive(false); return; }
    const list = this.app.apis().filter((a): a is JellyfinApi => a instanceof JellyfinApi).map((a) => new LiveTvApi(a.cfg, this.app.identity));
    const keyOf = (a: LiveTvApi) => serverKey(a.cfg.kind, a.cfg.serverId);
    const same = (a: LiveTvApi, b: LiveTvApi) => keyOf(a) === keyOf(b) && a.cfg.userId === b.cfg.userId;
    for (const a of list) this.byServer[keyOf(a)] = a;
    // a server that left takes its channels with it at once; one that stays keeps its answer
    this.setSessions(list.filter((a) => this.sessions.some((s) => same(a, s))));
    if (this.channels) {
      const left = this.channels.filter((c) => list.some((a) => keyOf(a) === serverOf(c)));
      if (left.length !== this.channels.length) { this.channels = left.length ? left : null; this.guide.setChannels(left); this.tell("channels"); }
    }
    this.loadedAt = 0;
    const ask = (waitMs: number): void => {
      void Promise.all(list.map((a) => a.available().then((x): boolean | null => x, () => null))).then((answers) => {
        if (mine !== this.generation) return;
        this.setSessions(list.filter((a, i) => { const r = answers[i]; return r === null ? this.sessions.indexOf(a) >= 0 : r; }));
        if (answers.some((r) => r === null)) this.retry = setTimeout(() => ask(Math.min(waitMs * 2, RETRY_MAX_MS)), waitMs);
      });
    };
    if (list.length) ask(RETRY_MS);
  }

  private setSessions(next: LiveTvApi[]): void {
    const was = this.sessions;
    this.sessions = next;
    this.tellActive(was.length !== next.length || next.some((a, i) => a !== was[i]));
  }

  private tellActive(changed: boolean): void {
    const on = this.active;
    if (!changed && on === this.told) return;
    this.told = on;
    this.tell("active");
  }

  /** Kids is watching now: what plays gives its tuner back, and nothing of it is remembered. */
  private shut(): void {
    this.owner = null;
    this.tuner.want(null);
    this.sessions = [];
    this.channels = null;
    this.failed = false;
    this.loadedAt = 0;
    this.current = this.previous = null;
    this.guide.setChannels([]);
    this.tellActive(true);
  }

  // ── channels and guide ──

  /** Read the channels (again, when they are older than a few minutes or [force]). */
  refresh(force = false): void {
    if (this.loading || liveTvBlocked()) return;
    const now = Date.now();
    if (!force && this.channels && now - this.loadedAt < CHANNELS_FRESH_MS) return;
    if (DEMO_BUILD && this.demo) {
      this.guideEndMs = now + MAX_AHEAD_MS;
      this.loadedAt = now;
      this.setChannels(sortChannels(demoChannels()));
      return;
    }
    const from = this.sessions;
    if (!from.length) return;
    this.loading = true;
    this.failed = false;
    const asked = this.reading = {};
    const lists = Promise.all(from.map((a) => a.channels().then((x): LiveChannel[] | null => x, () => null)));
    const ends = Promise.all(from.map((a) => a.guideEnd()));
    void Promise.all([lists, ends]).then(([ls, es]) => {
      if (asked !== this.reading) return; // somebody else is watching by now
      this.loading = false;
      if (liveTvBlocked()) return;
      const known = es.filter((x): x is number => x !== null);
      const end = known.length ? Math.max(...known) : now + DEFAULT_AHEAD_MS;
      this.guideEndMs = Math.max(now + MIN_AHEAD_MS, Math.min(now + MAX_AHEAD_MS, end));
      const all = sortChannels(([] as LiveChannel[]).concat(...ls.map((l) => l || [])));
      if (!all.length && ls.some((l) => !l)) {
        this.failed = !this.channels || !this.channels.length;
        this.tell("channels");
        return;
      }
      // (a server came or went meanwhile: read again next time)
      this.loadedAt = from === this.sessions ? now : 0;
      this.setChannels(all);
    });
  }

  private setChannels(all: LiveChannel[]): void {
    this.channels = all;
    this.guide.setChannels(all);
    this.tell("channels");
  }

  private loadWindow(rows: LiveChannel[], fromMs: number, toMs: number): Promise<Programs | null> {
    const out: Programs = {};
    for (const c of rows) out[c.key] = [];
    if (DEMO_BUILD && this.demo) {
      for (const c of rows) out[c.key] = demoPrograms(c.id, fromMs, toMs);
      return Promise.resolve(out);
    }
    const servers = rows.map(serverOf).filter((k, i, a) => a.indexOf(k) === i);
    return Promise.all(servers.map((k) => {
      const api = this.byServer[k];
      const mine = rows.filter((c) => serverOf(c) === k);
      const byId: Record<string, string> = {};
      for (const c of mine) byId[c.id] = c.key;
      return api.programs(mine.map((c) => c.id), fromMs, toMs).then((list) => {
        for (const p of list) if (byId[p.channelId]) out[byId[p.channelId]].push(p);
        return true;
      }, () => false);
    })).then((ok) => (ok.some(Boolean) ? out : null));
  }

  /** One channel's programmes around [atMs] (the player's banner; also without the guide open). */
  needAround(row: number, atMs: number): void {
    if (row >= 0) this.guide.need(windows(row, row, atMs, atMs + PAGE_MS, this.guide.channels.length));
  }

  // ── the tuner ──

  /** [key] is being watched: it becomes the current channel, the one before it the last. */
  watching(key: string): void {
    if (key === this.current) return;
    this.previous = this.current;
    this.current = key;
  }

  tune(by: unknown, c: LiveChannel): void {
    if (liveTvBlocked()) return;
    this.owner = by;
    this.tuner.want(c);
  }

  release(by: unknown): void {
    if (this.owner !== by) return;
    this.owner = null;
    this.tuner.want(null);
  }

  private openStream(c: LiveChannel): Promise<LiveStream> {
    const api = liveTvBlocked() ? undefined : this.api(c);
    return api ? api.open(c).then((s) => this.opened(api, s)) : Promise.reject(new Error("This server isn't set up any more."));
  }

  /** The server's sign of life while a stream is watched. */
  progress(s: LiveStream): void { const a = this.opener(s); if (a) void a.progress(s); }

  switchTracks(s: LiveStream, audioId: string | undefined, subtitleId: string | undefined, session: string): Promise<LiveStream> {
    const a = this.opener(s)!;
    return a.switchTracks(s, audioId, subtitleId, session).then((next) => this.opened(a, next));
  }

  /** End the conversion of a playlist that was replaced. */
  endEncoding(s: LiveStream): void { const a = this.opener(s); if (a) void a.endEncoding(s); }

  /** The page is going: the tuner is given back with a request that outlives it. */
  closing(): void {
    this.owner = null;
    const s = this.tuner.drop();
    const a = s ? this.opener(s) : undefined;
    if (s && a) a.closing(s);
  }
}

const holders = new WeakMap<App, LiveTv>();

export function liveTv(app: App): LiveTv {
  let l = holders.get(app);
  if (!l) { l = new LiveTv(app); holders.set(app, l); }
  return l;
}

/** main.ts, once: ask the servers now and whenever they change. [changed]: Live TV is offered, or no longer. */
export function installLiveTv(app: App, changed: (on: boolean) => void): LiveTv {
  const live = liveTv(app);
  live.listen((e) => { if (e === "active") changed(live.active); });
  onServersChanged(() => live.check()); // (also: one went offline / signed out / came back)
  live.check();
  return live;
}

/** Some server offers Live TV to its user (the nav tab, the "On now" row's switch). */
export function liveActive(app: App): boolean {
  const l = holders.get(app);
  return !!l && l.active;
}
