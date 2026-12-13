import { afterEach, describe, expect, it, vi } from "vitest";
import { localIp, scanForServers } from "../src/discover";
import { blockedByPage, blockedReason, isLoopback, isPrivateHost, pageAwareUrl, plexBlocked, reachableFromPage } from "../src/mixedContent";
import { blockedNote, blockedNoteFor } from "../src/browserNotes";

const HTTPS = { protocol: "https:" };
const HTTP = { protocol: "http:" };
const FILE = { protocol: "file:" }; // the TV packages

describe("blocked servers on an https page (browser build)", () => {
  it("blocks http servers only from https pages, never loopback", () => {
    expect(blockedByPage("http://192.168.0.20:8096", HTTPS)).toBe(true);
    expect(blockedByPage("http://jf.example.com", HTTPS)).toBe(true);
    expect(blockedByPage("https://jf.example.com", HTTPS)).toBe(false);
    expect(blockedByPage("http://localhost:8096", HTTPS)).toBe(false);
    expect(blockedByPage("http://127.0.0.1:8096", HTTPS)).toBe(false);
    expect(blockedByPage("http://[::1]:8096", HTTPS)).toBe(false);
    expect(blockedByPage("http://192.168.0.20:8096", HTTP)).toBe(false);
    expect(blockedByPage("http://192.168.0.20:8096", FILE)).toBe(false);
  });

  it("explains a failed fetch only when the browser is the likely reason", () => {
    const net = new TypeError("Failed to fetch");
    expect(blockedReason("http://192.168.0.20:8096", net, HTTPS)).toBe("http");
    expect(blockedReason("http://192.168.0.20:8096", new Error("timeout"), HTTPS)).toBe("http"); // never even tried
    expect(blockedReason("https://192.168.0.20:8920", net, HTTPS)).toBe("local"); // Local Network Access / certificate
    expect(blockedReason("https://nas.local:8920", net, HTTPS)).toBe("local");
    expect(blockedReason("https://192.168.0.20:8920", new Error("HTTP 500"), HTTPS)).toBeNull();
    expect(blockedReason("https://jf.example.com", net, HTTPS)).toBeNull(); // a public server that's down
    expect(blockedReason("https://192.168.0.20:8920", net, HTTP)).toBeNull();
    expect(blockedReason("http://192.168.0.20:8096", net, FILE)).toBeNull();
  });

  it("knows home-network and loopback hosts", () => {
    expect(isLoopback("localhost")).toBe(true);
    expect(isLoopback("127.0.0.53")).toBe(true);
    expect(isLoopback("192.168.0.1")).toBe(false);
    expect(isPrivateHost("10.1.2.3")).toBe(true);
    expect(isPrivateHost("169.254.10.2")).toBe(true);
    expect(isPrivateHost("nas.local")).toBe(true);
    expect(isPrivateHost("192-168-0-20.0123abcd.plex.direct")).toBe(true);
    expect(isPrivateHost("85-10-1-2.0123abcd.plex.direct")).toBe(false);
    expect(isPrivateHost("jf.example.com")).toBe(false);
  });

  it("defaults a bare host name to https on an https page, addresses on the network to http", () => {
    expect(pageAwareUrl("jf.example.com", HTTPS)).toBe("https://jf.example.com");
    expect(pageAwareUrl("192.168.0.20:8096", HTTPS)).toBe("http://192.168.0.20:8096");
    expect(pageAwareUrl("nas.local:8096", HTTPS)).toBe("http://nas.local:8096");
    expect(pageAwareUrl("http://jf.example.com", HTTPS)).toBe("http://jf.example.com");
    expect(pageAwareUrl("jf.example.com", FILE)).toBe("https://jf.example.com"); // TVs too: http only on the home network (http.ts normalizeUrl)
    expect(pageAwareUrl("nas:8096", FILE)).toBe("http://nas:8096");
    expect(pageAwareUrl("  ", HTTPS)).toBeNull();
  });

  it("tries only the Plex connections an https page may use", () => {
    const uris = ["http://192.168.0.20:32400", "https://192-168-0-20.abc.plex.direct:32400", "https://85-1-2-3.abc.plex.direct:32400"];
    expect(reachableFromPage(uris, HTTPS)).toEqual(uris.slice(1));
    expect(reachableFromPage(uris, FILE)).toEqual(uris);
    expect(plexBlocked(["http://192.168.0.20:32400"], HTTPS)).toBe("http");
    expect(plexBlocked(uris.slice(0, 2), HTTPS)).toBe("local");
    expect(plexBlocked(["https://85-1-2-3.abc.plex.direct:32400"], HTTPS)).toBeNull();
    expect(plexBlocked(uris, FILE)).toBeNull();
  });

  it("the note says why and how to fix it", () => {
    const n = blockedNote("http");
    expect(n.className).toBe("blocked-note");
    expect(n.textContent).toContain("http servers");
    expect(n.querySelectorAll("li")).toHaveLength(3);
    expect(n.textContent).toContain("reverse proxy");
    expect(blockedNote("local").textContent).toContain("local network access");
    // jsdom's page is http://localhost: nothing is blocked there
    expect(blockedNoteFor("http://192.168.0.20:8096", new TypeError("x"))).toBeNull();
  });
});

describe("no LAN scan in a web browser", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("localIp is null on the browser platform, whatever the page offers", async () => {
    const win = { webapis: { network: { getIp: () => "192.168.0.50" } } } as unknown as Window;
    expect(await localIp(win, "browser")).toBeNull();
    expect(await localIp(win, "tizen")).toBe("192.168.0.50"); // the TV path is unchanged
  });

  it("scanForServers probes nothing and reports no network", async () => {
    const fetchSpy = vi.fn(() => Promise.reject(new TypeError("must not be called")));
    vi.stubGlobal("fetch", fetchSpy);
    const found = vi.fn();
    const noNet = vi.fn();
    await scanForServers(found, noNet).done; // jsdom = the "browser" platform
    expect(noNet).toHaveBeenCalledTimes(1);
    expect(found).not.toHaveBeenCalled();
    expect(fetchSpy).not.toHaveBeenCalled();
  });
});
