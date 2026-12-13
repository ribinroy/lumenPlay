/**
 * Settings → About → Open-source licences, as on Android (ui/settings/Licences.kt): what the
 * built app contains from other projects, its licence and copyright holder, then the full licence
 * texts. Runtime code shipped is hls.js (browser build only: the TV packages play through the
 * TV's own pipeline) and the small helpers Vite / esbuild put into the bundle; Manrope is the
 * typeface (its OFL.txt also ships next to the fonts, public/fonts/OFL.txt). TypeScript is listed
 * as the language the app is written in (no TypeScript code ships).
 *
 * test/licences.test.ts: every package.json dependency must be here, and the texts must match
 * Android's assets.
 */
export type LicenceId = "apache-2.0" | "ofl-1.1" | "mit";

export const LICENCE_TITLES: Record<LicenceId, string> = {
  "apache-2.0": "Apache License 2.0",
  "ofl-1.1": "SIL Open Font License 1.1",
  mit: "MIT License",
};

export interface Component {
  name: string;
  /** The npm package, for the dependency check (none for the font). */
  pkg?: string;
  what: string;
  licence: LicenceId;
  holder: string;
  /** In the browser build only (hls.js). */
  browserOnly?: boolean;
}

export const COMPONENTS: Component[] = [
  { name: "Manrope", what: "The typeface", licence: "ofl-1.1", holder: "The Manrope Project Authors" },
  { name: "hls.js", pkg: "hls.js", what: "HLS playback in the browser", licence: "apache-2.0", holder: "Dailymotion", browserOnly: true },
  { name: "Vite", pkg: "vite", what: "Build tool (its small runtime helpers ship)", licence: "mit", holder: "VoidZero Inc. and Vite contributors" },
  { name: "esbuild", what: "Build tool (its small syntax helpers ship)", licence: "mit", holder: "Evan Wallace" },
  { name: "TypeScript", pkg: "typescript", what: "The language LumenPlay is written in (build tool)", licence: "apache-2.0", holder: "Microsoft Corporation" },
];

/** The components of this build: hls.js only where it ships. */
export function shippedComponents(browser: boolean): Component[] {
  return COMPONENTS.filter((c) => browser || !c.browserOnly);
}

/** One line per component for the list: "<licence> · <holder> — <what>" (Android's summary). */
export function summary(c: Component): string {
  return `${LICENCE_TITLES[c.licence]} · ${c.holder} — ${c.what}`;
}

/** The licence texts the given components need, in Android's order (Apache, OFL), then MIT. */
export function textsFor(components: Component[]): LicenceId[] {
  return (["apache-2.0", "ofl-1.1", "mit"] as LicenceId[]).filter((id) => components.some((c) => c.licence === id));
}

/** A licence file as paragraphs, hard line breaks folded (Android's Licences.paragraphs). */
export function paragraphs(text: string): string[] {
  return text.replace(/\r\n/g, "\n").split(/\n\s*\n/)
    .map((p) => p.split("\n").map((l) => l.trim()).join(" ").trim())
    .filter((p) => p.length > 0);
}

/** The full texts, loaded on demand (a chunk of its own in the browser build). */
export async function licenceText(id: LicenceId): Promise<string> {
  const t = await import("./licenceTexts");
  return t.LICENCE_TEXTS[id];
}
