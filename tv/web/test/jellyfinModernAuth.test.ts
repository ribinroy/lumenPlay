/**
 * Jellyfin with "Enable legacy authorization" OFF (the default on current Jellyfin) reads the
 * token ONLY from `Authorization: MediaBrowser …, Token="…"` or the `ApiKey` query parameter;
 * `X-Emby-Authorization`, `X-Emby-Token` and `api_key` are ignored (→ anonymous → 401). The fetch
 * fake below behaves the same; Android core JellyfinModernAuthTest is the twin. Emby keeps its own
 * headers and `api_key`.
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { carriesToken, redirectMode } from "../src/http";
import { authHeaders, JellyfinApi, quickConnectInitiate, tokenParam } from "../src/api/jellyfin";
import { checkServer } from "../src/serverHealth";
import { resolveTheme } from "../src/api/themeSongs";
import type { MediaItem } from "../src/model";

const id = { deviceId: "dev-1", product: "LumenPlay", version: "1", deviceName: "TV" };
const TOKEN = "tok";
const jfCfg = { kind: "jellyfin" as const, baseUrl: "http://192.168.0.3:8096", token: TOKEN, userId: "u1", serverId: "s1", serverName: "Den", userName: "A" };
const embyCfg = { ...jfCfg, kind: "emby" as const, baseUrl: "http://192.168.0.4:8096" };

afterEach(() => { vi.unstubAllGlobals(); localStorage.clear(); });

/** The token a legacy-off Jellyfin (AuthorizationContext) sees in a request; null = anonymous. */
function modernToken(url: string, headers: Record<string, string>): string | null {
  const q = new URL(url).searchParams.get("ApiKey");
  if (q) return q;
  const auth = Object.keys(headers).filter((k) => k.toLowerCase() === "authorization").map((k) => headers[k])[0];
  if (!auth || !/^MediaBrowser\s/i.test(auth)) return null;
  const m = /\bToken="([^"]*)"/.exec(auth);
  return m ? m[1] : null;
}

interface Seen { url: string; headers: Record<string, string> }

function legacyOffServer(seen: Seen[]) {
  return async (url: string, init: RequestInit = {}): Promise<Response> => {
    const headers = { ...((init.headers ?? {}) as Record<string, string>) };
    seen.push({ url, headers });
    const path = new URL(url).pathname;
    const anonymous = path === "/System/Info/Public" || path.indexOf("/QuickConnect/") === 0;
    if (!anonymous && modernToken(url, headers) !== TOKEN) return new Response("", { status: 401 });
    if (path === "/QuickConnect/Initiate") return Response.json({ Secret: "sec", Code: "123456" });
    if (path.indexOf("/ThemeSongs") > 0) return Response.json({ Items: [{ Id: "song1" }] });
    if (path.indexOf("/Sessions/Playing") === 0) return new Response("", { status: 204 });
    return Response.json({ Items: [], TotalRecordCount: 0 });
  };
}

const movie = (kind: "jellyfin" | "emby"): MediaItem =>
  ({ key: `${kind}:s1:m1`, kind, serverId: "s1", id: "m1", type: "movie", title: "M", mediaSourceId: "ms1" }) as unknown as MediaItem;

describe("Jellyfin with legacy authorization off", () => {
  it("API calls send the standard Authorization header (plus the legacy ones)", async () => {
    const seen: Seen[] = [];
    vi.stubGlobal("fetch", legacyOffServer(seen));
    const api = new JellyfinApi(jfCfg, id);
    await api.resume();
    await api.libraries();
    await api.report("progress", movie("jellyfin"), 1000, false, "ps1", "DirectPlay");
    expect((await checkServer(jfCfg, id)).reachable).toBe(true);
    expect(seen.length).toBeGreaterThanOrEqual(4);
    for (const s of seen) {
      expect(s.headers.Authorization).toBe(`MediaBrowser Client="LumenPlay", Device="TV", DeviceId="dev-1", Version="1", Token="${TOKEN}"`);
      expect(s.headers["X-Emby-Authorization"]).toBe(s.headers.Authorization);
      expect(s.headers["X-Emby-Token"]).toBe(TOKEN);
      expect(s.url).not.toContain(TOKEN);
    }
  });

  it("URLs the player / images load carry ApiKey, never api_key", async () => {
    const api = new JellyfinApi(jfCfg, id);
    const direct = new URL(api.directUrl(movie("jellyfin")));
    expect(direct.searchParams.get("ApiKey")).toBe(TOKEN);
    expect(direct.searchParams.has("api_key")).toBe(false);
    const hls = new URL(api.hlsUrl(movie("jellyfin"), "ps1"));
    expect(hls.searchParams.get("ApiKey")).toBe(TOKEN);
    expect(hls.searchParams.has("api_key")).toBe(false);
    expect(api.thumbSource().tokenParam).toBe("ApiKey");
    expect(api.subtitleHeaders().Authorization).toContain(`Token="${TOKEN}"`);
    // the legacy-off fake accepts what they carry
    const seen: Seen[] = [];
    vi.stubGlobal("fetch", legacyOffServer(seen));
    const theme = await resolveTheme(jfCfg, id, movie("jellyfin"));
    expect(theme).toBe("http://192.168.0.3:8096/Audio/song1/stream?static=true&ApiKey=tok");
    expect(modernToken(direct.toString(), {})).toBe(TOKEN);
    expect(modernToken(hls.toString(), {})).toBe(TOKEN);
  });

  it("Quick Connect names the device in Authorization without a token (and follows redirects as before)", async () => {
    const seen: Seen[] = [];
    vi.stubGlobal("fetch", legacyOffServer(seen));
    expect(await quickConnectInitiate(jfCfg.baseUrl, id)).toEqual({ secret: "sec", code: "123456" });
    const h = seen[0].headers;
    expect(h.Authorization).toBe(`MediaBrowser Client="LumenPlay", Device="TV", DeviceId="dev-1", Version="1"`);
    expect(h["X-Emby-Token"]).toBeUndefined();
    expect(carriesToken(h)).toBe(false);
    expect(redirectMode(jfCfg.baseUrl, { headers: h })).toBe("follow");
  });

  it("the legacy headers alone are refused (the fake is strict)", async () => {
    const seen: Seen[] = [];
    vi.stubGlobal("fetch", legacyOffServer(seen));
    expect((await checkServer(embyCfg, id)).reachable).toBe(false);
  });
});

describe("Emby keeps its own auth", () => {
  it("headers: X-Emby-Authorization + X-Emby-Token, no Authorization; URLs: api_key", () => {
    const h = authHeaders("emby", id, TOKEN);
    expect(Object.keys(h).sort()).toEqual(["X-Emby-Authorization", "X-Emby-Token"]);
    expect(tokenParam("emby")).toBe("api_key");
    const api = new JellyfinApi(embyCfg, id);
    expect(new URL(api.directUrl(movie("emby"))).searchParams.get("api_key")).toBe(TOKEN);
    expect(new URL(api.hlsUrl(movie("emby"), "ps1")).searchParams.get("api_key")).toBe(TOKEN);
    expect(api.thumbSource().tokenParam).toBe("api_key");
    expect(api.subtitleHeaders().Authorization).toBeUndefined();
  });
});

describe("carriesToken knows the MediaBrowser Authorization forms", () => {
  it("token / no token / other schemes", () => {
    expect(carriesToken({ Authorization: `MediaBrowser Client="L", Token="t"` })).toBe(true);
    expect(carriesToken({ Authorization: `MediaBrowser Client="L", DeviceId="d"` })).toBe(false);
    expect(carriesToken({ Authorization: `Emby Client="L", Token="t"` })).toBe(true);
    expect(carriesToken({ Authorization: "Bearer abc" })).toBe(true);
  });
});
