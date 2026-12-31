/**
 * `?demo` player extras — the fictional "Paper Lanterns" fixtures of the Android demo capture
 * server (mock/video/demo-server/fake_jellyfin.py): its chapters, its subtitle lines and the
 * subtitle search results its server answers with. Previews are drawn from the demo art. No network.
 */
import type { Chapter } from "./chapters";
import { normalizeChapters } from "./chapters";
import { demoArt } from "./demoArt";
import type { MediaItem } from "./model";
import { LANGUAGES, normalizeLang } from "./prefs";
import type { OnlineSubtitle } from "./serverSubtitles";
import type { Marker } from "./skip";
import { Thumbnails } from "./trickplay";

const slugOf = (item: MediaItem) => (item.backdrop ?? "").replace(/^demo:backdrop\//, "");

const PAPER_LANTERNS: Array<[string, number]> = [
  ["The Pier", 0], ["Paper and Flame", 14], ["The Night Ferry", 31], ["Fifty Lanterns", 52], ["Low Tide", 74], ["Same Night, Same Pier", 95],
];

export function demoChapters(item: MediaItem): Chapter[] {
  if (slugOf(item) !== "paper-lanterns") return [];
  return normalizeChapters(PAPER_LANTERNS.map(([title, min]) => ({ title, startMs: min * 60_000, endMs: -1 })), item.durationMs);
}

/**
 * Skip markers of the fictional episodes (movies have none): a recap from the second episode on,
 * the intro, and end credits that run to the end (as Plex's final credits marker).
 */
export function demoMarkers(item: MediaItem): Marker[] {
  const d = item.durationMs ?? 0;
  if (item.type !== "episode" || d < 10 * 60_000) return [];
  const out: Marker[] = [];
  if ((item.episode ?? 1) > 1) out.push({ kind: "recap", startMs: 2_000, endMs: 28_000 });
  out.push({ kind: "intro", startMs: 40_000, endMs: 110_000 });
  out.push({ kind: "credits", startMs: d - 100_000, endMs: d, final: true });
  return out;
}

/** Frames every 4 minutes: demo stills of the title (each one its own scene). */
export function demoThumbnails(item: MediaItem): Thumbnails | null {
  const slug = slugOf(item);
  if (!slug || item.type === "show") return null;
  return Thumbnails.demo((key) => demoArt("still", `${slug}-t${key}-x`, 320, 180), 240_000);
}

const LINES = [
  "Every summer, the same pier.", "You're late. The ferry's already lit.", "I made you one with a blue paper sky.",
  "Do they ever come back down?", "Only the ones that carry a wish too heavy.", "Then I'll write a small one.",
  "The harbour looks different from the water.", "Smaller. Kinder, maybe.", "Hold it steady until the flame catches.",
  "There. Let it go.", "Fifty lanterns, and you still count them all.", "Someone has to remember where they went.",
  "Next year, same night?", "Same night. Same pier.",
];

/** The demo's subtitle file (SRT): a line every 5.2 s for the whole runtime. */
export function demoSrt(durationMs: number): string {
  const out: string[] = [];
  const ts = (ms: number) => {
    const p = (n: number, w = 2) => { let s = String(n); while (s.length < w) s = "0" + s; return s; };
    return `${p(Math.floor(ms / 3_600_000))}:${p(Math.floor(ms / 60_000) % 60)}:${p(Math.floor(ms / 1000) % 60)},${p(ms % 1000, 3)}`;
  };
  for (let n = 1, t = 4_000; t < durationMs; n++, t += 5_200) out.push(`${n}\n${ts(t)} --> ${ts(t + 3_400)}\n${LINES[(n - 1) % LINES.length]}\n`);
  return out.join("\n");
}

/** The demo server's English results. */
const RESULTS: Array<[string, string, number, boolean, boolean]> = [
  ["en", "Paper.Lanterns.2022.1080p.WEB.EN", 18234, true, false],
  ["en", "Paper.Lanterns.2022.SDH.EN", 6120, false, true],
  ["en", "Paper.Lanterns.2022.2160p.WEB.EN", 4410, false, false],
  ["en", "Paper.Lanterns.2022.720p.EN", 2988, false, false],
  ["en", "Paper.Lanterns.2022.HDR.EN", 1874, false, false],
];

/** What it finds in [language] (ISO 639-2): two releases, nothing in Thai (to try the empty sheet). */
function demoResultsIn(language: string): typeof RESULTS {
  const l = LANGUAGES.filter((x) => x[0] === language)[0];
  if (!l || language === "tha") return [];
  if (language === "eng") return RESULTS;
  return [[l[2], `Paper.Lanterns.2022.1080p.WEB.${l[1]}`, 4410, true, false], [l[2], `Paper.Lanterns.2022.SDH.${l[1]}`, 1874, false, true]];
}

/** The demo server's subtitle search results in [languages] (its OpenSubtitles plugin; release names follow the title). */
export function demoSearch(item: MediaItem, languages: string[]): OnlineSubtitle[] {
  const name = (item.type === "episode" ? item.seriesTitle ?? item.title : item.title).replace(/[^A-Za-z0-9]+/g, ".").replace(/^\.|\.$/g, "");
  const year = item.year ?? 2022;
  const found = languages.reduce((all, l) => all.concat(demoResultsIn(l)), [] as typeof RESULTS);
  return found.map(([code, rel, dl, match, sdh], i) => ({
    id: `open-subtitles-${code}-${i}`, languageCode: code, language: normalizeLang(code),
    release: rel.replace("Paper.Lanterns.2022", `${name}.${year}`), downloads: dl, hearingImpaired: sdh,
    machineTranslated: false, foreignPartsOnly: false, fps: 24, provider: "Open Subtitles", hashMatch: match,
  }));
}
