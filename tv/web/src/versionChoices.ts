/**
 * The copy the user last picked in Details for a title that is on several servers (Android
 * VersionChoices): title identity (VersionRanking.titleKey) → "KIND:serverId". Kept on this TV
 * (localStorage); the demo neither reads nor writes it. Unreadable storage = nothing remembered.
 */
const KEY = "lp.versionChoices";
/** Enough for any library; the oldest entries go first. */
const MAX = 500;

function load(): Record<string, string> {
  try {
    const raw = window.localStorage.getItem(KEY);
    const o = raw ? JSON.parse(raw) : null;
    return o && typeof o === "object" ? (o as Record<string, string>) : {};
  } catch { return {}; }
}

export function rememberedVersion(titleKey: string | null, demo: boolean): string | null {
  if (!titleKey || demo) return null;
  const v = load()[titleKey];
  return typeof v === "string" ? v : null;
}

export function rememberVersion(titleKey: string | null, server: string, demo: boolean): void {
  if (!titleKey || demo) return;
  const all = load();
  delete all[titleKey];
  all[titleKey] = server; // newest last
  const keys = Object.keys(all);
  for (let i = 0; i < keys.length - MAX; i++) delete all[keys[i]];
  try { window.localStorage.setItem(KEY, JSON.stringify(all)); } catch { /* full / blocked: not remembered */ }
}
