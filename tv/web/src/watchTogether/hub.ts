/**
 * Watch together (Android core watch/WatchTogether.kt): the one group this app is in — joined over
 * Jellyfin's SyncPlay (client.ts), kept in step by session.ts — and the open groups it can offer.
 * Jellyfin only: Plex's Watch Together has no public API and Emby has nothing compatible.
 *
 * Leaving the player leaves the group (unless the group itself changes or ends the title); so
 * does the TV app going to the background. A dropped connection joins again by itself.
 *
 * THE Kids choke point: someone else picks what a group plays, so while [HubHost.blocked] (Kids is
 * who's watching) nothing here is offered, asked for, joined or kept — see [TogetherHub.shut].
 */
import type { Identity } from "../api/jellyfin";
import { HttpError } from "../http";
import type { MediaItem } from "../model";
import type { JellyfinLikeConfig } from "../store";
import { SyncPlayClient, type GroupSocket } from "./client";
import { guid, type GroupAccess, type GroupInfo, type GroupMessage } from "./protocol";
import { GroupSession, type Effect, type PlayerView } from "./session";
import { TimeSync } from "./timeSync";

/** The player screen, as the group drives it. */
export interface PlayerPort {
  readonly item: MediaItem;
  view(): Omit<PlayerView, "itemId">;
  play(): void;
  pause(): void;
  seek(ms: number): void;
  rate(r: number): void;
  notice(text: string): void;
  /** The group's title changed: play that one instead. */
  open(item: MediaItem, startMs: number): void;
  close(): void;
}

export type GroupLink = "off" | "starting" | "on" | "reconnecting";
export type GroupClient = Pick<SyncPlayClient, "cfg" | "access" | "list" | "time" | "create" | "join" | "leave" | "setQueue" | "setItem" | "next" | "pause" | "unpause" | "seek" | "ping" | "report" | "episodesFrom" | "connect">;
export interface OpenGroup { cfg: JellyfinLikeConfig; info: GroupInfo }

/** What the hub needs from the app. */
export interface HubHost {
  readonly identity: Identity;
  /** The connected Jellyfin servers (not Emby). */
  servers(): JellyfinLikeConfig[];
  client(cfg: JellyfinLikeConfig): GroupClient;
  item(cfg: JellyfinLikeConfig, id: string): Promise<MediaItem | null>;
  openPlayer(item: MediaItem, startMs: number): void;
  /** A notice while no player is up. */
  say(text: string): void;
  /** Kids is who's watching: there is no Watch together. */
  blocked(): boolean;
}

export const TOGETHER = {
  title: "Watch together",
  ended: "Watch together has ended", left: "You left the group", lost: "Connection to the group lost. Reconnecting…", back: "Back in the group",
  failed: "Couldn't start watching together", joinFailed: "Couldn't join the group", denied: "Your Jellyfin user may not do this",
  noTitle: "Can't open the title the group is watching", unreachable: "Couldn't reach the group", idle: "The group hasn't picked a title yet",
};

const TICK_MS = 200;
const LIST_EVERY_MS = 30_000;
const ACCESS_TTL_MS = 30 * 60_000;
const JOIN_WAIT_MS = 8000;
const BACKOFF_MS = [500, 1000, 2000, 4000, 8000, 15_000];
const GIVE_UP_MS = 120_000;
const NONE: GroupAccess = { create: false, join: false };

/** The group's name in every client's list: who, and what ("anna · Paper Lanterns"). */
export function groupName(user: string, item: MediaItem): string {
  const t = item.type === "episode" ? item.seriesTitle || item.title : item.title;
  const s = `${user || "LumenPlay"} · ${t}`;
  return s.length > 60 ? `${s.slice(0, 59)}…` : s;
}

interface Run { client: GroupClient; session: GroupSession; sync: TimeSync; socket: GroupSocket | null; groupId: string | null; joined: ((ok: boolean, why?: string) => void) | null; tick: ReturnType<typeof setTimeout> | null; time: ReturnType<typeof setTimeout> | null; opening: string | null;
  /** The group has a title (or is getting one): what plays here isn't put to it. */
  queued: boolean; creating: boolean }

export class TogetherHub {
  link: GroupLink = "off";
  groups: OpenGroup[] = [];
  private run: Run | null = null;
  private port: PlayerPort | null = null;
  private swapping = false;
  private listeners: Array<() => void> = [];
  private known: Record<string, { at: number; access: GroupAccess }> = {};
  private poll: ReturnType<typeof setTimeout> | null = null;
  private lastList = -1e9;
  private watching = false;

  constructor(private host: HubHost, readonly now: () => number = () => performance.now() + BOOT) {}

  // ── what the screens show ─────────────────────────────────────────────────────────────
  onChange(fn: () => void): () => void { this.listeners.push(fn); return () => { this.listeners = this.listeners.filter((f) => f !== fn); }; }
  private changed(): void { for (const f of this.listeners.slice()) f(); }
  get active(): boolean { return this.link !== "off"; }
  /** The group's member names (null: in no group). */
  get people(): string[] { return this.run && this.run.session.info ? this.run.session.info.people : []; }
  get name(): string { return this.run && this.run.session.info ? this.run.session.info.name : ""; }
  /** Someone is loading: the group stands. */
  get waiting(): boolean { return !!this.run && this.link === "on" && this.run.session.state === "Waiting"; }
  /** In a group with no title on. */
  get idle(): boolean { return this.link === "on" && !this.port && !!this.run && this.run.session.phase === "idle"; }
  /** The queue's next title (its server id), null at the end. */
  get nextId(): string | null { const n = this.run && this.run.session.next; return n ? n.itemId : null; }
  /** For the tests: where the group is now. */
  expected(): number | null { return this.run && this.run.session.current ? this.run.session.expected(this.now()) : null; }

  /** Kids is on: out of the group and nothing known is kept. True = don't go on. Asked before anything is done. */
  private shut(): boolean {
    if (!this.host.blocked()) return false;
    const had = this.groups.length > 0 || Object.keys(this.known).length > 0;
    this.known = {};
    this.groups = [];
    if (this.run) this.end(null, true); else if (had) this.changed();
    return true;
  }
  /** Kids was started or left: out at once; back again only as an offer, never in the old group. */
  blockChanged(): void {
    if (this.shut()) { this.changed(); return; }
    if (this.watching) void this.refresh();
    this.changed();
  }

  private key(c: JellyfinLikeConfig): string { return `${c.baseUrl}|${c.userId}`; }
  /** What the user may do on [serverId]'s server, as last heard (nothing until [prime] asked). */
  access(serverId: string): GroupAccess {
    if (this.host.blocked()) return NONE;
    const c = this.host.servers().filter((s) => s.serverId === serverId)[0];
    const k = c ? this.known[this.key(c)] : undefined;
    return k ? k.access : NONE;
  }
  /** Ask every Jellyfin server what this user may do (remembered for half an hour). */
  async prime(): Promise<void> {
    if (this.shut()) return;
    await Promise.all(this.host.servers().map(async (c) => {
      const k = this.key(c), had = this.known[k];
      if (had && this.now() - had.at < ACCESS_TTL_MS) return;
      try { this.known[k] = { at: this.now(), access: await this.host.client(c).access() }; } catch { /* asked again next time */ }
    }));
    this.shut(); // (started meanwhile)
  }

  /** Home / Details are in front: the open groups are looked up now and then. */
  watch(on: boolean): void {
    this.watching = on;
    if (!on) { if (this.poll) clearTimeout(this.poll); this.poll = null; return; }
    if (!this.poll) this.schedule(Math.max(0, this.lastList + LIST_EVERY_MS / 3 - this.now()));
  }
  private schedule(ms: number): void {
    this.poll = setTimeout(() => { void this.refresh().then(() => { if (this.watching) this.schedule(LIST_EVERY_MS); else this.poll = null; }); }, ms);
  }
  async refresh(): Promise<void> {
    if (this.shut()) return;
    this.lastList = this.now();
    await this.prime();
    const found: OpenGroup[] = [];
    await Promise.all(this.host.servers().map(async (cfg) => {
      if (!this.access(cfg.serverId).join) return;
      try { for (const info of await this.host.client(cfg).list()) found.push({ cfg, info }); } catch (e) {
        if (e instanceof HttpError && e.status === 403) delete this.known[this.key(cfg)];
      }
    }));
    if (this.shut()) return; // (started meanwhile)
    const text = (g: OpenGroup[]) => g.map((x) => `${x.info.id}${x.info.name}${x.info.people.join()}`).join("|");
    const was = text(this.groups);
    this.groups = found;
    if (text(found) !== was) this.changed();
  }

  // ── starting, joining, leaving ────────────────────────────────────────────────────────
  /** Start a group on [item]'s server, playing [item] (and, an episode, the ones after it) from [startMs]. */
  async create(item: MediaItem, startMs: () => number): Promise<void> {
    if (this.shut()) return;
    const cfg = this.host.servers().filter((c) => c.serverId === item.serverId)[0];
    if (!cfg || this.active) return;
    const run = this.begin(cfg);
    run.queued = run.creating = true;
    try {
      const ids = this.idsFrom(run, item);
      await this.connect(run);
      await this.joining(run, () => run.client.create(groupName(cfg.userName, item)));
      const list = await ids;
      if (this.run === run) await run.client.setQueue(list, startMs());
    } catch (e) { this.failed(run, e, TOGETHER.failed); }
  }

  async join(g: OpenGroup): Promise<void> {
    if (this.shut() || this.active) return;
    const run = this.begin(g.cfg);
    run.groupId = g.info.id;
    try {
      await this.connect(run);
      await this.joining(run, () => run.client.join(g.info.id));
      if (this.run === run && g.info.state === "Idle") this.say(TOGETHER.idle);
    } catch (e) { this.failed(run, e, TOGETHER.joinFailed); }
  }

  private failed(run: Run, e: unknown, text: string): void {
    if (this.run !== run) return;
    const denied = e instanceof HttpError && e.status === 403;
    if (denied) delete this.known[this.key(run.client.cfg)];
    this.end(denied ? TOGETHER.denied : text, true);
  }

  /** Leave the group (the player plays on alone). [closing]: the page is going away. */
  leave(text: string | null = null, closing = false): void { this.end(text, true, closing); }

  private end(text: string | null, tellServer: boolean, closing = false): void {
    const run = this.run;
    if (!run) return;
    this.run = null;
    this.link = "off";
    if (run.tick) clearTimeout(run.tick);
    if (run.time) clearTimeout(run.time);
    const close = () => { if (run.socket) run.socket.close(); };
    if (tellServer) { const left = run.client.leave(closing); left.then(close, close); if (closing) close(); } else close();
    if (this.port) this.port.rate(1);
    if (text) this.say(text);
    this.lastList = -1e9;
    this.changed();
  }

  private say(text: string): void { if (this.port) this.port.notice(text); else this.host.say(text); }

  private begin(cfg: JellyfinLikeConfig): Run {
    const run: Run = { client: this.host.client(cfg), session: new GroupSession(), sync: new TimeSync(), socket: null, groupId: null, joined: null, tick: null, time: null, opening: null, queued: false, creating: false };
    this.run = run;
    this.link = "starting";
    this.changed();
    return run;
  }

  /** The socket up and the clocks compared. */
  private connect(run: Run): Promise<void> {
    return new Promise<void>((ok, no) => {
      let up = false;
      run.socket = run.client.connect({
        open: () => { up = true; run.sync.restart(); this.measure(run).then(ok, no); },
        message: (m) => this.message(run, m),
        down: () => { run.socket = null; if (!up || this.link !== "on") no(new Error("no connection")); else void this.reconnect(run); },
      });
    });
  }

  /** [ask] and wait until the server says we're in. */
  private joining(run: Run, ask: () => Promise<void>): Promise<void> {
    if (this.shut() || this.run !== run) return Promise.reject(new Error("left")); // (while the socket came up)
    return new Promise<void>((ok, no) => {
      const t = setTimeout(() => { run.joined = null; no(new Error("no answer")); }, JOIN_WAIT_MS);
      run.joined = (yes, why) => {
        clearTimeout(t);
        run.joined = null;
        if (!yes) { no(new GroupGone(why)); return; }
        if (this.run !== run) return;
        this.link = "on";
        this.changed();
        this.tick(run);
        ok();
      };
      ask().catch((e) => { clearTimeout(t); run.joined = null; no(e); });
    });
  }

  private async measure(run: Run): Promise<void> {
    const sent = this.now();
    const [a, b] = await run.client.time();
    if (this.run !== run) return;
    run.sync.add(sent, a, b, this.now());
    run.session.offset = run.sync.offset;
    if (run.time) clearTimeout(run.time);
    const again = () => { this.measure(run).catch(() => { if (this.run === run) run.time = setTimeout(again, 10_000); }); };
    run.time = setTimeout(again, run.sync.nextMs);
    if (this.link === "on") run.client.ping(run.sync.ping).catch(() => undefined); // (only members may)
  }

  private async reconnect(run: Run): Promise<void> {
    if (this.run !== run) return;
    this.link = "reconnecting";
    run.session.lost();
    this.say(TOGETHER.lost);
    this.changed();
    const since = this.now();
    for (let i = 0; this.run === run; i++) {
      await new Promise((r) => setTimeout(r, BACKOFF_MS[Math.min(i, BACKOFF_MS.length - 1)]));
      if (this.shut() || this.run !== run) return;
      try {
        await this.connect(run);
        if (this.run !== run) return;
        await this.joining(run, () => run.client.join(run.groupId || ""));
        this.say(TOGETHER.back);
        return;
      } catch (e) {
        if (this.run !== run) return;
        if (run.socket) { run.socket.close(); run.socket = null; }
        if (e instanceof GroupGone) { this.end(TOGETHER.ended, false); return; }
        if (this.now() - since > GIVE_UP_MS) { this.end(TOGETHER.ended, false); return; }
      }
    }
  }

  private message(run: Run, m: GroupMessage): void {
    if (this.shut() || this.run !== run) return;
    if (m.type === "error" || m.type === "left") {
      if (run.joined) run.joined(false, m.type === "error" ? m.error : undefined);
      else this.end(TOGETHER.ended, false);
      return;
    }
    run.session.message(m, this.now());
    if (m.type === "queue") { run.queued = true; run.creating = false; }
    if (m.type === "joined" && !run.creating) run.queued = m.info.state !== "Idle";
    if (m.type === "command" && m.command.name === "Stop" && run.session.current && run.session.phase === "idle") run.queued = false;
    if (m.type === "joined") { run.groupId = m.info.id; if (run.joined) run.joined(true); }
    this.changed();
    this.tick(run);
  }

  // ── the player ────────────────────────────────────────────────────────────────────────
  attach(p: PlayerPort): void { this.port = p; this.swapping = false; if (this.run) { this.run.opening = null; this.tick(this.run); } }
  /** The player closed: out of the group, unless the group itself swapped or ended the title. */
  detach(p: PlayerPort): void {
    if (this.port !== p) return;
    this.port = null;
    if (!this.swapping) this.leave();
    this.changed();
  }

  private tick(run: Run): void {
    if (this.shut() || this.run !== run) return;
    if (run.tick) clearTimeout(run.tick);
    const now = this.now();
    const p = this.port;
    const v: PlayerView = p ? { itemId: guid(p.item.id), ...p.view() } : { itemId: null, posMs: 0, durationMs: 0, playing: false, ready: false, canRate: false };
    if (p && v.ready && !run.queued && this.link === "on" && run.session.phase === "idle" && p.item.serverId === run.client.cfg.serverId && (p.item.type === "movie" || p.item.type === "episode")) {
      // a group without a title: what is opened here is what everyone watches
      run.queued = true;
      run.session.asked("Next", now);
      this.send(run, this.idsFrom(run, p.item).then((ids) => run.client.setQueue(ids, v.posMs)));
    }
    for (const e of run.session.step(v, now)) { this.perform(run, e); if (this.run !== run) return; }
    const wake = run.session.wakeAt();
    const wait = wake !== null && wake > now ? Math.min(TICK_MS, wake - now) : TICK_MS;
    run.tick = setTimeout(() => this.tick(run), Math.max(1, wait));
  }

  private perform(run: Run, e: Effect): void {
    const p = this.port;
    const c = run.client;
    switch (e.do) {
      case "open": void this.open(run, e.itemId, e.startMs); break;
      case "play": if (p) p.play(); break;
      case "pause": if (p) p.pause(); break;
      case "seek": if (p) p.seek(e.posMs); break;
      case "rate": if (p) p.rate(e.rate); break;
      case "ready": case "buffering":
        this.send(run, c.report(e.do === "ready" ? "Ready" : "Buffering", this.now() + run.session.offset, e.posMs, e.playing, e.playlistItemId));
        break;
      case "ask": this.send(run, e.what === "Pause" ? c.pause() : c.unpause()); break;
      case "close": if (p) { this.swapping = true; p.close(); this.swapping = false; } break;
      case "notice": this.say(e.text); break;
    }
  }
  private send(run: Run, sent: Promise<void>): void {
    sent.catch(() => { if (this.run === run && this.link === "on") this.say(TOGETHER.unreachable); });
  }

  private async open(run: Run, itemId: string, startMs: number): Promise<void> {
    run.opening = itemId;
    let item: MediaItem | null = null;
    try { item = await this.host.item(run.client.cfg, itemId); } catch { /* below */ }
    if (this.shut() || this.run !== run || run.opening !== itemId) return; // left, or the group moved on
    if (!item) { this.leave(TOGETHER.noTitle); return; }
    if (this.port) { this.swapping = true; this.port.open(item, startMs); this.swapping = false; } else this.host.openPlayer(item, startMs);
  }

  // ── what the user does in the player acts on the group (true: handled here) ───────────
  private ready(): Run | null {
    if (this.shut() || !this.run || this.link === "starting") return null;
    return this.run;
  }
  private request(what: string, go: (r: Run) => Promise<void>): boolean {
    const r = this.ready();
    if (!r || r.session.phase === "idle") return false; // (no title in the group: this player is on its own)
    if (this.link === "reconnecting") { this.say(TOGETHER.lost); return true; }
    r.session.asked(what, this.now());
    this.send(r, go(r));
    return true;
  }
  /** Play / pause for everyone. While the group waits for someone, play starts it without them. */
  toggle(): boolean {
    const p = this.port;
    if (!p) return false;
    if (p.view().playing) return this.request("Pause", (r) => { p.pause(); return r.client.pause(); });
    return this.request("Unpause", (r) => r.client.unpause());
  }
  seek(ms: number): boolean { return this.request("Seek", (r) => r.client.seek(ms)); }
  next(): boolean {
    const r = this.ready();
    const cur = r && r.session.current;
    if (!r || r.session.phase === "idle") return false;
    if (!cur || !this.nextId) return true;
    return this.request("Next", (x) => x.client.next(cur.playlistItemId));
  }
  /** Another title (the episode shelf): the queue's own entry, else a new queue from there. */
  playItem(item: MediaItem): boolean {
    return this.request("Next", async (r) => {
      const q = r.session.queue;
      const hit = q ? q.items.filter((x) => x.itemId === guid(item.id))[0] : undefined;
      if (hit) return r.client.setItem(hit.playlistItemId);
      return r.client.setQueue(await this.idsFrom(r, item), item.positionMs || 0);
    });
  }
  /** What is queued for [item]: itself, or (an episode) it and the ones after it. */
  private idsFrom(r: Run, item: MediaItem): Promise<string[]> {
    return item.type === "episode" && item.seriesId ? r.client.episodesFrom(item.seriesId, item.id) : Promise.resolve([item.id]);
  }
}

/** The server says the group is no more (or not for us). */
class GroupGone extends Error {
  constructor(why?: string) { super(why || "gone"); Object.setPrototypeOf(this, GroupGone.prototype); }
}

const BOOT = Date.now() - performance.now();
