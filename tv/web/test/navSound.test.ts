import { describe, expect, it } from "vitest";
import { shouldChime, VOLUMES } from "../src/navSound";

describe("navigation chime (as Android's NavSound)", () => {
  it("sounds only for a user move within 400 ms, at most every 90 ms, and only when on", () => {
    expect(shouldChime(true, 1000, 900, 0)).toBe(true);
    expect(shouldChime(true, 1000, 500, 0)).toBe(false); // no arrow pressed lately (load / programmatic focus)
    expect(shouldChime(true, 1000, 990, 950)).toBe(false); // key repeat faster than 90 ms
    expect(shouldChime(true, 1000, 990, 910)).toBe(true);
    expect(shouldChime(false, 1000, 990, 0)).toBe(false);
  });

  it("uses Android's volume levels", () => {
    expect(VOLUMES).toEqual({ low: 0.3, medium: 0.55, high: 0.85 });
  });
});
