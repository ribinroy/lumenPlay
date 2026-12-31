/**
 * Demo mode's Live TV: made-up channels and an endless made-up guide on the demo Jellyfin server
 * (the same as on Android: data/demo/DemoLive.kt). Nothing streams; the player shows its controls.
 */
import { nowNext, sortChannels, type LiveChannel, type LiveProgram } from "./guide";

type Show = [string, string];
/** Number, name, favourite, colour, shows, programme lengths in minutes (in turn). */
type Ch = [string, string, boolean, string, Show[], number[]];

const NEWS: Show[] = [
  ["Morning Brief", "The night's stories, the weather and the roads, in half an hour."],
  ["World in View", "Reports from five continents, and the pictures behind them."],
  ["Midday Report", "Headlines at noon with guests in the studio."],
  ["The Long Question", "One topic, one guest, no interruptions."],
  ["Evening Edition", "The day in full, with regional news at the half hour."],
];
const FILMS: Show[] = [
  ["The Glass Orchard", "When a storm shatters the greenhouse her grandmother built, a botanist finds letters buried under the roots."],
  ["Northbound", "Two estranged brothers drive a failing truck across the tundra, racing the last ferry before the ice closes in."],
  ["Paper Lanterns", "Every summer a lantern maker and a night-ferry pilot meet on the same pier for one evening."],
  ["Cobalt Summer", "Four friends spend the last summer before college restoring a lakeside cinema."],
];
const NATURE: Show[] = [
  ["Tidewater", "Life between high and low water on a coast that moves every year."],
  ["The High Meadow", "A year with the shepherds and bees of an alpine valley."],
  ["Night Garden", "What opens, hunts and sings after dark."],
  ["Rivers of Ice", "How glaciers carve, carry and vanish."],
];
const SPORT: Show[] = [
  ["Matchday Live", "Harbour City against Northfield, from the lakeside ground."],
  ["Track & Field Hour", "Heats and finals from the indoor season."],
  ["The Peloton", "Stage 11: 180 kilometres and three climbs."],
  ["Post Match", "Goals, chances and the table."],
];
const KIDS: Show[] = [
  ["Pip and the Clouds", "Pip builds a kite that is far too big."],
  ["Robot Bakery", "The dough has escaped again."],
  ["Tiny Explorers", "Today: what lives under a stone?"],
  ["Bedtime Atlas", "A quiet story from the other side of the map."],
];
const MUSIC: Show[] = [
  ["Late Set", "Live from a very small room."],
  ["Vinyl Hour", "One record, both sides."],
  ["The Session", "Three bands, one stage, no second takes."],
];
const back = (s: Show[]): Show[] => s.slice().reverse();

const CHANNELS: Ch[] = [
  ["1", "Harbour One", true, "#3FA7D6", NEWS, [30, 60, 45, 45, 30]],
  ["2", "Lumen Cinema", true, "#D9527A", FILMS, [125, 110, 100, 115]],
  ["3", "Meridian News", false, "#E07A3F", back(NEWS), [30, 30, 60]],
  ["4", "Terra", true, "#8FB996", NATURE, [50, 55, 45]],
  ["5", "Arena Sport", false, "#D98E32", SPORT, [120, 60, 90, 30]],
  ["6", "Kite Kids", false, "#F7B267", KIDS, [15, 25, 20, 30]],
  ["7", "Northlight", false, "#9CC3E6", back(NATURE), [60, 60, 30]],
  ["8", "Studio Eight", false, "#2EC4B6", MUSIC, [60, 90, 45]],
  ["9", "Cinema Classic", false, "#B8673C", back(FILMS), [95, 130, 105]],
  ["10", "Arena Sport 2", false, "#C0392B", back(SPORT), [90, 45, 150]],
  ["11", "City Channel", false, "#6C8AE4", NEWS, [45, 15, 60]],
  ["12", "Night Radio TV", false, "#7A5CD0", back(MUSIC), [120, 60]],
];

const DAY = 24 * 60 * 60_000;

/** A made-up channel's logo: its initials over a coloured rule. */
function logo(name: string, color: string): string {
  const initials = name.split(" ").slice(0, 2).map((w) => w.charAt(0)).join("");
  return "data:image/svg+xml," + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" width="256" height="160" viewBox="0 0 256 160">' +
    `<text x="128" y="99" text-anchor="middle" font-family="sans-serif" font-weight="700" font-size="90" fill="#fff">${initials}</text>` +
    `<rect x="56" y="122" width="144" height="16" rx="8" fill="${color}"/></svg>`);
}

export function demoChannels(): LiveChannel[] {
  return CHANNELS.map(([number, name, favorite, color]) => ({
    key: `jellyfin:demo-jellyfin:live-${number}`, kind: "jellyfin" as const, serverId: "demo-jellyfin", serverName: "Media Room",
    id: `live-${number}`, name, number, logo: logo(name, color), favorite,
  }));
}

/** The channels with what is on, for Home's "On now". */
export function demoOnNow(nowMs: number): LiveChannel[] {
  return sortChannels(demoChannels()).map((c) => ({ ...c, now: nowNext(demoPrograms(c.id, nowMs, nowMs + 1), nowMs).now || undefined }));
}

/** The channel's programmes run in the same cycle every day (UTC), so every device shows the same. */
export function demoPrograms(channelId: string, fromMs: number, toMs: number): LiveProgram[] {
  const c = CHANNELS.filter((x) => `live-${x[0]}` === channelId)[0];
  const out: LiveProgram[] = [];
  if (!c) return out;
  const [, , , , shows, minutes] = c;
  for (let day = Math.floor(fromMs / DAY); day <= Math.floor((toMs - 1) / DAY); day++) {
    let at = day * DAY;
    for (let i = 0; at < (day + 1) * DAY; i++) {
      const end = Math.min(at + minutes[i % minutes.length] * 60_000, (day + 1) * DAY);
      const [title, overview] = shows[i % shows.length];
      if (end > fromMs && at < toMs) out.push({ id: `${channelId}-${at}`, channelId, title, startMs: at, endMs: end, overview });
      at = end;
    }
  }
  return out;
}
