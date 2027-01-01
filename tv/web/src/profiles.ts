/**
 * "Who's watching?" profiles, pure (core profiles/Profiles.kt; bound by spec/cases/profiles.json):
 * the household of the signed-in servers as one list of people. Plex Home users and Jellyfin /
 * Emby users of the same name are one person. The web app also lists Emby users.
 */
import type { ServerKind } from "./model";
import { notLetters, OWNER } from "./profileScope";

export interface ProfileUser {
  kind: ServerKind; id: string; name: string;
  /** Plex: the plex.tv picture (https only: it is fetched without a sign-in). */
  avatarUrl?: string;
  /** Plex Home: switching asks for this user's PIN. */
  needsPin?: boolean;
}
/** One person: at most one user per kind of server. */
export interface Profile { id: string; name: string; plex?: ProfileUser; jellyfin?: ProfileUser; emby?: ProfileUser }
export type LikeKind = "jellyfin" | "emby";
export const LIKE: LikeKind[] = ["jellyfin", "emby"];

export const usersOf = (p: Profile): ProfileUser[] => [p.plex, p.jellyfin, p.emby].filter((u): u is ProfileUser => !!u);
export const needsPin = (p: Profile): boolean => p.id !== OWNER && !!p.plex && !!p.plex.needsPin;

const NOT_IN_NAMES = notLetters();
export const norm = (s: string): string => s.toLowerCase().replace(NOT_IN_NAMES, "");
const others = (list: ProfileUser[], own?: ProfileUser): ProfileUser[] => list.filter((u, i) => u.id !== (own && own.id) && list.findIndex((x) => x.id === u.id) === i);

/** The signed-in users ([owner]) and everyone else their servers know. */
export interface Household { owner: { plex?: ProfileUser; jellyfin?: ProfileUser; emby?: ProfileUser }; home: ProfileUser[]; usernames: Record<string, string>; jellyfin: ProfileUser[]; emby: ProfileUser[] }

/** The owner first, then Plex Home's people (with the Jellyfin / Emby user of their name), then the rest. */
export function buildProfiles(h: Household): Profile[] {
  const o = h.owner, first = o.plex || o.jellyfin || o.emby;
  if (!first) return [];
  const owner: Profile = { id: OWNER, name: first.name };
  if (o.plex) {
    const known = h.home.filter((u) => u.id === o.plex!.id)[0];
    owner.plex = { ...o.plex, avatarUrl: o.plex.avatarUrl || (known && known.avatarUrl) };
    delete owner.plex.needsPin; // their own sign-in never asks for its PIN here
    if (!owner.plex.avatarUrl) delete owner.plex.avatarUrl;
  }
  if (o.jellyfin) owner.jellyfin = o.jellyfin;
  if (o.emby) owner.emby = o.emby;
  const jf = others(h.jellyfin, o.jellyfin), em = others(h.emby, o.emby);
  const take = (from: ProfileUser[], names: string[]): ProfileUser | undefined => {
    const i = from.findIndex((u) => names.indexOf(norm(u.name)) >= 0);
    return i < 0 ? undefined : from.splice(i, 1)[0];
  };
  const out: Profile[] = [owner];
  const add = (id: string, u: ProfileUser, names: string[]): void => {
    const keys = names.map(norm).filter((n) => !!n);
    const p: Profile = { id, name: u.name, [u.kind]: u };
    for (const k of LIKE) if (!p[k] && u.kind !== "emby") { const same = take(k === "jellyfin" ? jf : em, keys); if (same) p[k] = same; }
    out.push(p);
  };
  for (const u of others(h.home, o.plex)) add(`p:${u.id}`, u, [u.name, h.usernames[u.id] || ""]);
  while (jf.length) { const u = jf.shift()!; add(`j:${u.id}`, u, [u.name]); }
  for (const u of em) out.push({ id: `e:${u.id}`, name: u.name, emby: u });
  return out;
}

// ── the servers' answers, and the list kept for an instant start ────────────────────────────

type Rec = Record<string, unknown>;
const rec = (v: unknown): Rec => (v && typeof v === "object" ? v as Rec : {});
const str = (v: unknown): string | undefined => (typeof v === "string" && v ? v : undefined);
const list = (v: unknown): Rec[] => (Array.isArray(v) ? v.map(rec) : []);
const https = (v: unknown): string | undefined => { const s = str(v); return s && s.indexOf("https://") === 0 ? s : undefined; };

/** plex.tv `/api/v2/home/users` → Home's users, and each one's user name (to find them on other servers). */
export function parseHomeUsers(json: unknown): { users: ProfileUser[]; usernames: Record<string, string> } {
  const users: ProfileUser[] = [], usernames: Record<string, string> = {};
  for (const u of list(Array.isArray(json) ? json : rec(json).users || rec(json).Users)) {
    const id = str(u.uuid), name = str(u.title) || str(u.friendlyName) || str(u.username);
    if (!id || !name) continue;
    const username = str(u.username), avatarUrl = https(u.thumb);
    if (username) usernames[id] = username;
    users.push({ kind: "plex", id, name, ...(avatarUrl ? { avatarUrl } : {}), ...(u.protected === true ? { needsPin: true } : {}) });
  }
  return { users, usernames };
}

/** Jellyfin / Emby `/Users/Public` → the users a server shows on its sign-in page. */
export function parsePublicUsers(kind: LikeKind, json: unknown): ProfileUser[] {
  return list(json).map((u): ProfileUser => ({ kind, id: str(u.Id) || "", name: str(u.Name) || "" })).filter((u) => !!u.id && !!u.name);
}

const readUser = (kind: ServerKind, v: unknown): ProfileUser | undefined => {
  const u = rec(v), id = str(u.id), name = str(u.name), avatarUrl = https(u.avatarUrl);
  return id && name ? { kind, id, name, ...(avatarUrl ? { avatarUrl } : {}), ...(u.needsPin === true ? { needsPin: true } : {}) } : undefined;
};
export const encodeProfiles = (profiles: Profile[]): string => JSON.stringify({ v: 1, profiles });
/** Anything unreadable = an empty list (the servers are asked again). */
export function decodeProfiles(text: string | null): Profile[] {
  let o: Rec;
  try { o = rec(JSON.parse(text || "null")); } catch { return []; }
  if (o.v !== 1) return [];
  const out: Profile[] = [];
  for (const p of list(o.profiles)) {
    const id = str(p.id), name = str(p.name);
    if (!id || !name) continue;
    const next: Profile = { id, name };
    for (const k of ["plex", "jellyfin", "emby"] as ServerKind[]) { const u = readUser(k, p[k]); if (u) next[k] = u; }
    out.push(next);
  }
  return out;
}

export const PROFILE_COPY = {
  TITLE: "Who's watching?",
  CHOOSE: "Choose a profile",
  switching: (name: string): string => `Switching to ${name}…`,
  pinFor: (name: string): string => `Enter PIN for ${name}`,
  PIN_SUB: "Plex Home PIN",
  WRONG_PIN: "Wrong PIN — try again",
  cantSwitch: (name: string): string => `Couldn't switch to ${name} on Plex.`,
  PLEX_AGAIN: "Plex needs a new sign-in first: Settings → Servers → Plex, in the first profile.",
  otherApproved: (by: string, wanted: string): string => `That code was approved by ${by}. Approve it signed in as ${wanted}.`,
  otherUser: (by: string, wanted: string): string => `You signed in as ${by}. Sign in as ${wanted}.`,
  noServer: (name: string): string => `${name} has no other server to use.`,
  KIDS_BASE: "Kids uses another profile's servers. Choose that profile first, then Kids.",
  KIDS_GONE: "The profile Kids used isn't here any more. Choose another profile with the Kids PIN, then Kids.",
  KIDS_PIN_PROFILE: "Kids can't be set up from a profile with its own PIN. Switch to another profile first.",
  kidsUses: (name: string): string => `Kids uses ${name}'s servers. Turn Kids off first.`,
};
