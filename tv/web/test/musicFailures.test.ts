/** What the music player does when a song or its server fails: spec/cases/music-failures.json (Android: core MusicFailuresTest). */
import { readFileSync } from "fs";
import { join } from "path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Track } from "../src/music/model";
import { MusicPlayer } from "../src/music/player";
import type { MusicSource } from "../src/music/source";

const down = { on: false };
class FakeAudio {
  src = ""; volume = 1; muted = false; preload = ""; currentTime = 0; duration = NaN; ended = false; paused = true;
  error: { code: number } | null = null;
  onerror: (() => void) | null = null; onended: (() => void) | null = null; onplaying: (() => void) | null = null; ontimeupdate: (() => void) | null = null;
  play(): Promise<void> { this.paused = false; if (this.onplaying && !down.on) this.onplaying(); return Promise.resolve(); }
  pause(): void { this.paused = true; }
  load(): void { this.currentTime = 0; this.error = null; }
  removeAttribute(): void { this.src = ""; }
  addEventListener(): void { /* */ }
}
type Is = [string | null, string, string, number];
interface Case { name: string; songs: Array<[string, string]>; steps: Array<[string, number | null | undefined, Is | undefined]>; said: string[]; log: string[] }
const cases = (JSON.parse(readFileSync(join(process.cwd(), "..", "..", "spec", "cases", "music-failures.json"), "utf8")) as { cases: Case[] }).cases;

describe("music-failures", () => {
  let made: FakeAudio[] = [], log: string[] = [], reach = true;
  const source = (kind: "plex" | "jellyfin"): MusicSource => ({
    kind, serverId: "s", name: kind, available: () => (reach ? Promise.resolve(true) : Promise.reject(new Error("down"))),
    stream: (t: Track, converted: boolean) => Promise.resolve({ url: `${kind}:${t.title}${converted ? ":mp3" : ""}`, converted }),
    report: (e: string, t: Track, ms: number) => { if (e !== "progress") log.push(`${e} ${t.title}@${Math.floor(ms / 1000)}`); },
  } as unknown as MusicSource);
  const all = { plex: source("plex"), jellyfin: source("jellyfin") };
  const song = ([title, on]: [string, string]): Track => ({ type: "track", refs: on.split("").map((x) => ({ kind: x === "p" ? "plex" : "jellyfin", serverId: "s", id: title })), title, artist: "A", album: "B", durationMs: 100_000 });
  const make = (): MusicPlayer => new MusicPlayer({ audio: () => { const a = new FakeAudio(); made.push(a); return a as unknown as HTMLAudioElement; }, sources: (t) => t.refs.map((r) => all[r.kind as "plex"]), blocked: () => false, reports: () => true, ahead: false });
  const sounding = (): FakeAudio => made.filter((a) => a.src && !a.paused)[0];
  beforeEach(() => { vi.useFakeTimers(); made = []; log = []; down.on = false; reach = true; });
  afterEach(() => { vi.useRealTimers(); });

  for (const k of cases) it(k.name, async () => {
    const p = make(), said: string[] = [];
    p.listen((e) => { if (e === "skipped") said.push(`skipped ${p.skipped}`); if (e === "unreachable") said.push(`unreachable ${p.track!.title}`); });
    p.play(k.songs.map(song), 0);
    await vi.advanceTimersByTimeAsync(0);
    for (const [i, [op, n, is]] of k.steps.entries()) {
      if (op === "at") sounding().currentTime = n! / 1000;
      else if (op === "broken" || op === "lost") { const a = sounding(); a.error = { code: op === "lost" ? 2 : 3 }; a.onerror!(); }
      else if (op === "down" || op === "up") down.on = op === "down";
      else if (op === "pause") p.pause();
      else if (op === "resume") p.resume();
      else if (op === "next") p.next();
      else if (op !== "wait") throw new Error(op);
      await vi.advanceTimersByTimeAsync(op === "wait" ? n! + 1 : 0);
      if (is) { const a = sounding(); expect([a ? a.src : null, p.state, p.track!.title, p.positionMs], `step ${i + 1}`).toEqual(is); }
    }
    expect(said).toEqual(k.said);
    expect(log).toEqual(k.log);
  });

  it("a browser says 'not supported' of a server that is gone too: the server is asked", async () => {
    const p = make();
    p.play([song(["a", "p"]), song(["b", "p"])], 0);
    await vi.advanceTimersByTimeAsync(0);
    reach = false;
    sounding().error = { code: 4 }; sounding().onerror!();
    await vi.advanceTimersByTimeAsync(0);
    expect([p.state, p.track!.title, sounding()]).toEqual(["loading", "a", undefined]);
    reach = true;
    await vi.advanceTimersByTimeAsync(2001);
    sounding().error = { code: 4 }; sounding().onerror!();
    await vi.advanceTimersByTimeAsync(0);
    expect(sounding().src).toBe("plex:a:mp3");
  });
});
