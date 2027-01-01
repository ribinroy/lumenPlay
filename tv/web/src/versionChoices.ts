/**
 * The file the user last picked for a title (Android VersionChoices): title identity
 * (VersionRanking.titleKey) → playableFiles.fileChoice (before: "KIND:serverId" alone, still
 * read); a show's under "series:…" → seriesChoice, so its other episodes follow. Kept on this TV
 * (localStorage), for each person their own; the demo keeps its own for the visit. Unreadable storage = nothing remembered.
 */
import { profileKey } from "./profileScope";

const KEY = "lp.versionChoices";
/** Enough for any library; the oldest entries go first. */
const MAX = 500;
const demoPicks: Record<string, string> = {};

function load(): Record<string, string> {
  try {
    const raw = window.localStorage.getItem(profileKey(KEY));
    const o = raw ? JSON.parse(raw) : null;
    return o && typeof o === "object" ? (o as Record<string, string>) : {};
  } catch { return {}; }
}

export function rememberedVersion(titleKey: string | null, demo: boolean): string | null {
  if (!titleKey) return null;
  const v = (demo ? demoPicks : load())[titleKey];
  return typeof v === "string" ? v : null;
}

export function rememberVersion(titleKey: string | null, choice: string, demo: boolean): void {
  if (!titleKey) return;
  if (demo) { demoPicks[titleKey] = choice; return; }
  const all = load();
  delete all[titleKey];
  all[titleKey] = choice; // newest last
  const keys = Object.keys(all);
  for (let i = 0; i < keys.length - MAX; i++) delete all[keys[i]];
  try { window.localStorage.setItem(profileKey(KEY), JSON.stringify(all)); } catch { /* full / blocked: not remembered */ }
}
