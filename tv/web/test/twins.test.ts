/** A song on both servers carries both copies wherever it comes from, so it has a heart; only Plex: a faint one that says why. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { memoryKids, useKids } from "../src/kidsState";
import { controls } from "../src/music/bar";
import { forgetHearts } from "../src/music/heartBook";
import { canHeart, heart, isHearted, NO_PLEX, toggleHeart } from "../src/music/hearts";
import type { Album, MusicItem, Track } from "../src/music/model";
import { playItem, tracksOf } from "../src/music/open";
import type { MusicSource } from "../src/music/source";
import { installMusic, music } from "../src/music/store";
import { pairOf } from "../src/music/twins";
import { P } from "../src/prefs";

class FakeAudio {
  src = ""; volume = 1; muted = false; preload = ""; currentTime = 0; duration = 100; ended = false;
  play(): Promise<void> { return Promise.resolve(); }
  pause(): void { /* */ } load(): void { /* */ } removeAttribute(): void { /* */ } addEventListener(): void { /* */ }
}
const settle = (): Promise<void> => new Promise((r) => setTimeout(r, 20));
const t = (title: string, index: number, ms = 200_000, kind: "plex" | "jellyfin" = "jellyfin"): Track => ({ type: "track", refs: [{ kind, serverId: "s", id: title + index }], title, artist: "A", album: "B", durationMs: ms, disc: 1, index });

it("pairs by place, title and length, and never guesses", () => {
  const x = t("One", 1, 200_000, "plex");
  expect(pairOf(x, [t("one", 1, 201_000), t("Two", 2)])?.title).toBe("one");
  for (const no of [[t("One", 2)], [t("One", 1, 210_000)], [t("One (Live)", 1)], [{ ...t("One", 1), disc: 2 }], [{ ...t("One", 1), durationMs: 0 }]]) expect(pairOf(x, no)).toBe(null);
  const loose = { ...x, index: undefined };
  expect([pairOf(loose, [t("One", 1)])?.index, pairOf(loose, [t("One", 1), t("One", 5)])]).toEqual([1, null]);
});

describe("songs on both servers", () => {
  let app: App, plex: MusicSource, jf: Required<MusicSource>;
  beforeEach(() => {
    useKids(memoryKids()); forgetHearts(); localStorage.clear(); vi.stubGlobal("Audio", FakeAudio);
    URL.createObjectURL = () => "blob:x";
    document.body.innerHTML = "<div id=r></div>";
    app = new App(document.getElementById("r")!, "?demo");
    installMusic(app, { stopForPlayback: vi.fn(), unblock: vi.fn() }, () => undefined);
    [plex, jf] = music(app).sources as [MusicSource, Required<MusicSource>];
  });
  afterEach(() => { useKids(null); vi.unstubAllGlobals(); });
  const at = async (s: MusicSource, id: string): Promise<Album> => (await s.find("album", { kind: s.kind, serverId: s.serverId, id })) as Album;
  const now = (): Track => music(app).player.track as Track;

  it("a merged album played from Plex: it starts at once, the heart follows and is written to Jellyfin alone", async () => {
    const a = await at(plex, "northbound"), b = await at(jf, "northbound"), both: MusicItem = { ...a, refs: a.refs.concat(b.refs) };
    const answer = jf.tracks.bind(jf), gate: { open?: () => void } = {};
    jf.tracks = (k, r) => new Promise((ok) => { gate.open = () => ok(answer(k, r)); });
    await playItem(app, both);
    expect([now().refs.map((r) => r.kind), canHeart(app, now())]).toEqual([["plex"], false]);
    const love = heart(app, document.createElement("div"), now);
    love.className = "mu-btn"; document.body.appendChild(love);
    await settle();
    gate.open!();
    await settle();
    expect([now().refs.map((r) => r.kind), canHeart(app, now()), love.classList.contains("off"), love.hasAttribute("data-disabled")]).toEqual([["plex", "jellyfin"], true, false, false]);
    const wrote = vi.spyOn(jf, "setFavorite");
    await toggleHeart(app, now());
    expect([wrote.mock.calls, isHearted(app, now()), "setFavorite" in plex]).toEqual([[[{ kind: "jellyfin", serverId: "demo-jellyfin", id: "northbound/0" }, true]], true, false]);
    expect(localStorage.getItem("lumenplay.music.queue.v1.demo") || JSON.stringify(Object.keys(localStorage).map((k) => localStorage.getItem(k)))).toContain("demo-jellyfin");
  });
  it("a Plex playlist's song finds its album on Jellyfin too; one only on Plex stays without", async () => {
    const list = await plex.find("playlist", { kind: "plex", serverId: "demo-plex", id: "morning" }) as MusicItem;
    const all = await tracksOf(app, list);
    for (const x of all) music(app).twins.want(x);
    await settle();
    expect(all.slice(0, 2).map((x) => [x.title, x.refs.length])).toEqual([["Leave a Note", 1], ["Winter Lamp", 1]].map((_, i) => [all[i].title, i ? 1 : 2]));
  });
  it("the preferred server's copy plays first", async () => {
    const a = await at(plex, "northbound"), b = await at(jf, "northbound"), both: MusicItem = { ...a, refs: a.refs.concat(b.refs) };
    app.store.setSettings({ ...app.store.settings(), prefs: { ...(app.store.settings() as { prefs?: object }).prefs, [P.PREFERRED_SOURCE.key]: "jellyfin" } } as never);
    expect((await tracksOf(app, both))[0].refs[0].kind).toBe("jellyfin");
    expect(music(app).ranked(both.refs).map((r) => r.kind)).toEqual(["jellyfin", "plex"]);
  });
  it("only on Plex: a faint heart in its place that says why, no stop for the arrows", async () => {
    await playItem(app, await at(plex, "harbour-songs"));
    await settle();
    const love = document.createElement("div");
    love.className = "mu-btn"; love.setAttribute("data-row", "x");
    heart(app, love, now);
    expect([love.classList.contains("off"), love.getAttribute("aria-label"), love.getAttribute("aria-disabled"), love.hasAttribute("data-disabled")]).toEqual([true, NO_PLEX, "true", true]);
    expect(controls(app, "x").el.children.length).toBe(5);
  });
});
