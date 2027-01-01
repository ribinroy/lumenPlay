/**
 * The "a new version is out" card (ui/updateCard.ts): when to ask, when to show it, and where the answer
 * comes from. The rule is Android's (core update/UpdateNotice.kt): both replay spec/cases/update-notice.json.
 */
import { json, textStatus } from "./http";
import { checkForUpdate, isNewer, RELEASES_URL, type TvRelease } from "./update";

export const CHECK_EVERY_MS = 60 * 60 * 1000;
export const LATER_MS = 3 * 24 * 60 * 60 * 1000;
/** The pages it may stand on: never a player, Live TV, Now playing, a title's page, Search, Settings or signing in. */
export const PLACES = ["home", "movies", "shows", "favorites", "music"];

const within = (since: number, ms: number): boolean => since >= 0 && since < ms;

/** [on]: Settings → Display → Tell me about updates. A clock set back counts as due. */
export function checkDue(on: boolean, kids: boolean, lastCheckMs: number, nowMs: number): boolean {
  return on && !kids && !within(nowMs - lastCheckMs, CHECK_EVERY_MS);
}

export interface Later { version: string | null; at: number }

export function noticeShows(on: boolean, kids: boolean, place: string | null, version: string | null, later: Later, nowMs: number): boolean {
  return on && !kids && version !== null && place !== null && PLACES.indexOf(place) >= 0 && !(version === later.version && within(nowMs - later.at, LATER_MS));
}

/** No key for this long before the card takes the focus: it never pulls it away from under a thumb. */
export const KEYS_REST_MS = 1000;
/** An OK this soon after that was meant for the page. */
export const EARLY_OK_MS = 700;

/** [version]: what the card offers now, null = no card; [taken]: the version it had the focus for already. [clear]: nothing else is over the page. */
export function takesFocus(version: string | null, taken: string | null, clear: boolean, sinceKeyMs: number): boolean {
  return version !== null && version !== taken && clear && sinceKeyMs >= KEYS_REST_MS;
}

/** An OK on the card that took the focus by itself [sinceFocusMs] ago; [repeat]: the key is held. */
export function okCounts(sinceFocusMs: number, repeat: boolean): boolean { return !repeat && sinceFocusMs >= EARLY_OK_MS; }

/** What can be done about [version]: get it for this TV, load the page again, or only know of it (a self-hosted copy). */
export interface Found { version: string; how: "tv" | "reload" | "server" }

/** LG / Samsung: the release page has a newer package for this TV. Null = no answer; "none" = nothing newer. */
export async function newerForTv(current: string, ext: string): Promise<TvRelease | "none" | null> {
  const r = await checkForUpdate(current, ext);
  return r.kind === "available" ? r.release : r.kind === "upToDate" ? "none" : null;
}

/** The browser: what this site serves now (version.txt beside the page) may be newer than the open page. */
export async function newerPage(current: string, read: (url: string) => Promise<{ status: number; text: string }> = (u) => textStatus(u, { timeoutMs: 10_000 })): Promise<Found | null> {
  try {
    const r = await read(`./version.txt?t=${Date.now()}`);
    const v = r.text.trim();
    return r.status === 200 && /^\d+(\.\d+){1,3}$/.test(v) && isNewer(v, current) ? { version: v, how: "reload" } : null;
  } catch { return null; }
}

/** A self-hosted copy: a newer release exists; whoever runs the server can update it. */
export async function newerForServer(current: string, read: (url: string) => Promise<unknown> = (u) => json(u, { headers: { Accept: "application/vnd.github+json" }, timeoutMs: 10_000 })): Promise<Found | null> {
  try {
    const o = (await read(RELEASES_URL) ?? {}) as { tag_name?: unknown; draft?: unknown; prerelease?: unknown };
    const v = String(o.tag_name ?? "").replace(/^v/i, "");
    return !o.draft && !o.prerelease && isNewer(v, current) ? { version: v, how: "server" } : null;
  } catch { return null; }
}
