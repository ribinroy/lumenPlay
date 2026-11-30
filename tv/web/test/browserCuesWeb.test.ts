import { describe, expect, it, vi } from "vitest";

// The browser build: the <video> track goes "hidden" and the app draws its cues (in the player's
// cue layer, which moves above the controls while they're up).
vi.mock("../src/buildTarget", () => ({ BROWSER_BUILD: true, BROWSER_OR_TEST: true, BUILT_IN_OPENSUBTITLES_KEY: "" }));

describe("subtitle tracks on the HTML5 engine (browser build)", () => {
  it("hides the native rendering, reports cue changes and returns the active text", async () => {
    const { html5Engine } = await import("../src/engine");
    let changes = 0;
    const e = html5Engine({ onPlaying() {}, onPause() {}, onTime() {}, onEnded() {}, onError() {}, onCues() { changes++; } });
    const v = e.el as HTMLVideoElement;
    const track = { kind: "subtitles", label: "Tamil", language: "ta", mode: "disabled" as TextTrackMode, oncuechange: null as null | (() => void),
      activeCues: null as null | { length: number; [i: number]: { text: string } } };
    const other = { kind: "subtitles", label: "English", language: "en", mode: "showing" as TextTrackMode, oncuechange: null, activeCues: null };
    Object.defineProperty(v, "textTracks", { value: Object.assign([track, other], { length: 2 }) });
    e.selectTrack("text", "0");
    expect(track.mode).toBe("hidden");
    expect(other.mode).toBe("disabled");
    expect(e.tracks("text").map((t) => t.selected)).toEqual([true, false]);
    expect(changes).toBe(1);
    track.activeCues = Object.assign([{ text: "<i>Line one</i>" }, { text: "Line two" }], { length: 2 });
    track.oncuechange?.();
    expect(changes).toBe(2);
    expect(e.activeCueText?.()).toBe("Line one\nLine two");
    e.selectTrack("text", null);
    expect(track.mode).toBe("disabled");
    expect(e.activeCueText?.()).toBe("");
  });
});
