/** Play ↔ pause: one piece for every button; it moves on a change, never when it is first drawn. */
import { describe, expect, it } from "vitest";
import { load, EMPTY } from "../src/music/queue";
import type { Track } from "../src/music/model";
import { read, write, type Owner } from "../src/music/saved";
import { roundIcon } from "../src/screens/playerOsd";
import { playPause, showPlaying } from "../src/ui/playPause";

const look = (el: HTMLElement): string => `${el.classList.contains("paused") ? "play" : "pause"}${el.classList.contains("pp-live") ? " moves" : ""}`;

describe("the play / pause icon", () => {
  it("is there at once in its first state, and again when told the same", () => {
    for (const playing of [true, false]) {
      const el = playPause("<path/>", "<rect/>", playing);
      showPlaying(el, playing);
      expect([look(el), el.querySelectorAll("svg").length]).toEqual([playing ? "pause" : "play", 2]);
    }
  });
  it("moves on each change and ends with the last one, keeping both drawings", () => {
    const el = playPause("<path/>", "<rect/>", false), first = el.firstChild;
    showPlaying(el, true);
    expect(look(el)).toBe("pause moves");
    for (const on of [false, true, false]) showPlaying(el, on);
    expect([look(el), el.firstChild === first]).toEqual(["play moves", true]);
  });
  it("the video player's big button is the same piece", () => {
    const b = roundIcon("", null, true, "play");
    expect([look(b), Array.from(b.children).map((x) => x.getAttribute("class"))]).toEqual(["pause", ["ib-glyph pp-i pp-pause", "ib-glyph pp-i pp-play"]]);
    showPlaying(b, false);
    expect(look(b)).toBe("play moves");
  });
});

it("a playlist's queue knows where it came from, also after a reload", () => {
  const owner: Owner = { kind: "jellyfin", serverId: "s", user: "u" }, from = { kind: "jellyfin" as const, serverId: "s", id: "list" };
  const t: Track = { type: "track", refs: [{ kind: "jellyfin", serverId: "s", id: "1" }], title: "One", artist: "A", album: "B", durationMs: 1000 };
  const back = (f: typeof from | "favorites" | undefined, owners = [owner]) => read(write(load(EMPTY, [t], 0, false, Math.random, f), 0, "x", [owner]), null, owners, () => undefined, () => 1);
  expect(back(from)?.queue.from).toEqual(from);
  expect(back("favorites")?.queue.from).toBe("favorites");
  expect(back(undefined)?.queue.from).toBeUndefined();
});
