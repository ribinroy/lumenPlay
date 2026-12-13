import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("../src/api/plex", async (orig) => ({
  ...(await orig<typeof import("../src/api/plex")>()),
  createPin: vi.fn(), pinToken: vi.fn(), servers: vi.fn(), reachableUri: vi.fn(), accountName: vi.fn(),
}));
vi.mock("../src/api/jellyfin", async (orig) => ({
  ...(await orig<typeof import("../src/api/jellyfin")>()),
  publicInfo: vi.fn(), quickConnectInitiate: vi.fn(), quickConnectApproved: vi.fn(), authenticateWithQuickConnect: vi.fn(), authenticateByName: vi.fn(),
}));

import * as plex from "../src/api/plex";
import * as jf from "../src/api/jellyfin";
import { SignIn, type SignInOptions } from "../src/signIn";
import { HttpError } from "../src/http";

const m = <T extends (...a: never[]) => unknown>(f: T) => f as unknown as ReturnType<typeof vi.fn>;
const JF_INFO = { id: "srv1", name: "Thia", product: "Jellyfin Server", version: "10.10.0", url: "http://192.168.0.20:8096" };
const EMBY_INFO = { id: "e1", name: "Den", product: "Emby Server", version: "4.8.0", url: "http://192.168.0.30:8096" };
const ALL: SignInOptions = { offerPlex: true, offerJf: true, offerEmby: true, fixedJf: null };

function flows(opts: Partial<SignInOptions> = {}, demo = false) {
  const save = vi.fn();
  const changes = vi.fn();
  const s = new SignIn({ identity: { product: "LumenPlay", version: "t", deviceName: "t", deviceId: "d" }, store: { save } as never, demo }, { ...ALL, ...opts }, changes);
  return { s, save, changes };
}
const flush = async (ms = 0) => { await vi.advanceTimersByTimeAsync(ms); };

beforeEach(() => { vi.useFakeTimers(); vi.clearAllMocks(); });
afterEach(() => { vi.useRealTimers(); });

describe("SignIn: Plex PIN (plex.tv/link)", () => {
  it("shows the code, polls it, then saves the one server and says who signed in", async () => {
    const { s, save, changes } = flows();
    m(plex.createPin).mockResolvedValue({ id: 7, code: "AB12", expiresAt: 0 });
    m(plex.pinToken).mockResolvedValueOnce(null).mockResolvedValueOnce("acct");
    m(plex.servers).mockResolvedValue([{ name: "Home", machineId: "mid", token: "srvtok", uris: ["http://192.168.0.5:32400"] }]);
    m(plex.reachableUri).mockResolvedValue("http://192.168.0.5:32400");
    m(plex.accountName).mockResolvedValue("Ribin");
    s.plexStart();
    expect(s.plex).toEqual({ t: "loading" });
    await flush();
    expect(s.plex).toMatchObject({ t: "code", code: "AB12" });
    await flush(2000); // first poll: not yet
    expect(s.plex.t).toBe("code");
    await flush(2000); // approved
    expect(s.plex).toEqual({ t: "success", user: "Ribin", detail: "Home" });
    expect(save).toHaveBeenCalledWith({ kind: "plex", baseUrl: "http://192.168.0.5:32400", token: "srvtok", machineId: "mid", serverName: "Home", userName: "Ribin", accountToken: "acct" });
    expect(changes).toHaveBeenCalled();
  });

  it("several servers: a pick, then the picked one is saved", async () => {
    const { s, save } = flows();
    const two = [{ name: "A", machineId: "a", token: "ta", uris: ["http://10.0.0.1:32400"] }, { name: "B", machineId: "b", token: "tb", uris: ["http://10.0.0.2:32400"] }];
    m(plex.createPin).mockResolvedValue({ id: 1, code: "ZZZZ", expiresAt: 0 });
    m(plex.pinToken).mockResolvedValue("acct");
    m(plex.servers).mockResolvedValue(two);
    m(plex.reachableUri).mockResolvedValue("http://10.0.0.2:32400");
    m(plex.accountName).mockResolvedValue("Ribin");
    s.plexStart();
    await flush(2000);
    expect(s.plex).toEqual({ t: "pick", servers: two });
    await s.plexPick(two[1]);
    expect(s.plex).toEqual({ t: "success", user: "Ribin", detail: "B" });
    expect(save.mock.calls[0][0]).toMatchObject({ machineId: "b", token: "tb" });
  });

  it("plex.tv unreachable → an error with Try again; a refused poll ends it too", async () => {
    const { s } = flows();
    m(plex.createPin).mockRejectedValue(new TypeError("offline"));
    s.plexStart();
    await flush();
    expect(s.plex).toEqual({ t: "error", message: "Couldn't reach plex.tv — check the connection.", retry: true });
    m(plex.createPin).mockResolvedValue({ id: 1, code: "QQQQ", expiresAt: 0 });
    m(plex.pinToken).mockRejectedValue(new HttpError(401, "nope"));
    s.plexStart();
    await flush(2000);
    expect(s.plex).toMatchObject({ t: "error", retry: true });
  });

  it("cancelled (or the screen gone): a late answer changes nothing", async () => {
    const { s, save } = flows();
    m(plex.createPin).mockResolvedValue({ id: 1, code: "QQQQ", expiresAt: 0 });
    m(plex.pinToken).mockResolvedValue("acct");
    s.plexStart();
    await flush();
    s.plexCancel();
    await flush(4000);
    expect(s.plex).toEqual({ t: "idle" });
    expect(plex.servers).not.toHaveBeenCalled();
    expect(save).not.toHaveBeenCalled();
  });
});

describe("SignIn: Jellyfin Quick Connect", () => {
  it("checks the server, shows the code, saves the sign-in where the server answered once approved", async () => {
    const { s, save } = flows();
    m(jf.publicInfo).mockResolvedValue(JF_INFO);
    m(jf.quickConnectInitiate).mockResolvedValue({ code: "123456", secret: "sec" });
    m(jf.quickConnectApproved).mockResolvedValueOnce(false).mockResolvedValueOnce(true);
    m(jf.authenticateWithQuickConnect).mockResolvedValue({ token: "tok", userId: "u1", userName: "Ribin", serverId: "" });
    s.jfStart("http://192.168.0.20:8096");
    await flush();
    expect(s.jf).toMatchObject({ t: "code", code: "123456" });
    await flush(4000);
    expect(s.jf).toEqual({ t: "success", user: "Ribin", detail: "Thia · progress syncs" });
    expect(save).toHaveBeenCalledWith({ kind: "jellyfin", baseUrl: "http://192.168.0.20:8096", token: "tok", userId: "u1", userName: "Ribin", serverId: "srv1", serverName: "Thia" });
  });

  it("an Emby server, Quick Connect off, no answer: each says so", async () => {
    const { s } = flows();
    m(jf.publicInfo).mockResolvedValueOnce(EMBY_INFO);
    s.jfStart("http://192.168.0.30:8096");
    await flush();
    expect(s.jf).toEqual({ t: "error", message: "That's an Emby server — go back and choose Connect Emby.", retry: false });
    m(jf.publicInfo).mockResolvedValue(JF_INFO);
    m(jf.quickConnectInitiate).mockRejectedValue(new Error("Quick Connect is turned off"));
    s.jfStart("http://192.168.0.20:8096");
    await flush();
    expect(s.jf).toMatchObject({ t: "error", message: "Quick Connect is off on this server — turn it on in Dashboard → General.", retry: true });
    m(jf.publicInfo).mockRejectedValue(new TypeError("down"));
    s.jfStart("http://192.168.0.20:8096");
    await flush();
    expect(s.jf).toMatchObject({ t: "error", message: "This server isn't answering.", retry: true });
  });

  it("a typed address: checked, added, selected and its code started; bad ones are refused", async () => {
    const { s } = flows();
    expect(await s.jfAddManual("not a url ::")).toBe("That doesn't look like a server address.");
    m(jf.publicInfo).mockRejectedValueOnce(new TypeError("down"));
    expect(await s.jfAddManual("192.168.0.99:8096")).toBe("No Jellyfin server answered at http://192.168.0.99:8096.");
    m(jf.publicInfo).mockResolvedValueOnce(EMBY_INFO);
    expect(await s.jfAddManual("192.168.0.30:8096")).toBe("That's an Emby server — go back and choose Connect Emby.");
    m(jf.publicInfo).mockResolvedValue(JF_INFO);
    m(jf.quickConnectInitiate).mockResolvedValue({ code: "654321", secret: "s" });
    m(jf.quickConnectApproved).mockResolvedValue(false);
    expect(await s.jfAddManual("192.168.0.20:8096")).toBeNull();
    expect(s.disc.selected).toBe("http://192.168.0.20:8096");
    expect(s.jfServers().map((x) => x.name)).toEqual(["Thia"]);
    await flush();
    expect(s.jf).toMatchObject({ t: "code", code: "654321" });
    s.destroy();
  });

  it("user name + password: to the known server, else with its address; the password is never stored", async () => {
    const { s, save } = flows();
    m(jf.publicInfo).mockResolvedValue(JF_INFO);
    m(jf.authenticateByName).mockResolvedValue({ token: "tok", userId: "u1", userName: "Ribin", serverId: "srv1" });
    expect(await s.jfPasswordForm(["", "user", "pw"])).toBe("Enter the server address, e.g. 192.168.0.20:8096.");
    expect(await s.jfPasswordForm(["192.168.0.20:8096", "  ", "pw"])).toBe("Enter your Jellyfin user name.");
    expect(await s.jfPasswordForm(["192.168.0.20:8096", " ribin ", "secret"])).toBeNull();
    expect(jf.authenticateByName).toHaveBeenCalledWith("jellyfin", "http://192.168.0.20:8096", expect.anything(), "ribin", "secret");
    expect(s.jf).toEqual({ t: "success", user: "Ribin", detail: "Thia · progress syncs" });
    expect(JSON.stringify(save.mock.calls)).not.toContain("secret");
    // a server already known (fixed): only user + password
    const f = flows({ fixedJf: "http://192.168.0.20:8096" });
    expect(f.s.knownJf()).toBe("http://192.168.0.20:8096");
    expect(await f.s.jfPasswordForm(["ribin", "secret"])).toBeNull();
    m(jf.authenticateByName).mockRejectedValueOnce(new Error("Wrong user name or password."));
    expect(await f.s.jfPasswordForm(["ribin", "nope"])).toBe("Wrong user name or password.");
  });
});

describe("SignIn: Emby (address + user + password)", () => {
  it("signs in to an Emby server, refuses a Jellyfin one", async () => {
    const { s, save } = flows();
    expect(await s.embyConnect(["", "u", "p"])).toBe("Enter the server address, e.g. 192.168.0.20:8096.");
    expect(await s.embyConnect(["192.168.0.30:8096", " ", "p"])).toBe("Enter your Emby user name.");
    m(jf.publicInfo).mockResolvedValueOnce(JF_INFO);
    expect(await s.embyConnect(["192.168.0.20:8096", "u", "p"])).toBe("That's a Jellyfin server — go back and choose Connect Jellyfin.");
    m(jf.publicInfo).mockResolvedValue(EMBY_INFO);
    m(jf.authenticateByName).mockResolvedValue({ token: "et", userId: "eu", userName: "Ribin", serverId: "" });
    expect(await s.embyConnect(["192.168.0.30:8096", "ribin", "pw"])).toBeNull();
    expect(save).toHaveBeenCalledWith({ kind: "emby", baseUrl: "http://192.168.0.30:8096", token: "et", userId: "eu", userName: "Ribin", serverId: "e1", serverName: "Den" });
    m(jf.authenticateByName).mockRejectedValueOnce(new HttpError(401, "HTTP 401"));
    expect(await s.embyConnect(["192.168.0.30:8096", "ribin", "bad"])).toBe("Emby sign-in failed.");
  });
});

describe("SignIn: discovery, codes, demo", () => {
  it("demo: fictional server and codes, nothing on the network", async () => {
    const { s } = flows({}, true);
    s.discover(false);
    await flush(500);
    expect(s.disc).toEqual({ searching: false, servers: [{ name: "Media Room", url: "http://192.168.0.20:8096", address: "192.168.0.20:8096", emby: false }], selected: "http://192.168.0.20:8096" });
    expect(s.jf.t).toBe("idle"); // not asked to start
    s.newCodes();
    await flush(500);
    expect(s.plex).toMatchObject({ t: "code", code: "N687" });
    expect(s.jf).toMatchObject({ t: "code", code: "427143" });
    expect(await s.jfPasswordForm(["u", "p"])).toBe("Demo mode: nothing is signed in.");
    expect(plex.createPin).not.toHaveBeenCalled();
    expect(jf.publicInfo).not.toHaveBeenCalled();
  });

  it("a fixed server: no search; Get new codes starts its code; leaving stops what isn't signed in", async () => {
    const { s } = flows({ fixedJf: "http://jf.example:8096", offerPlex: false }, true);
    s.discover(false);
    expect(s.disc.selected).toBe("http://jf.example:8096");
    expect(s.jf.t).toBe("idle");
    s.newCodes();
    expect(s.plex.t).toBe("idle"); // not offered
    await flush(500);
    expect(s.jf.t).toBe("code");
    s.cancelUnfinished();
    expect(s.jf.t).toBe("idle");
  });

  it("destroyed: no more changes reported", async () => {
    const { s, changes } = flows({}, true);
    s.plexStart();
    const n = changes.mock.calls.length;
    s.destroy();
    await flush(1000);
    expect(changes.mock.calls.length).toBe(n);
    expect(s.plex.t).toBe("loading");
  });
});
