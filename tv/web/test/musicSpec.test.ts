/** The music rules shared with Android: spec/cases/music-*.json (there: core MusicSpecCasesTest). */
import { readFileSync } from "fs";
import { join } from "path";
import { describe, expect, it } from "vitest";
import { rgbOf, BAR, behind, CARD, coverTone, contrast, FAINT, GLOW, tame } from "../src/music/contrast";
import { HttpError } from "../src/http";
import { arrange, collect, compareNames, failWords, fileName, pathParts, rootsOf, type Level } from "../src/music/folders";
import { fromJellyfin, fromPlex, fromText, lineAt, untilNext, type Lyrics } from "../src/music/lyrics";
import { MergedList, mergeSongs, onAlbum, sameMusic, sortName } from "../src/music/merge";
import type { Album, MusicItem, Track } from "../src/music/model";
import * as Q from "../src/music/queue";
import { read, write, writePlace, type Owner } from "../src/music/saved";
import { beforeLetter, beforeTitle, Mix, SongPages } from "../src/music/songs";
import { LETTERS, startOf } from "../src/libraryFilters";
import { atEdge, axis, coverTo, follow, neighbour, opens, pulled, Speed } from "../src/music/swipes";
import { pairOf } from "../src/music/twins";

/* eslint-disable @typescript-eslint/no-explicit-any */
type J = any;
const load = (topic: string): J => JSON.parse(readFileSync(join(process.cwd(), "..", "..", "spec", "cases", `${topic}.json`), "utf8"));
const ref = (s: string) => ({ kind: s.split(":")[0] as "plex", serverId: "s", id: s.split(":")[1] });
const song = (title: string, more: Partial<Track> = {}): Track => ({ type: "track", refs: [{ kind: /[A-Z]/.test(title) ? "jellyfin" : "plex", serverId: "s", id: title }], title, artist: "A", album: "B", durationMs: 100_000, ...more });
const zero = (): number => 0;
const names = (q: Q.Queue): string => q.entries.map((e) => e.track.title).join("");

describe("music-merge", () => {
  const c = load("music-merge");
  const item = (o: J): MusicItem => ({ type: "album", artist: "", ...o, refs: [ref(o.ref)] });
  for (const k of c.same) it(`same: ${k.name}`, () => expect([sameMusic(item(k.a), item(k.b)), sameMusic(item(k.b), item(k.a))]).toEqual([k.expect, k.expect]));
  for (const k of c.songs) it(`songs: ${k.name}`, () => expect(mergeSongs([], k.songs.map((s: J) => song(s[1], { refs: [ref(s[0])], durationMs: s[2] }))).map((t) => `${t.title}:${t.refs.length}`)).toEqual(k.expect));
  for (const k of c.pair) it(`pair: ${k.name}`, () => {
    const t = (s: J): Track => song(s[0], { durationMs: s[1], disc: s[2] ?? undefined, index: s[3] ?? undefined }), other = k.other.map(t), hit = pairOf(t(k.song), other);
    expect(hit ? other.indexOf(hit) : null).toBe(k.expect);
  });
  for (const [a, b, yes] of c.onAlbum) it(`onAlbum: ${a} / ${b}`, () => expect(onAlbum(a, b)).toBe(yes));
  for (const [a, b] of c.sortName) it(`sortName: ${a}`, () => expect(sortName(a)).toBe(b));
  for (const k of c.list) it(`list: ${k.name}`, async () => {
    const l = new MergedList<Album>(k.servers.map((all: string[] | null, i: number) => (start: number, size: number) => (all
      ? Promise.resolve({ items: all.slice(start, start + size).map((t) => item({ ref: `${i ? "jellyfin" : "plex"}:${t}`, title: t, artist: "N" }) as Album), next: start + size < all.length ? start + size : null })
      : Promise.reject(new Error("down")))), k.size);
    const got: string[] = [];
    for (let i = 0; i < 20 && !l.done; i++) { await l.more(); got.push(l.items.map((x) => x.title).join("")); }
    expect([got, l.items.map((x) => x.refs.length), l.failed]).toEqual([k.expect, k.copies, !!k.failed]);
  });
});

describe("music-queue", () => {
  for (const k of load("music-queue").cases) it(k.name, () => {
    let q = Q.EMPTY;
    const songs = (s: string): Track[] => s.split("").map((x) => song(x));
    for (const [op, a, b, c] of k.steps) {
      if (op === "load") q = Q.load(q, songs(a), b, c, zero);
      else if (op === "shuffle") q = Q.setShuffle(q, a, zero);
      else if (op === "repeat") q = Q.cycleRepeat(q);
      else if (op === "insert") q = Q.insert(q, songs(a), b);
      else if (op === "move") q = Q.move(q, a, b);
      else if (op === "next") q = Q.move(q, a, Q.afterCurrent(q, a));
      else if (op === "remove") q = Q.remove(q, a);
      else if (op === "only") q = (Q.keepOnly(q, (r) => a.indexOf(r.id) >= 0) || { queue: Q.EMPTY }).queue;
      else throw new Error(op);
    }
    expect([names(q), q.at]).toEqual([k.expect, k.at]);
    if ("ended" in k) expect(Q.nextAt(q, true)).toBe(k.ended);
    if ("after" in k) expect(Q.nextAt(q, false)).toBe(k.after);
    if ("before" in k) expect(Q.prevAt(q)).toBe(k.before);
  });
});

describe("music-lyrics", () => {
  const c = load("music-lyrics"), flat = (l: Lyrics | null): string => (l ? `${l.timed ? "timed" : "plain"} ${l.lines.map((x) => `${x.at}:${x.text}`).join("|")}` : "none");
  for (const k of c.text) it(`text: ${k.name}`, () => expect(flat(fromText(k.in))).toBe(k.expect));
  for (const k of c.jellyfin) it(`jellyfin: ${k.name}`, () => expect(flat(fromJellyfin(k.in))).toBe(k.expect));
  for (const k of c.plex) it(`plex: ${k.name}`, () => expect(flat(fromPlex(k.in))).toBe(k.expect));
  for (const k of c.follow) it(`follow: ${k.name}`, () => { const l = fromText(k.text)!; expect([k.at.map((t: number) => lineAt(l, t)), k.at.map((t: number) => untilNext(l, t))]).toEqual([k.line, k.next]); });
});

describe("music-saved", () => {
  const c = load("music-saved");
  const owners = (u: J): Owner[] => (["plex", "jellyfin"] as const).filter((k) => u[k]).map((kind) => ({ kind, serverId: "s", user: u[kind] }));
  const both = owners({ plex: "ann", jellyfin: "ann" });
  let n = 1e6;
  for (const k of c.cases) it(k.name, () => {
    const q = Q.load(Q.EMPTY, k.songs.split("").map((x: string) => song(x)), k.at, !!k.shuffled, zero);
    const r = read(write(q, k.ms, "S", both), k.place ? writePlace(k.place[0] ? "S" : "other", k.place[1], k.place[2]) : null, k.users ? owners(k.users) : both, () => undefined, () => n++);
    if (k.expect === null) { expect(r).toBe(null); return; }
    expect([names(r!.queue), r!.queue.at, r!.positionMs, r!.dropped]).toEqual([k.expect, k.backAt, k.backMs, k.dropped]);
    if (k.unshuffled) expect(names(Q.setShuffle(r!.queue, false))).toBe(k.unshuffled);
  });
  for (const [all, at, first] of c.cut) it(`cut: ${all} at ${at}`, () => {
    const r = read(write(Q.load(Q.EMPTY, Array.from({ length: all }, (_, i) => song(`t${i}`)), at), 0, "S", both), null, both, () => undefined, () => n++)!;
    expect([r.queue.entries[0].track.title, r.queue.entries.length, r.queue.at]).toEqual([`t${first}`, Math.min(all, 500), at - first]);
  });
});

describe("music-contrast", () => {
  for (const k of load("music-contrast").cases) it(k.cover, () => {
    expect([tame(k.cover, GLOW), tame(k.cover, BAR)]).toEqual([k.glow, k.bar]);
    expect(Math.min(contrast(FAINT, behind(k.glow, GLOW)), contrast(FAINT, behind(k.bar, BAR)))).toBeGreaterThan(4.5);
  });
  for (const k of load("music-contrast").cards) it(k.name, () => {
    const times = (s: string, n: number): string => s.repeat(n || 1), zoom = k.zoom || 1, px: number[] = [];
    const rows = ([] as string[]).concat(...Array.from({ length: k.tile || 1 }, () => k.rows)).map((r) => Array.from(times(r, k.tile)).map((c) => times(c, zoom)).join(""));
    for (const r of rows) for (let z = 0; z < zoom; z++) for (const c of Array.from(r)) px.push(...rgbOf(k.inks[c]), 255);
    expect(coverTone(px, rows[0].length, rows.length * zoom)).toBe(k.expect);
    expect(contrast(FAINT, behind(k.expect, CARD))).toBeGreaterThan(4.5);
  });
});

describe("phone-swipes", () => {
  const c = load("phone-swipes"), there = (k: J): [boolean, boolean] => [k.there === "both" || k.there === "next", k.there === "both" || k.there === "previous"];
  for (const k of c.axis) it(`axis: ${k.name}`, () => expect(axis(k.move[0], k.move[1])).toBe(k.expect));
  for (const k of c.edge) it(`edge: ${k.name}`, () => expect(atEdge(k.at[0], k.at[1])).toBe(k.expect));
  for (const k of c.neighbour) it(`neighbour: ${k.name}`, () => {
    const q = { ...Q.load(Q.EMPTY, k.songs.split("").map((x: string) => song(x)), Math.max(0, k.at), false), repeat: k.repeat as Q.Repeat };
    expect([q.at, neighbour(q, 1), neighbour(q, -1)]).toEqual([k.at, k.next, k.previous]);
  });
  for (const k of c.cover) it(`cover: ${k.name}`, () => expect(coverTo(k.dx, k.speed, k.width, ...there(k))).toBe(k.expect));
  for (const k of c.pull) it(`pull: ${k.name}`, () => expect(pulled(k.offset, k.width, ...there(k))).toBeCloseTo(k.expect));
  for (const k of c.bar) it(`bar: ${k.name}`, () => expect(opens(k.dy, k.speed)).toBe(k.expect));
  for (const k of c.follow) it(`follow: ${k.name}`, () => expect(follow(k.dy, k.travel)).toBeCloseTo(k.expect));
  it("a finger that rested before it was lifted has no speed", () => {
    const s = new Speed();
    s.add(0, 0); s.add(-40, 50);
    expect([s.get(50), s.get(400)]).toEqual([-0.8, 0]);
  });
});

describe("music-folders", () => {
  const c = load("music-folders");
  const at = (id: string) => ({ kind: "jellyfin" as const, serverId: "s", id });
  it("fileName", () => { for (const [path, name] of c.fileName) expect(fileName(path)).toBe(name); });
  for (const k of c.order) it(`order: ${k.name}`, () => expect(k.in.slice().sort(compareNames)).toEqual(k.expect));
  for (const k of c.arrange) it(`arrange: ${k.name}`, () => {
    const l = arrange(at(k.id), k.base || undefined, k.folders.map(([id, title]: string[]) => ({ ref: at(id), title })), k.songs.map(([id, path]: string[]) => ({ track: song(id), path: path || undefined })));
    expect([l.folders.map((f) => `${f.ref.id}=${f.title}`), l.songs.map((t) => t.title)]).toEqual(k.expect);
  });
  for (const k of c.path) it(`path: ${k.expect}`, () => {
    const parts = pathParts(k.trail);
    expect(parts.map((p) => p.title).join(" / ")).toBe(k.expect);
    for (const p of parts) if (p.depth) expect(k.trail[p.depth - 1]).toBe(p.title);
  });
  for (const k of c.roots) it(`roots: ${k.name}`, () => expect(rootsOf(k.servers.map(([kind, name, libs]: [string, string, string[] | null]) => ({ kind, name, libs: libs && libs.map((title) => ({ ref: at(title), title })) })))
    .map((f) => `${f.title}|${f.sub || ""}`)).toEqual(k.expect));
  const read = (tree: J) => (f: { id: string }): Promise<Level> => (tree[f.id] ? Promise.resolve({ folders: tree[f.id][0].map((id: string) => ({ ref: at(id), title: id })), songs: (tree[f.id][1] as string).split("").map((t) => song(t)) }) : Promise.reject(new HttpError(500, "")));
  for (const k of c.collect) it(`collect: ${k.name}`, async () => {
    const r = collect(at("r"), read(k.tree), k.cap);
    if (k.expect === null) { await expect(r).rejects.toThrow(); return; }
    expect([(await r).songs.map((t) => t.title).join(""), (await r).more]).toEqual([k.expect, k.more]);
    if (!k.more) expect((await collect(at("r"), read(k.tree), k.cap, zero)).songs.map((t) => t.title).sort().join("")).toBe(k.expect.split("").sort().join(""));
  });
  it("words", () => { for (const k of c.words) expect(failWords(k.status ? new HttpError(k.status, "") : new Error("x"))).toBe(k.expect); });
});

describe("music-songs", () => {
  const c = load("music-songs");
  for (const k of c.pages) it(`pages: ${k.name}`, () => {
    const asked: number[] = [];
    let now = 0;
    const p = new SongPages<number>((n) => { asked.push(n); }, k.size, k.keep, () => now);
    for (const [op, a, b] of k.steps) {
      if (op === "want") p.want(a, b);
      else if (op === "got") p.got(a, Array.from({ length: Math.max(0, Math.min(k.size, b - a * k.size)) }, (_, i) => a * k.size + i), b);
      else if (op === "lost") p.lost(a);
      else now += a;
    }
    expect(asked).toEqual(k.asked);
    for (const i of k.has || []) expect(p.at(i)).toBe(i);
    for (const i of k.hasNot || []) expect(p.at(i)).toBe(undefined);
    if ("total" in k) expect(p.total).toBe(k.total);
    expect(p.down).toBe(!!k.down);
  });
  const rows = (all: string[]) => (start: number, size: number) => Promise.resolve({ items: all.slice(start, start + size), total: all.length });
  for (const k of c.letters) it(`letters: ${k.name}`, async () => { for (const l of Object.keys(k.at)) expect([l, await startOf(rows(k.titles), (t) => beforeLetter(t, l, k.names))]).toEqual([l, k.at[l]]); });
  it(`letters: ${c.far.name}`, async () => {
    const all = ([] as string[]).concat(...LETTERS.map((l) => Array.from({ length: c.far.each }, (_, i) => `${l} ${String(i).padStart(5, "0")}`)));
    let n = 0;
    expect(await startOf((a, b) => { n++; return rows(all)(a, b); }, (t) => beforeLetter(t, c.far.letter, "plain"))).toBe(c.far.expect);
    expect(n).toBeLessThanOrEqual(c.far.requests);
  });
  for (const k of c.titles) it(`titles: ${k.name}`, async () => expect(await startOf(rows(k.titles), (t) => beforeTitle(t, k.title, k.names))).toBe(k.expect));
  for (const k of c.mix) it(`mix: ${k.name}`, () => {
    const kinds = ["plex", "jellyfin"] as const, m = new Mix();
    const on = (i: number, s: string): Track[] => s.split("").map((x) => song(x, { refs: [{ kind: kinds[i], serverId: "s", id: x }] }));
    m.shelves(k.shelves.map((_: J, i: number) => `${kinds[i]}:s:1`));
    k.shelves.forEach(([s, total]: [string, number | null], i: number) => { if (total !== null) m.offer(i, on(i, s), total); });
    let r = 0;
    const rnd = (): number => k.rnd[Math.min(r++, k.rnd.length - 1)];
    const got = m.take(k.take, rnd);
    if (k.back) m.back(got.filter((t) => k.back.indexOf(t.title) >= 0));
    if (k.again) m.again(got.filter((t) => k.again.indexOf(t.title) >= 0));
    for (const [i, s, total] of k.more || []) m.offer(i, on(i, s), total);
    if (k.more) got.push(...m.take(k.then || k.take, rnd));
    expect(got.map((t) => t.title).join("")).toBe(k.expect);
    expect(k.shelves.map((_: J, i: number) => m.left(i))).toEqual(k.left);
    if (k.dry) expect(m.dry()).toEqual(k.dry);
  });
  for (const k of c.feed) it(`feed: ${k.name}`, () => {
    const songs = (s: string): Track[] => s.split("").map((x) => song(x)), [s, at, mix] = k.start;
    let q = Q.loadFed(Q.EMPTY, songs(s), at, { mix, shelf: mix ? undefined : ref("plex:1"), order: "title", next: mix ? -1 : s.length, stale: undefined }, mix ? -1 : 0);
    for (const [op, a, b] of k.steps) {
      if (op === "top") { const f = q.feed!; q = Q.topUp(q, songs(a), f.mix ? f : { ...f, stale: undefined, next: f.next + a.length }, f.mix ? -1 : f.next); }
      else if (op === "shuffle") q = Q.setShuffle(q, a, zero);
      else if (op === "insert") q = Q.insert(q, songs(a), b);
      else if (op === "move") q = Q.move(q, a, b);
      else if (op === "at") q = { ...q, at: a };
      else if (op === "load") q = Q.load(q, songs(a), b, false);
      else throw new Error(op);
    }
    expect([names(q), q.at]).toEqual([k.expect, k.at]);
    if ("next" in k) expect(q.feed ? q.feed.next : null).toBe(k.next);
    if ("stale" in k) expect(!!q.feed!.stale).toBe(k.stale);
    const back = read0(q);
    expect([names(back), back.at, back.feed]).toEqual([names(q), q.at, q.feed]);
  });
  const read0 = (q: Q.Queue): Q.Queue => { const o: Owner[] = (["plex", "jellyfin"] as const).map((kind) => ({ kind, serverId: "s", user: "a" })); let n = 2e6; return read(write(q, 0, "S", o), null, o, () => undefined, () => n++)!.queue; };
});
