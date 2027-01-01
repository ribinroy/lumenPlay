/**
 * Settings → About → "Check for updates" (Android update/Updater.kt). TV apps can't install
 * themselves, so this only reads the latest GitHub release of ribinroy/lumenPlay (public API, no
 * sign-in) and says whether it carries a newer package for this TV (.ipk on LG, .wgt on
 * Samsung). The version compare and the asset pick are pure (unit-tested).
 */
import { json } from "./http";

export const RELEASES_URL = "https://api.github.com/repos/ribinroy/lumenPlay/releases/latest";

/** "0.10.1" > "0.9.3"; a "-dev" suffix is ignored, non-numeric parts count as 0 (Updater.isNewer). */
export function isNewer(candidate: string, current: string): boolean {
  const parts = (v: string) => v.replace(/^v/i, "").split("-")[0].split(".").map((x) => { const n = parseInt(x, 10); return isNaN(n) ? 0 : n; });
  const a = parts(candidate), b = parts(current);
  for (let i = 0; i < Math.max(a.length, b.length); i++) {
    const x = a[i] ?? 0, y = b[i] ?? 0;
    if (x !== y) return x > y;
  }
  return false;
}

export interface Asset { name: string; url: string; size: number }
export interface TvRelease { version: string; asset: Asset; page: string }

/** The package file for [ext] ("ipk" / "wgt"): its version is in the name when it has one, else the tag's. */
export function pickRelease(json: unknown, ext: string): TvRelease | null {
  const o = (json ?? {}) as Record<string, unknown>;
  if (o.draft || o.prerelease) return null;
  const tag = String(o.tag_name ?? "").replace(/^v/i, "").trim();
  const assets = Array.isArray(o.assets) ? (o.assets as Array<Record<string, unknown>>) : [];
  for (const a of assets) {
    const name = String(a.name ?? "");
    const url = String(a.browser_download_url ?? "");
    if (name.toLowerCase().slice(-(ext.length + 1)) !== `.${ext}` || url.indexOf("https://") !== 0) continue;
    const m = /[_-](\d+(?:\.\d+)+)(?:[_-]|\.[a-z]+$)/i.exec(name);
    return { version: m ? m[1] : tag, asset: { name, url, size: Number(a.size ?? -1) }, page: String(o.html_url ?? "") };
  }
  return null;
}

/** The newer release the last check found: known after a restart without asking again (About, the update card). */
const KEY_FOUND = "lumenplay.updateFound";
export function keepFound(r: TvRelease | null): void {
  try { if (r) localStorage.setItem(KEY_FOUND, JSON.stringify(r)); else localStorage.removeItem(KEY_FOUND); } catch { /* private */ }
}
export function readFound(current: string): TvRelease | null {
  try {
    const r = JSON.parse(localStorage.getItem(KEY_FOUND) || "null") as TvRelease | null;
    return r && typeof r.version === "string" && r.asset && typeof r.asset.url === "string" && isNewer(r.version, current) ? r : null;
  } catch { return null; }
}

export type UpdateState =
  | { kind: "idle" }
  | { kind: "checking" }
  | { kind: "upToDate"; latest?: string }
  | { kind: "available"; release: TvRelease }
  | { kind: "failed"; message: string };

/** The row's one-liner (Updater.describe, with the TV's "install it yourself" twist). */
export function describe(s: UpdateState, ext: string): string {
  switch (s.kind) {
    case "idle": return "Tap to check for updates";
    case "checking": return "Checking…";
    case "upToDate": return "You're up to date";
    case "available": return `Version ${s.release.version} available — install the new .${ext} on this TV`;
    case "failed": return s.message;
  }
}

/** Fetch the latest release and compare with [current]. Never throws. */
export async function checkForUpdate(current: string, ext: string, fetchJson: (url: string) => Promise<unknown> = (u) => json(u, { headers: { Accept: "application/vnd.github+json" }, timeoutMs: 10_000 })): Promise<UpdateState> {
  try {
    const r = pickRelease(await fetchJson(RELEASES_URL), ext);
    if (r && isNewer(r.version, current)) return { kind: "available", release: r };
    return { kind: "upToDate", latest: r ? r.version : undefined };
  } catch {
    return { kind: "failed", message: "Couldn't check for updates" };
  }
}
