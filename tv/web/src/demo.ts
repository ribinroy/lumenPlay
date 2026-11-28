/** `?demo`: fictional titles with generated art — browser preview and screenshots, no servers. */
import type { Row } from "./library";
import type { MediaItem, ServerKind } from "./model";

const PALETTES = [
  ["#3a1c0c", "#c46a28", "#f0a04a"], ["#0b0d1a", "#3b2238", "#7a4a8a"], ["#1a2340", "#6a4a7a", "#0c0f1c"],
  ["#0b0614", "#2a1030", "#ff5fa8"], ["#4a5a55", "#9db0a6", "#141c1a"], ["#2b0f1a", "#b4472e", "#3a1a14"],
  ["#e0a070", "#3a8aa0", "#14485a"], ["#14080a", "#6a1018", "#0c0406"], ["#0a0c14", "#2a3a5a", "#38d0e6"],
];

function art(i: number, w: number, h: number, label: string): string {
  const p = PALETTES[i % PALETTES.length];
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${w}" height="${h}" viewBox="0 0 ${w} ${h}">` +
    `<defs><linearGradient id="g" x1="0" y1="0" x2="0.4" y2="1"><stop offset="0" stop-color="${p[0]}"/><stop offset="0.55" stop-color="${p[1]}"/><stop offset="1" stop-color="${p[2]}"/></linearGradient></defs>` +
    `<rect width="100%" height="100%" fill="url(#g)"/>` +
    `<circle cx="${w * 0.72}" cy="${h * 0.3}" r="${Math.min(w, h) * 0.22}" fill="#fff" opacity="0.12"/>` +
    `<text x="${w * 0.07}" y="${h * 0.88}" font-family="Manrope, sans-serif" font-weight="800" font-size="${Math.round(w / 11)}" fill="#fff" opacity="0.9">${label}</text></svg>`;
  return "data:image/svg+xml;charset=utf-8," + encodeURIComponent(svg);
}

const TITLES: Array<[string, number, string]> = [
  ["Northern Drift", 2024, "A lighthouse keeper finds a signal no one else can hear, and follows it across a frozen sea."],
  ["The Glass Orchard", 2023, "Three siblings return to their family's greenhouse estate to settle an inheritance — and an old secret."],
  ["Low Orbit", 2025, "A salvage crew takes one last job above a city that has forgotten them."],
  ["Paper Lanterns", 2022, "In a night market that only opens once a year, a street cook bets everything on one dish."],
  ["Static Bloom", 2024, "A radio host in a desert town starts receiving calls from tomorrow."],
  ["Harbour Lights", 2021, "A retired detective is pulled back in when the tide returns something it took decades ago."],
  ["Copper Valley", 2023, "Two rival vineyards, one drought, and a wedding nobody wanted."],
  ["Afterglow", 2025, "An animator races to finish her late mentor's last film before the studio sells it off."],
  ["Midnight Line", 2022, "The last train out of the city carries eight strangers and one stolen painting."],
];

function movie(i: number, kind: ServerKind, extra: Partial<MediaItem> = {}): MediaItem {
  const [title, year, overview] = TITLES[i % TITLES.length];
  return {
    key: `${kind}:demo:${i}`, kind, serverId: "demo", serverName: kind === "plex" ? "Living Room" : kind === "emby" ? "Attic" : "Den",
    id: String(i), type: "movie", title, year, overview, rating: "12", genres: ["Drama", "Mystery"],
    durationMs: (95 + (i * 7) % 50) * 60_000,
    poster: art(i, 280, 420, title), thumb: art(i, 480, 270, title), backdrop: art(i, 1920, 1080, ""),
    providerIds: { imdb: `tt0${i}` }, ...extra,
  };
}

function episode(i: number, kind: ServerKind, s: number, e: number, extra: Partial<MediaItem> = {}): MediaItem {
  const shows = ["Signal Fires", "The Quiet Year", "Overland"];
  const series = shows[i % shows.length];
  return {
    ...movie(i + 3, kind),
    key: `${kind}:demo:ep${i}${s}${e}`, id: `ep${i}${s}${e}`, type: "episode", title: ["Arrival", "The Long Night", "Crossing", "Embers"][e % 4],
    seriesTitle: series, season: s, episode: e, durationMs: 48 * 60_000, poster: art(i + 3, 280, 420, series), thumb: art(i + 3, 480, 270, series), providerIds: {}, ...extra,
  };
}

export function demoRows(): Row[] {
  const now = Date.now();
  return [
    {
      id: "continue", title: "Continue Watching", subtitle: "Plex + Jellyfin + Emby", items: [
        movie(0, "plex", { positionMs: 41 * 60_000, lastPlayedAt: now - 1e6 }),
        episode(0, "jellyfin", 1, 5, { positionMs: 12 * 60_000, lastPlayedAt: now - 2e6 }),
        movie(2, "emby", { positionMs: 70 * 60_000, lastPlayedAt: now - 3e6 }),
        movie(3, "jellyfin", { positionMs: 8 * 60_000, lastPlayedAt: now - 4e6 }),
        episode(1, "plex", 2, 3, { positionMs: 30 * 60_000, lastPlayedAt: now - 5e6 }),
      ],
    },
    { id: "upnext", title: "Up Next", subtitle: "Next episodes", items: [episode(0, "jellyfin", 1, 6), episode(2, "plex", 1, 1), episode(1, "emby", 3, 2)] },
    { id: "recent", title: "Recently Added", items: [4, 5, 6, 7, 8, 1].map((i) => movie(i, i % 3 === 0 ? "emby" : i % 2 ? "plex" : "jellyfin")) },
    { id: "movies", title: "Movies", items: [8, 7, 6, 5, 4, 3, 2, 1, 0].map((i) => movie(i, i % 2 ? "plex" : "jellyfin")) },
  ];
}
