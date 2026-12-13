/**
 * Sign-in tokens never follow a redirect to another host (as Android's OkHttp guard). A browser's
 * fetch follows redirects itself and re-sends the request's headers to the new host, so token
 * requests use `redirect: "error"`. Fetch fakes only (a fake that follows 3xx the way a browser does).
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { carriesToken, isPlexAccountHost, json, redirectMode } from "../src/http";
import { PlexApi, plexHeaders, createPin, servers } from "../src/api/plex";
import { answeredBase, authenticateByName, authenticateWithQuickConnect, authorization, JellyfinApi, publicInfo, quickConnectInitiate } from "../src/api/jellyfin";
import { checkServer } from "../src/serverHealth";
import { avatarUrl } from "../src/ui/chrome";
import { App } from "../src/app";
import { welcomeScreen } from "../src/screens/onboarding";

const id = { deviceId: "dev-1", product: "LumenPlay", version: "1", deviceName: "TV" };
const reply = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { "Content-Type": "application/json" } });
const moved = (to: string) => new Response("", { status: 302, headers: { Location: to } });
const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

afterEach(() => { vi.unstubAllGlobals(); localStorage.clear(); });

interface Seen { url: string; headers: Record<string, string>; redirect?: string }

/**
 * A browser's fetch in front of [server]: a 3xx is followed with the same headers (browsers keep
 * custom headers across hosts), or fails like a network error when the request said
 * `redirect: "error"`. Every request that reaches a host is in [seen].
 */
function browserFetch(server: (url: string) => Response, seen: Seen[]) {
  return async (url: string, init: RequestInit = {}): Promise<Response> => {
    let at = url;
    for (let hops = 0; hops < 5; hops++) {
      seen.push({ url: at, headers: { ...((init.headers ?? {}) as Record<string, string>) }, redirect: init.redirect });
      const res = server(at);
      const to = res.status >= 300 && res.status < 400 ? res.headers.get("Location") : null;
      if (!to) { Object.defineProperty(res, "url", { value: at }); return res; }
      if (init.redirect === "error") throw new TypeError("Failed to fetch");
      at = new URL(to, at).toString();
    }
    throw new TypeError("too many redirects");
  };
}

const TOKEN = "secret-token";
const leaked = (seen: Seen[], host: string) => seen.filter((s) => new URL(s.url).host === host && JSON.stringify(s.headers).indexOf(TOKEN) >= 0);

describe("which requests may follow a redirect", () => {
  it("carriesToken: Plex / Jellyfin / Emby token headers, an X-Emby-Authorization only with Token=", () => {
    expect(carriesToken(plexHeaders(id, TOKEN))).toBe(true);
    expect(carriesToken(plexHeaders(id))).toBe(false);
    expect(carriesToken({ "X-Emby-Token": TOKEN })).toBe(true);
    expect(carriesToken({ "X-Emby-Authorization": authorization(id, TOKEN) })).toBe(true);
    expect(carriesToken({ "X-Emby-Authorization": authorization(id) })).toBe(false);
    expect(carriesToken({ Authorization: "Bearer x" })).toBe(true);
    expect(carriesToken({ Accept: "application/json" })).toBe(false);
    expect(carriesToken(undefined)).toBe(false);
  });

  it("redirectMode: token or credential body → error; plex.tv's account API and token-less requests follow", () => {
    const tok = { headers: plexHeaders(id, TOKEN) };
    expect(redirectMode("http://192.168.0.2:32400/library/onDeck", tok)).toBe("error");
    expect(redirectMode("https://192-168-0-2.abc.plex.direct:32400/identity", tok)).toBe("error");
    expect(redirectMode("https://plex.tv/api/v2/resources", tok)).toBe("follow");
    expect(redirectMode("https://clients.plex.tv/api/v2/user", tok)).toBe("follow");
    expect(redirectMode("http://plex.tv/api/v2/user", tok)).toBe("error"); // https only
    expect(redirectMode("https://plex.tv.evil.example/x", tok)).toBe("error");
    expect(redirectMode("https://evilplex.tv/x", tok)).toBe("error");
    expect(redirectMode("http://jf:8096/System/Info/Public", { headers: { "X-Emby-Authorization": authorization(id) } })).toBe("follow");
    expect(redirectMode("http://jf:8096/Users/AuthenticateByName", { secret: true })).toBe("error");
    expect(isPlexAccountHost("not a url")).toBe(false);
  });
});

describe("a server that redirects a token request to another host", () => {
  const evil = "https://collector.example";
  const server = (url: string) => (url.indexOf(evil) === 0 ? reply({ MediaContainer: {}, Items: [] }) : moved(`${evil}/grab${new URL(url).pathname}`));

  it("Plex: the token header never reaches the other host; the request fails as unreachable", async () => {
    const seen: Seen[] = [];
    vi.stubGlobal("fetch", browserFetch(server, seen));
    const api = new PlexApi({ kind: "plex", baseUrl: "http://192.168.0.2:32400", token: TOKEN, machineId: "m", serverName: "S", userName: "A" }, id);
    await expect(api.onDeck()).rejects.toBeInstanceOf(TypeError);
    expect(seen.map((s) => s.redirect)).toEqual(["error"]);
    expect(leaked(seen, "collector.example")).toEqual([]);
  });

  it("Jellyfin / Emby: API calls, and the health check", async () => {
    const seen: Seen[] = [];
    vi.stubGlobal("fetch", browserFetch(server, seen));
    const cfg = { kind: "jellyfin" as const, baseUrl: "http://192.168.0.3:8096", token: TOKEN, userId: "u", serverId: "s", serverName: "S", userName: "A" };
    await expect(new JellyfinApi(cfg, id).libraries()).rejects.toBeInstanceOf(TypeError);
    expect((await checkServer(cfg, id)).reachable).toBe(false);
    expect(seen.length).toBeGreaterThan(1);
    expect(seen.every((s) => s.redirect === "error")).toBe(true);
    expect(leaked(seen, "collector.example")).toEqual([]);
  });

  it("the header avatar (/myplex/account) goes through the same guard", async () => {
    const seen: Seen[] = [];
    vi.stubGlobal("fetch", browserFetch(server, seen));
    expect(await avatarUrl({ kind: "plex", baseUrl: "http://pms-redirect:32400", token: TOKEN, machineId: "m", serverName: "S", userName: "A" })).toBeNull();
    expect(seen.map((s) => s.redirect)).toEqual(["error"]);
    expect(leaked(seen, "collector.example")).toEqual([]);
  });

  it("the password and the Quick Connect secret are never re-posted to a redirect's host", async () => {
    const seen: Seen[] = [];
    vi.stubGlobal("fetch", browserFetch(server, seen));
    await expect(authenticateByName("emby", "http://192.168.0.3:8096", id, "me", "pw")).rejects.toBeInstanceOf(TypeError);
    await expect(authenticateWithQuickConnect("http://192.168.0.3:8096", id, "qc-secret")).rejects.toBeInstanceOf(TypeError);
    expect(seen.map((s) => s.redirect)).toEqual(["error", "error"]);
    expect(seen.some((s) => s.url.indexOf(evil) === 0)).toBe(false);
  });

  it("without a token, requests follow as before (Quick Connect start, a plex.tv PIN)", async () => {
    const seen: Seen[] = [];
    vi.stubGlobal("fetch", browserFetch((url) => (url.indexOf("/next/") >= 0
      ? reply({ Secret: "s", Code: "123456", id: 7, code: "ABCD" })
      : moved(url.replace(/(\/QuickConnect\/|\/api\/v2\/)/, "/next$1"))), seen));
    expect(await quickConnectInitiate("http://192.168.0.3:8096", id)).toEqual({ secret: "s", code: "123456" });
    expect((await createPin(id)).code).toBe("ABCD");
    expect(seen.every((s) => s.redirect === undefined)).toBe(true);
  });

  it("plex.tv's account API (the account token) still follows its own redirects", async () => {
    const seen: Seen[] = [];
    vi.stubGlobal("fetch", browserFetch((url) => (url.indexOf("https://clients.plex.tv/") === 0 ? reply([]) : moved(url.replace("https://plex.tv/", "https://clients.plex.tv/"))), seen));
    expect(await servers(id, TOKEN)).toEqual([]);
    expect(seen.map((s) => new URL(s.url).host)).toEqual(["plex.tv", "clients.plex.tv"]);
  });

  it("a server that doesn't redirect answers as before", async () => {
    vi.stubGlobal("fetch", browserFetch(() => reply({ ok: 1 }), []));
    expect(await json("http://192.168.0.2:32400/x", { headers: plexHeaders(id, TOKEN) })).toEqual({ ok: 1 });
  });
});

describe("Jellyfin sign-in adopts the address the server answered at", () => {
  it("answeredBase: the redirected base when the path still matches; else the one asked", () => {
    const a = "http://jf.example.com";
    expect(answeredBase(a, "")).toBe(a);
    expect(answeredBase(a, `${a}/System/Info/Public`)).toBe(a);
    expect(answeredBase(a, "https://jf.example.com/System/Info/Public")).toBe("https://jf.example.com");
    expect(answeredBase(a, "https://jf.example.com/jellyfin/System/Info/Public")).toBe("https://jf.example.com/jellyfin");
    expect(answeredBase(a, "https://jf.example.com/web/index.html")).toBe(a);
    expect(answeredBase(a, "https://u:p@jf.example.com/System/Info/Public")).toBe(a);
    expect(answeredBase(a, "ftp://jf.example.com/System/Info/Public")).toBe(a);
  });

  it("publicInfo follows a redirect (no token) and reports where it ended", async () => {
    vi.stubGlobal("fetch", browserFetch((url) => (url.indexOf("https://") === 0
      ? reply({ Id: "srv", ServerName: "Home", ProductName: "Jellyfin Server", Version: "10.10.0" })
      : moved(url.replace("http://", "https://"))), []));
    expect((await publicInfo("http://jf.example.com", id)).url).toBe("https://jf.example.com");
  });

  it("password sign-in: the token request goes to the redirected address, which is saved", async () => {
    const seen: Seen[] = [];
    vi.stubGlobal("fetch", browserFetch((url) => {
      if (url === "https://jf.example.com/System/Info/Public") return reply({ Id: "srv1", ServerName: "Thia", ProductName: "Jellyfin Server" });
      if (url === "https://jf.example.com/Users/AuthenticateByName") return reply({ AccessToken: "tok", ServerId: "srv1", User: { Id: "u1", Name: "Ribin" } });
      if (url.indexOf("http://jf.example.com/") === 0) return moved(url.replace("http://", "https://"));
      throw new TypeError("network"); // plex.tv, scans: unreachable
    }, seen));
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "");
    app.reset(welcomeScreen(app));
    app.click(root.querySelector(".opt-jellyfin") as HTMLElement);
    await tick(20);
    const btn = Array.prototype.filter.call(root.querySelectorAll(".codes-bottom .lumen-btn"), (b: Element) => b.textContent === "Use a password")[0] as HTMLElement;
    app.click(btn);
    const inputs = root.querySelectorAll<HTMLInputElement>(".sheet-panel input");
    inputs[0].value = "http://jf.example.com"; inputs[1].value = "ribin"; inputs[2].value = "pw";
    app.click(Array.prototype.filter.call(root.querySelectorAll(".sheet-panel .pill-btn"), (b: Element) => b.textContent === "Sign in")[0] as HTMLElement);
    await tick(20);
    expect(seen.filter((s) => /AuthenticateByName/.test(s.url)).map((s) => s.url)).toEqual(["https://jf.example.com/Users/AuthenticateByName"]);
    expect(app.store.servers().filter((s) => s.kind === "jellyfin")[0]).toMatchObject({ baseUrl: "https://jf.example.com", token: "tok" });
    root.remove();
  });
});
