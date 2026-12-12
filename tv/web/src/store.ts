/**
 * Settings + sign-ins in the TV's web storage. Note: TVs have no Keystore for web apps — tokens
 * sit in localStorage of the app's own origin (the packaged app; nothing else can read it).
 */
import { invalidateServerMarks } from "./serverMarks";
import { serverKey, type ServerKind } from "./model";

export interface PlexConfig {
  kind: "plex"; baseUrl: string; token: string; machineId: string; serverName: string; userName: string;
  /** The plex.tv account token from the PIN sign-in (the Watchlist); older sign-ins: the server token is used. */
  accountToken?: string;
}
export interface JellyfinLikeConfig { kind: "jellyfin" | "emby"; baseUrl: string; token: string; userId: string; serverId: string; serverName: string; userName: string }
export type ServerConfig = PlexConfig | JellyfinLikeConfig;

/** A signed-in server's [serverKey] ("kind:id": Plex machine id, Jellyfin / Emby server id). */
export function configKey(c: ServerConfig): string { return serverKey(c.kind, c.kind === "plex" ? c.machineId : c.serverId); }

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
  /** Settings → Subtitles → Online subtitles: the user's own OpenSubtitles key / sign-in (opensubtitles.ts). */
  /** No password: only the sign-in's session token (an older build's stored password is dropped on read). */
  osAccount?: { apiKey?: string; username?: string; token?: string; apiBase?: string };
}

const KEY_SERVERS = "lumenplay.servers.v1";
const KEY_SETTINGS = "lumenplay.settings.v1";
const KEY_DEVICE = "lumenplay.deviceId";

export interface KV { getItem(k: string): string | null; setItem(k: string, v: string): void; removeItem(k: string): void }

function memoryKV(): KV {
  const m = new Map<string, string>();
  return { getItem: (k) => m.get(k) ?? null, setItem: (k, v) => void m.set(k, v), removeItem: (k) => void m.delete(k) };
}

function defaultKV(): KV {
  try { const s = window.localStorage; s.setItem("lp.probe", "1"); s.removeItem("lp.probe"); return s; } catch { return memoryKV(); }
}

export class Store {
  constructor(private kv: KV = defaultKV()) {}

  servers(): ServerConfig[] {
    try {
      const raw = JSON.parse(this.kv.getItem(KEY_SERVERS) ?? "[]");
      return Array.isArray(raw) ? raw.filter(isConfig) : [];
    } catch { return []; }
  }

  server(kind: ServerKind): ServerConfig | undefined { return this.servers().find((s) => s.kind === kind); }

  /** One server per kind (as on Android): saving replaces that kind's sign-in. */
  save(config: ServerConfig): void {
    const rest = this.servers().filter((s) => s.kind !== config.kind);
    this.kv.setItem(KEY_SERVERS, JSON.stringify([...rest, config]));
    invalidateServerMarks();
  }

  remove(kind: ServerKind): void {
    this.kv.setItem(KEY_SERVERS, JSON.stringify(this.servers().filter((s) => s.kind !== kind)));
    invalidateServerMarks();
    // its "Use favorites" switch goes with the sign-in (a new sign-in starts on)
    const s = this.settings();
    if ((s.favoritesOff ?? []).indexOf(kind) >= 0) this.setSettings(withFavorites(s, kind, true));
  }

  settings(): Settings {
    let s: Settings;
    try { s = { syncProgress: true, ...JSON.parse(this.kv.getItem(KEY_SETTINGS) ?? "{}") }; } catch { return { syncProgress: true }; }
    // older builds kept the OpenSubtitles password: forget it (the user signs in again)
    const os = s.osAccount as (Settings["osAccount"] & { password?: unknown }) | undefined;
    if (os && "password" in os) {
      const rest = { ...os };
      delete rest.password;
      s = { ...s, osAccount: rest };
      this.setSettings(s);
    }
    return s;
  }

  setSettings(s: Settings): void { this.kv.setItem(KEY_SETTINGS, JSON.stringify(s)); invalidateServerMarks(); }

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
