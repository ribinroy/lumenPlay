import { describe, expect, it } from "vitest";
import { idleMs, IdleTimer } from "../src/idle";
import type { Row } from "../src/library";
import type { MediaItem } from "../src/model";
import { buildPlaylist, CAPTION_IN_MS, CROSSFADE_MS, GENTLE_MAX, gentleZoom, WakeKeys } from "../src/screens/screensaver";
import { KEY } from "../src/platform";
import { STALE_MS } from "../src/ui/hold";
import { condition, parseCurrent, parseLocation, placeLabel, sky } from "../src/weather";

function item(id: string, extra: Partial<MediaItem> = {}): MediaItem {
  return { key: `plex:s:${id}`, kind: "plex", serverId: "s", serverName: "S", id, type: "movie", title: id, providerIds: {}, ...extra };
}
const row = (id: string, items: MediaItem[]): Row => ({ id, title: id, items });

describe("screensaver idle timer", () => {
  it("maps the delay setting (off, minutes, debug seconds)", () => {
    expect(idleMs("off")).toBeNull();
    expect(idleMs("5")).toBe(300_000);
    expect(idleMs("2", 7)).toBe(7_000);
    expect(idleMs("off", 7)).toBeNull();
    expect(idleMs("bogus")).toBeNull();
  });

  it("is due after the delay of no input, and input resets it", () => {
    let now = 1_000;
    const t = new IdleTimer(() => now);
    expect(t.due(60_000)).toBe(false);
    now += 59_999;
    expect(t.due(60_000)).toBe(false);
    expect(t.remaining(60_000)).toBe(1);
    now += 1;
    expect(t.due(60_000)).toBe(true);
    t.input();
    expect(t.due(60_000)).toBe(false);
    expect(t.due(null)).toBe(false);
    expect(t.remaining(null)).toBeNull();
  });

  it("builds the playlist: CW and Recently Added interleaved, one per show, backdrops only", () => {
    const ep = (id: string, series: string) => item(id, { type: "episode", seriesTitle: series, seriesId: series, season: 1, episode: 2, title: "Pilot", backdrop: `b:${id}` });
    const rows = [
      row("continue_watching", [ep("e1", "Show A"), ep("e2", "Show A"), item("m1", { backdrop: "b:m1", year: 2020, genres: ["Thriller"] })]),
      row("recently_added", [item("m2", { backdrop: "b:m2" }), item("m3")]),
      row("movies", [item("m4", { backdrop: "b:m4" })]),
    ];
    const p = buildPlaylist(rows);
    expect(p.map((s) => s.item.id)).toEqual(["e1", "m2", "m1", "m4"]);
    expect(p[0].title).toBe("Show A");
    expect(p[2].title).toBe("m1"); // a movie: its name alone, no year / genre line
    expect("subtitle" in p[0]).toBe(false);
    expect(buildPlaylist(rows, 2)).toHaveLength(2);
  });

  it("carries the title logo of any version (core slideCarriesTheTitleLogoOfAnyVersion)", () => {
    const plain = item("m", { backdrop: "b:m" });
    expect(buildPlaylist([row("continue_watching", [plain])])[0].logo).toBeNull();
    const jf = item("j", { kind: "jellyfin", key: "jellyfin:s:j", logo: "l:j" });
    const merged = { ...plain, versions: [plain, jf] };
    const s = buildPlaylist([row("continue_watching", [merged])])[0];
    expect(s.item.id).toBe("m"); // backdrop from the primary
    expect(s.logo && s.logo.id).toBe("j"); // logo from the other copy
  });
});

describe("weather (ipapi.co + Open-Meteo)", () => {
  it("parses the place and the current conditions", () => {
    const p = parseLocation({ latitude: 52.5, longitude: 13.4, city: "Berlin", country_name: "Germany", country_code: "DE" });
    expect(p).toEqual({ lat: 52.5, lon: 13.4, city: "Berlin", country: "Germany", countryCode: "DE" });
    expect(placeLabel(p!)).toBe("Berlin, Germany");
    expect(parseLocation({ error: true })).toBeNull();
    expect(parseCurrent({ current: { temperature_2m: -0.6, weather_code: 2, is_day: 0 } }, false)).toEqual({ sky: "clouds", temp: -1, isDay: false, condition: "Partly cloudy", fahrenheit: false });
    expect(parseCurrent({}, false)).toBeNull();
  });

  it("maps WMO codes", () => {
    expect(sky(0)).toBe("clear");
    expect(sky(63)).toBe("rain");
    expect(sky(73)).toBe("snow");
    expect(sky(45)).toBe("clouds");
    expect(condition(96)).toBe("Thunderstorm, hail");
    expect(condition(1234)).toBe("Cloudy");
  });
});

describe("screensaver backdrop zoom (core KenBurns.gentle)", () => {
  it("zooms in on even slides and out on odd ones, between 1 and GENTLE_MAX", () => {
    expect(gentleZoom(0)).toEqual({ from: 1, to: GENTLE_MAX });
    expect(gentleZoom(1)).toEqual({ from: GENTLE_MAX, to: 1 });
    expect(gentleZoom(2)).toEqual(gentleZoom(0));
    expect(GENTLE_MAX).toBe(1.06);
  });
});

describe("screensaver caption timing (core ScreensaverTiming.CAPTION_IN_MS)", () => {
  it("the title rises only after the backdrop's cross-fade has finished", () => {
    expect(CAPTION_IN_MS).toBe(2000);
    expect(CAPTION_IN_MS).toBeGreaterThan(CROSSFADE_MS);
  });
});

describe("screensaver: the waking key is swallowed for that press only", () => {
  it("webOS Back (no key-up): only the waking keydown is swallowed, the next Back goes through", () => {
    let now = 0;
    const w = new WakeKeys(() => now);
    w.woke(KEY.BACK_WEBOS); // Back wakes the screensaver; webOS never sends its key-up
    now += 50;
    expect(w.keyDown(KEY.BACK_WEBOS, true)).toBe(true); // a TV-flagged repeat of that held press
    now += 300;
    expect(w.keyDown(KEY.BACK_WEBOS, false)).toBe(false); // a new press: goes to the screens
    now += 300;
    expect(w.keyDown(KEY.BACK_WEBOS, false)).toBe(false); // and every one after it
    expect(w.keyDown(KEY.BACK_WEBOS, true)).toBe(false);
  });

  it("a held key: its repeats and key-up are swallowed, then the next press goes through", () => {
    let now = 0;
    const w = new WakeKeys(() => now);
    w.woke(KEY.ENTER);
    for (let i = 0; i < 10; i++) { now += 50; expect(w.keyDown(KEY.ENTER, false)).toBe(true); } // webOS: no repeat flag
    expect(w.keyUp(KEY.ENTER)).toBe(true);
    expect(w.keyDown(KEY.ENTER, false)).toBe(false);
    expect(w.keyUp(KEY.ENTER)).toBe(false);
  });

  it("a lost key-up: after STALE_MS with no keydown the key is no longer swallowed", () => {
    let now = 0;
    const w = new WakeKeys(() => now);
    w.woke(KEY.DOWN);
    now += STALE_MS + 1;
    expect(w.keyDown(KEY.DOWN, false)).toBe(false);
    expect(w.keyUp(KEY.DOWN)).toBe(false); // dropped, its late key-up passes too
  });

  it("blur / hidden clears the waking key", () => {
    const w = new WakeKeys(() => 0);
    w.woke(KEY.UP);
    w.clear();
    expect(w.keyDown(KEY.UP, true)).toBe(false);
  });
});
