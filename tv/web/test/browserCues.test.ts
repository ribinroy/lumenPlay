import { describe, expect, it } from "vitest";
import { html5Engine } from "../src/engine";

// Browser build behaviour, with a stand-in TextTrackList (jsdom has none). BROWSER_BUILD is
// false under vitest, so this checks the TV path keeps the browser drawing ::cue itself.
describe("subtitle tracks on the HTML5 engine (TV builds)", () => {
  it("selecting a track shows it natively and draws nothing itself", () => {
    const events = { onPlaying() {}, onPause() {}, onTime() {}, onEnded() {}, onError() {} };
    const e = html5Engine(events);
    const v = e.el as HTMLVideoElement;
    const tracks = [{ kind: "subtitles", label: "English", language: "en", mode: "disabled" as TextTrackMode, oncuechange: null }];
    Object.defineProperty(v, "textTracks", { value: Object.assign(tracks, { length: 1 }) });
    e.selectTrack("text", "0");
    expect(tracks[0].mode).toBe("showing");
    expect(e.activeCueText).toBeUndefined();
    expect(e.tracks("text")[0].selected).toBe(true);
  });
});
