/** The LG package's speed control: when it shows, and the way out of a frozen pipeline. */
import { beforeEach, describe, expect, it, vi } from "vitest";
vi.mock("../src/platform", async (orig) => ({ ...(await orig<object>()), platform: "webos" }));
import type { Engine } from "../src/engine";
import type { MediaInfo, MediaItem } from "../src/model";
import { playerSpeed } from "../src/screens/playerSpeed";

describe("playerSpeed on LG", () => {
  let el: { playbackRate: number; videoHeight: number };
  let seeks: number[];
  let said: string[];
  const make = (media?: MediaInfo, start = 1) => {
    const engine = { name: "html5", el, setSpeed(r: number) { el.playbackRate = r; return true; }, setRate(r: number) { el.playbackRate = r; }, seek: (ms: number) => seeks.push(ms), positionMs: () => 11_620 } as unknown as Engine;
    const chip = { el: document.createElement("div"), set() {} };
    return playerSpeed({ item: { type: "movie", media } as unknown as MediaItem, demo: false, engine, chip: chip as never, start, notice: (t) => said.push(t), changed() {} });
  };
  beforeEach(() => { el = { playbackRate: 1, videoHeight: 0 }; seeks = []; said = []; });

  it("1080p: offered; 4K: not, also once it plays and with a carried-over speed", () => {
    expect(make({ resolution: "1080p" }).offered()).toBe(true);
    const uhd = make({ resolution: "4K" }, 1.5);
    el.videoHeight = 2160;
    uhd.playing();
    expect([uhd.offered(), uhd.now(), el.playbackRate]).toEqual([false, 1, 1]);
  });
  it("a title without its size: decided by the video's own, the carried-over speed applied then", () => {
    const s = make(undefined, 1.5);
    expect([s.offered(), s.now()]).toEqual([false, 1]);
    el.videoHeight = 1080;
    s.playing();
    expect([s.offered(), s.now(), el.playbackRate]).toEqual([true, 1.5, 1.5]);
    const big = make();
    el.videoHeight = 2160;
    big.playing();
    expect(big.offered()).toBe(false);
  });
  it("watching together: the group never nudges the speed here (each change makes the TV load again)", () => {
    const s = make({ resolution: "1080p" });
    s.set(1.5);
    s.inGroup(true);
    s.trim(1.05);
    expect(s.canTrim).toBe(false);
    expect([s.now(), el.playbackRate]).toEqual([1, 1]);
    // a size known only later doesn't bring a carried-over speed into the group
    const late = make(undefined, 1.5);
    late.inGroup(true);
    el.videoHeight = 1080;
    late.playing();
    expect([late.now(), el.playbackRate]).toEqual([1, 1]);
  });
  it("frozen for 6 s: back to 1x at the same place, and says so; leaving cancels it", () => {
    vi.useFakeTimers();
    const s = make({ resolution: "1080p" });
    s.set(1.5);
    s.waiting(true); s.waiting(false);
    vi.advanceTimersByTime(10_000);
    expect(s.now()).toBe(1.5);
    s.waiting(true);
    vi.advanceTimersByTime(6000);
    expect([s.now(), el.playbackRate, seeks, said.length]).toEqual([1, 1, [11_620], 1]);
    vi.useRealTimers();
  });
});
