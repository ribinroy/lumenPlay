/**
 * `?demo`: a SyncPlay group with fictional members and no server — it answers as Jellyfin's would
 * (Waiting until the player is ready, then everyone starts half a second later).
 */
import { demoPlayable } from "../demo";
import type { MediaItem } from "../model";
import type { JellyfinLikeConfig } from "../store";
import type { GroupSocket, SocketEvents } from "./client";
import type { GroupClient } from "./hub";
import { guid, type CommandName, type GroupAccess, type GroupInfo, type GroupStateName } from "./protocol";

export const DEMO_CFG: JellyfinLikeConfig = { kind: "jellyfin", baseUrl: "https://demo.invalid", token: "demo", userId: "demo", serverId: "demo-jellyfin", serverName: "Demo", userName: "Robin" };
/** What the demo's group is watching. */
export const DEMO_TITLE = "paper-lanterns";
/** The demo group's title, under the id its queue names it by. */
export function demoItem(id: string): MediaItem | null {
  const it = demoPlayable(DEMO_TITLE);
  return it && id === guid(DEMO_TITLE) ? { ...it, id } : null;
}

const LATENCY_MS = 60;

export class DemoGroupClient implements GroupClient {
  readonly cfg = DEMO_CFG;
  private ev: SocketEvents | null = null;
  private info: GroupInfo | null = null;
  private index = 0;
  private pos = 0;
  private from = 0;
  private playing = false;
  private resume = true;
  private seq = 0;

  constructor(private open: boolean) {}
  private now(): number { return Date.now(); }
  private later(fn: () => void, ms = LATENCY_MS): Promise<void> { return new Promise((ok) => setTimeout(() => { fn(); ok(); }, ms)); }
  private entry(i: number): string { return guid(`${this.seq}e${i}`); }

  access(): Promise<GroupAccess> { return Promise.resolve({ create: true, join: true }); }
  list(): Promise<GroupInfo[]> { return Promise.resolve(this.open && !this.info ? [{ id: "demo", name: "Mia · Paper Lanterns", state: "Playing", people: ["Mia", "Jonas"], updatedAt: 0 }] : []); }
  time(): Promise<[number, number]> { const t = this.now(); return Promise.resolve([t, t]); }
  ping(): Promise<void> { return Promise.resolve(); }
  connect(ev: SocketEvents): GroupSocket { this.ev = ev; setTimeout(() => ev.open(), LATENCY_MS); return { close: () => { this.ev = null; } }; }
  episodesFrom(_: string, id: string): Promise<string[]> { return Promise.resolve([id]); }

  create(name: string): Promise<void> {
    return this.later(() => {
      this.enter({ id: "demo", name, state: "Idle", people: ["Robin"], updatedAt: this.now() });
      setTimeout(() => { if (this.info && this.ev) { this.info.people.push("Mia"); this.ev.message({ type: "userJoined", user: "Mia" }); } }, 3500);
    });
  }
  join(): Promise<void> {
    return this.later(() => {
      this.enter({ id: "demo", name: "Mia · Paper Lanterns", state: "Playing", people: ["Mia", "Jonas", "Robin"], updatedAt: this.now() });
      this.queue([DEMO_TITLE], 41 * 60_000);
    });
  }
  private enter(info: GroupInfo): void { this.info = info; if (this.ev) this.ev.message({ type: "joined", info: { ...info, people: info.people.slice() } }); }
  leave(): Promise<void> { this.info = null; this.ev = null; return Promise.resolve(); }

  private queue(ids: string[], startMs: number): void {
    this.index = 0; this.seq++;
    this.pos = startMs; this.playing = false; this.resume = true;
    this.state("Waiting", "Play");
    if (this.ev) this.ev.message({ type: "queue", queue: { reason: "NewPlaylist", updatedAt: this.now(), items: ids.map((itemId, i) => ({ itemId: guid(itemId), playlistItemId: this.entry(i) })), index: 0, startMs } });
  }
  private state(s: GroupStateName, reason: string): void { if (this.ev) this.ev.message({ type: "state", state: s, reason }); }
  private command(name: CommandName, when = this.now()): void {
    if (this.ev && this.info) this.ev.message({ type: "command", command: { groupId: this.info.id, playlistItemId: this.entry(this.index), when, posMs: this.pos, name, emittedAt: this.now() } });
  }
  private settle(): void { if (this.playing) this.pos += Math.max(0, this.now() - this.from); this.playing = false; }
  private start(): void { this.playing = true; this.from = this.now() + 500; this.command("Unpause", this.from); }

  setQueue(ids: string[], startMs: number): Promise<void> { return this.later(() => this.queue(ids, startMs)); }
  setItem(): Promise<void> { return Promise.resolve(); }
  next(): Promise<void> { return Promise.resolve(); }
  pause(): Promise<void> { return this.later(() => { this.settle(); this.resume = false; this.command("Pause"); this.state("Paused", "Pause"); }); }
  unpause(): Promise<void> { return this.later(() => { if (this.playing) return; this.resume = true; this.start(); this.state("Playing", "Unpause"); }); }
  seek(posMs: number): Promise<void> { return this.later(() => { this.resume = this.playing || this.resume; this.playing = false; this.pos = posMs; this.command("Seek"); this.state("Waiting", "Seek"); }); }
  report(what: "Ready" | "Buffering"): Promise<void> {
    return this.later(() => {
      if (what !== "Ready" || this.playing) return;
      if (this.resume) { this.start(); this.state("Playing", "Ready"); } else { this.command("Pause"); this.state("Paused", "Ready"); }
    });
  }
}
