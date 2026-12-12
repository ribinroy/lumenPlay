/**
 * Which services the screensaver weather asks, in what order, and what it remembers
 * (src/weather.ts currentWeather; Android data/WeatherSource.kt). fetch is faked: no network.
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { currentWeather, forgetReading, PLACE_MAX_AGE_MS, savedPlace, setSavedPlace } from "../src/weather";

type Answer = { status: number; body: unknown };
let answers: Record<string, Answer>;
let asked: string[];

const host = (url: string): string => new URL(url).host;
const ok = (body: unknown): Answer => ({ status: 200, body });
const OPEN_METEO = ok({ current: { temperature_2m: 3.4, weather_code: 3, is_day: 1 } });
const MET_NO = ok({ properties: { timeseries: [{ data: { instant: { details: { air_temperature: 7.6 } }, next_1_hours: { summary: { symbol_code: "rain" } } } }] } });

beforeEach(() => {
  localStorage.clear();
  forgetReading();
  asked = [];
  answers = {
    "ipapi.co": { status: 429, body: { error: true, reason: "RateLimited" } },
    "ipwho.is": ok({ success: true, city: "Berlin", country: "Germany", country_code: "DE", latitude: 52.52, longitude: 13.4 }),
    "get.geojs.io": ok({ city: "Hamburg", country: "Germany", country_code: "DE", latitude: "53.55", longitude: "10" }),
    "api.open-meteo.com": OPEN_METEO,
    "api.met.no": MET_NO,
  };
  vi.stubGlobal("fetch", vi.fn(async (url: string) => {
    asked.push(host(url));
    const a = answers[host(url)] ?? { status: 503, body: {} };
    return new Response(JSON.stringify(a.body), { status: a.status, headers: { "Content-Type": "application/json" } });
  }));
});
afterEach(() => { vi.unstubAllGlobals(); vi.useRealTimers(); });

describe("screensaver weather: backups and memory", () => {
  it("a refused location service falls through to the next one; the forecast comes from Open-Meteo", async () => {
    const r = await currentWeather();
    expect(r?.place.city).toBe("Berlin");
    expect(r?.now.temp).toBe(3);
    expect(asked).toEqual(["ipapi.co", "ipwho.is", "api.open-meteo.com"]);
  });

  it("the location is asked for once a day, not on every reading", async () => {
    await currentWeather();
    forgetReading(); // the reading expired (20 min) / the app restarted
    asked = [];
    await currentWeather();
    expect(asked).toEqual(["api.open-meteo.com"]);
  });

  it("after a day it asks again — and keeps the old place when every service fails", async () => {
    vi.useFakeTimers({ toFake: ["Date"] });
    await currentWeather();
    vi.setSystemTime(Date.now() + PLACE_MAX_AGE_MS + 1);
    forgetReading();
    answers["ipapi.co"] = answers["ipwho.is"] = answers["get.geojs.io"] = { status: 429, body: {} };
    asked = [];
    const r = await currentWeather();
    expect(asked.slice(0, 3)).toEqual(["ipapi.co", "ipwho.is", "get.geojs.io"]);
    expect(r?.place.city).toBe("Berlin");
  });

  it("Open-Meteo down: MET Norway answers", async () => {
    answers["api.open-meteo.com"] = { status: 503, body: {} };
    const r = await currentWeather();
    expect(r?.now.temp).toBe(8);
    expect(r?.now.sky).toBe("rain");
  });

  it("every forecast service down: the last reading stays", async () => {
    const first = await currentWeather();
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(Date.now() + 21 * 60_000);
    answers["api.open-meteo.com"] = answers["api.met.no"] = { status: 503, body: {} };
    expect(await currentWeather()).toEqual(first);
  });

  it("a city saved in Settings is used without any location lookup; clearing it goes back to the network", async () => {
    setSavedPlace({ lat: 9.94, lon: 76.26, city: "Kochi, Kerala", country: "India", countryCode: "IN" });
    expect(savedPlace()?.city).toBe("Kochi, Kerala");
    const r = await currentWeather();
    expect(r?.place.city).toBe("Kochi, Kerala");
    expect(asked).toEqual(["api.open-meteo.com"]);
    setSavedPlace(null);
    expect(savedPlace()).toBeNull();
    asked = [];
    await currentWeather();
    expect(asked[0]).toBe("ipapi.co");
  });
});
