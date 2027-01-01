/**
 * Typed preferences of the TV app — the slice of Android's :core prefs (Prefs.kt,
 * SettingsModel.kt, SettingsCatalog.kt) that the TV web app can honour. Same storage keys, ids,
 * labels, defaults and copy as Android; values live in Settings.prefs (store.ts). Reading never
 * throws: a missing or unknown value falls back to the default (an int snaps to the nearest
 * choice), as on Android. Pure: unit-tested.
 */
import type { ServerKind } from "./model";
import type { Settings } from "./store";
import { BROWSER_BUILD } from "./buildTarget";
import { AUTOMATIC, CITIES, knownZone, placeName, wallDate, ZONE_TEXT } from "./timeZone";
import { WEATHER_LOCATION } from "./weather";
import { subtitleByPick, subtitlePick, type LanguagePick } from "./showLanguage";
import { initialSubtitleTrack, pickAudioTrack, restoreSubtitle, type SavedChoice, type SubtitleChoice, type SubtitleMode } from "./trackPicker";

export interface Choice { id: string; label: string }

export type Pref =
  | { kind: "bool"; key: string; def: boolean }
  | { kind: "choice"; key: string; def: string; values: Choice[] }
  | { kind: "int"; key: string; def: number; choices: number[]; format: (n: number) => string }
  | { kind: "langs"; key: string }
  /** A time zone: "auto" or a zone id; [values] = the main cities (timeZone.ts). */
  | { kind: "zone"; key: string; def: string; values: Choice[] };

const bool = (key: string, def: boolean): Pref => ({ kind: "bool", key, def });
const choice = (key: string, def: string, values: Array<[string, string]>): Pref =>
  ({ kind: "choice", key, def, values: values.map(([id, label]) => ({ id, label })) });
const sec = (n: number) => `${n} s`;

// ── Languages (core/prefs/Languages.kt): ISO 639-2/B, normalised from 639-1 / 639-2/T ──────
export const LANGUAGES: Array<[string, string, string, string?]> = [
  ["eng", "English", "en"], ["ger", "German", "de", "deu"], ["fre", "French", "fr", "fra"], ["spa", "Spanish", "es"],
  ["ita", "Italian", "it"], ["por", "Portuguese", "pt"], ["dut", "Dutch", "nl", "nld"], ["swe", "Swedish", "sv"],
  ["nor", "Norwegian", "no"], ["dan", "Danish", "da"], ["fin", "Finnish", "fi"], ["pol", "Polish", "pl"],
  ["cze", "Czech", "cs", "ces"], ["hun", "Hungarian", "hu"], ["gre", "Greek", "el", "ell"], ["tur", "Turkish", "tr"],
  ["rus", "Russian", "ru"], ["ukr", "Ukrainian", "uk"], ["ara", "Arabic", "ar"], ["heb", "Hebrew", "he"],
  ["hin", "Hindi", "hi"], ["mal", "Malayalam", "ml"], ["tam", "Tamil", "ta"], ["tel", "Telugu", "te"],
  ["kan", "Kannada", "kn"], ["ben", "Bengali", "bn"], ["jpn", "Japanese", "ja"], ["kor", "Korean", "ko"],
  ["chi", "Chinese", "zh", "zho"], ["tha", "Thai", "th"], ["vie", "Vietnamese", "vi"], ["ind", "Indonesian", "id"],
];
const LANG_LOOKUP: Record<string, string> = (() => {
  const m: Record<string, string> = { iw: "heb", in: "ind", nob: "nor", nno: "nor", nb: "nor", nn: "nor" };
  for (const [code, , iso1, term] of LANGUAGES) { m[code] = code; m[iso1] = code; if (term) m[term] = code; }
  return m;
})();

/** "de", "deu", "ger", "de-DE" → "ger"; null when unknown. */
export function normalizeLang(code: string | null | undefined): string | null {
  if (!code) return null;
  const c = code.trim().toLowerCase().split("-")[0].split("_")[0];
  return LANG_LOOKUP[c] ?? null;
}

export function langName(code: string): string {
  const n = normalizeLang(code);
  const l = LANGUAGES.filter((x) => x[0] === n)[0];
  return l ? l[1] : code;
}

/** The preference list in effect: the chosen languages, else the TV's language. */
export function effectiveLangs(preferred: string[], tvLanguage: string | null | undefined): string[] {
  if (preferred.length) return preferred;
  const n = normalizeLang(tvLanguage);
  return n ? [n] : [];
}

// ── Prefs (Prefs.kt) ──────────────────────────────────────────────────────────────────────
const QUALITIES: Array<[string, string]> = [
  ["auto", "Auto"], ["original", "Original"], ["2160p-80", "4K · 80 Mbps"], ["2160p-40", "4K · 40 Mbps"],
  ["1080p-20", "1080p · 20 Mbps"], ["1080p-12", "1080p · 12 Mbps"], ["1080p-8", "1080p · 8 Mbps"],
  ["720p-4", "720p · 4 Mbps"], ["720p-2", "720p · 2 Mbps"], ["480p-1.5", "480p · 1.5 Mbps"], ["480p-0.7", "480p · 0.7 Mbps"],
];
/** VideoQuality → [max kbps, max height] (null = no cap). */
const QUALITY_CAP: Record<string, [number | null, number | null]> = {
  auto: [null, null], original: [null, null], "2160p-80": [80_000, 2160], "2160p-40": [40_000, 2160],
  "1080p-20": [20_000, 1080], "1080p-12": [12_000, 1080], "1080p-8": [8_000, 1080], "720p-4": [4_000, 720],
  "720p-2": [2_000, 720], "480p-1.5": [1_500, 480], "480p-0.7": [720, 480],
};

/** The steps below "Original" ([id, label]), and a quality's caps (the player's Quality: playerQuality.ts). */
export const QUALITY_STEPS = QUALITIES.slice(2);
export function qualityCap(id: string | null): { maxKbps: number | null; maxHeight: number | null } {
  const [maxKbps, maxHeight] = (id !== null && QUALITY_CAP[id]) || [null, null];
  return { maxKbps, maxHeight };
}

/** Intro / credits / recap handling (SkipMode). */
const SKIP_MODES: Array<[string, string]> = [["auto", "Skip automatically"], ["button", "Show skip button"], ["off", "Off"]];

/** How LumenPlay may reach a server (ConnectionPolicy; relay = Plex only). */
const CONNECTIONS: Array<[string, string]> = [["local", "Local network only"], ["remote", "Allow remote"], ["relay", "Allow remote + relay"]];

export const P = {
  QUALITY_LOCAL: choice("playback.quality_local", "original", QUALITIES),
  QUALITY_REMOTE: choice("playback.quality_remote", "auto", QUALITIES),
  MAX_RESOLUTION: choice("playback.max_resolution", "auto", [["auto", "Match display"], ["2160", "4K"], ["1080", "1080p"], ["720", "720p"], ["480", "480p"]]),
  DIRECT_PLAY: bool("playback.direct_play", true),
  DIRECT_STREAM: bool("playback.direct_stream", true),
  TRANSCODE: bool("playback.transcode", true),
  PREFER_HEVC: bool("playback.prefer_hevc", false),
  RESUME: choice("playback.resume", "ask", [["ask", "Ask"], ["resume", "Always resume"], ["start", "Always start over"]]),
  PLAYBACK_STATS: bool("playback.stats_overlay", false),
  SEEK_BACK: { kind: "int", key: "playback.seek_back", def: 10, choices: [5, 10, 15, 30, 60], format: sec } as Pref,
  SEEK_FORWARD: { kind: "int", key: "playback.seek_forward", def: 10, choices: [10, 15, 30, 60, 90], format: sec } as Pref,
  AUTO_PLAY_NEXT: bool("playback.autoplay_next", true),
  AUTO_PLAY_COUNTDOWN: { kind: "int", key: "playback.autoplay_countdown", def: 10, choices: [5, 10, 15, 20, 30], format: sec } as Pref,
  STILL_WATCHING: { kind: "int", key: "playback.still_watching", def: 3, choices: [0, 2, 3, 4], format: (n: number) => (n === 0 ? "Off" : `After ${n} episodes`) } as Pref,
  SKIP_INTRO: choice("playback.skip_intro", "button", SKIP_MODES),
  SKIP_CREDITS: choice("playback.skip_credits", "button", SKIP_MODES),
  SKIP_RECAP: choice("playback.skip_recap", "button", SKIP_MODES),

  AUDIO_LANGUAGES: { kind: "langs", key: "audio.languages" } as Pref,
  PLAY_DEFAULT_TRACK: bool("audio.play_default_track", true),

  SUB_MODE: choice("subs.mode", "preferred", [["preferred", "Preferred language"], ["always", "Always"], ["smart", "Smart"], ["default", "As the file says"], ["forced", "Forced only"], ["off", "Off"]]),
  SUB_LANGUAGES: { kind: "langs", key: "subs.languages" } as Pref,
  SUB_SIZE: choice("subs.size", "normal", [["tiny", "Tiny"], ["small", "Small"], ["normal", "Normal"], ["large", "Large"], ["huge", "Huge"]]),
  SUB_COLOR: choice("subs.color", "white", [["white", "White"], ["yellow", "Yellow"], ["cyan", "Cyan"], ["green", "Green"], ["grey", "Grey"]]),
  SUB_BACKGROUND: choice("subs.background", "0", [["0", "None"], ["25", "25 %"], ["50", "50 %"], ["75", "75 %"], ["100", "Solid"]]),
  SUB_EDGE: choice("subs.edge", "shadow", [["none", "None"], ["outline", "Outline"], ["shadow", "Drop shadow"], ["raised", "Raised"], ["depressed", "Depressed"]]),
  SUB_BOLD: bool("subs.bold", false),
  SUB_POSITION: choice("subs.position", "bottom", [["bottom", "Bottom"], ["raised", "Raised"], ["top", "Top"]]),
  SUB_BURN_IN: choice("subs.burn_in", "auto", [["auto", "Auto"], ["image", "Image formats only"], ["complex", "All complex formats"], ["always", "Always"]]),

  LIGHTWEIGHT: bool("display.lightweight", false),
  AMBIENT: bool("display.ambient", true),
  /** Browser build: real backdrop blur behind glass panels, sheets and see-through buttons. */
  BLUR: bool("display.blur", true),
  BACKDROPS: bool("display.backdrops", true),
  CARD_ART: choice("display.card_art", "poster", [["poster", "Posters"], ["landscape", "Landscape"]]),
  CARD_SIZE: choice("display.card_size", "l", [["s", "S"], ["m", "M"], ["l", "L"], ["xl", "XL"], ["xxl", "XXL"]]),
  WATCHED_BADGES: bool("display.watched_badges", true),
  BLUR_UNWATCHED: bool("display.blur_unwatched", false),
  HIDE_SUMMARIES: bool("display.hide_unwatched_summaries", false),
  MISSING_EPISODES: bool("display.missing_episodes", true),
  THEME_MUSIC: bool("display.theme_music", true),
  SHOW_CLOCK: bool("display.show_clock", true),
  CLOCK: choice("display.clock", "system", [["system", "Follow system"], ["12", "12-hour"], ["24", "24-hour"]]),
  TIME_ZONE: { kind: "zone", key: "display.time_zone", def: AUTOMATIC, values: CITIES.map((c) => ({ id: c.id, label: c.name })) } as Pref,
  SCREENSAVER: choice("display.screensaver", "5", [["off", "Off"], ["2", "After 2 minutes"], ["5", "After 5 minutes"], ["10", "After 10 minutes"]]),
  UPDATE_NOTICE: bool("display.update_notice", true),

  NEXT_IN_CONTINUE: bool("home.next_in_continue", true),
  NEXT_UP_DAYS: { kind: "int", key: "home.next_up_days", def: 365, choices: [30, 90, 180, 365, 0], format: (n: number) => (n === 0 ? "Unlimited" : `${n} days`) } as Pref,
  NEXT_UP_REWATCH: bool("home.next_up_rewatching", false),
  HIDE_WATCHED: bool("home.hide_watched", false),
  WATCHED_ANYWHERE: bool("home.watched_anywhere", true),
  PROFILE_ON_LAUNCH: choice("home.profile_on_launch", "ask", [["ask", "Ask who's watching"], ["remember", "Remember last profile"]]),

  NAV_SOUND: bool("sound.nav", true),
  NAV_VOLUME: choice("sound.volume", "medium", [["low", "Low"], ["medium", "Medium"], ["high", "High"]]),

  PLEX_CONNECTION: choice("servers.plex_connection", "remote", CONNECTIONS),
  /** Jellyfin and Emby (no relay service). */
  JELLYFIN_CONNECTION: choice("servers.jellyfin_connection", "remote", CONNECTIONS.filter((c) => c[0] !== "relay")),
  /** Every server (Plex, Jellyfin, Emby). Kept in Settings.syncProgress (it predates the catalogue; the key predates Plex sync). */
  REPORT_PROGRESS: bool("servers.jellyfin_report_progress", true),
  PREFERRED_SOURCE: choice("servers.preferred_source", "best", [["best", "Best version"], ["plex", "Plex"], ["jellyfin", "Jellyfin"]]),
};

type Value = boolean | string | number | string[];

/** The prefs schema this build writes (core SettingsCodec.SCHEMA_VERSION). */
export const PREFS_SCHEMA = 2;

/**
 * One-time prefs migration (core SettingsCodec.migrate v1 → v2, the same rule): until v0.3.13
 * Subtitles "Always" meant "a full track in a preferred language, else a forced one" — what
 * "Preferred language" does now; v0.3.14 made "Always" stronger. A stored "always" becomes
 * "preferred" (the default: the key is dropped), keeping what those users had; never-changed
 * (absent) stays absent — the Smart → Preferred language default change was deliberate and has
 * shipped. Stamped ([Settings.prefsSchema]), so it runs once: a later pick of "Always" stays.
 * Returns [s] itself when nothing changes; main.ts saves it at start-up.
 */
export function migratePrefs(s: Settings): Settings {
  if ((s.prefsSchema || 1) >= PREFS_SCHEMA) return s;
  const prefs: Record<string, unknown> = {};
  if (s.prefs) for (const k in s.prefs) if (!(k === P.SUB_MODE.key && s.prefs[k] === "always")) prefs[k] = s.prefs[k];
  return { ...s, prefs, prefsSchema: PREFS_SCHEMA };
}

/** The stored value of [p] in [s], validated (else the default). */
export function get(s: Settings, p: Pref): Value {
  // three prefs predate the catalogue and keep their own Settings fields
  if (p.key === P.CARD_SIZE.key && s.cardSize) return validChoice(p, s.cardSize);
  if (p.key === P.REPORT_PROGRESS.key) return s.syncProgress !== false;
  const raw = s.prefs ? s.prefs[p.key] : undefined;
  switch (p.kind) {
    case "bool": return typeof raw === "boolean" ? raw : p.def;
    case "choice": return validChoice(p, raw);
    case "zone": return typeof raw === "string" && knownZone(raw) ? raw : p.def;
    case "int": {
      if (typeof raw !== "number" || !isFinite(raw)) return p.def;
      if (p.choices.indexOf(raw) >= 0) return raw;
      return p.choices.reduce((a, b) => (Math.abs(b - raw) < Math.abs(a - raw) ? b : a));
    }
    case "langs": {
      if (!Array.isArray(raw)) return [];
      const out: string[] = [];
      for (const c of raw) { const n = typeof c === "string" ? normalizeLang(c) : null; if (n && out.indexOf(n) < 0) out.push(n); }
      return out;
    }
  }
}

function validChoice(p: Pref, raw: unknown): string {
  if (p.kind !== "choice") return "";
  return typeof raw === "string" && p.values.some((v) => v.id === raw) ? raw : p.def;
}

export const getBool = (s: Settings, p: Pref) => get(s, p) as boolean;
export const getStr = (s: Settings, p: Pref) => get(s, p) as string;
export const getNum = (s: Settings, p: Pref) => get(s, p) as number;
export const getLangs = (s: Settings, p: Pref) => get(s, p) as string[];

/** [s] with [p] set to [v] (a new object; the caller saves it). */
export function withPref(s: Settings, p: Pref, v: Value): Settings {
  if (p.key === P.CARD_SIZE.key) return { ...s, cardSize: v as string };
  if (p.key === P.REPORT_PROGRESS.key) return { ...s, syncProgress: v === true };
  const prefs: Record<string, unknown> = {};
  if (s.prefs) for (const k in s.prefs) prefs[k] = s.prefs[k];
  prefs[p.key] = v;
  return { ...s, prefs };
}

/** Display label of [p]'s value ("On", "10 s", "English, German", "TV language"). */
export function labelOf(s: Settings, p: Pref): string {
  const v = get(s, p);
  switch (p.kind) {
    case "bool": return v ? "On" : "Off";
    case "int": return p.format(v as number);
    case "choice": return (p.values.filter((c) => c.id === v)[0] ?? p.values[0]).label;
    case "zone": return v === AUTOMATIC ? ZONE_TEXT.automatic : placeName(v as string) ?? String(v);
    case "langs": { const l = v as string[]; return l.length ? l.map(langName).join(", ") : "TV language"; }
  }
}

// ── the catalogue (SettingsCatalog.kt), trimmed to what the TV app honours ─────────────────
export type Item =
  | { type: "header"; id: string; title: string }
  | { type: "setting"; pref: Pref; title: string; summary?: string; enabledWhen?: (s: Settings) => boolean }
  | { type: "action"; id: string; title: string; summary?: string; destructive?: boolean }
  | { type: "locked"; id: string; title: string; value: string; summary?: string };

const hd = (id: string, title: string): Item => ({ type: "header", id: `h.${id}`, title });
const st = (pref: Pref, title: string, summary?: string, enabledWhen?: (s: Settings) => boolean): Item => ({ type: "setting", pref, title, summary, enabledWhen });

export const ACTION_RESET_HOME_ROWS = "action.reset_home_rows";
export const ACTION_RESET_SETTINGS = "action.reset_settings";
export const ACTION_DIAGNOSTICS = "action.diagnostics";
/** Settings → Display: where the screensaver's weather is for (stored by weather.ts, not a Pref). */
export const ACTION_WEATHER_LOCATION = "action.weather_location";
const PROFILES_HEADER = "profiles";
/**
 * Shown only with more than one profile (SettingsCatalog.PROFILE_ITEMS): the feature is
 * invisible otherwise.
 */
export const PROFILE_ITEMS: string[] = [`h.${PROFILES_HEADER}`, P.PROFILE_ON_LAUNCH.key];

export const CATALOG: Record<string, Item[]> = {
  playback: [
    hd("quality", "Quality"),
    st(P.QUALITY_LOCAL, "Home network quality", "Streams on your own network."),
    st(P.QUALITY_REMOTE, "Remote quality", "Streams from outside your home."),
    st(P.MAX_RESOLUTION, "Maximum resolution"),
    hd("conversion", "Conversion"),
    st(P.DIRECT_PLAY, "Direct play", "Play files exactly as stored when the device can."),
    st(P.DIRECT_STREAM, "Direct stream", "Let the server repackage without re-encoding."),
    st(P.TRANSCODE, "Allow conversion", "Let the server re-encode when nothing else plays."),
    st(P.PREFER_HEVC, "Prefer HEVC when converting", "Smaller streams, needs a capable server.", (s) => getBool(s, P.TRANSCODE)),
    hd("episodes", "Episodes"),
    st(P.AUTO_PLAY_NEXT, "Play next episode automatically"),
    st(P.AUTO_PLAY_COUNTDOWN, "Next episode countdown", undefined, (s) => getBool(s, P.AUTO_PLAY_NEXT)),
    st(P.STILL_WATCHING, "Ask “Still watching?”", "Pauses when episodes keep playing and nobody presses anything.", (s) => getBool(s, P.AUTO_PLAY_NEXT)),
    st(P.SKIP_INTRO, "Skip intro"),
    st(P.SKIP_CREDITS, "Skip credits"),
    st(P.SKIP_RECAP, "Skip recap & preview", "Uses Jellyfin media segments when available."),
    hd("controls", "Controls"),
    st(P.RESUME, "Resume", "What Play does on a partly watched title."),
    st(P.SEEK_BACK, "Skip back"),
    st(P.SEEK_FORWARD, "Skip forward"),
    st(P.PLAYBACK_STATS, "Playback info overlay", "Codec, bitrate and dropped frames while playing."),
  ],
  audio: [
    hd("language", "Language"),
    st(P.AUDIO_LANGUAGES, "Preferred audio language", "In order of preference. Empty = this TV's language."),
    st(P.PLAY_DEFAULT_TRACK, "Play default track", "Use the file's default track regardless of language."),
  ],
  subtitles: [
    hd("when", "When to show"),
    st(P.SUB_MODE, "Show subtitles automatically", "Preferred language: whenever there are subtitles in your language. A subtitle you pick for a title is remembered."),
    st(P.SUB_LANGUAGES, "Preferred subtitle language", "In order of preference. Empty = this TV's language.", (s) => getStr(s, P.SUB_MODE) !== "off"),
    hd("look", "Appearance"),
    st(P.SUB_SIZE, "Size"),
    st(P.SUB_COLOR, "Colour"),
    st(P.SUB_BACKGROUND, "Background"),
    st(P.SUB_EDGE, "Edge"),
    st(P.SUB_BOLD, "Bold text"),
    st(P.SUB_POSITION, "Position"),
    hd("burn", "Compatibility"),
    st(P.SUB_BURN_IN, "Burn in subtitles", "Have the server draw subtitles into the video (PGS, VobSub, styled ASS)."),
  ],
  sound: [
    st(P.NAV_SOUND, "Navigation sound", "A soft chime as you move around. Silent while music plays."),
    st(P.NAV_VOLUME, "Volume", undefined, (s) => getBool(s, P.NAV_SOUND)),
  ],
  display: [
    hd("perf", "Performance"),
    st(P.LIGHTWEIGHT, "Lightweight mode", "Reduces animations and effects for smoother navigation on low-cost devices."),
    // browser build only: the TVs draw flat glass (no blur to switch)
    ...(BROWSER_BUILD ? [st(P.BLUR, "Background blur", "Frosted glass behind panels, sheets and see-through buttons. Turn it off on slower computers or phones.")] : []),
    hd("art", "Artwork"),
    st(P.AMBIENT, "Ambient background", "Tint the background with the focused title's colours."),
    st(P.BACKDROPS, "Backdrops", "Show background art on Home and Details."),
    st(P.CARD_ART, "Card artwork"),
    st(P.CARD_SIZE, "Card size", "Rows and grids. Bigger cards show fewer per row."),
    st(P.WATCHED_BADGES, "Watched badges", "Checkmarks and unwatched counts on cards."),
    hd("spoilers", "Spoilers"),
    st(P.BLUR_UNWATCHED, "Blur unwatched episode images"),
    st(P.HIDE_SUMMARIES, "Hide unwatched episode summaries"),
    hd("extras", "Extras"),
    st(P.MISSING_EPISODES, "Show missing episodes", "On a show's page: episodes your server knows about but doesn't have, and upcoming ones. Jellyfin and Emby only."),
    st(P.THEME_MUSIC, "Theme music", "Play a title's theme on Home (focused card) and its Details page."),
    st(P.SHOW_CLOCK, "Clock"),
    st(P.CLOCK, "Clock format", undefined, (s) => getBool(s, P.SHOW_CLOCK)),
    st(P.TIME_ZONE, "Time zone", "LumenPlay uses this device's clock. If it is hours off, pick your time zone."),
    st(P.SCREENSAVER, "Screensaver", "Backdrops from your libraries with the clock when Home sits idle. Never during playback."),
    { type: "action", id: ACTION_WEATHER_LOCATION, title: WEATHER_LOCATION.title, summary: WEATHER_LOCATION.summary },
    st(P.UPDATE_NOTICE, "Tell me about updates", "A small card under the menu when a new version is out. Off: look in About."),
  ],
  home: [
    hd("nextup", "Up Next"),
    st(P.NEXT_IN_CONTINUE, "Next episodes in Continue Watching", "One row: what you're in the middle of, then the next episode of your shows. Off: Up Next is a row of its own."),
    st(P.NEXT_UP_DAYS, "Up Next look-back", "Ignore shows you haven't watched for longer than this."),
    st(P.NEXT_UP_REWATCH, "Include rewatches"),
    st(P.HIDE_WATCHED, "Hide watched titles in library rows"),
    hd("watched", "Watched"),
    st(P.WATCHED_ANYWHERE, "Watched on any server counts as watched", "Watched on Plex, Jellyfin or here: it leaves Continue Watching and Up Next. Your servers aren't changed."),
    hd(PROFILES_HEADER, "Profiles"),
    st(P.PROFILE_ON_LAUNCH, "On launch", "With several people on your servers."),
  ],
  servers: [
    hd("sync", "Sync"),
    st(P.REPORT_PROGRESS, "Sync progress & watched", "Report playback position and watched state back to Plex, Jellyfin and Emby."),
    hd("conn", "Connections"),
    st(P.PLEX_CONNECTION, "Plex connection"),
    st(P.JELLYFIN_CONNECTION, "Jellyfin connection"),
    st(P.PREFERRED_SOURCE, "Same title on both servers", "Which server plays a title that exists on both."),
  ],
  advanced: [
    hd("reset", "Reset"),
    { type: "action", id: ACTION_RESET_HOME_ROWS, title: "Reset Home rows", summary: "Back to the default rows and order." },
    { type: "action", id: ACTION_RESET_SETTINGS, title: "Reset all settings", summary: "Servers stay signed in.", destructive: true },
    hd("diag", "Diagnostics"),
    { type: "action", id: ACTION_DIAGNOSTICS, title: "Diagnostics", summary: "This TV, its video formats and your servers." },
  ],
};

/** Reset all settings (Advanced): every preference back to its default; servers, their visibility and the Home rows stay. */
export function resetSettings(s: Settings): Settings {
  return { syncProgress: true, hidden: s.hidden, homeRows: s.homeRows };
}

// ── settings the player has yet to honour (accessors only: the wiring in player.ts / engine.ts
//    is a follow-up — Android: PlayerViewModel, PlaybackDecider, SubtitleView) ─────────────────

export type ResumeMode = "ask" | "resume" | "start";
/** Playback → Resume: what Play does on a partly watched title (Android PlayerViewModel.loadItem). */
export const resumeMode = (s: Settings): ResumeMode => getStr(s, P.RESUME) as ResumeMode;
/** Subtitles → Position: where the player draws subtitles. */
export const subtitlePosition = (s: Settings): "bottom" | "raised" | "top" => getStr(s, P.SUB_POSITION) as "bottom" | "raised" | "top";
/** Subtitles → Burn in subtitles: when to ask the server to draw them into the video. */
export const burnInPolicy = (s: Settings): "auto" | "image" | "complex" | "always" => getStr(s, P.SUB_BURN_IN) as "auto" | "image" | "complex" | "always";
/** Servers → Same title on both servers: which version plays. */
export const preferredSource = (s: Settings): "best" | "plex" | "jellyfin" => getStr(s, P.PREFERRED_SOURCE) as "best" | "plex" | "jellyfin";
/** Playback → Direct stream (server remux without re-encoding). */
export const allowDirectStream = (s: Settings): boolean => getBool(s, P.DIRECT_STREAM);
/** Playback → Prefer HEVC when converting (only with conversion allowed). */
export const preferHevc = (s: Settings): boolean => getBool(s, P.TRANSCODE) && getBool(s, P.PREFER_HEVC);
/** Playback → Playback info overlay. */
export const showPlaybackStats = (s: Settings): boolean => getBool(s, P.PLAYBACK_STATS);
/** Display → Show missing episodes (Details' episode row: src/missingEpisodes.ts). */
export const showMissingEpisodes = (s: Settings): boolean => getBool(s, P.MISSING_EPISODES);
/** Display → Theme music (Details + Home's focused card: src/themeMusic.ts, src/api/themeSongs.ts). */
export const themeMusic = (s: Settings): boolean => getBool(s, P.THEME_MUSIC);

export type ConnectionPolicy = "local" | "remote" | "relay";
/** Servers → Plex / Jellyfin connection (Emby follows Jellyfin's). */
export const connectionPolicy = (s: Settings, kind: ServerKind): ConnectionPolicy =>
  getStr(s, kind === "plex" ? P.PLEX_CONNECTION : P.JELLYFIN_CONNECTION) as ConnectionPolicy;
/** Whether [url] of a [kind] server may be used under its connection policy ("local" = LAN addresses only). */
export const connectionAllows = (s: Settings, kind: ServerKind, url: string): boolean =>
  connectionPolicy(s, kind) !== "local" || isLanUrl(url);

// ── cards (Display → Card artwork, Watched badges, Spoilers): set by applyLook, read by the cards ──

export interface CardLook { landscape: boolean; watchedBadges: boolean; blurUnwatched: boolean; hideSummaries: boolean }
export function cardLookOf(s: Settings): CardLook {
  return {
    landscape: getStr(s, P.CARD_ART) === "landscape",
    watchedBadges: getBool(s, P.WATCHED_BADGES),
    blurUnwatched: getBool(s, P.BLUR_UNWATCHED),
    hideSummaries: getBool(s, P.HIDE_SUMMARIES),
  };
}
let look: CardLook = { landscape: false, watchedBadges: true, blurUnwatched: false, hideSummaries: false };
export function setCardLook(l: CardLook): void { look = l; }
export function cardLook(): CardLook { return look; }

type Seen = { type: string; played?: boolean; positionMs?: number };
/** An episode not watched and not started — what the spoiler switches hide. */
const unseenEpisode = (i: Seen): boolean => i.type === "episode" && !i.played && !((i.positionMs ?? 0) > 0);
/** Display → Hide unwatched episode summaries (Format.summaryHidden). */
export const summaryHidden = (i: Seen, l: CardLook = look): boolean => l.hideSummaries && unseenEpisode(i);
/** Display → Blur unwatched episode images: a landscape card of an unseen episode (PosterCard spoiler). */
export const spoilerArt = (i: Seen, land: boolean, l: CardLook = look): boolean => l.blurUnwatched && land && unseenEpisode(i);

// ── what the player uses ──────────────────────────────────────────────────────────────────

/** Streaming caps for a server conversion (the lower of the quality and resolution caps). */
export function conversionCaps(s: Settings, onLan: boolean): { maxKbps: number | null; maxHeight: number | null } {
  const [kbps, qh] = QUALITY_CAP[getStr(s, onLan ? P.QUALITY_LOCAL : P.QUALITY_REMOTE)] ?? [null, null];
  const r = getStr(s, P.MAX_RESOLUTION);
  const rh = r === "auto" ? null : Number(r);
  const h = qh && rh ? Math.min(qh, rh) : qh ?? rh;
  return { maxKbps: kbps, maxHeight: h };
}

/** True for a LAN / private address (the "Home network quality" applies). */
export function isLanUrl(url: string): boolean {
  const host = url.replace(/^[a-z]+:\/\//i, "").split(/[/:]/)[0].toLowerCase();
  return /^(10\.|192\.168\.|127\.|169\.254\.|172\.(1[6-9]|2\d|3[01])\.)/.test(host) || host === "localhost" || /\.local$/.test(host) || host.indexOf(".") < 0;
}

/** A conversion URL with the caps appended (Jellyfin / Emby and Plex parameter names). */
export function withCaps(url: string, kind: "plex" | "jellyfin" | "emby", caps: { maxKbps: number | null; maxHeight: number | null }): string {
  const q: string[] = [];
  if (kind === "plex") {
    if (caps.maxKbps) q.push(`maxVideoBitrate=${caps.maxKbps}`, `videoQuality=100`);
    if (caps.maxHeight) q.push(`videoResolution=${Math.round(caps.maxHeight * 16 / 9)}x${caps.maxHeight}`);
  } else {
    if (caps.maxKbps) q.push(`MaxStreamingBitrate=${caps.maxKbps * 1000}`, `VideoBitrate=${caps.maxKbps * 1000}`);
    if (caps.maxHeight) q.push(`MaxHeight=${caps.maxHeight}`);
  }
  if (!q.length) return url;
  return url + (url.indexOf("?") >= 0 ? "&" : "?") + q.join("&");
}

/**
 * A track as the player sees it ([lang] = its language tag when the TV's pipeline gives one;
 * the flags when the server / pipeline knows them — else read from the label).
 */
export interface PickTrack {
  id: string; label: string; lang?: string; selected: boolean; tag?: string; isDefault?: boolean; channels?: number;
  /** The server's own name for the track, when [label] says something else. */
  name?: string;
  /** Subtitle flags the server knows (its stream list); else read from the label / tag. */
  isForced?: boolean; isHearingImpaired?: boolean; isImage?: boolean;
}

const isForced = (t: PickTrack) => (t.isForced !== undefined ? t.isForced : /forced/i.test(t.label) || /forced/i.test(t.tag ?? ""));
const isSdh = (t: PickTrack) => (t.isHearingImpaired !== undefined ? t.isHearingImpaired : /\b(sdh|cc)\b|hearing/i.test(`${t.label} ${t.tag ?? ""}`));
const isImage = (t: PickTrack) => (t.isImage !== undefined ? t.isImage : /\b(pgs|vobsub|dvb|sup)\b/i.test(t.tag ?? ""));
const trackLang = (t: PickTrack) => normalizeLang(t.lang) ?? normalizeLangName(t.label);
function channelsOf(t: PickTrack): number | undefined {
  if (t.channels) return t.channels;
  const l = `${t.label} ${t.tag ?? ""}`;
  return /7\.1/.test(l) ? 8 : /5\.1/.test(l) ? 6 : /stereo|2\.0/i.test(l) ? 2 : /mono/i.test(l) ? 1 : undefined;
}
function normalizeLangName(label: string): string | null {
  const first = label.toLowerCase().split(/[\s(·,-]/)[0];
  const l = LANGUAGES.filter((x) => x[1].toLowerCase() === first)[0];
  return l ? l[0] : normalizeLang(first);
}

/** The initial audio track (core TrackPicker.audio, trackPicker.ts). Null = none to choose from. */
export function pickAudio(tracks: PickTrack[], s: Settings, tvLanguage: string | null | undefined, picked?: LanguagePick | null): PickTrack | null {
  const c = tracks.map(audioCandidate);
  const r = pickAudioTrack(c, getBool(s, P.PLAY_DEFAULT_TRACK), getLangs(s, P.AUDIO_LANGUAGES), tvLanguage, picked);
  return r ? r.t : null;
}

export const audioCandidate = (t: PickTrack) => ({ t, title: t.label, name: t.name, language: trackLang(t), channels: channelsOf(t), isDefault: !!t.isDefault, isSelected: t.selected });

/**
 * The initial subtitle track (core TrackPicker.initialSubtitle, trackPicker.ts): the choice
 * [saved] for this title (off included), else the language [picked] for its show, else the
 * Subtitles mode. [audioLang] = the playing
 * audio's language (null = unknown). Null = subtitles off.
 */
export function pickSubtitle(tracks: PickTrack[], audioLang: string | null, s: Settings, tvLanguage: string | null | undefined, saved?: SavedChoice | null, picked?: LanguagePick | null): PickTrack | null {
  const r = initialSubtitleTrack(tracks.map(subtitleCandidate), audioLang, getStr(s, P.SUB_MODE) as SubtitleMode, getLangs(s, P.SUB_LANGUAGES), tvLanguage, saved, picked);
  return r ? r.t : null;
}

/** [saved] on [tracks] alone (no Settings fallback): `{ off }`, `{ track }`, or null (not found / nothing saved). */
export function restoreSubtitleOn(tracks: PickTrack[], saved: SavedChoice | null | undefined): { off: true } | { track: PickTrack } | null {
  const r = restoreSubtitle(saved, tracks.map(subtitleCandidate));
  return r ? ("off" in r ? r : { track: r.track.t }) : null;
}

/** The same for the language picked for the show. */
export function subtitleByPickOn(tracks: PickTrack[], picked: LanguagePick | null | undefined): { off: true } | { track: PickTrack } | null {
  const r = subtitleByPick(picked, tracks.map(subtitleCandidate));
  return r ? ("off" in r ? r : { track: r.track.t }) : null;
}

/** What the show remembers when the user picks [t] (null = subtitles off). */
export const subtitlePickOf = (t: PickTrack | null): LanguagePick => subtitlePick(t && subtitleCandidate(t));

/** What to remember when the user picks [t] (null = subtitles off) — SubtitleChoice.of. */
export function choiceOf(t: PickTrack | null, at: number): SubtitleChoice {
  if (!t) return { off: true, at };
  const c = subtitleCandidate(t);
  return { id: t.id, language: c.language, title: t.label, forced: c.isForced, hearingImpaired: c.isHearingImpaired, at };
}

const subtitleCandidate = (t: PickTrack) => ({
  t, id: t.id, title: t.label, name: t.name, language: trackLang(t), isForced: isForced(t), isHearingImpaired: isSdh(t), isImage: isImage(t), isDefault: !!t.isDefault, isSelected: t.selected,
});

/**
 * Subtitle text at "Normal" on the 1080 px canvas: Android draws cues at Media3's default
 * 0.0533 of the video height × 0.85 (VideoHost BASE_TEXT_FRACTION) = 48.9 px.
 */
export const CUE_BASE_PX = 49;

/** A dark ring of [o] em around the glyphs (Android strokes the text under its fill), alpha [a]. */
function cueRing(o: number, a: number): string {
  const c = `rgba(0,0,0,${a})`;
  return [[-o, -o], [o, -o], [-o, o], [o, o], [0, o], [0, -o], [o, 0], [-o, 0]].map(([x, y]) => `${x}em ${y}em 0 ${c}`).join(",");
}

/**
 * The subtitle look as `::cue` CSS, the same as Android's LumenCueView (VideoHost.kt): Manrope
 * SemiBold (ExtraBold when bold), size × the setting, a soft drop shadow (blur .22 em, .07 em down)
 * under a thin dark stroke (Outline .10 em, Drop shadow .06 em), Raised / Depressed as a small
 * offset shadow. The player turns it into its cue layer's CSS (`.cue-line`); the background is
 * drawn per line there (styles/player-extras.css).
 */
export function cueCss(s: Settings, selector: string): string {
  const size: Record<string, number> = { tiny: 0.7, small: 0.85, normal: 1, large: 1.2, huge: 1.45 };
  const color: Record<string, string> = { white: "#ffffff", yellow: "#ffe14d", cyan: "#7fe8ff", green: "#8cf29b", grey: "#bdbdbd" };
  const bg = Number(getStr(s, P.SUB_BACKGROUND)) / 100;
  // Android: shadow radius .22 ts → CSS blur ≈ 1.15 × radius (Skia's radius → sigma; CSS blur = 2 σ)
  // cast twice, as on Android: by the text (alpha 235) and by the stroke under it (alpha 200)
  const soft = "0 .07em .25em rgba(0,0,0,.92),0 .07em .25em rgba(0,0,0,.78)";
  const edge: Record<string, string> = {
    none: "none",
    outline: `${cueRing(0.05, 0.9)},${soft}`,
    shadow: `${cueRing(0.03, 0.59)},${soft}`,
    raised: "-.04em -.04em .05em rgba(0,0,0,.9)",
    depressed: ".04em .04em .05em rgba(0,0,0,.9)",
  };
  return `${selector}::cue{font-family:Manrope,sans-serif;font-size:${(CUE_BASE_PX * (size[getStr(s, P.SUB_SIZE)] ?? 1)).toFixed(1)}px;` +
    `color:${color[getStr(s, P.SUB_COLOR)] ?? "#fff"};background-color:rgba(0,0,0,${bg});` +
    `text-shadow:${edge[getStr(s, P.SUB_EDGE)] ?? "none"};font-weight:${getBool(s, P.SUB_BOLD) ? 800 : 600}}`;
}

/** [cueCss] for the player's own cue layer; each cue's block gets the text size too (its gap is in em). */
export function cueLayerCss(s: Settings): string {
  const css = cueCss(s, ".player .sub-cues").replace("::cue", " .cue-line");
  return `${css}.player .sub-cues .cue{${(/font-size:[^;]+/.exec(css) ?? [""])[0]}}`;
}

/** Time of day per Settings → Display → Clock format and Time zone ([zone]: another one than the picked). */
export function formatTime(d: Date, fmt: string, zone?: string): string {
  // "Follow system": the system's 12 / 24-hour preference, but the hours from timeZone.ts.
  // toLocaleTimeString formats in Intl's time zone, which some TVs report as "Etc/Unknown"
  // (LG webOS 6) and then render in UTC — an hour off — while Date's own are right.
  if (fmt !== "12" && fmt !== "24") return formatTime(d, systemUses12h() ? "12" : "24", zone);
  const w = wallDate(d.getTime(), zone), hour = w.getUTCHours(), min = pad(w.getUTCMinutes());
  return fmt === "24" ? `${pad(hour)}:${min}` : `${hour % 12 || 12}:${min} ${hour < 12 ? "AM" : "PM"}`;
}

let sys12: boolean | null = null;
/** Whether the system locale prefers a 12-hour clock (independent of the time zone). */
export function systemUses12h(): boolean {
  if (sys12 === null) {
    try {
      const o = new Intl.DateTimeFormat([], { hour: "numeric" }).resolvedOptions() as Intl.ResolvedDateTimeFormatOptions & { hourCycle?: string };
      sys12 = typeof o.hour12 === "boolean" ? o.hour12 : o.hourCycle === "h12" || o.hourCycle === "h11";
    } catch { sys12 = false; }
  }
  return sys12;
}
const pad = (n: number) => (n < 10 ? "0" : "") + n;

/** The header clock's format (Settings → Display; set by the look, read every tick). */
let clockFormat = "system";
export function setClockFormat(f: string): void { clockFormat = f; }
export function clockNow(): string { return formatTime(new Date(), clockFormat); }
/** The time of day of [ms], as the header clock shows it (the TV guide). */
export function clockAt(ms: number): string { return formatTime(new Date(ms), clockFormat); }
