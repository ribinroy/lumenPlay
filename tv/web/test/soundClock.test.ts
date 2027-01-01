/** The speed of the device's sound output, told by two clocks. */
import { describe, expect, it } from "vitest";
import { measure, UNMEASURED, type SoundClock } from "../src/soundClock";

/** A device whose sound clock moves in steps of 40 ms, read every 250 ms. */
function device(): { run(ms: number, rate: number, o?: { running?: boolean; shown?: boolean; every?: number }): string; clock: SoundClock } {
  let wall = 5000, audio = 0;
  const d = {
    clock: UNMEASURED,
    run(ms: number, rate: number, o: { running?: boolean; shown?: boolean; every?: number } = {}) {
      const every = o.every || 250, running = o.running !== false;
      for (let t = 0; t < ms; t += every) {
        wall += every;
        if (running) audio += (every / 1000) * rate;
        d.clock = measure(d.clock, { wallMs: wall, audioS: Math.floor(audio / 0.04) * 0.04, running, shown: o.shown !== false });
      }
      return d.clock.speed;
    },
  };
  return d;
}

describe("the sound output's speed", () => {
  it("healthy: known after the first window, and it stays right", () => {
    const d = device();
    expect(d.run(1000, 1)).toBe("unknown");
    expect(d.run(750, 1)).toBe("right");
    for (let i = 0; i < 200; i++) expect(d.run(250, 1)).toBe("right");
  });
  it("slow (0.618, as measured on an LG) or fast: wrong, from the start or later", () => {
    expect(device().run(1750, 0.618)).toBe("wrong");
    expect(device().run(1750, 1.2)).toBe("wrong");
    const d = device();
    d.run(3000, 1);
    expect(d.run(2250, 0.618)).toBe("wrong");
  });
  it("right again only after two good windows in a row", () => {
    const d = device();
    d.run(1500, 0.618);
    expect([d.clock.speed, d.run(1000, 1), d.run(1000, 0.618), d.run(1000, 1), d.run(1000, 1)]).toEqual(["wrong", "wrong", "wrong", "wrong", "right"]);
  });
  it("a hidden page: nothing is known any more", () => {
    const d = device();
    d.run(3000, 1);
    expect(d.run(250, 0.2, { shown: false })).toBe("unknown");
    expect([d.run(1000, 1), d.run(750, 1)]).toEqual(["unknown", "right"]);
  });
  it("a page that stood still, or a suspended context: the window doesn't count", () => {
    const d = device();
    d.run(3000, 1);
    expect(d.run(6000, 0.5, { every: 2000 })).toBe("right");
    expect(d.run(6000, 0, { running: false })).toBe("right");
    expect(d.run(3000, 1)).toBe("right");
  });
  it("a context that is slow to start is not a slow one", () => {
    const d = device();
    expect(d.run(500, 0)).toBe("unknown");
    expect(d.run(1750, 1)).toBe("right");
  });
});
