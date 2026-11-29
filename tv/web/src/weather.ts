/**
 * Weather under the screensaver clock, as on Android (core/weather/Weather.kt +
 * data/WeatherSource.kt): the place from the network's public IP (ipapi.co), the conditions from
 * Open-Meteo — both free, keyless, no user data. The last good place is kept; a reading is
 * reused for 20 minutes; the unit follows the place (°F in the US and a few others). Parsing is
 * pure (unit-tested).
 */
import { json } from "./http";

export type Sky = "clear" | "clouds" | "rain" | "snow";
export interface WeatherNow { sky: Sky; temp: number; isDay: boolean; condition: string; fahrenheit: boolean }
export interface Place { lat: number; lon: number; city?: string; country?: string; countryCode?: string }
export interface Reading { now: WeatherNow; place: Place }

export const FAHRENHEIT_COUNTRIES = ["US", "LR", "MM", "BS", "BZ", "KY", "PW", "FM", "MH"];

export function placeLabel(p: Place): string | null {
  const l = [p.city, p.country].filter(Boolean).join(", ");
  return l || null;
}

export function parseLocation(o: unknown): Place | null {
  const r = (o ?? {}) as Record<string, unknown>;
  const lat = Number(r.latitude), lon = Number(r.longitude);
  if (r.latitude == null || r.longitude == null || !isFinite(lat) || !isFinite(lon)) return null;
  const s = (k: string) => (typeof r[k] === "string" && r[k] ? (r[k] as string) : undefined);
  return { lat, lon, city: s("city"), country: s("country_name"), countryCode: s("country_code") ?? s("country") };
}

export function parseCurrent(o: unknown, fahrenheit: boolean): WeatherNow | null {
  const cur = ((o ?? {}) as Record<string, unknown>).current as Record<string, unknown> | undefined;
  if (!cur || typeof cur.temperature_2m !== "number" || typeof cur.weather_code !== "number") return null;
  const code = cur.weather_code;
  return { sky: sky(code), temp: Math.round(cur.temperature_2m), isDay: cur.is_day !== 0, condition: condition(code), fahrenheit };
}

/** WMO weather code → sky. */
export function sky(code: number): Sky {
  if (code === 0) return "clear";
  if ((code >= 51 && code <= 67) || (code >= 80 && code <= 82) || (code >= 95 && code <= 99)) return "rain";
  if ((code >= 71 && code <= 77) || code === 85 || code === 86) return "snow";
  return "clouds";
}

/** WMO weather code → short text. */
export function condition(code: number): string {
  const m: Record<number, string> = {
    0: "Clear", 1: "Mostly clear", 2: "Partly cloudy", 3: "Overcast", 45: "Fog", 48: "Fog",
    51: "Drizzle", 53: "Drizzle", 55: "Drizzle", 56: "Drizzle", 57: "Drizzle",
    61: "Light rain", 80: "Light rain", 63: "Rain", 81: "Rain", 65: "Heavy rain", 82: "Heavy rain",
    66: "Freezing rain", 67: "Freezing rain", 71: "Light snow", 85: "Light snow", 73: "Snow",
    75: "Heavy snow", 86: "Heavy snow", 77: "Snow grains", 95: "Thunderstorm", 96: "Thunderstorm, hail", 99: "Thunderstorm, hail",
  };
  return m[code] ?? "Cloudy";
}

const KEY_PLACE = "lumenplay.weather.place";
const MAX_AGE_MS = 20 * 60_000;
let last: { at: number; reading: Reading } | null = null;

/** The current weather, or null when unknown (no network, a service down). Never throws. */
export async function currentWeather(): Promise<Reading | null> {
  const t = Date.now();
  if (last && t - last.at < MAX_AGE_MS) return last.reading;
  let place: Place | null = null;
  try { place = parseLocation(await json("https://ipapi.co/json/", { timeoutMs: 8000 })); } catch { /* keep the saved one */ }
  if (place) { try { localStorage.setItem(KEY_PLACE, JSON.stringify(place)); } catch { /* private */ } }
  else { try { place = parseLocation(JSON.parse(localStorage.getItem(KEY_PLACE) ?? "null")); } catch { place = null; } }
  if (!place) return last ? last.reading : null;
  const fahrenheit = place.countryCode ? FAHRENHEIT_COUNTRIES.indexOf(place.countryCode.toUpperCase()) >= 0 : /-US$/i.test(navigator.language || "");
  try {
    const url = `https://api.open-meteo.com/v1/forecast?latitude=${place.lat}&longitude=${place.lon}&current=temperature_2m,weather_code,is_day&timezone=auto${fahrenheit ? "&temperature_unit=fahrenheit" : ""}`;
    const now = parseCurrent(await json(url, { timeoutMs: 8000 }), fahrenheit);
    if (!now) return last ? last.reading : null;
    last = { at: t, reading: { now, place } };
    return last.reading;
  } catch { return last ? last.reading : null; }
}
