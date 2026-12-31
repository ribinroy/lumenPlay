/**
 * The Kids profile's pure rules, a port of :core kids/KidsRating.kt + KidsPin.kt (KidsTries,
 * KidsCopy), bound by spec/cases/kids.json: rating strings → minimum age, the filter, the waits
 * after wrong PINs and the words. No DOM, no storage.
 */
import type { MediaItem } from "./model";

type Ages = Record<string, number>;
const US: Ages = { G: 0, PG: 10, "PG-13": 13, PG13: 13, R: 17, "NC-17": 18, NC17: 18, X: 18, XXX: 18, AO: 18 };
const US_TV: Ages = { Y: 0, Y7: 7, G: 0, PG: 10, "14": 14, MA: 17 };
const UK: Ages = { U: 0, UC: 0, PG: 8, "12A": 12, R18: 18 };
const INDIA: Ages = { U: 0, UA: 12, "U/A": 12, A: 18, S: 18 };
/** No country given: every label above, the higher age where they differ (PG: US 10 / UK 8). */
const ANY: Ages = { ...UK, ...INDIA, ...US };

const at = (t: Ages, k: string): number | null => (Object.prototype.hasOwnProperty.call(t, k) ? t[k] : null);
const group = (re: RegExp, s: string): string | null => { const m = re.exec(s); return m ? m[1] : null; };
/** A bare age. 1 and 2 are no rating anywhere (more likely a season or a score): unknown. */
function num(s: string | null): number | null {
  const d = s === null ? null : group(/^(\d{1,2})\+?$/, s);
  const n = d === null ? -1 : Number(d);
  return n === 0 || (n >= 3 && n <= 21) ? n : null;
}
const tv = (s: string): number | null => { const k = group(/^TV-(Y7|Y|G|PG|14|MA)(?:-(?:FV|[DLSV]+))?$/, s); return k === null ? null : at(US_TV, k); };
const fsk = (s: string): number | null => num(group(/^FSK[- ]?(\d{1,2})$/, s));
const uaAge = (s: string): number | null => num(group(/^U\/?A[- ]?(\d{1,2})\+?$/, s));

/**
 * A server's rating string → the minimum age it stands for; null = unknown (treated as unrated).
 * Never guesses low: a label that means different things in different countries takes the
 * higher age, and anything not listed here is unknown.
 */
export function minAge(raw: string | null | undefined): number | null {
  if (raw == null) return null;
  const s = raw.trim().toUpperCase().replace(/\s+/g, " ").replace(/^RATED /, "");
  const known = /^(US|GB|UK|DE|IN)\s*[-:/ ]\s*(.+)$/.exec(s);
  if (known) {
    const l = known[2];
    if (known[1] === "US") return at(US, l) ?? tv(l) ?? num(l);
    if (known[1] === "DE") return fsk(l) ?? num(l);
    if (known[1] === "IN") return at(INDIA, l) ?? uaAge(l) ?? num(l);
    return at(UK, l) ?? num(l);
  }
  const other = group(/^[A-Z]{2}\s*[/:]\s*(.+)$/, s) ?? group(/^(?!TV|PG|NC)[A-Z]{2}-(\d{1,2}\+?)$/, s);
  if (other !== null) return num(other);
  return at(ANY, s) ?? tv(s) ?? fsk(s) ?? uaAge(s) ?? num(s);
}

/** What Kids shows: titles rated up to [maxAge]; without a (known) rating only with [showUnrated]. */
export interface KidsFilter { maxAge: number; showUnrated: boolean }
export const KIDS_AGES = [0, 6, 9, 12, 16];
export const DEFAULT_KIDS_AGE = 6;
/** A setup that can't be read: nothing that isn't for everyone. */
export const STRICTEST: KidsFilter = { maxAge: 0, showUnrated: false };

export function filterAllows(f: KidsFilter, rating: string | null | undefined): boolean {
  const a = minAge(rating);
  return a === null ? f.showUnrated : a <= f.maxAge;
}
/** An episode / season carries its show's rating when it has none of its own. */
export function inheritsRating(i: MediaItem): boolean {
  return (i.type === "episode" || i.type === "season") && !(i.rating ?? "").trim();
}
export const ageLabel = (age: number): string => (age === 0 ? "All ages (0)" : `Up to ${age}`);

// ── wrong PIN tries ─────────────────────────────────────────────────────────────────────

/** Five tries are free, then each further one waits longer. Stored; counted BEFORE the PIN is checked. */
export interface KidsTries { fails: number; at: number; waitMs: number }
export const NO_TRIES: KidsTries = { fails: 0, at: 0, waitMs: 0 };
const FREE = 5;
const WAITS = [30_000, 60_000, 5 * 60_000, 15 * 60_000, 60 * 60_000];

export const waitAfter = (fails: number): number => (fails < FREE ? 0 : WAITS[Math.min(fails - FREE, WAITS.length - 1)]);
export const tried = (t: KidsTries, now: number): KidsTries => ({ fails: t.fails + 1, at: now, waitMs: waitAfter(t.fails + 1) });
/** How long until the next try is taken (a clock set back waits the full time again). */
export function remainingMs(t: KidsTries, now: number): number {
  if (t.waitMs <= 0) return 0;
  return now < t.at ? t.waitMs : Math.max(0, t.waitMs - (now - t.at));
}
export function decodeTries(text: string | null): KidsTries {
  if (!text || !text.trim()) return NO_TRIES;
  try {
    const o = JSON.parse(text) as KidsTries;
    if ([o.fails, o.at, o.waitMs].every((n) => typeof n === "number" && isFinite(n))) return { fails: o.fails, at: o.at, waitMs: o.waitMs };
  } catch { /* unreadable: below */ }
  return { fails: FREE, at: 0, waitMs: 0 };
}
/** "30 s", "5 min", "1 h" (rounded up). */
export function waitText(ms: number): string {
  const s = Math.ceil(ms / 1000);
  return s <= 90 ? `${s} s` : s < 3600 ? `${Math.ceil(s / 60)} min` : `${Math.ceil(s / 3600)} h`;
}

/** The words both apps use (core KidsCopy). */
export const KIDS_COPY = {
  NAME: "Kids",
  SECTION: "A profile that only shows titles up to an age you choose.",
  HONEST: "This is a filter inside LumenPlay, not a lock on your server or on other apps.",
  TOGGLE: "Kids profile",
  TOGGLE_SUMMARY: "Adds Kids to “Who's watching?”. Leaving it needs the PIN.",
  AGE: "Highest age rating",
  AGE_SUMMARY: "Titles rated for older viewers are hidden.",
  UNRATED: "Show titles without a rating",
  UNRATED_SUMMARY: "Includes ratings LumenPlay doesn't recognise. Off: they stay hidden.",
  CHANGE_PIN: "Change PIN",
  SWITCH: "Switch to Kids",
  SWITCH_SUMMARY: "Hand over the remote: Settings and other profiles then need the PIN.",
  ENTER: "Enter the Kids PIN",
  CHOOSE: "Choose a PIN",
  CHOOSE_SUB: "4 digits. You need it to leave Kids.",
  AGAIN: "Enter it again",
  AGAIN_SUB: "The same 4 digits",
  MISMATCH: "The PINs don't match. Choose one again.",
  WRONG: "Wrong PIN. Try again.",
  FORGOT: "Forgot PIN?",
  FORGOT_TITLE: "Remove Kids?",
  FORGOT_TEXT: "Without the PIN, Kids can only be removed by signing out of all servers. You then sign in again.",
  FORGOT_ACTION: "Sign out and remove Kids",
  BLOCKED: "This title isn't available in Kids.",
  BROKEN: "The Kids setup can't be read on this device.",
  wait: (ms: number): string => `Too many tries. Wait ${waitText(ms)}.`,
};
