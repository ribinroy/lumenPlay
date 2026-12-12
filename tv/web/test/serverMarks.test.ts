import { afterEach, describe, expect, it } from "vitest";
import { invalidateServerMarks, serverMarks, setServerMarksSource } from "../src/serverMarks";
import type { ServerKind } from "../src/model";

describe("serverMarks (one server: no per-title marks)", () => {
  afterEach(() => setServerMarksSource(null));

  it("shows marks when nothing told it otherwise (unit tests, before the app starts)", () => {
    expect(serverMarks()).toBe(true);
  });

  it("follows the connected servers and recomputes only once invalidated", () => {
    let kinds: ServerKind[] = ["jellyfin"];
    let reads = 0;
    setServerMarksSource(() => { reads++; return kinds; });
    expect(serverMarks()).toBe(false);
    expect(serverMarks()).toBe(false);
    expect(reads).toBe(1); // cached: cards don't re-read the store
    kinds = ["jellyfin", "plex"];
    expect(serverMarks()).toBe(false); // still the cached answer
    invalidateServerMarks(); // the Store saved a sign-in
    expect(serverMarks()).toBe(true);
  });
});
