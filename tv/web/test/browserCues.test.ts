import { describe, expect, it } from "vitest";
import { html5Engine } from "../src/engine";

// With a stand-in TextTrackList (jsdom has none). BROWSER_BUILD is false under vitest: the TV
// builds (LG / Tizen web engine) hide the track too and the app draws its cues (Android's look,
// lifted above the controls), as the browser build does.
describe("subtitle tracks on the HTML5 engine (TV builds)", () => {
  it("selecting a track hides it from the browser and the app draws its text", () => {
    const events = { onPlaying() {}, onPause() {}, onTime() {}, onEnded() {}, onError() {} };
    const e = html5Engine(events);
    const v = e.el as HTMLVideoElement;
    const tracks = [{ kind: "subtitles", label: "English", language: "en", mode: "disabled" as TextTrackMode, oncuechange: null }];
    Object.defineProperty(v, "textTracks", { value: Object.assign(tracks, { length: 1 }) });
    e.selectTrack("text", "0");
    expect(tracks[0].mode).toBe("hidden");
    expect(typeof tracks[0].oncuechange).toBe("function");
    expect(e.activeCueText!()).toEqual([]); // no cue active yet
    expect(e.tracks("text")[0].selected).toBe(true);
  });
});
