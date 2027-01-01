/**
 * The Kids profile of this install (core KidsManager.kt + KidsStore.kt): its setup, whether it is
 * who's watching, the PIN with its waits, and the [KidsGate] everything filters by. Kept in
 * localStorage (the demo: in memory) and read before the first screen, so Kids survives a
 * restart, a reload and an update. A setup that can't be read counts as Kids being on, with
 * the strictest filter: it never fails open.
 */
import { serversChanged } from "./libraryEvents";
import { decodeTries, KIDS_AGES, NO_TRIES, remainingMs, STRICTEST, tried, type KidsFilter } from "./kids";
import { KidsGate } from "./kidsGate";
import { activeProfile, OWNER } from "./profileScope";
import { hashPin, verifyPin } from "./kidsPin";

export interface KidsKV { getItem(k: string): string | null; setItem(k: string, v: string): void; removeItem(k: string): void }
/** [base]: the profile Kids was set up from, whose servers it shows (none stored: the owner). */
export interface KidsConfig { filter: KidsFilter; pin: string; base?: string; broken?: boolean }
export const KIDS_KEY = "lumenplay.kids.v1";
export const KIDS_TRIES_KEY = "lumenplay.kids.tries.v1";

export function memoryKids(): KidsKV {
  const m: Record<string, string> = {};
  return { getItem: (k) => (k in m ? m[k] : null), setItem: (k, v) => { m[k] = v; }, removeItem: (k) => { delete m[k]; } };
}
function defaultKV(): KidsKV {
  try { window.localStorage.getItem(KIDS_KEY); return window.localStorage; } catch { return memoryKids(); }
}

let kv: KidsKV | null = null;
let config: KidsConfig | null = null;
let active = false;
let gate: KidsGate | null = null;
let settingsOpen = false;
let filterChanged = false;
let now: () => number = () => Date.now();
const listeners: Array<() => void> = [];

function parse(text: string | null): { config: KidsConfig | null; active: boolean } {
  if (text === null) return { config: null, active: false };
  try {
    const o = JSON.parse(text) as { maxAge: number; showUnrated: boolean; pin: string; active: boolean; base?: unknown };
    if (KIDS_AGES.indexOf(o.maxAge) >= 0 && typeof o.showUnrated === "boolean" && typeof o.pin === "string" && typeof o.active === "boolean") {
      return { config: { filter: { maxAge: o.maxAge, showUnrated: o.showUnrated }, pin: o.pin, ...(typeof o.base === "string" ? { base: o.base } : {}) }, active: o.active };
    }
  } catch { /* unreadable: below */ }
  return { config: { filter: STRICTEST, pin: "", broken: true }, active: true };
}
const same = (a: KidsFilter, b: KidsFilter) => a.maxAge === b.maxAge && a.showUnrated === b.showUnrated;

function apply(c: KidsConfig | null, on: boolean): void {
  config = c;
  active = !!c && on;
  gate = !c || !active ? null : gate && same(gate.filter, c.filter) ? gate : new KidsGate(c.filter);
}
function store(): KidsKV {
  if (!kv) { kv = defaultKV(); const s = parse(kv.getItem(KIDS_KEY)); apply(s.config, s.active); }
  return kv;
}
function put(k: string, v: string): void { try { store().setItem(k, v); } catch { /* full / private mode: this session only */ } }

/** Tests / the demo: [next] instead of localStorage, read anew. */
export function useKids(next: KidsKV | null, clock: () => number = () => Date.now()): void {
  kv = next; now = clock; gate = null; settingsOpen = false; filterChanged = false;
  if (next) { const s = parse(next.getItem(KIDS_KEY)); apply(s.config, s.active); } else apply(null, false);
  serversChanged();
}

export function kidsConfig(): KidsConfig | null { store(); return config; }
/** The profile whose servers Kids shows. */
export function kidsBase(): string { const c = kidsConfig(); return (c && c.base) || OWNER; }
/** Kids is who's watching. */
export function kidsActive(): boolean { store(); return active; }
/** What to filter by; null = Kids is off. */
export function kidsGate(): KidsGate | null { store(); return gate; }
/** Settings, sign-ins and leaving need the PIN now. */
export function kidsLocked(): boolean { return kidsActive() && !settingsOpen; }
/** The PIN was given for Settings (until [lockKidsSettings]). */
export function kidsSettingsOpen(): boolean { return settingsOpen; }
/** Part of what tags saved rows: another filter never shows them. */
export function kidsTag(): string { const g = kidsGate(); return g ? `|kids:${g.filter.maxAge}:${g.filter.showUnrated ? 1 : 0}` : ""; }

/** [fn] when Kids is set up, removed, started, left or filtered otherwise. */
export function onKidsChange(fn: () => void): () => void {
  listeners.push(fn);
  return () => { const i = listeners.indexOf(fn); if (i >= 0) listeners.splice(i, 1); };
}

function save(c: KidsConfig, on: boolean): void {
  const was = gate;
  // written first: a restart never comes back unfiltered
  put(KIDS_KEY, JSON.stringify({ maxAge: c.filter.maxAge, showUnrated: c.filter.showUnrated, pin: c.pin, active: on, ...(c.base && c.base !== OWNER ? { base: c.base } : {}) }));
  apply(c, on);
  if (gate !== was) serversChanged(); // every cache of titles goes
  for (const l of listeners.slice()) l();
}

export async function setUpKids(filter: KidsFilter, pin: string, base: string = activeProfile()): Promise<void> {
  store();
  const record = await hashPin(pin);
  put(KIDS_TRIES_KEY, JSON.stringify(NO_TRIES));
  settingsOpen = true;
  save({ filter, pin: record, base }, active);
}
/** Kids shows [base]'s servers from now (the profile it was set up from is gone). */
export function setKidsBase(base: string): void { const c = kidsConfig(); if (c && !c.broken) save({ ...c, base }, active); }
export function setKidsFilter(filter: KidsFilter): void {
  const c = kidsConfig();
  if (!c || c.broken || same(c.filter, filter)) return;
  if (active) filterChanged = true;
  save({ ...c, filter }, active);
}
export async function changeKidsPin(pin: string): Promise<void> {
  const record = await hashPin(pin);
  const c = kidsConfig();
  if (c && !c.broken) save({ ...c, pin: record }, active);
}
/** Turned off, or removed by signing out of every server ("Forgot PIN?"). */
export function removeKids(): void {
  const was = kidsGate();
  try { store().removeItem(KIDS_KEY); store().removeItem(KIDS_TRIES_KEY); } catch { /* none */ }
  settingsOpen = false; filterChanged = false;
  apply(null, false);
  if (was) serversChanged();
  for (const l of listeners.slice()) l();
}
export function setKidsActive(on: boolean): void {
  const c = kidsConfig();
  if (!c || c.broken || active === on) return;
  settingsOpen = false; filterChanged = false;
  save(c, on);
}

// ── the PIN ─────────────────────────────────────────────────────────────────────────────

/** How long the PIN pad stays shut. */
export function kidsWaitMs(): number { return remainingMs(decodeTries(store().getItem(KIDS_TRIES_KEY)), now()); }

/** [waitMs]: until the next try is taken; "wait" = this one wasn't even looked at. */
export interface PinCheck { result: "ok" | "wrong" | "wait"; waitMs: number }
let checking = false;

export async function checkKidsPin(pin: string): Promise<PinCheck> {
  const before = decodeTries(store().getItem(KIDS_TRIES_KEY));
  const wait = remainingMs(before, now());
  if (wait > 0 || checking) return { result: "wait", waitMs: wait };
  checking = true;
  try {
    // counted before it is checked: closing the app mid-check doesn't give the try back
    const t = tried(before, now());
    put(KIDS_TRIES_KEY, JSON.stringify(t));
    if (!await verifyPin(pin, config ? config.pin : null)) return { result: "wrong", waitMs: remainingMs(t, now()) };
    put(KIDS_TRIES_KEY, JSON.stringify(NO_TRIES));
    return { result: "ok", waitMs: 0 };
  } finally { checking = false; }
}

export function openKidsSettings(): void { settingsOpen = true; }
/** Settings was left / the app went to the background: the PIN again next time. True = the filter changed meanwhile. */
export function lockKidsSettings(): boolean {
  settingsOpen = false;
  const c = filterChanged;
  filterChanged = false;
  return c;
}
