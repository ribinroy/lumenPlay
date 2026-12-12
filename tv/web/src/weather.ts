/**
 * Weather under the screensaver clock, as on Android (core/weather/Weather.kt +
 * data/WeatherSource.kt). Every service is free and keyless and gets no user data; their quotas
 * count per public IP (shared by every device at home), so each has a backup:
 *  - the place: the one saved in Settings → Weather location, else from the network's IP —
 *    ipapi.co, else ipwho.is, else geojs.io — kept for a day ([PLACE_MAX_AGE_MS]) and after that
 *    too when a new lookup fails;
 *  - the conditions: Open-Meteo, else MET Norway, else wttr.in; a reading is reused for 20
 *    minutes, and the last one stays when every service fails.
 * Every provider's answer becomes a WMO weather code, so [sky] / [condition] read the same. The
 * unit follows the place (°F in the US and a few others). Parsing is pure (unit-tested).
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

const rec = (o: unknown): Record<string, unknown> => (o && typeof o === "object" ? o as Record<string, unknown> : {});
const str = (x: unknown): string | undefined => (typeof x === "string" && x ? x : undefined);
const num = (x: unknown): number | null => (x == null || x === "" ? null : isFinite(Number(x)) ? Number(x) : null);

/** ipwho.is (core WeatherParser.ipwho): `success` false on any failure (rate limit included). */
export function parseIpwho(o: unknown): Place | null {
  const r = rec(o);
  if (r.success === false) return null;
  const lat = num(r.latitude), lon = num(r.longitude);
  if (lat === null || lon === null) return null;
  return { lat, lon, city: str(r.city), country: str(r.country), countryCode: str(r.country_code) };
}

/** get.geojs.io (core WeatherParser.geojs): coordinates as strings. */
export function parseGeojs(o: unknown): Place | null {
  const r = rec(o);
  const lat = num(r.latitude), lon = num(r.longitude);
  if (lat === null || lon === null) return null;
  return { lat, lon, city: str(r.city), country: str(r.country), countryCode: str(r.country_code) };
}

/** Open-Meteo geocoding (core WeatherParser.places): "Kochi, Kerala" + "India". */
export function parsePlaces(o: unknown): Place[] {
  const list = rec(o).results;
  if (!Array.isArray(list)) return [];
  const out: Place[] = [];
  for (const x of list) {
    const r = rec(x);
    const lat = num(r.latitude), lon = num(r.longitude), name = str(r.name);
    if (lat === null || lon === null || !name) continue;
    const region = str(r.admin1);
    out.push({ lat, lon, city: region && region !== name ? `${name}, ${region}` : name, country: str(r.country), countryCode: str(r.country_code) });
  }
  return out;
}

/** MET Norway locationforecast compact (core WeatherParser.metNo): the first hour, °C converted when needed. */
export function parseMetNo(o: unknown, fahrenheit: boolean): WeatherNow | null {
  const series = rec(rec(o).properties).timeseries;
  if (!Array.isArray(series) || !series.length) return null;
  const data = rec(rec(series[0]).data);
  const c = num(rec(rec(data.instant).details).air_temperature);
  const symbol = str(rec(rec(data.next_1_hours ?? data.next_6_hours).summary).symbol_code);
  if (c === null || !symbol) return null;
  const code = metNoCode(symbol);
  return { sky: sky(code), temp: Math.round(fahrenheit ? c * 9 / 5 + 32 : c), isDay: !/_night$/.test(symbol), condition: condition(code), fahrenheit };
}

/** wttr.in format=j1 (core WeatherParser.wttr): it doesn't say day or night (day assumed). */
export function parseWttr(o: unknown, fahrenheit: boolean): WeatherNow | null {
  const cc = rec(o).current_condition;
  const cur = rec(Array.isArray(cc) ? cc[0] : null);
  const temp = num(fahrenheit ? cur.temp_F : cur.temp_C), wc = num(cur.weatherCode);
  if (temp === null || wc === null) return null;
  const code = wttrCode(wc);
  return { sky: sky(code), temp: Math.round(temp), isDay: true, condition: condition(code), fahrenheit };
}

/** MET Norway symbol → WMO code (core WeatherParser.metNoCode). */
export function metNoCode(symbol: string): number {
  const s = symbol.split("_")[0];
  const light = s.indexOf("light") === 0, heavy = s.indexOf("heavy") === 0, showers = s.indexOf("showers") >= 0;
  if (s === "clearsky") return 0;
  if (s === "fair") return 1;
  if (s === "partlycloudy") return 2;
  if (s === "cloudy") return 3;
  if (s === "fog") return 45;
  if (s.indexOf("thunder") >= 0) return 95;
  if (s.indexOf("sleet") >= 0) return 66;
  if (s.indexOf("snow") >= 0) return showers ? (heavy ? 86 : 85) : light ? 71 : heavy ? 75 : 73;
  if (s.indexOf("rain") >= 0) return showers ? (light ? 80 : heavy ? 82 : 81) : light ? 61 : heavy ? 65 : 63;
  return 3;
}

/** wttr.in's World Weather Online code → WMO code (core WeatherParser.wttrCode). */
export function wttrCode(code: number): number {
  const groups: Array<[number, number[]]> = [
    [0, [113]], [2, [116]], [3, [119, 122]], [45, [143, 248, 260]], [51, [263, 266]],
    [61, [176, 293, 296, 353]], [63, [299, 302, 356]], [65, [305, 308, 359]],
    [66, [281, 284, 311, 314, 182, 185, 317, 320, 350, 362, 365, 374, 377]],
    [71, [179, 227, 323, 326, 368]], [73, [329, 332, 371]], [75, [230, 335, 338, 395]], [95, [200, 386, 389, 392]],
  ];
  for (const [wmo, codes] of groups) if (codes.indexOf(code) >= 0) return wmo;
  return 3;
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
const KEY_PLACE_AT = "lumenplay.weather.placeAt";
const KEY_SAVED = "lumenplay.weather.saved";
/** An IP-found place is asked for again after this (core WeatherPolicy.PLACE_MAX_AGE_MS). */
export const PLACE_MAX_AGE_MS = 24 * 60 * 60_000;
/** A reading is reused this long (core WeatherPolicy.READING_MAX_AGE_MS). */
export const READING_MAX_AGE_MS = 20 * 60_000;
let last: { at: number; reading: Reading } | null = null;

const readJson = (k: string): unknown => { try { return JSON.parse(localStorage.getItem(k) ?? "null"); } catch { return null; } };
const write = (k: string, v: string | null): void => { try { if (v === null) localStorage.removeItem(k); else localStorage.setItem(k, v); } catch { /* private mode */ } };
const storedPlace = (k: string): Place | null => {
  const o = readJson(k) as Record<string, unknown> | null;
  if (!o || typeof o.lat !== "number" || typeof o.lon !== "number") return null;
  const s = (x: unknown) => (typeof x === "string" && x ? x : undefined);
  return { lat: o.lat, lon: o.lon, city: s(o.city), country: s(o.country), countryCode: s(o.countryCode) };
};

/** Settings → Weather location: the saved place, or null (found from the network). */
export function savedPlace(): Place | null { return storedPlace(KEY_SAVED); }

/** Settings → Weather location: use [p] from now on (null = find it from the network again). */
export function setSavedPlace(p: Place | null): void {
  write(KEY_SAVED, p ? JSON.stringify(p) : null);
  last = null; // the next reading is for the new place
}

/** Settings → Weather location: places named like [query], best match first; [] on any failure. */
export async function searchPlaces(query: string): Promise<Place[]> {
  const q = query.trim();
  if (q.length < 2) return [];
  try { return parsePlaces(await json(`https://geocoding-api.open-meteo.com/v1/search?name=${encodeURIComponent(q)}&count=8&language=en`, { timeoutMs: 8000 })); } catch { return []; }
}

/** The first of [tries] that answers (each: fetch + parse; a throw or null moves on). */
async function firstOf<T>(tries: Array<() => Promise<T | null>>): Promise<T | null> {
  for (const t of tries) {
    try { const v = await t(); if (v) return v; } catch { /* next */ }
  }
  return null;
}

const round4 = (v: number): number => Math.round(v * 10_000) / 10_000;

/** The place now: saved, else a fresh-enough IP lookup, else a new one (each service in turn), else the last known. */
async function placeNow(now: number): Promise<Place | null> {
  const saved = savedPlace();
  if (saved) return saved;
  const auto = storedPlace(KEY_PLACE);
  const at = Number(localStorage.getItem(KEY_PLACE_AT) ?? 0) || 0;
  if (auto && now - at < PLACE_MAX_AGE_MS) return auto;
  const found = await firstOf<Place>([
    async () => parseLocation(await json("https://ipapi.co/json/", { timeoutMs: 8000 })),
    async () => parseIpwho(await json("https://ipwho.is/", { timeoutMs: 8000 })),
    async () => parseGeojs(await json("https://get.geojs.io/v1/ip/geo.json", { timeoutMs: 8000 })),
  ]);
  if (!found) return auto;
  write(KEY_PLACE, JSON.stringify(found));
  write(KEY_PLACE_AT, String(now));
  return found;
}

/** The current weather, or null when unknown (no network, a service down). Never throws. */
/** Tests: forget the in-memory reading (as an app restart would). */
export function forgetReading(): void { last = null; }

export async function currentWeather(): Promise<Reading | null> {
  const t = Date.now();
  if (last && t - last.at < READING_MAX_AGE_MS) return last.reading;
  const place = await placeNow(t);
  if (!place) return last ? last.reading : null;
  const fahrenheit = place.countryCode ? FAHRENHEIT_COUNTRIES.indexOf(place.countryCode.toUpperCase()) >= 0 : /-US$/i.test(navigator.language || "");
  const unit = fahrenheit ? "&temperature_unit=fahrenheit" : "";
  const lat = round4(place.lat), lon = round4(place.lon);
  const now = await firstOf<WeatherNow>([
    async () => parseCurrent(await json(`https://api.open-meteo.com/v1/forecast?latitude=${place.lat}&longitude=${place.lon}&current=temperature_2m,weather_code,is_day&timezone=auto${unit}`, { timeoutMs: 8000 }), fahrenheit),
    async () => parseMetNo(await json(`https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=${lat}&lon=${lon}`, { timeoutMs: 8000 }), fahrenheit),
    async () => parseWttr(await json(`https://wttr.in/${lat},${lon}?format=j1`, { timeoutMs: 8000 }), fahrenheit),
  ]);
  if (!now) return last ? last.reading : null;
  last = { at: t, reading: { now, place } };
  return last.reading;
}

// ── Settings → Display → Weather location (core WeatherLocationCopy; spec weather.json locationUi) ──

/** The row's and sheet's words and timings. */
export const WEATHER_LOCATION = {
  title: "Weather location",
  summary: "The weather under the screensaver clock.",
  sheetSubtitle: "The screensaver shows the weather for this place.",
  automatic: "Automatic",
  automaticSub: "Found from your internet connection",
  searchLabel: "Search for a place",
  placeholder: "City name",
  typeMore: "Type at least 2 letters of a city.",
  searching: "Searching…",
  noResults: "No places found. Check the spelling or the internet connection.",
  /** A search starts once this many letters are typed… */
  minChars: 2,
  /** …and this long after the last key (ms). */
  debounceMs: 400,
};

/** The row's value: the saved place, or "Automatic". */
export function weatherLocationValue(saved: Place | null): string {
  return (saved && placeLabel(saved)) || WEATHER_LOCATION.automatic;
}

/** Whether [query] is long enough to search for. */
export function searchable(query: string): boolean { return query.trim().length >= WEATHER_LOCATION.minChars; }

/**
 * The line under the search field: [results] = how many places the last search for [query]
 * found, null while it's still waiting / searching. null = no line (the results show).
 */
export function weatherSearchStatus(query: string, results: number | null): string | null {
  if (!searchable(query)) return WEATHER_LOCATION.typeMore;
  if (results === null) return WEATHER_LOCATION.searching;
  if (results === 0) return WEATHER_LOCATION.noResults;
  return null;
}

/** A result row: the city ("Kochi, Kerala") over its country. */
export function placeRow(p: Place): [string, string | null] {
  if (p.city) return [p.city, p.country ?? null];
  return [p.country || `${p.lat.toFixed(2)}, ${p.lon.toFixed(2)}`, null];
}

/** [a] and [b] are the same place (the saved one is marked in the results). */
export function samePlace(a: Place | null, b: Place | null): boolean {
  return !!a && !!b && Math.abs(a.lat - b.lat) < 1e-4 && Math.abs(a.lon - b.lon) < 1e-4;
}
