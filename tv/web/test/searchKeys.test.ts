/** Search typing: physical keys accept non-ASCII letters; on-screen keys fire on key-up (Android SelectKeyState). */
import { describe, expect, it } from "vitest";
import { typable } from "../src/screens/search";
import { HoldOk, type HoldClock } from "../src/ui/hold";

describe("search typing", () => {
  it("non-ASCII characters type; control keys and multi-character names don't", () => {
    for (const ch of ["a", "Z", "7", " ", "'", "é", "ß", "ñ", "ü", "日", "Ø"]) expect(typable(ch)).toBe(true);
    for (const ch of ["", "Enter", "\t", "\u0008", "~"]) expect(typable(ch)).toBe(false);
  });

  it("an on-screen key fires when OK comes up; held, ⌫'s long press runs instead", () => {
    let now = 0;
    const timers: Array<{ at: number; fn: () => void } | null> = [];
    const clock: HoldClock = {
      now: () => now,
      set: (fn, ms) => { timers.push({ at: now + ms, fn }); return timers.length - 1; },
      clear: (t) => { timers[t as number] = null; },
    };
    const advance = (ms: number) => { now += ms; timers.forEach((t, i) => { if (t && t.at <= now) { timers[i] = null; t.fn(); } }); };
    const hold = new HoldOk(clock);
    const log: string[] = [];
    hold.keyDown();
    hold.press(() => log.push("type"), () => log.push("clear"));
    expect(log).toEqual([]); // nothing on key-down
    advance(100);
    hold.keyUp();
    expect(log).toEqual(["type"]);
    hold.keyDown();
    hold.press(() => log.push("type"), () => log.push("clear"));
    advance(500);
    hold.keyUp();
    expect(log).toEqual(["type", "clear"]);
  });
});
