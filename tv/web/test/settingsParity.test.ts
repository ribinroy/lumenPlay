/**
 * Settings parity with Android: `spec/settings.json` is exported from Android's catalogue
 * (core SettingsSpecExportTest — Android is the reference) and every shared setting must have
 * the same id, type, default, values, label, summary, section, group and relative order here.
 * A setting the web app genuinely can't offer goes in WEB_OMITTED, with the reason.
 */
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { BUILT_IN, DEFAULT_ROWS, genreKey, libraryKey, OPTIONAL, REQUEST_ROWS } from "../src/homeRows";
import { CATALOG, get, P, type Item, type Pref } from "../src/prefs";
import { SECTIONS } from "../src/screens/settings";
import { ABOUT_LICENCES_TITLE, ABOUT_ROWS } from "../src/screens/settingsAbout";
import type { Settings } from "../src/store";

interface SpecValue { id: string | number; label: string }
interface SpecSetting {
  id: string; type: "bool" | "int" | "choice" | "languages" | "zone"; default: unknown; label: string; summary: string | null;
  section: string; group: string | null; order: number; values?: SpecValue[];
}
interface Spec {
  sections: Array<{ id: string; title: string; subtitle: string }>;
  settings: SpecSetting[];
  homeRows: { builtIn: string[]; optional: string[]; requests: string[]; default: Array<{ key: string; enabled: boolean }>; libraryPrefix: string; genrePrefix: string };
}

const spec: Spec = JSON.parse(readFileSync(join(process.cwd(), "..", "..", "spec", "settings.json"), "utf8"));

/** Android settings the web app can't have — keep this list minimal; every entry needs a reason. */
export const WEB_OMITTED: Record<string, string> = {
  "playback.hdr": "The TV's own media pipeline decides HDR output / tone mapping; a web app can't choose.",
  "playback.frame_rate_match": "A web app can't switch the TV's display refresh rate.",
  "playback.resolution_match": "A web app can't switch the TV's output resolution.",
  "playback.buffer": "The TV's media pipeline (<video> / AVPlay / webOS) owns the buffer; no size to set.",
  "audio.passthrough": "The TV's audio output settings decide bitstreaming; the browser always hands audio to the TV.",
  "audio.pt_ac3": "Passthrough per codec: see audio.passthrough.",
  "audio.pt_eac3": "Passthrough per codec: see audio.passthrough.",
  "audio.pt_dts": "Passthrough per codec: see audio.passthrough.",
  "audio.pt_dtshd": "Passthrough per codec: see audio.passthrough.",
  "audio.pt_truehd": "Passthrough per codec: see audio.passthrough.",
  "audio.channels": "Downmixing is done by the TV's audio output settings, not by the web app.",
  "audio.night_mode": "Needs the video's audio in a WebAudio graph; webOS / Tizen play video outside the browser's audio graph.",
  "audio.boost": "Needs the video's audio in a WebAudio graph; webOS / Tizen play video outside the browser's audio graph.",
};

/** Web-only settings (no Android counterpart), with the reason. */
const WEB_ONLY: Record<string, string> = {
  "display.blur": "Browser build: real backdrop blur on desktop / phone browsers (Android draws its own glass).",
};

/** Section subtitles that describe what the web section holds (fewer rows than Android's). */
const SECTION_SUBTITLE_DIFFS: Record<string, string> = {
  audio: "No passthrough / loudness on web (WEB_OMITTED).",
  advanced: "No image / Home caches to clear on web.",
};

const webPrefs: Pref[] = Object.keys(P).map((k) => (P as Record<string, Pref>)[k]);
const webPref = (id: string) => webPrefs.filter((p) => p.key === id)[0];
const shared = spec.settings.filter((s) => !(s.id in WEB_OMITTED));
const base: Settings = { syncProgress: true };

/** The setting rows of [section] with the header title above each. */
function webItems(section: string): Array<{ item: Extract<Item, { type: "setting" }>; group: string | null }> {
  let group: string | null = null;
  const out: Array<{ item: Extract<Item, { type: "setting" }>; group: string | null }> = [];
  for (const it of CATALOG[section] ?? []) {
    if (it.type === "header") group = it.title;
    else if (it.type === "setting") out.push({ item: it, group });
  }
  return out;
}

describe("settings parity with Android (spec/settings.json)", () => {
  it("the spec has the settings (sanity)", () => {
    expect(spec.settings.length).toBeGreaterThan(50);
    expect(shared.length).toBeGreaterThan(40);
  });

  it("WEB_OMITTED only lists Android settings the web app really doesn't have, each with a reason", () => {
    for (const id of Object.keys(WEB_OMITTED)) {
      expect(spec.settings.some((s) => s.id === id), `${id} is not an Android setting`).toBe(true);
      expect(webPref(id), `${id} exists on web — drop it from WEB_OMITTED`).toBeUndefined();
      expect(WEB_OMITTED[id].length).toBeGreaterThan(10);
    }
  });

  it("every web setting is an Android one (or an explained web-only one)", () => {
    for (const p of webPrefs) {
      if (p.key in WEB_ONLY) continue;
      expect(spec.settings.some((s) => s.id === p.key), `${p.key} is web-only: add it to Android or WEB_ONLY`).toBe(true);
    }
  });

  for (const s of shared) {
    it(`${s.id}: same type, default and values`, () => {
      const p = webPref(s.id);
      expect(p, `${s.id} ("${s.label}") is missing on web — add it to prefs.ts or WEB_OMITTED`).toBeDefined();
      const kind = { bool: "bool", int: "int", choice: "choice", languages: "langs", zone: "zone" }[s.type];
      expect(p.kind).toBe(kind);
      expect(get(base, p)).toEqual(s.default);
      if (p.kind === "choice" || p.kind === "zone") expect(p.values.map((v) => ({ id: v.id, label: v.label }))).toEqual(s.values);
      if (p.kind === "int") {
        expect(p.def).toBe(s.default);
        expect(p.choices.map((c) => ({ id: c, label: p.format(c) }))).toEqual(s.values);
      }
    });

    it(`${s.id}: same label, summary, section and group`, () => {
      const row = webItems(s.section).filter((x) => x.item.pref.key === s.id)[0];
      expect(row, `${s.id} is not in CATALOG.${s.section}`).toBeDefined();
      expect(row.item.title).toBe(s.label);
      expect(row.item.summary ?? null).toBe(s.summary);
      expect(row.group).toBe(s.group);
    });
  }

  it("shared settings come in Android's order in every section", () => {
    for (const sec of spec.sections) {
      const android = shared.filter((s) => s.section === sec.id).sort((a, b) => a.order - b.order).map((s) => s.id);
      const web = webItems(sec.id).map((x) => x.item.pref.key).filter((k) => android.indexOf(k) >= 0);
      expect(web, `order in ${sec.id}`).toEqual(android);
    }
  });

  it("no setting appears in two places", () => {
    const keys = Object.keys(CATALOG).reduce((a, k) => a.concat(webItems(k).map((x) => x.item.pref.key)), [] as string[]);
    expect(keys.filter((k, i) => keys.indexOf(k) !== i)).toEqual([]);
  });

  it("sections: same ids, order and titles", () => {
    expect(SECTIONS.map((s) => [s[0], s[1]])).toEqual(spec.sections.map((s) => [s.id, s.title]));
    for (const s of spec.sections) {
      if (s.id in SECTION_SUBTITLE_DIFFS) continue;
      expect(SECTIONS.filter((x) => x[0] === s.id)[0][2], `${s.id} subtitle`).toBe(s.subtitle);
    }
  });

  // the Docker image builds tv/web alone (no app/): this parity check runs in CI's web job
  const SECTIONS_KT = join(process.cwd(), "..", "..", "settings", "src", "main", "java", "com", "ribin", "lumenplay", "ui", "settings", "SettingsSections.kt");
  it.skipIf(!existsSync(SECTIONS_KT))("About: the same info rows in the same order, Open-source licences included", () => {
    // Android's aboutRows() (SettingsSections.kt): Triple("<id>", "<title>", …), shared by TV + phone
    const src = readFileSync(SECTIONS_KT, "utf8");
    const fn = src.slice(src.indexOf("fun aboutRows()"), src.indexOf(")\n)", src.indexOf("fun aboutRows()")));
    const android = Array.from(fn.matchAll(/Triple\("([a-z]+)", "([^"]*)"/g)).map((m) => [m[1], m[2]]);
    expect(android.map((r) => r[0])).toEqual([...ABOUT_ROWS]);
    expect(android.filter((r) => r[0] === "licences")[0][1]).toBe(ABOUT_LICENCES_TITLE);
  });

  it("Home rows: same keys, defaults and order", () => {
    expect(BUILT_IN).toEqual(spec.homeRows.builtIn);
    expect(OPTIONAL).toEqual(spec.homeRows.optional);
    expect(REQUEST_ROWS).toEqual(spec.homeRows.requests);
    expect(DEFAULT_ROWS).toEqual(spec.homeRows.default);
    expect(libraryKey({ kind: "plex", serverId: "s", id: "1" })).toBe(`${spec.homeRows.libraryPrefix}plex:s:1`);
    expect(genreKey("Drama")).toBe(`${spec.homeRows.genrePrefix}Drama`);
  });
});
