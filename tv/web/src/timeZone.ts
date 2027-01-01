/**
 * Settings → Display → Time zone (core TimeZones): which zone's time of day the app shows. "auto"
 * is the device's own; anything else moves what is shown only (never positions, durations or what
 * servers are told). The listed cities carry their own summer-time rules: old TVs' Intl has zone
 * data from their year (Chrome 63 / 79) or none, and LG webOS 6 reports "Etc/Unknown" while Date's
 * hours are right. Intl's zones are used only for places found by name in a recent browser.
 * spec/cases/time-zone.json binds both platforms.
 */
export const AUTOMATIC = "auto";
export const ZONE_TEXT = { automatic: "Automatic", searchLabel: "Find a city", placeholder: "City", noMatch: "No time zone with that name" };
/** Letters before a search starts, and the most rows it shows. */
export const MIN_CHARS = 2;
const MAX_RESULTS = 40;
const MINUTE = 60_000;
const DAY = 86_400_000;

/** [month, weekday (0 = Sunday), on or after this day, minutes after midnight on standard time]. */
type Switch = [number, number, number, number];
/** When clocks are an hour ahead: from the first to the second (the other way round in the south). */
type Summer = (standard: number) => [Switch, Switch];
const EU: Summer = (s) => [[3, 0, 25, 60 + s], [10, 0, 25, 60 + s]]; // 01:00 UTC everywhere
const US: Summer = () => [[3, 0, 8, 120], [11, 0, 1, 60]];
const CHILE: Summer = () => [[9, 0, 2, 0], [4, 0, 2, -60]];
const EGYPT: Summer = () => [[4, 5, 24, 0], [10, 4, 25, 23 * 60]];
const ISRAEL: Summer = () => [[3, 5, 23, 120], [10, 0, 25, 60]];
const AUSTRALIA: Summer = () => [[10, 0, 1, 120], [4, 0, 1, 120]];
const NEW_ZEALAND: Summer = () => [[9, 0, 24, 120], [4, 0, 1, 120]];

export interface City { id: string; name: string; standard: number; summer?: Summer }
const lastPart = (id: string): string => id.slice(id.lastIndexOf("/") + 1).replace(/_/g, " ");
const city = (id: string, standard: number, summer?: Summer, name = lastPart(id)): City => ({ id, name, standard, summer });

export const CITIES: City[] = [
  city("Pacific/Honolulu", -600),
  city("America/Anchorage", -540, US),
  city("America/Los_Angeles", -480, US),
  city("America/Denver", -420, US),
  city("America/Phoenix", -420),
  city("America/Vancouver", -420),
  city("America/Chicago", -360, US),
  city("America/Mexico_City", -360),
  city("America/Bogota", -300, undefined, "Bogotá"),
  city("America/Lima", -300),
  city("America/New_York", -300, US),
  city("America/Toronto", -300, US),
  city("America/Halifax", -240, US),
  city("America/Santiago", -240, CHILE),
  city("America/St_Johns", -210, US, "St. John's"),
  city("America/Argentina/Buenos_Aires", -180),
  city("America/Sao_Paulo", -180, undefined, "São Paulo"),
  city("Atlantic/Azores", -60, EU),
  city("Europe/Dublin", 0, EU),
  city("Europe/Lisbon", 0, EU),
  city("Europe/London", 0, EU),
  city("Atlantic/Reykjavik", 0),
  city("Europe/Amsterdam", 60, EU),
  city("Europe/Berlin", 60, EU),
  city("Africa/Lagos", 60),
  city("Europe/Madrid", 60, EU),
  city("Europe/Paris", 60, EU),
  city("Europe/Rome", 60, EU),
  city("Europe/Stockholm", 60, EU),
  city("Europe/Vienna", 60, EU),
  city("Europe/Warsaw", 60, EU),
  city("Europe/Zurich", 60, EU),
  city("Europe/Athens", 120, EU),
  city("Africa/Cairo", 120, EGYPT),
  city("Europe/Helsinki", 120, EU),
  city("Asia/Jerusalem", 120, ISRAEL),
  city("Africa/Johannesburg", 120),
  city("Europe/Kyiv", 120, EU),
  city("Europe/Istanbul", 180),
  city("Europe/Moscow", 180),
  city("Africa/Nairobi", 180),
  city("Asia/Riyadh", 180),
  city("Asia/Tehran", 210),
  city("Asia/Dubai", 240),
  city("Asia/Kabul", 270),
  city("Asia/Karachi", 300),
  city("Asia/Kolkata", 330),
  city("Asia/Kathmandu", 345),
  city("Asia/Dhaka", 360),
  city("Asia/Yangon", 390),
  city("Asia/Bangkok", 420),
  city("Asia/Jakarta", 420),
  city("Asia/Hong_Kong", 480),
  city("Asia/Manila", 480),
  city("Australia/Perth", 480),
  city("Asia/Shanghai", 480),
  city("Asia/Singapore", 480),
  city("Asia/Seoul", 540),
  city("Asia/Tokyo", 540),
  city("Australia/Adelaide", 570, AUSTRALIA),
  city("Australia/Brisbane", 600),
  city("Australia/Sydney", 600, AUSTRALIA),
  city("Pacific/Auckland", 720, NEW_ZEALAND),
];
/** Older names devices still report for a listed city. */
const OLD_NAMES: Record<string, string> = {
  "Asia/Calcutta": "Asia/Kolkata", "Asia/Katmandu": "Asia/Kathmandu", "Asia/Rangoon": "Asia/Yangon",
  "Europe/Kiev": "Europe/Kyiv", "America/Buenos_Aires": "America/Argentina/Buenos_Aires",
};
const PLACE = /^(Africa|America|Antarctica|Arctic|Asia|Atlantic|Australia|Europe|Indian|Pacific)\/.+/;
const listed = (id: string): City | undefined => CITIES.filter((c) => c.id === (OLD_NAMES[id] ?? id))[0];

function switchAt(year: number, [month, day, from, minutes]: Switch, standard: number): number {
  const first = Date.UTC(year, month - 1, from);
  return first + ((day - new Date(first).getUTCDay() + 7) % 7) * DAY + (minutes - standard) * MINUTE;
}
function cityOffset(c: City, ms: number): number {
  if (!c.summer) return c.standard;
  const year = new Date(ms + c.standard * MINUTE).getUTCFullYear();
  const [start, end] = c.summer(c.standard).map((s) => switchAt(year, s, c.standard));
  return c.standard + ((start < end ? ms >= start && ms < end : ms >= start || ms < end) ? 60 : 0);
}

const formats: Record<string, Intl.DateTimeFormat> = {};
/** Intl's minutes ahead of UTC; null when it doesn't know the zone. */
function intlOffset(id: string, ms: number): number | null {
  try {
    const f = formats[id] ?? (formats[id] = new Intl.DateTimeFormat("en-US", { timeZone: id, hour12: false, year: "numeric", month: "numeric", day: "numeric", hour: "numeric", minute: "numeric" }));
    const n: Record<string, number> = {};
    f.formatToParts(new Date(ms)).forEach((p) => { n[p.type] = Number(p.value); });
    return Date.UTC(n.year, n.month - 1, n.day, n.hour % 24, n.minute) / MINUTE - Math.floor(ms / MINUTE);
  } catch { return null; }
}

/** The device's zone id ("" when it has none to tell). */
export function deviceZone(): string {
  try { return new Intl.DateTimeFormat().resolvedOptions().timeZone || ""; } catch { return ""; }
}

let picked = AUTOMATIC;
/** What is picked (ui/look.ts, on every settings change). */
export function setTimeZone(id: string): void { picked = id; }

/** A zone's city ("Berlin"); null when the id names no place ("Etc/Unknown", "UTC"). */
export function placeName(id: string): string | null { const c = listed(id); return c ? c.name : PLACE.test(id) ? lastPart(id) : null; }
/** A stored pick that can be shown. */
export function knownZone(id: string): boolean { return id === AUTOMATIC || !!listed(id) || (PLACE.test(id) && intlOffset(id, 0) !== null); }

/** Minutes [pick]'s clock is ahead of UTC at [ms]. */
export function zoneOffset(ms: number, pick = picked): number {
  const c = listed(pick);
  const min = c ? cityOffset(c, ms) : pick === AUTOMATIC ? null : intlOffset(pick, ms);
  return min ?? -new Date(ms).getTimezoneOffset();
}
/** [ms] as a Date whose UTC fields read as [pick]'s clock and calendar. */
export function wallDate(ms: number, pick = picked): Date { return new Date(ms + zoneOffset(ms, pick) * MINUTE); }
/** The calendar days from [now] to [ms] (0 = today, 1 = tomorrow). */
export function daysAhead(ms: number, now: number, pick = picked): number {
  return Math.floor(wallDate(ms, pick).getTime() / DAY) - Math.floor(wallDate(now, pick).getTime() / DAY);
}

/** "UTC+1", "UTC+5:30", "UTC−3", "UTC". */
export function offsetText(min: number): string {
  if (!min) return "UTC";
  const m = Math.abs(min), rest = m % 60;
  return `UTC${min < 0 ? "−" : "+"}${Math.floor(m / 60)}${rest ? `:${rest < 10 ? "0" : ""}${rest}` : ""}`;
}
/** The row's value: "Automatic · Berlin · 21:16", "Automatic · UTC+1 · 21:16" (no place known), "Tokyo · 05:16". */
export function zoneValue(pick: string, device: string, offset: number, time: string): string {
  return pick === AUTOMATIC ? `${ZONE_TEXT.automatic} · ${placeName(device) ?? offsetText(offset)} · ${time}` : `${placeName(pick) ?? pick} · ${time}`;
}
/** A picker row's second line: "UTC+1 · 21:16"; Automatic's starts with the place found. */
export function zoneDetail(pick: string, device: string, offset: number, time: string): string {
  return [pick === AUTOMATIC ? placeName(device) : null, offsetText(offset), time].filter(Boolean).join(" · ");
}

/** The main cities from west to east, as their clocks are at [ms]. */
export function cityZones(ms: number): string[] {
  // (by index too: Chrome before 70 doesn't keep the order of equals)
  return CITIES.map((c, i) => ({ id: c.id, i, o: cityOffset(c, ms) })).sort((a, b) => a.o - b.o || a.i - b.i).map((c) => c.id);
}
/** Every zone the browser knows ([] on TVs and older browsers: no search there). */
export function allZones(): string[] {
  const list = (Intl as unknown as { supportedValuesOf?: (key: string) => string[] }).supportedValuesOf;
  try { return list ? list("timeZone") : []; } catch { return []; }
}
/** The main cities and [all] whose name has [query] in it, one per place, by name. */
export function searchZones(query: string, all: string[]): string[] {
  const q = query.trim().toLowerCase();
  if (q.length < MIN_CHARS) return [];
  const ids = CITIES.map((c) => c.id).concat(all.filter((id) => PLACE.test(id) && !listed(id)));
  const key = (id: string) => lastPart(id);
  return ids.filter((id, i) => ids.indexOf(id) === i && `${placeName(id)} ${id.replace(/_/g, " ")}`.toLowerCase().indexOf(q) >= 0)
    .sort((a, b) => (key(a) < key(b) ? -1 : key(a) > key(b) ? 1 : 0)).slice(0, MAX_RESULTS);
}
