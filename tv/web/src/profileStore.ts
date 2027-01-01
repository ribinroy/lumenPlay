/**
 * What is kept about the other people of the household (core store/ProfileStore.kt): the list, who
 * watched last, users signed in by hand, and each person's sign-ins. Tokens are in web storage like
 * the owner's (store.ts); a Plex user with a PIN has none kept, so the PIN is asked every time. Each
 * token names the server it is for and is dropped once that isn't the signed-in one. With a
 * [session] (browser build) plex.tv account tokens live there only, and a reload of the tab goes
 * on as the same person.
 */
import type { ServerKind } from "./model";
import { OWNER, profileKey, profileSuffix } from "./profileScope";
import { decodeProfiles, encodeProfiles, type LikeKind, type Profile, type ProfileUser } from "./profiles";
import type { KV } from "./store";

export interface PlexAs { token: string; accountToken?: string; userName: string }
export interface LikeAs { token: string; userId: string; userName: string }
/** One person's sign-ins, each with the server it is for ([configKey]); a kind left out: no user there (or none signed in). */
export interface SignIns { plex?: PlexAs & { server: string }; jellyfin?: LikeAs & { server: string }; emby?: LikeAs & { server: string } }
/** The signed-in server per kind ([configKey]). */
export type ServerKeys = Partial<Record<ServerKind, string>>;

const LIST = "lumenplay.profiles.v1", ADDED = "lumenplay.profileUsers.v1", LAST = "lumenplay.activeProfile.v1", TAB = "lumenplay.activeProfile.tab";
const SIGN_INS = "lumenplay.profileSignIns.v1", ACCOUNT = "lumenplay.plexAccountToken";
type Kept = Partial<Record<ServerKind, { server: string; token: string; userName: string; userId?: string; accountToken?: string }>>;
type Added = ProfileUser & { server: string };

const parse = <T>(text: string | null, or: T): T => { try { const v = JSON.parse(text || "null") as T; return v && typeof v === "object" ? v : or; } catch { return or; } };

/** Every key in [kv] (localStorage, or the in-memory one). */
export function keysOf(kv: KV): string[] {
  const s = kv as Partial<Storage>, out: string[] = [];
  if (typeof s.key === "function") for (let i = 0; i < (s.length || 0); i++) { const k = s.key(i); if (k !== null) out.push(k); }
  return out;
}

export class ProfileStore {
  constructor(private kv: KV, private session: KV | null) {}
  private put(kv: KV, k: string, v: string): void { try { kv.setItem(k, v); } catch { /* full: this session only */ } }

  list(): Profile[] { return decodeProfiles(this.kv.getItem(LIST)); }
  saveList(l: Profile[]): void { if (l.length > 1) this.put(this.kv, LIST, encodeProfiles(l)); else this.kv.removeItem(LIST); }

  /** Who watched last; [tab]: in this tab, before a reload. */
  last(tab = false): string | null { return tab ? this.session && this.session.getItem(TAB) : this.kv.getItem(LAST); }
  remember(id: string): void {
    if (id === OWNER) this.kv.removeItem(LAST); else this.put(this.kv, LAST, id);
    if (this.session) this.put(this.session, TAB, id);
  }

  /** Users signed in once on [server], also ones it doesn't list. */
  added(kind: LikeKind, server: string): ProfileUser[] {
    return this.allAdded().filter((u) => u.kind === kind && u.server === server).map((u) => ({ kind: u.kind, id: u.id, name: u.name }));
  }
  private allAdded(): Added[] { const l = parse<Added[]>(this.kv.getItem(ADDED), []); return Array.isArray(l) ? l.filter((u) => !!u && typeof u.id === "string" && typeof u.name === "string") : []; }
  private saveAdded(l: Added[]): void { if (l.length) this.put(this.kv, ADDED, JSON.stringify(l)); else this.kv.removeItem(ADDED); }
  add(u: ProfileUser, server: string): void { this.saveAdded(this.allAdded().filter((x) => x.kind !== u.kind || x.id !== u.id).concat({ kind: u.kind, id: u.id, name: u.name, server })); }
  drop(users: ProfileUser[]): void { this.saveAdded(this.allAdded().filter((x) => !users.some((u) => u.kind === x.kind && u.id === x.id))); }

  signIns(id: string, servers: ServerKeys): SignIns {
    const kept = parse<Kept>(this.kv.getItem(profileKey(SIGN_INS, id)), {}), out: SignIns = {};
    for (const k of Object.keys(kept) as ServerKind[]) {
      const s = kept[k];
      if (!s || typeof s.token !== "string" || !servers[k] || s.server !== servers[k]) continue;
      if (k !== "plex") { if (s.userId) out[k] = { token: s.token, userId: s.userId, userName: s.userName, server: s.server }; continue; }
      const account = this.session ? this.session.getItem(profileKey(ACCOUNT, id)) : s.accountToken;
      out.plex = { token: s.token, userName: s.userName, server: s.server, ...(account ? { accountToken: account } : {}) };
    }
    return out;
  }
  save(id: string, kind: ServerKind, server: string, s: PlexAs | LikeAs): void {
    const at = profileKey(SIGN_INS, id), one = { ...s, server } as NonNullable<Kept[ServerKind]>;
    if (this.session && one.accountToken) { this.put(this.session, profileKey(ACCOUNT, id), one.accountToken); delete one.accountToken; }
    this.put(this.kv, at, JSON.stringify({ ...parse<Kept>(this.kv.getItem(at), {}), [kind]: one }));
  }

  /** Every sign-in and saved thing of [id]. */
  forget(id: string): void {
    const end = profileSuffix(id);
    if (!end) return; // never the owner's
    for (const kv of [this.kv, this.session]) if (kv) for (const k of keysOf(kv)) if (k.slice(-end.length) === end) kv.removeItem(k);
  }
  /** Sign-ins to anything but [servers] go (signed out of it, or another server now). */
  prune(servers: ServerKeys): void {
    for (const at of keysOf(this.kv)) {
      if (at.indexOf(SIGN_INS + "@") !== 0) continue;
      const kept = parse<Kept>(this.kv.getItem(at), {}), left: Kept = {};
      for (const k of Object.keys(kept) as ServerKind[]) if (servers[k] && kept[k] && kept[k]!.server === servers[k]) left[k] = kept[k];
      if (!left.plex && this.session) this.session.removeItem(ACCOUNT + at.slice(SIGN_INS.length));
      if (!Object.keys(left).length) this.kv.removeItem(at);
      else if (Object.keys(left).length < Object.keys(kept).length) this.put(this.kv, at, JSON.stringify(left));
    }
    this.saveAdded(this.allAdded().filter((u) => servers[u.kind] === u.server));
  }
}
