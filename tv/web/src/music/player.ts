/**
 * The one music player: plays the queue, one song at a time, and lives as long as the page — moving
 * between pages never touches it. Tries the file itself first, then the server's conversion, then
 * the other server's copy. In a browser the next song is fetched ahead on a second element, so the
 * change is quick; it is still a change of element, not a true gapless join. TVs have one decoder:
 * there the next song loads when its turn comes.
 */
import { refKey, type MusicRef, type Track } from "./model";
import { current, cycleRepeat, EMPTY, insert, load, move, keepOnly, nextAt, prevAt, remove, setShuffle, type Queue } from "./queue";
import type { MusicSource, Stream } from "./source";

export type PlayerEvent = "track" | "state" | "time" | "queue" | "volume" | "seek" | "skipped" | "unreachable";
export type PlayState = "idle" | "loading" | "playing" | "paused" | "failed";

export interface PlayerDeps {
  audio(): HTMLAudioElement;
  /** The servers holding [track] now, the one to ask first first. */
  sources(track: Track): MusicSource[];
  /** Music may not play now (Kids is watching, a video is up). */
  blocked(): boolean;
  /** "Sync progress & watched" is on. */
  reports(): boolean;
  /** Fetch the next song ahead on a second element. */
  ahead: boolean;
  memory?: { getItem(k: string): string | null; setItem(k: string, v: string): void } | null;
}

export const VOLUME_KEY = "lumenplay.music.volume.v1";
const AHEAD_MS = 20_000;
const REPORT_MS = 10_000;
/** Previous goes back to the start of the song once this much of it has played. */
export const RESTART_MS = 3000;
const MAX_FAILS = 3;
/** A server that can't be reached is tried again after these; then the song waits paused in its place ("unreachable"). */
const RETRY_MS = [2000, 5000, 10_000];

interface Deck { el: HTMLAudioElement; id: number; stream: Stream; source: MusicSource; session: string; offsetMs: number; /** On its way to this place in the file. */ toMs?: number }

const serverOf = (s: MusicSource): string => `${s.kind}:${s.serverId}`;
const wayOf = (id: number, s: MusicSource, converted: boolean): string => `${id}|${serverOf(s)}|${converted}`;

export class MusicPlayer {
  queue: Queue = EMPTY;
  state: PlayState = "idle";
  volume = 1;
  muted = false;
  private hushed = false;
  /** Where the last change of song went: 1 = on, -1 = back. */
  way: 1 | -1 = 1;
  /** The song just passed over because no server could play it ("skipped"). */
  skipped = "";
  private deck: Deck | null = null;
  private warm: Deck | null = null;
  private warming = -1;
  private spare: HTMLAudioElement[] = [];
  private gen = 0;
  /** Where to go on from when the element was given up (a video took over). */
  private heldMs = 0;
  private fails = 0;
  /** Ways of a queue entry that don't work (`entry|server|converted`), and servers that didn't answer since the last sound. */
  private bad: Record<string, true> = {};
  private away: Record<string, true> = {};
  private retries = 0;
  private reportedAt = 0;
  private reporting = false;
  private listeners: Array<(e: PlayerEvent) => void> = [];

  constructor(private deps: PlayerDeps) {
    try {
      const v = JSON.parse((deps.memory && deps.memory.getItem(VOLUME_KEY)) || "null") as { v: number; m: boolean } | null;
      if (v && v.v >= 0 && v.v <= 1) { this.volume = v.v; this.muted = v.m === true; }
    } catch { /* the default */ }
  }

  listen(fn: (e: PlayerEvent) => void): () => void { this.listeners.push(fn); return () => { this.listeners = this.listeners.filter((x) => x !== fn); }; }
  private tell(e: PlayerEvent): void { for (const f of this.listeners.slice()) f(e); }
  private become(s: PlayState): void { if (this.state !== s) { this.state = s; this.tell("state"); } }

  get track(): Track | null { const e = current(this.queue); return e ? e.track : null; }
  /** One of [refs] is what plays, or waits paused: the song's album or artist, or the playlist it came from. */
  isFrom(refs: MusicRef[]): boolean {
    const t = this.track, from = this.queue.from;
    return !!t && [t.albumRef, t.artistRef, from === "favorites" ? undefined : from].some((x) => !!x && refs.some((r) => refKey(r) === refKey(x)));
  }
  /** Sounding, or about to. */
  get on(): boolean { return this.state === "playing" || this.state === "loading"; }
  get positionMs(): number { return this.deck ? this.deck.toMs !== undefined ? this.deck.toMs : this.deck.offsetMs + (this.deck.el.currentTime || 0) * 1000 : this.heldMs; }
  get durationMs(): number {
    const t = this.track;
    const d = this.deck && !this.deck.stream.converted ? this.deck.el.duration : NaN;
    return isFinite(d) && d > 0 ? d * 1000 : t ? t.durationMs : 0;
  }

  // ── what to play ──

  play(tracks: Track[], start: number | null, shuffle: boolean = this.queue.shuffle, from?: Queue["from"]): void {
    if (!tracks.length || this.deps.blocked()) return;
    this.end();
    this.way = 1;
    this.queue = load(this.queue, tracks, start, shuffle, undefined, from);
    this.fails = 0;
    this.bad = {};
    this.tell("queue");
    this.begin(0);
  }
  /** An endless queue (queue.ts Feed) from its playing song on. */
  playFed(q: Queue): void {
    if (q.at < 0 || this.deps.blocked()) return;
    this.end();
    this.way = 1;
    this.queue = q;
    this.fails = 0;
    this.bad = {};
    this.tell("queue");
    this.begin(0);
  }
  /** Other songs around the playing one, which isn't touched. */
  refill(q: Queue): void {
    const was = current(this.queue), now = current(q);
    if (!was || !now || was.id !== now.id) return;
    this.queue = q;
    this.rewarm();
    this.tell("queue");
  }
  jump(i: number, way: 1 | -1 = i < this.queue.at ? -1 : 1): void {
    const e = this.queue.entries[i];
    if (!e || this.deps.blocked()) return;
    for (const k of Object.keys(this.bad)) if (k.indexOf(`${e.id}|`) === 0) delete this.bad[k];
    this.way = way;
    this.end();
    this.queue = { ...this.queue, at: i };
    this.fails = 0;
    this.tell("queue");
    this.begin(0);
  }
  next(): void { const i = nextAt(this.queue, false); if (i !== null) this.jump(i, 1); }
  prev(): void {
    const i = this.positionMs > RESTART_MS ? null : prevAt(this.queue);
    if (i === null) { this.seek(0, false); return; }
    this.jump(i, -1);
  }
  add(tracks: Track[], next: boolean): void {
    if (this.deps.blocked() || !tracks.length) return;
    const idle = this.queue.at < 0;
    this.queue = insert(this.queue, tracks, next);
    this.rewarm();
    this.tell("queue");
    if (idle) this.begin(0);
  }
  remove(i: number): void { this.queue = remove(this.queue, i); this.rewarm(); this.tell("queue"); }
  /** Another order; what plays isn't touched. */
  move(from: number, to: number): void { const q = move(this.queue, from, to); if (q === this.queue) return; this.queue = q; this.rewarm(); this.tell("queue"); }
  setShuffle(on: boolean): void { this.queue = setShuffle(this.queue, on); this.rewarm(); this.tell("queue"); }
  cycleRepeat(): void { this.queue = cycleRepeat(this.queue); this.rewarm(); this.tell("queue"); }

  toggle(): void { if (this.on) this.pause(); else this.resume(); }
  pause(): void {
    if (!this.on) return;
    if (!this.deck) { this.gen++; this.become("paused"); return; } // still looking for the song
    this.deck.el.pause();
    this.become("paused");
    this.report("progress");
  }
  resume(): void {
    if (this.queue.at < 0 || this.on || this.deps.blocked()) return;
    if (!this.deck) { this.fails = 0; this.fresh(); this.bad = {}; this.begin(this.heldMs); return; }
    this.become("playing");
    this.start(this.deck);
    this.report("progress");
  }
  /** Told of right now: a place someone chose, not one playback reached (the seek lines glide to it). */
  sliding = false;
  /** [glide]: false = a start over, not a place on the line. */
  seek(ms: number, glide = true): void { this.sliding = glide; try { this.seekTo(ms); } finally { this.sliding = false; } }
  private seekTo(ms: number): void {
    const at = Math.max(0, Math.min(ms, Math.max(0, this.durationMs - 250)));
    const d = this.deck;
    if (!d) { this.heldMs = at; this.tell("time"); this.tell("seek"); return; }
    if (d.stream.converted) { const was = this.on; this.drop(); this.reporting = false; this.heldMs = at; if (was) this.begin(at, true); else this.tell("time"); return; }
    if (d.toMs !== undefined) d.toMs = at;
    else try { d.el.currentTime = at / 1000; } catch { /* not loaded yet */ }
    this.tell("time");
    this.tell("seek");
    this.report("progress");
  }
  /** A queue from before the reload: there, paused at [fromMs]; no sound and no word to a server until Play. */
  restore(q: Queue, fromMs: number): void {
    if (this.queue.at >= 0 || q.at < 0 || this.deps.blocked()) return;
    this.queue = q;
    this.heldMs = fromMs;
    this.become("paused");
    this.tell("queue");
    this.tell("track");
    this.tell("time");
  }
  /** Servers went: only songs with a copy [ok] lets through stay. */
  restrict(ok: (r: MusicRef) => boolean): void {
    if (this.queue.at < 0) return;
    const k = keepOnly(this.queue, ok);
    if (!k) { this.stop(); return; }
    if (k.queue === this.queue) return;
    if (k.moved) { this.end(); this.become("paused"); }
    this.queue = k.queue;
    this.rewarm();
    this.tell("queue");
    if (k.moved) { this.tell("track"); this.tell("state"); this.tell("time"); }
  }
  /** Nothing queued any more. */
  stop(): void {
    this.end();
    if (this.hushed) this.hush(false);
    this.queue = { ...EMPTY, shuffle: this.queue.shuffle, repeat: this.queue.repeat };
    this.heldMs = 0;
    this.become("idle");
    this.tell("queue");
    this.tell("track");
  }
  /** Something else is about to sound: pause; [release]: give the decoder up too (TVs have one). */
  yieldTo(release: boolean): void {
    this.pause();
    if (!release || !this.deck) return;
    const at = this.positionMs;
    this.end();
    this.heldMs = at;
  }
  /** The page is going: the servers hear where it stopped. */
  leaving(): void { this.report("stop", true); }

  setVolume(v: number, muted = false): void {
    this.volume = Math.max(0, Math.min(1, v));
    this.muted = muted;
    for (const d of [this.deck, this.warm]) if (d) this.loud(d.el);
    try { if (this.deps.memory) this.deps.memory.setItem(VOLUME_KEY, JSON.stringify({ v: this.volume, m: this.muted })); } catch { /* this session only */ }
    this.tell("volume");
  }
  /** Mute where the volume is the device's own (TVs): the music only, for the songs to come too, until [stop] or the next start. */
  hush(on: boolean): void {
    this.hushed = this.muted = on;
    for (const d of [this.deck, this.warm]) if (d) this.loud(d.el);
    this.tell("volume");
  }
  private loud(el: HTMLAudioElement): void {
    // heard loudness, not amplitude: half-way sounds about half as loud
    try { el.volume = Math.pow(this.volume, 2); el.muted = this.muted; } catch { /* the device's own volume */ }
  }

  // ── one song ──

  private begin(fromMs: number, converted = false): void {
    const entry = current(this.queue);
    if (!entry) return;
    const mine = ++this.gen;
    this.heldMs = fromMs;
    this.tell("track");
    this.tell("time");
    this.become("loading");
    const w = this.warm;
    if (w && w.id === entry.id && !fromMs) { this.warm = null; this.warming = -1; this.take(w, mine); return; }
    this.cool();
    void this.open(entry.track, entry.id, fromMs, converted, mine);
  }

  private fresh(): void { this.away = {}; this.retries = 0; }

  /** The first way to play it that isn't known not to work: each copy's file, then each copy converted. */
  private async open(track: Track, id: number, fromMs: number, converted: boolean, mine: number): Promise<void> {
    const from = this.deps.sources(track);
    const ways = from.map((s) => ({ s, converted: false })).concat(from.map((s) => ({ s, converted: true }))).filter((w) => w.converted || !converted);
    for (let i = 0; i < ways.length; i++) {
      if (this.away[serverOf(ways[i].s)] || this.bad[wayOf(id, ways[i].s, ways[i].converted)]) continue;
      const session = `lpm${Date.now().toString(36)}${Math.floor(Math.random() * 1e6).toString(36)}`;
      const stream = await ways[i].s.stream(track, ways[i].converted, fromMs, session).catch(() => null);
      if (mine !== this.gen) return;
      if (!stream) continue;
      const el = this.spare.pop() || this.deps.audio();
      const deck: Deck = { el, id, stream, source: ways[i].s, session, offsetMs: stream.converted ? fromMs : 0, toMs: !stream.converted && fromMs > 0 ? fromMs : undefined };
      el.onerror = () => this.broke(deck, track, converted);
      el.src = stream.url;
      if (!stream.converted && fromMs > 0) el.addEventListener("loadedmetadata", () => { if (this.deck !== deck) return; try { el.currentTime = (deck.toMs || 0) / 1000; } catch { /* from the start */ } deck.toMs = undefined; }, { once: true });
      this.take(deck, mine);
      return;
    }
    if (Object.keys(this.away).length) this.hold(track, id, converted, mine);
    else this.failed();
  }

  /** What plays stopped by itself: on from the same place, another way. */
  private broke(deck: Deck, track: Track, converted: boolean): void {
    if (this.deck !== deck) return;
    const code = deck.el.error ? deck.el.error.code : 0, mine = this.gen, was = this.on;
    const at = this.positionMs;
    this.report("stop");
    this.drop();
    this.heldMs = at;
    const go = (lost: boolean): void => {
      if (lost) this.away[serverOf(deck.source)] = true; else this.bad[wayOf(deck.id, deck.source, deck.stream.converted)] = true;
      if (mine !== this.gen || !was) return;
      void this.open(track, deck.id, this.heldMs, converted, mine);
    };
    if (was) this.become("loading");
    // 2 = the connection broke. 4 = "not supported", which is also said of a server that doesn't answer: ask it
    if (code === 2) go(true);
    else if (code === 4) deck.source.available().then(() => go(false), () => go(true));
    else go(false);
  }

  /** Its server is away: try again in a while, and in the end wait for Play. */
  private hold(track: Track, id: number, converted: boolean, mine: number): void {
    if (this.retries >= RETRY_MS.length) { this.fresh(); this.gen++; this.become("paused"); this.tell("unreachable"); return; }
    setTimeout(() => {
      if (mine !== this.gen) return;
      this.away = {};
      void this.open(track, id, this.heldMs, converted, mine);
    }, RETRY_MS[this.retries++]);
  }

  private take(deck: Deck, mine: number): void {
    if (mine !== this.gen || this.deps.blocked()) { this.release(deck); if (mine === this.gen) this.become("paused"); return; }
    this.deck = deck;
    this.loud(deck.el);
    deck.el.onended = () => { if (this.deck === deck) this.ended(); };
    deck.el.ontimeupdate = () => { if (this.deck === deck) this.ticked(); };
    deck.el.onplaying = () => { if (this.deck === deck) { this.fails = 0; this.fresh(); if (this.state === "loading") this.become("playing"); this.report("start"); } };
    deck.el.onwaiting = () => { if (this.deck === deck && this.state === "playing") this.become("loading"); };
    // the browser or the headset paused it, not us
    deck.el.onpause = () => { if (this.deck === deck && this.state === "playing" && !deck.el.ended) this.become("paused"); };
    deck.el.onplay = () => { if (this.deck === deck && this.state === "paused") this.become("playing"); };
    this.start(deck);
  }
  private start(deck: Deck): void {
    const p = deck.el.play() as Promise<void> | undefined;
    if (p && p.catch) p.catch((e: unknown) => {
      // not allowed without a click yet: it waits, paused. A broken file arrives as an error event
      if (this.deck === deck && (e as { name?: string }).name === "NotAllowedError") this.become("paused");
    });
  }

  private ticked(): void {
    this.tell("time");
    const now = Date.now();
    if (now - this.reportedAt > REPORT_MS) this.report("progress");
    this.ahead();
  }
  private ahead(): void { if (this.deps.ahead && this.durationMs - this.positionMs < AHEAD_MS) this.warmNext(); }
  private ended(): void {
    const i = nextAt(this.queue, true);
    this.report("stop");
    if (i === null) { this.drop(); this.heldMs = 0; this.become("paused"); this.tell("time"); return; } // the end: the last song waits at its start
    if (i === this.queue.at && this.deck && !this.deck.stream.converted) {
      this.deck.session += "r";
      this.deck.el.currentTime = 0;
      this.start(this.deck);
      return;
    }
    this.drop();
    this.way = 1;
    this.queue = { ...this.queue, at: i };
    this.tell("queue");
    this.begin(0);
  }
  private failed(): void {
    this.fails++;
    this.way = 1;
    const i = nextAt(this.queue, false);
    if (this.fails < MAX_FAILS && i !== null && i !== this.queue.at) { this.skipped = this.track ? this.track.title : ""; this.tell("skipped"); this.queue = { ...this.queue, at: i }; this.tell("queue"); this.begin(0); return; }
    this.become("failed");
  }

  // ── the next one, ahead ──

  private warmNext(): void {
    const i = nextAt(this.queue, true);
    if (i === null || i === this.queue.at) return;
    const e = this.queue.entries[i];
    if (this.warming === e.id) return;
    this.cool();
    this.warming = e.id;
    const s = this.deps.sources(e.track)[0];
    if (!s) return;
    const session = `lpm${Date.now().toString(36)}n`;
    void s.stream(e.track, false, 0, session).then((stream) => {
      if (!stream || this.warming !== e.id || this.warm) return;
      const el = this.spare.pop() || this.deps.audio();
      el.preload = "auto";
      const deck: Deck = { el, id: e.id, stream, source: s, session, offsetMs: 0 };
      el.onerror = () => { if (this.warm === deck) { this.warm = null; this.release(deck); } else this.broke(deck, e.track, false); };
      el.src = stream.url;
      this.warm = deck;
    }, () => undefined);
  }
  private cool(): void { this.warming = -1; if (this.warm) { this.release(this.warm); this.warm = null; } }
  private rewarm(): void {
    const i = nextAt(this.queue, true);
    if (i === null || (this.queue.entries[i] && this.queue.entries[i].id !== this.warming)) this.cool();
    if (this.deck && this.on) this.ahead(); // near the end already: the new next song at once
  }

  private release(d: Deck): void {
    const el = d.el;
    el.onerror = el.onended = el.ontimeupdate = el.onplaying = el.onwaiting = el.onpause = el.onplay = null;
    try { el.pause(); el.removeAttribute("src"); el.load(); } catch { /* gone already */ }
    if (this.spare.length < 2) this.spare.push(el);
  }
  private drop(): void { if (this.deck) { const d = this.deck; this.deck = null; this.release(d); } }
  private end(): void { this.report("stop"); this.fresh(); this.gen++; this.drop(); this.heldMs = 0; if (this.on) this.state = "paused"; }

  private report(e: "start" | "progress" | "stop", leaving = false): void {
    const t = this.track, d = this.deck;
    if (!t || !d) return;
    if (e === "start" ? this.reporting : !this.reporting) return;
    this.reportedAt = Date.now();
    this.reporting = e !== "stop";
    if (d.source.report && this.deps.reports()) d.source.report(e, t, this.positionMs, !this.on, d.session, d.stream.converted, leaving);
  }
}
