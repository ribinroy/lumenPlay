import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { json } from "../src/http";
import { onlineRows } from "../src/homeLoad";
import type { Row } from "../src/library";
import type { MediaItem } from "../src/model";
import { noServerMessage } from "../src/playback";
import { forceSignedOut, isSignedOut, resetAuth, setAuthServers, signedOutMessage, signedOutServers, signedOutTitle } from "../src/serverAuth";
import { isOffline, isUnreachable, offlineKinds, resetOffline } from "../src/serverOffline";
import { homeScreen } from "../src/screens/home";

const JF = "http://192.168.0.20:8096";
const PLEX = "http://192.168.0.21:32400";
const JF_KEY = "jellyfin:srv1";
const jfHeaders = { "X-Emby-Token": "T1" };

/** fetch answering every request with [status] (and recording the URLs). */
function answer(status: number): string[] {
  const urls: string[] = [];
  vi.stubGlobal("fetch", vi.fn(async (url: string) => {
    urls.push(url);
    return new Response(status === 204 ? null : "{}", { status, headers: { "Content-Type": "application/json" } });
  }));
  return urls;
}
const get = (path: string, headers: Record<string, string> = jfHeaders, base = JF) => json(`${base}${path}`, { headers }).catch(() => null);

beforeEach(() => {
  resetAuth(); resetOffline();
  setAuthServers([{ key: JF_KEY, kind: "jellyfin", baseUrl: JF, token: "T1" }, { key: "plex:m1", kind: "plex", baseUrl: PLEX, token: "P1" }]);
});
afterEach(() => { vi.unstubAllGlobals(); resetAuth(); resetOffline(); try { localStorage.clear(); } catch { /* none */ } });

describe("signed-out detection through http.ts (fetch fakes)", () => {
  it("one 401 on the Views call signs Jellyfin out; it leaves the listings but isn't offline", async () => {
    answer(401);
    await get("/Users/u1/Views");
    expect(isSignedOut(JF_KEY)).toBe(true);
    expect(isOffline("jellyfin")).toBe(true); // left out of every listing …
    expect(isUnreachable("jellyfin")).toBe(false); // … but not the header's offline cross
  });

  it("two Resume 401s in a row sign out; one doesn't", async () => {
    answer(401);
    await get("/Users/u1/Items/Resume");
    expect(isSignedOut(JF_KEY)).toBe(false);
    await get("/Users/u1/Items/Resume");
    expect(isSignedOut(JF_KEY)).toBe(true);
  });

  it("403, images, writes and requests without a token never count", async () => {
    answer(403);
    for (let i = 0; i < 3; i++) await get("/Users/u1/Views");
    answer(401);
    for (let i = 0; i < 3; i++) await get("/Items/a/Images/Primary");
    for (let i = 0; i < 3; i++) await json(`${JF}/Users/u1/FavoriteItems/a`, { method: "POST", headers: jfHeaders }).catch(() => null);
    for (let i = 0; i < 3; i++) await get("/Users/u1/Views", {});
    expect(isSignedOut(JF_KEY)).toBe(false);
  });

  it("a later 2xx brings it back; another host is never looked at", async () => {
    answer(401);
    await get("/Users/u1/Views", jfHeaders, "http://192.168.0.99:8096");
    expect(isSignedOut(JF_KEY)).toBe(false);
    await get("/Users/u1/Views");
    expect(isSignedOut(JF_KEY)).toBe(true);
    answer(200);
    await get("/Users/u1/Views");
    expect(isSignedOut(JF_KEY)).toBe(false);
    expect(offlineKinds()).toEqual([]);
  });

  it("Plex: a 401 on /library/sections (token in the headers) signs out", async () => {
    answer(401);
    await get("/library/sections", { "X-Plex-Token": "P1" }, PLEX);
    expect(isSignedOut("plex:m1")).toBe(true);
  });

  it("signing in again (a new token) clears it; a removed server is forgotten", async () => {
    answer(401);
    await get("/Users/u1/Views");
    expect(isSignedOut(JF_KEY)).toBe(true);
    setAuthServers([{ key: JF_KEY, kind: "jellyfin", baseUrl: JF, token: "T1" }]);
    expect(isSignedOut(JF_KEY)).toBe(true);
    setAuthServers([{ key: JF_KEY, kind: "jellyfin", baseUrl: JF, token: "T2" }]);
    expect(isSignedOut(JF_KEY)).toBe(false);
    await get("/Users/u1/Views");
    expect(isSignedOut(JF_KEY)).toBe(true);
    setAuthServers([]);
    expect(isSignedOut(JF_KEY)).toBe(false);
  });

  it("a base path prefix is stripped", async () => {
    setAuthServers([{ key: JF_KEY, kind: "jellyfin", baseUrl: `${JF}/jellyfin`, token: "T1" }]);
    answer(401);
    await get("/jellyfin/Users/u1/Views");
    expect(isSignedOut(JF_KEY)).toBe(true);
  });
});

const it_ = (kind: "plex" | "jellyfin", id: string, title: string): MediaItem =>
  ({ key: `${kind}:s:${id}`, kind, serverId: "s", serverName: kind === "plex" ? "Home Server" : "Media Room", id, type: "movie", title, providerIds: {} });

describe("Home while a server is signed out", () => {
  it("its cards leave the rows (cached ones too); a merged title keeps the other copy", () => {
    const dune = { ...it_("jellyfin", "j1", "Dune"), versions: [it_("jellyfin", "j1", "Dune"), it_("plex", "p1", "Dune")], alsoOn: ["plex" as const] };
    const rows: Row[] = [
      { id: "continue_watching", title: "Continue Watching", items: [dune, it_("jellyfin", "j2", "Heat")] } as Row,
      { id: "recently_added", title: "Recently Added", items: [it_("jellyfin", "j3", "Arrival")] } as Row,
    ];
    forceSignedOut([JF_KEY]);
    const out = onlineRows(rows);
    expect(out.length).toBe(1);
    expect(out[0].items.map((i) => i.key)).toEqual(["plex:s:p1"]);
  });

  it("banner title / message wording; names from the sign-ins", () => {
    expect(signedOutTitle(["Media Room"])).toBe("Media Room: sign in again");
    expect(signedOutTitle(["Home Server", "Media Room"])).toBe("Home Server and Media Room: sign in again");
    expect(signedOutMessage("Media Room")).toBe("Media Room: sign in again in Settings → Servers.");
    const cfgs = [
      { kind: "plex" as const, baseUrl: PLEX, token: "", machineId: "m1", serverName: "Home Server", userName: "A" },
      { kind: "jellyfin" as const, baseUrl: JF, token: "", userId: "u", serverId: "srv1", serverName: "", userName: "A" },
    ];
    expect(signedOutServers(cfgs, ["jellyfin"])).toEqual([{ kind: "jellyfin", name: "Jellyfin" }]);
    expect(signedOutServers(cfgs, [])).toEqual([]);
  });

  it("Play on a signed-out server says to sign in again", () => {
    forceSignedOut(["jellyfin:s"]);
    expect(noServerMessage(it_("jellyfin", "j1", "Dune"))).toBe("Media Room: sign in again in Settings → Servers.");
  });

  it("the banner shows (demo `signedout=jellyfin`), Up from the first row focuses it, OK opens Settings → Servers + the sign-in", async () => {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo&signedout=jellyfin");
    app.reset(homeScreen(app));
    await new Promise((r) => setTimeout(r, 400));
    const banner = root.querySelector(".signout-banner") as HTMLElement;
    expect(banner.classList.contains("on")).toBe(true);
    expect(banner.querySelector("b")?.textContent).toBe("Media Room: sign in again");
    expect(banner.querySelector("span")?.textContent).toBe("Its titles are hidden until you do.");
    // the avatar carries the signed-out mark
    expect(root.querySelector(".hdr-user-jf")?.classList.contains("signed-out")).toBe(true);
    expect(root.querySelector(".hdr-user-jf")?.classList.contains("offline")).toBe(false);
    app.dispatch("up", false);
    expect(root.querySelector(".signout-btn")?.classList.contains("focused")).toBe(true);
    app.dispatch("down", false);
    expect(root.querySelector(".home .pcard.focused")).not.toBeNull();
    app.dispatch("up", false);
    app.dispatch("ok", false);
    expect(app.depth).toBe(3); // Home · Settings (Servers, Media Room's tab) · the sign-in
    app.pop();
    await new Promise((r) => setTimeout(r, 50));
    expect(root.querySelector(".srv-tab.selected")?.getAttribute("data-tab")).toBe("jellyfin");
    expect(root.querySelector(".status-pill span")?.textContent).toBe("Signed out — sign in again");
    expect(Array.prototype.map.call(root.querySelectorAll(".srv-actions2 .pill-btn"), (b: HTMLElement) => b.textContent)[0]).toBe("Sign in again");
    app.unwatchOffline(); app.unwatchAuth();
  });
});
