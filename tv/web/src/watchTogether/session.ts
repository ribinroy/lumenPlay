/**
 * One player in a SyncPlay group (Android core watch/GroupSession.kt, the same
 * spec/cases/watch-together.json). Fed with the server's messages and, every 200 ms (and at
 * [wakeAt]), with what the player is doing; answers with what to do. No clock, player or network
 * of its own: [now] is always this device's clock (ms), the server's is `now + offset`.
 *
 * The group's timeline is one of: standing at P, or "P at server time T, running". Phases:
 *  idle    nothing in the queue
 *  open    the queue's title is being opened
 *  settle  pausing at P; once there the server hears Ready (if it waits for us)
 *  hold    standing at P until the group starts
 *  start   everyone starts at T
 *  play    running; drift.ts keeps us on the timeline
 *  stalled the player waits for data and the group was told
 *  catchUp data is back and we run again; the group follows (the timeline is asked for)
 */
import { DriftMonitor } from "./drift";
import type { GroupCommand, GroupInfo, GroupMessage, GroupQueue, GroupStateName, QueueItem } from "./protocol";

export interface PlayerView {
  /** The server's id of the title open in the player (null: no player). */
  itemId: string | null;
  posMs: number;
  /** 0 = unknown. */
  durationMs: number;
  /** Not paused (it may still wait for data). */
  playing: boolean;
  /** Frames are there: opened, not seeking, not waiting for data. */
  ready: boolean;
  /** The speed can change by a few percent (not with audio passthrough / AVPlay). */
  canRate: boolean;
  /** Seeks land on the keyframe before the asked position (the TVs' own players). */
  snaps?: boolean;
}

export type Effect =
  | { do: "open"; itemId: string; startMs: number }
  | { do: "play" }
  | { do: "pause" }
  | { do: "seek"; posMs: number }
  | { do: "rate"; rate: number }
  | { do: "ready"; posMs: number; playing: boolean; playlistItemId: string }
  | { do: "buffering"; posMs: number; playing: boolean; playlistItemId: string }
  /** The player was paused / started by something else (headphones, another app): so is the group. */
  | { do: "ask"; what: "Pause" | "Unpause" }
  | { do: "close" }
  | { do: "notice"; text: string };

export type Phase = "idle" | "open" | "settle" | "hold" | "start" | "play" | "stalled" | "catchUp";

/** Waiting for data this long is a stall the group hears about. */
export const STALL_MS = 2500;
/** Our own request's echo ("Paused") isn't news. */
const OWN_MS = 2500;
const OUTSIDE_MS = 500;
const SEEK_RETRY_MS = 15_000;
const SEEK_TRIES = 3;
/** Landed this near the asked position (keyframe seeks): as good as there. */
const LANDED_MS = 2000;
const START_NEAR_MS = 250;
const RESTARTS = ["NewPlaylist", "SetCurrentItem", "NextItem", "PreviousItem"];

export const WT_COPY = {
  joined: "{name} joined", left: "{name} left", paused: "Paused for everyone", resumed: "Playing for everyone",
  waiting: "Waiting for someone to catch up", jumped: "Jumped to {time}", next: "Next title for everyone",
};

/** 3725000 → "1:02:05". */
export function clockText(ms: number): string {
  const s = Math.max(0, Math.floor(ms / 1000));
  const p = (n: number) => (n < 10 ? `0${n}` : `${n}`);
  const h = Math.floor(s / 3600);
  return h > 0 ? `${h}:${p(Math.floor(s / 60) % 60)}:${p(s % 60)}` : `${Math.floor(s / 60)}:${p(s % 60)}`;
}

export class GroupSession {
  info: GroupInfo | null = null;
  state: GroupStateName = "Idle";
  queue: GroupQueue | null = null;
  phase: Phase = "idle";
  readonly drift = new DriftMonitor();
  /** Server clock − our clock (TimeSync). */
  offset = 0;

  private joinedAt = 0;
  private posMs = 0;
  private running = false;
  /** Server time the timeline runs from / the pause applies at. */
  private at = 0;
  /** The server waits for our Ready. */
  private owes = false;
  private opened = false;
  private rate = 1;
  private seekAt: number | null = null;
  private seekTries = 0;
  private pausedAt = -1e9;
  private stallSince: number | null = null;
  private outsideSince: number | null = null;
  private seenPlaying = false;
  private startedAt = 0;
  private timelineAsked = false;
  private own: Record<string, number> = {};
  private out: Effect[] = [];

  get current(): QueueItem | null { const q = this.queue; return q && q.index >= 0 ? q.items[q.index] : null; }
  get next(): QueueItem | null { const q = this.queue; return q && q.index >= 0 ? q.items[q.index + 1] || null : null; }
  /** Where the group is now. */
  expected(now: number): number { return this.running ? this.posMs + Math.max(0, now + this.offset - this.at) : this.posMs; }

  /** The user asked for [what] here (Pause, Unpause, Seek, Next): its echo is no news, and no outside pause. */
  asked(what: string, now: number): void { this.own[what] = now; this.outsideSince = null; }
  private mine(what: string, now: number): boolean { const t = this.own[what]; return t !== undefined && now - t < OWN_MS; }
  private notice(text: string): void { this.out.push({ do: "notice", text }); }

  /** The connection was lost: what the server says next starts over (joined again). */
  lost(): void { this.joinedAt = Infinity; }

  // ── messages ──────────────────────────────────────────────────────────────────────────
  message(m: GroupMessage, now: number): void {
    switch (m.type) {
      case "joined":
        this.info = m.info;
        this.state = m.info.state;
        this.joinedAt = m.info.updatedAt;
        this.queue = null; // sent next, whatever we had
        break;
      case "userJoined":
        if (this.info) this.info = { ...this.info, people: this.info.people.concat(m.user) };
        this.notice(WT_COPY.joined.replace("{name}", m.user));
        break;
      case "userLeft":
        if (this.info) {
          const people = this.info.people.slice();
          const i = people.indexOf(m.user);
          if (i >= 0) people.splice(i, 1);
          this.info = { ...this.info, people };
        }
        this.notice(WT_COPY.left.replace("{name}", m.user));
        break;
      case "state": this.stateChange(m.state, m.reason, now); break;
      case "queue": this.queueChange(m.queue, now); break;
      case "command": this.command(m.command, now); break;
      default: break;
    }
  }

  private stateChange(state: GroupStateName, reason: string, now: number): void {
    this.state = state;
    if (state === "Paused" && reason === "Pause" && !this.mine("Pause", now)) this.notice(WT_COPY.paused);
    if (state === "Playing" && reason === "Unpause" && !this.mine("Unpause", now)) this.notice(WT_COPY.resumed);
    if (state === "Waiting" && reason === "Unpause" && !this.mine("Unpause", now)) this.notice(WT_COPY.resumed);
    if (state === "Waiting" && reason === "Buffer" && this.phase !== "stalled") this.notice(WT_COPY.waiting);
  }

  private queueChange(q: GroupQueue, now: number): void {
    const old = this.queue;
    if (old && q.updatedAt < old.updatedAt) return;
    const was = this.current;
    this.queue = q;
    const cur = this.current;
    if (!cur) {
      if (this.phase !== "idle") this.out.push({ do: "close" });
      this.phase = "idle";
      return;
    }
    if (was && was.playlistItemId === cur.playlistItemId && RESTARTS.indexOf(q.reason) < 0) return;
    if (was && was.itemId !== cur.itemId && !this.mine("Next", now)) this.notice(WT_COPY.next);
    this.running = false;
    this.posMs = q.startMs;
    this.owes = true;
    this.opened = false;
    this.phase = "open";
    this.normalRate();
  }

  private command(c: GroupCommand, now: number): void {
    if (this.info && c.groupId !== this.info.id) return;
    if (c.emittedAt < this.joinedAt) return; // from before we (re)joined
    if (c.name === "Stop") {
      if (this.phase !== "idle") this.out.push({ do: "close" });
      this.phase = "idle";
      this.owes = false;
      return;
    }
    const cur = this.current;
    if (!cur || c.playlistItemId !== cur.playlistItemId) return;
    const same = this.running && c.name === "Unpause" && c.when === this.at && c.posMs === this.posMs;
    this.running = c.name === "Unpause";
    this.posMs = c.posMs;
    this.at = c.when;
    if (c.name === "Seek") {
      this.owes = true;
      if (!this.mine("Seek", now)) this.notice(WT_COPY.jumped.replace("{time}", clockText(c.posMs)));
    }
    if (this.phase === "open" || this.phase === "idle") return; // once it's open: there
    if (this.running) {
      this.owes = false; // the group doesn't wait (any more)
      if (same && this.phase === "play") return;
      this.go("start");
    } else this.settle();
  }

  private go(phase: Phase): void { this.phase = phase; this.seekAt = null; this.seekTries = 0; this.stallSince = null; this.outsideSince = null; }
  private settle(): void { this.normalRate(); this.go("settle"); }
  private normalRate(): void { if (this.rate !== 1) { this.rate = 1; this.out.push({ do: "rate", rate: 1 }); } }

  // ── the player ────────────────────────────────────────────────────────────────────────
  /** What the messages and [v] ask for, in order. */
  step(v: PlayerView, now: number): Effect[] {
    this.look(v, now);
    const out = this.out;
    this.out = [];
    return out;
  }

  /** When [step] must run next at the latest (a scheduled start / pause, the end of a speed change); null = the usual 200 ms (a time gone by means nothing). */
  wakeAt(): number | null {
    if (this.phase === "start") return this.at - this.offset - this.drift.startLeadMs;
    if (this.phase === "settle" && !this.owes) return this.at - this.offset;
    if (this.phase === "play") return this.drift.rateUntil;
    return null;
  }

  private pause(now: number): void { this.out.push({ do: "pause" }); this.pausedAt = now; }
  private seek(posMs: number, now: number): void { this.out.push({ do: "seek", posMs: Math.round(posMs) }); this.seekAt = now; this.seekTries++; }
  private near(v: PlayerView): number { return v.canRate ? 40 : 300; }

  private look(v: PlayerView, now: number): void {
    const cur = this.current;
    if (!cur || this.phase === "idle") return;
    if (this.phase === "open") {
      if (v.itemId !== cur.itemId) {
        if (!this.opened) { this.opened = true; this.out.push({ do: "open", itemId: cur.itemId, startMs: Math.round(this.expected(now)) }); }
        return;
      }
      this.opened = true;
      if (!v.ready) return;
      if (this.running) this.go("start"); else this.settle();
    } else if (v.itemId !== cur.itemId) return; // the player is between titles

    if (this.phase === "settle") this.lookSettle(v, now, cur);
    else if (this.phase === "hold") this.lookHold(v, now);
    if (this.phase === "start") this.lookStart(v, now);
    else if (this.phase === "play") this.lookPlay(v, now, cur);
    else if (this.phase === "stalled") {
      if (!v.ready) return;
      if (!v.playing) this.out.push({ do: "play" });
      this.owes = false;
      this.timelineAsked = false;
      this.go("catchUp");
      this.startedAt = now;
      this.out.push({ do: "ready", posMs: Math.round(v.posMs), playing: true, playlistItemId: cur.playlistItemId });
    } else if (this.phase === "catchUp") {
      if (this.stall(v, now, cur)) return;
      // the group runs again but only the others heard from when: ask (a Ready while it plays is answered with it)
      if (this.state === "Playing" && !this.timelineAsked && now - this.startedAt >= 300) {
        this.timelineAsked = true;
        this.out.push({ do: "ready", posMs: Math.round(v.posMs), playing: true, playlistItemId: cur.playlistItemId });
      }
    }
  }

  private lookSettle(v: PlayerView, now: number, cur: QueueItem): void {
    // "pause when you get there": run on until then
    if (!this.owes && v.playing && this.at - this.offset > now && v.posMs < this.posMs) return;
    if (v.playing) this.pause(now);
    if (this.seekAt === null) {
      if (Math.abs(v.posMs - this.posMs) > this.near(v)) { this.seek(this.posMs, now); return; }
    } else if (!v.ready) {
      if (now - this.seekAt >= SEEK_RETRY_MS && this.seekTries < SEEK_TRIES) this.seek(this.posMs, now);
      return;
    } else if (now - this.seekAt < 50) return; // the player hasn't begun it yet
    else if (Math.abs(v.posMs - this.posMs) > LANDED_MS && this.seekTries < SEEK_TRIES) { this.seek(this.posMs, now); return; }
    if (!v.ready || v.playing) return;
    if (this.owes) {
      this.owes = false;
      const pos = Math.abs(v.posMs - this.posMs) <= LANDED_MS ? this.posMs : v.posMs;
      this.out.push({ do: "ready", posMs: Math.round(pos), playing: false, playlistItemId: cur.playlistItemId });
    }
    this.go("hold");
  }

  private lookHold(v: PlayerView, now: number): void {
    if (!v.ready) this.pausedAt = now; // another audio track, a burned-in subtitle: the stream reopens, and plays by itself
    if (!v.playing || !v.ready) { this.outsideSince = null; return; }
    if (this.outsideSince === null) { this.outsideSince = now; return; }
    if (now - this.outsideSince < OUTSIDE_MS) return;
    this.outsideSince = null;
    // the player started by itself (a late autoplay after opening / seeking), or someone pressed play elsewhere
    if (now - this.pausedAt < 2000 || this.mine("Unpause", now)) this.pause(now);
    else { this.asked("Unpause", now); this.out.push({ do: "ask", what: "Unpause" }); }
  }

  private lookStart(v: PlayerView, now: number): void {
    const t = this.at - this.offset; // on our clock
    if (now < t - this.drift.startLeadMs) {
      if (v.playing) {
        if (v.ready && Math.abs(v.posMs + (t - now) - this.posMs) <= START_NEAR_MS) { this.run(now, false); return; }
        this.pause(now);
      }
      if (this.seekAt === null && Math.abs(v.posMs - this.posMs) > this.near(v)) this.seek(this.posMs, now);
      return;
    }
    const late = now - t;
    const off = this.expected(now) - v.posMs;
    if (v.playing && Math.abs(off) <= START_NEAR_MS) { this.run(now, false); return; }
    const jump = Math.abs(off) > START_NEAR_MS + (v.canRate ? 0 : 150);
    if (jump) { this.seek(this.expected(now) + this.drift.leadMs, now); this.drift.seeked(); }
    if (!v.playing) this.out.push({ do: "play" });
    this.run(now, !jump && late < 100 && v.ready);
  }

  private run(now: number, clean: boolean): void {
    this.go("play");
    this.startedAt = now;
    this.seenPlaying = false;
    this.drift.restart(now);
    if (clean) this.drift.started();
  }

  /** Waiting for data for long: tell the group (true: told). */
  private stall(v: PlayerView, now: number, cur: QueueItem): boolean {
    if (v.ready && (v.playing || this.seenPlaying)) { this.stallSince = null; return false; }
    if (this.stallSince === null) this.stallSince = now;
    if (now - this.stallSince < STALL_MS) return false;
    this.normalRate();
    this.go("stalled");
    this.owes = true;
    this.out.push({ do: "buffering", posMs: Math.round(v.posMs), playing: v.playing, playlistItemId: cur.playlistItemId });
    return true;
  }

  private lookPlay(v: PlayerView, now: number, cur: QueueItem): void {
    if (v.playing && v.ready) this.seenPlaying = true;
    const end = v.durationMs > 0 && Math.max(v.posMs, this.expected(now)) > v.durationMs - 1500;
    if (end) { this.normalRate(); return; } // the last moments: the player ends by itself
    if (this.stall(v, now, cur)) return;
    if (!v.ready) { this.normalRate(); this.drift.restart(now); return; }
    if (!v.playing) {
      if (!this.seenPlaying) return;
      this.normalRate();
      this.drift.restart(now);
      if (this.outsideSince === null) this.outsideSince = now;
      if (now - this.outsideSince < OUTSIDE_MS || this.mine("Pause", now)) return;
      this.asked("Pause", now);
      this.out.push({ do: "ask", what: "Pause" });
      return;
    }
    this.outsideSince = null;
    if (this.drift.rateOver(now)) { this.normalRate(); return; }
    if (now + this.offset < this.at) return; // running up to the start
    const c = this.drift.sample(now, this.expected(now) - v.posMs, v.canRate, v.snaps);
    if (!c) return;
    if (c.kind === "rate") { this.rate = c.rate; this.out.push({ do: "rate", rate: c.rate }); }
    else if (c.kind === "seek") this.seek(this.expected(now) + c.leadMs, now);
    else {
      // ahead: hold the picture and start it when the group gets here (the same timeline, from here on)
      this.at += v.posMs - this.posMs;
      this.posMs = v.posMs;
      this.pause(now);
      this.go("start");
    }
  }
}
