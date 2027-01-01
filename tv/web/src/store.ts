/**
 * Settings + sign-ins in web storage. TVs have no Keystore for web apps: tokens sit in
 * localStorage, readable by any script running on the page's origin. TV packages: the origin is
 * the packaged app alone. Browser build: the origin can be shared with other pages (GitHub Pages:
 * every page under https://ribinroy.github.io), so a script there could read them — the
 * Content-Security-Policy (vite.config.ts BROWSER_CSP) keeps other scripts off LumenPlay's own
 * page, and the plex.tv account token (which reaches the whole Plex account, not one server) is
 * kept in sessionStorage only: gone when the tab closes, the server token is used meanwhile.
 */
import { BROWSER_BUILD } from "./buildTarget";
import { serversChanged } from "./libraryEvents";
import { invalidateServerMarks } from "./serverMarks";
import { serverKey, type ServerKind } from "./model";
import { activeProfile, OWNER, profileKey } from "./profileScope";
import { ProfileStore, type ServerKeys, type SignIns } from "./profileStore";
import { addRecent, decodeRecent, removeRecent, type RecentServer } from "./recentServers";

export interface PlexConfig {
  kind: "plex"; baseUrl: string; token: string; machineId: string; serverName: string; userName: string;
  /** The plex.tv account token from the PIN sign-in (the Watchlist); older sign-ins: the server token is used. */
  accountToken?: string;
}
export interface JellyfinLikeConfig { kind: "jellyfin" | "emby"; baseUrl: string; token: string; userId: string; serverId: string; serverName: string; userName: string }
export type ServerConfig = PlexConfig | JellyfinLikeConfig;

/** A signed-in server's [serverKey] ("kind:id": Plex machine id, Jellyfin / Emby server id). */
export function configKey(c: ServerConfig): string { return serverKey(c.kind, c.kind === "plex" ? c.machineId : c.serverId); }

/** The sign-in itself, for what is kept in memory per user: server, address, user and token. */
export function signInKey(c: ServerConfig): string { return `${configKey(c)}@${c.baseUrl}#${c.kind === "plex" ? "" : c.userId}#${c.token}`; }

export interface Settings {
  /** Report progress / watched back to Plex, Jellyfin and Emby (Settings → Sync progress). */
  syncProgress: boolean;
  /** Settings → Display → Card size (Android's CardSize: s · m · l · xl · xxl). */
  cardSize?: string;
  /** Settings → every other preference, by its Android key (prefs.ts). */
  prefs?: Record<string, unknown>;
  /** The [prefs] schema (absent = 1; prefs.ts migratePrefs brings it up to PREFS_SCHEMA once). */
  prefsSchema?: number;
  /** Servers whose "Show in LumenPlay" is off: still signed in, nothing is loaded or shown. */
  hidden?: ServerKind[];
  /** Servers whose Settings → Servers "Use favorites" is off (default on): favorites aren't read from or written to them. */
  favoritesOff?: ServerKind[];
  /** Settings → Home screen: the rows in order, each on or off (homeRows.ts). */
  homeRows?: Array<{ key: string; enabled: boolean }>;
}

const KEY_SERVERS = "lumenplay.servers.v1";
const KEY_SETTINGS = "lumenplay.settings.v1";
const KEY_DEVICE = "lumenplay.deviceId";
/** The last Jellyfin / Emby servers connected to (recentServers.ts): addresses and names only. */
const KEY_RECENT = "lumenplay.recentServers.v1";
/** The connected request server with its sign-in (src/requests/hub.ts), JSON. */
const KEY_REQUESTS = "lumenplay.requestServer.v1";
/** Another person's Home rows (profileScope.ts; the owner's are in the settings). */
const KEY_HOME_ROWS = "lumenplay.homeRows.v1";
/** Browser build: the plex.tv account token, in sessionStorage ([Store] `session`). */
const KEY_PLEX_ACCOUNT = "lumenplay.plexAccountToken";

/** The server per kind. */
export function serverKeys(list: ServerConfig[]): ServerKeys { const out: ServerKeys = {}; for (const c of list) out[c.kind] = configKey(c); return out; }

export interface KV { getItem(k: string): string | null; setItem(k: string, v: string): void; removeItem(k: string): void }

export function memoryKV(): KV {
  const m = new Map<string, string>();
  return { get length() { return m.size; }, key: (i: number) => Array.from(m.keys())[i] ?? null, getItem: (k) => m.get(k) ?? null, setItem: (k, v) => void m.set(k, v), removeItem: (k) => void m.delete(k) } as KV;
}

function defaultKV(): KV {
  try { const s = window.localStorage; s.setItem("lp.probe", "1"); s.removeItem("lp.probe"); return s; } catch { return memoryKV(); }
}

function sessionKV(): KV {
  try { const s = window.sessionStorage; s.setItem("lp.probe", "1"); s.removeItem("lp.probe"); return s; } catch { return memoryKV(); }
}

export class Store {
  /**
   * [session]: where the plex.tv account token lives instead of [kv] (browser build:
   * sessionStorage; TV builds: null — it stays with the server, as before).
   */
  constructor(private kv: KV = defaultKV(), private session: KV | null = BROWSER_BUILD ? sessionKV() : null) { this.people = new ProfileStore(kv, session); }

  /** The household's other people and their sign-ins (profileStore.ts). */
  readonly people: ProfileStore;
  private as: SignIns | null = null;
  /** Use [as]'s sign-ins (null: the owner's). In memory: who is watching is picked anew. */
  watchAs(as: SignIns | null): void { this.as = as; invalidateServerMarks(); }

  /** The servers as who is watching: the owner's addresses with their own sign-ins; one they have no user on isn't there. */
  servers(): ServerConfig[] {
    const as = this.as, list = this.ownerServers();
    if (!as) return list;
    const out: ServerConfig[] = [];
    for (const c of list) {
      const me = as[c.kind];
      if (!me || me.server !== configKey(c)) continue; // (another tab signed in to another server)
      if (c.kind === "plex") { const p: PlexConfig = { ...c, token: me.token, userName: me.userName, accountToken: as.plex!.accountToken }; if (!p.accountToken) delete p.accountToken; out.push(p); }
      else { const u = as[c.kind]!; out.push({ ...c, token: u.token, userId: u.userId, userName: u.userName }); }
    }
    return out;
  }

  /** The signed-in servers, whoever is watching. */
  ownerServers(): ServerConfig[] {
    let list: ServerConfig[];
    try {
      const raw = JSON.parse(this.kv.getItem(KEY_SERVERS) ?? "[]");
      list = Array.isArray(raw) ? raw.filter(isConfig) : [];
    } catch { return []; }
    if (!this.session) return list;
    // an older build kept the account token in [kv]: move it to the session (once)
    if (list.some((c) => c.kind === "plex" && !!c.accountToken)) {
      const moved = list.filter((c) => c.kind === "plex")[0] as PlexConfig;
      this.session.setItem(KEY_PLEX_ACCOUNT, moved.accountToken as string);
      this.persist(list);
    }
    const account = this.session.getItem(KEY_PLEX_ACCOUNT);
    return list.map((c) => {
      if (c.kind !== "plex") return c;
      const out: PlexConfig = { ...c };
      if (account) out.accountToken = account; else delete out.accountToken;
      return out;
    });
  }

  server(kind: ServerKind): ServerConfig | undefined { return this.servers().find((s) => s.kind === kind); }

  /** One server per kind (as on Android): saving replaces that kind's sign-in. */
  save(config: ServerConfig): void {
    const rest = this.ownerServers().filter((s) => s.kind !== config.kind);
    if (this.session && config.kind === "plex") {
      if (config.accountToken) this.session.setItem(KEY_PLEX_ACCOUNT, config.accountToken);
      else this.session.removeItem(KEY_PLEX_ACCOUNT);
    }
    this.persist([...rest, config]);
    invalidateServerMarks();
    serversChanged();
  }

  remove(kind: ServerKind): void {
    this.persist(this.ownerServers().filter((s) => s.kind !== kind));
    if (this.session && kind === "plex") this.session.removeItem(KEY_PLEX_ACCOUNT);
    invalidateServerMarks();
    serversChanged();
    // its "Use favorites" switch goes with the sign-in (a new sign-in starts on)
    const s = this.settings();
    if ((s.favoritesOff ?? []).indexOf(kind) >= 0) this.setSettings(withFavorites(s, kind, true));
  }

  settings(): Settings {
    let s: Settings;
    try { s = { syncProgress: true, ...JSON.parse(this.kv.getItem(KEY_SETTINGS) ?? "{}") }; } catch { return { syncProgress: true }; }
    // older builds kept an OpenSubtitles key / sign-in: subtitle search goes through the servers now, so it's deleted
    if ("osAccount" in s) {
      const rest = { ...s } as Settings & { osAccount?: unknown };
      delete rest.osAccount;
      s = rest;
      this.kv.setItem(KEY_SETTINGS, JSON.stringify(s));
    }
    if (activeProfile() !== OWNER) { const own = this.ownRows(); if (own) s = { ...s, homeRows: own }; }
    return s;
  }
  /** The Home rows of who is watching; null: never changed, the owner's then. */
  private ownRows(): Settings["homeRows"] | null {
    try { const v = JSON.parse(this.kv.getItem(profileKey(KEY_HOME_ROWS)) ?? "null"); return Array.isArray(v) ? v : null; } catch { return null; }
  }

  /** Write the sign-ins; with a [session], the plex.tv account token is left out of [kv]. */
  private persist(list: ServerConfig[]): void {
    const out = !this.session ? list : list.map((c) => {
      if (c.kind !== "plex" || !("accountToken" in c)) return c;
      const rest: PlexConfig = { ...c };
      delete rest.accountToken;
      return rest;
    });
    this.kv.setItem(KEY_SERVERS, JSON.stringify(out));
  }

  setSettings(s: Settings): void {
    const before = this.hiddenKey();
    if (activeProfile() !== OWNER) {
      // another person's Home rows are theirs; everything else is the TV's
      if (!s.homeRows) this.kv.removeItem(profileKey(KEY_HOME_ROWS));
      else if (JSON.stringify(s.homeRows) !== JSON.stringify(this.settings().homeRows)) this.kv.setItem(profileKey(KEY_HOME_ROWS), JSON.stringify(s.homeRows));
      let owners: Settings["homeRows"];
      try { owners = (JSON.parse(this.kv.getItem(KEY_SETTINGS) ?? "{}") as Settings).homeRows; } catch { /* none */ }
      s = { ...s, homeRows: owners };
    }
    this.kv.setItem(KEY_SETTINGS, JSON.stringify(s));
    invalidateServerMarks();
    if (this.hiddenKey() !== before) serversChanged(); // a server shown / hidden
  }

  /** The stored "Show in LumenPlay" off list, as is (no migration: [settings] may call [setSettings]). */
  private hiddenKey(): string {
    try { const h = (JSON.parse(this.kv.getItem(KEY_SETTINGS) ?? "{}") as Settings).hidden; return Array.isArray(h) ? h.slice().sort().join(",") : ""; } catch { return ""; }
  }

  /** The recent servers, newest first (kept when a server is signed out of). */
  recentServers(): RecentServer[] { return decodeRecent(this.kv.getItem(KEY_RECENT)); }

  /** Remembers a server connected to (Jellyfin / Emby; anything else is ignored). */
  rememberServer(server: { kind: string; url: string; name: string; id?: string | null }): void {
    this.kv.setItem(KEY_RECENT, JSON.stringify(addRecent(this.recentServers(), server)));
  }

  /** Takes [kind]'s server at [url] off the recent servers. */
  forgetServer(kind: string, url: string): void {
    this.kv.setItem(KEY_RECENT, JSON.stringify(removeRecent(this.recentServers(), kind, url)));
  }

  /** Requests are made in a person's name: each has their own connection. */
  requestServer(): string | null { return this.kv.getItem(profileKey(KEY_REQUESTS)); }
  setRequestServer(raw: string | null): void { if (raw === null) this.kv.removeItem(profileKey(KEY_REQUESTS)); else this.kv.setItem(profileKey(KEY_REQUESTS), raw); }

  /** A stable random id for this TV (servers list it under their devices). */
  deviceId(): string {
    let id = this.kv.getItem(KEY_DEVICE);
    if (!id) {
      id = "lp-" + Math.random().toString(36).slice(2) + Date.now().toString(36);
      this.kv.setItem(KEY_DEVICE, id);
    }
    return id;
  }
}

function isConfig(x: unknown): x is ServerConfig {
  const o = x as Record<string, unknown>;
  if (!o || typeof o.baseUrl !== "string" || typeof o.token !== "string") return false;
  if (o.kind === "plex") return typeof o.machineId === "string";
  return (o.kind === "jellyfin" || o.kind === "emby") && typeof o.userId === "string";
}

/** Settings → Servers "Use favorites" for [kind] (default on). */
export function favoritesOn(s: Settings, kind: ServerKind): boolean { return (s.favoritesOff ?? []).indexOf(kind) < 0; }

/** [s] with [kind]'s "Use favorites" set to [on] (stored only while off). */
export function withFavorites(s: Settings, kind: ServerKind, on: boolean): Settings {
  const cur = (s.favoritesOff ?? []).filter((k) => k !== kind);
  const next = on ? cur : cur.concat(kind);
  const out: Settings = { ...s, favoritesOff: next };
  if (!next.length) delete out.favoritesOff;
  return out;
}
