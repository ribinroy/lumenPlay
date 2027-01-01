/** Settings → Display → Time zone on the web: what the shared cases (spec/cases/time-zone.json) can't say. */
import { afterEach, describe, expect, it, vi } from "vitest";
import { dayText } from "../src/live/text";
import { guideStart } from "../src/live/guide";
import { airOf } from "../src/missingEpisodes";
import { clockAt, formatTime, get, labelOf, P, setClockFormat, withPref } from "../src/prefs";
import { AUTOMATIC, CITIES, deviceZone, knownZone, setTimeZone, zoneOffset } from "../src/timeZone";

const at = (s: string) => Date.parse(s);
afterEach(() => { setTimeZone(AUTOMATIC); setClockFormat("system"); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

describe("time zone", () => {
  // zone rules changed in 2026 (Vancouver): older data would fail a right table
  it.skipIf((process.versions.tz ?? "") < "2026e")("the cities' own rules match the IANA data, hour by hour", () => {
    for (const c of CITIES) {
      const f = new Intl.DateTimeFormat("en-US", { timeZone: c.id, hour: "numeric", hourCycle: "h23", day: "numeric", minute: "numeric" });
      let wrong: string | null = null;
      for (let t = at("2026-12-01T00:00:00Z"); t < at("2029-01-01T00:00:00Z") && !wrong; t += 3_600_000) {
        const w = new Date(t + zoneOffset(t, c.id) * 60_000);
        const [d, h, m] = ["day", "hour", "minute"].map((k) => Number(f.formatToParts(t).filter((p) => p.type === k)[0].value));
        if (d !== w.getUTCDate() || h !== w.getUTCHours() || m !== w.getUTCMinutes()) wrong = `${c.id} at ${new Date(t).toISOString()}`;
      }
      expect(wrong).toBeNull();
    }
  }, 60_000);

  it("automatic shows Date's own hours, whatever Intl says (LG webOS 6)", () => {
    vi.spyOn(Intl.DateTimeFormat.prototype, "resolvedOptions").mockReturnValue({ timeZone: "Etc/Unknown" } as Intl.ResolvedDateTimeFormatOptions);
    expect(deviceZone()).toBe("Etc/Unknown");
    const d = new Date(2027, 0, 1, 21, 16);
    expect(formatTime(d, "24")).toBe("21:16");
  });

  it("a listed city needs no Intl zones (old TVs)", () => {
    vi.stubGlobal("Intl", { DateTimeFormat: () => { throw new RangeError("no zones"); } });
    expect(formatTime(new Date("2027-07-01T12:00:00Z"), "24", "Europe/Berlin")).toBe("14:00");
    expect(knownZone("Europe/Oslo")).toBe(false); // then the pick reads as Automatic
    expect(get({ syncProgress: true, prefs: { "display.time_zone": "Europe/Oslo" } }, P.TIME_ZONE)).toBe(AUTOMATIC);
  });

  it("a place found by name uses Intl, to the minute", () => {
    expect(knownZone("Europe/Oslo")).toBe(true);
    for (const t of ["2027-07-01T12:00:00Z", "2027-07-01T12:59:59.999Z", "2027-06-30T22:00:31Z"]) expect(zoneOffset(at(t), "Europe/Oslo")).toBe(120);
  });

  it("moves the clock, the guide's days and its start, and air dates", () => {
    setTimeZone("Asia/Kathmandu"); // UTC+5:45
    setClockFormat("12");
    const now = at("2027-01-01T18:20:00Z");
    expect(clockAt(now)).toBe("12:05 AM");
    expect(new Date(guideStart(now)).toISOString()).toBe("2027-01-01T18:15:00.000Z");
    expect(dayText(at("2027-01-02T18:15:00Z"), now)).toBe("Tomorrow");
    expect(dayText(at("2027-01-03T18:15:00Z"), now)).toBe("Mon 4 Jan");
    expect(airOf("2027-01-01T20:00:00Z", now)).toEqual({ upcoming: true, date: "2027-01-02", today: true });
  });

  it("labels the pick", () => {
    const s = { syncProgress: true };
    expect(labelOf(s, P.TIME_ZONE)).toBe("Automatic");
    expect(labelOf(withPref(s, P.TIME_ZONE, "America/Sao_Paulo"), P.TIME_ZONE)).toBe("São Paulo");
  });
});
