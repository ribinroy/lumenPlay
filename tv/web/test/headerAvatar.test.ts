/** Header avatar chips (Android UserChip): the signed-in user's picture. Fetch fakes only. */
import { afterEach, describe, expect, it, vi } from "vitest";
import { avatarUrl } from "../src/ui/chrome";

afterEach(() => { vi.unstubAllGlobals(); });

describe("header avatars", () => {
  it("Plex: the plex.tv avatar from the server's /myplex/account (token in a header); asked once", async () => {
    const calls: Array<{ url: string; token: string }> = [];
    vi.stubGlobal("fetch", (url: string, init: RequestInit) => {
      calls.push({ url, token: (init.headers as Record<string, string>)["X-Plex-Token"] });
      return Promise.resolve(new Response(JSON.stringify({ MyPlex: { thumb: "https://plex.tv/users/abc/avatar?c=1" } })));
    });
    const cfg = { kind: "plex" as const, baseUrl: "http://pms:32400/", token: "t1", machineId: "m", serverName: "S", userName: "Alex" };
    expect(await avatarUrl(cfg)).toBe("https://plex.tv/users/abc/avatar?c=1");
    expect(await avatarUrl(cfg)).toBe("https://plex.tv/users/abc/avatar?c=1");
    expect(calls).toEqual([{ url: "http://pms:32400/myplex/account", token: "t1" }]);
  });

  it("Plex without an https avatar, or failing: none (the initial stays)", async () => {
    vi.stubGlobal("fetch", () => Promise.resolve(new Response(JSON.stringify({ MyPlex: { thumb: "/local.png" } }))));
    expect(await avatarUrl({ kind: "plex", baseUrl: "http://a", token: "t2", machineId: "m", serverName: "S", userName: "A" })).toBeNull();
    vi.stubGlobal("fetch", () => Promise.reject(new TypeError("offline")));
    expect(await avatarUrl({ kind: "plex", baseUrl: "http://b", token: "t3", machineId: "m", serverName: "S", userName: "A" })).toBeNull();
  });

  it("Jellyfin / Emby: the user's own image; demo users (no address) none", async () => {
    expect(await avatarUrl({ kind: "jellyfin", baseUrl: "http://jf", token: "k", userId: "u 1", serverId: "s", serverName: "S", userName: "A" }))
      .toBe("http://jf/Users/u%201/Images/Primary?maxHeight=96&quality=90&ApiKey=k");
    // Emby keeps its own api_key parameter (Jellyfin reads it only with legacy authorization on)
    expect(await avatarUrl({ kind: "emby", baseUrl: "http://em", token: "k", userId: "u", serverId: "s", serverName: "S", userName: "A" }))
      .toBe("http://em/Users/u/Images/Primary?maxHeight=96&quality=90&api_key=k");
    expect(await avatarUrl({ kind: "jellyfin", baseUrl: "", token: "", userId: "", serverId: "", serverName: "S", userName: "A" })).toBeNull();
  });
});
