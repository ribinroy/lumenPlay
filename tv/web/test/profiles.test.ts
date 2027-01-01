/** Switching between the people of a household: what each sees and keeps, PINs, sign-ins, Kids, the launch. Fakes only. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
vi.mock("../src/api/jellyfin", async (orig) => ({
  ...(await orig<typeof import("../src/api/jellyfin")>()),
  quickConnectInitiate: vi.fn(), quickConnectApproved: vi.fn(), authenticateWithQuickConnect: vi.fn(), authenticateByName: vi.fn(),
}));
import * as jf from "../src/api/jellyfin";
import { App } from "../src/app";
import { favoritesBook, resetFavorites } from "../src/favoritesStore";
import { homeCacheTag } from "../src/homeLoad";
import { kidsActive, kidsBase, kidsConfig, KIDS_KEY, memoryKids, removeKids, setKidsActive, setUpKids, useKids } from "../src/kidsState";
import { Profiles, useProfileServers } from "../src/profileManager";
import { activeProfile, OWNER, setActiveProfile, setProfileCount } from "../src/profileScope";
import { profileServers, WrongPin, type ProfileServers } from "../src/profileServers";
import { ProfileStore } from "../src/profileStore";
import { decodeProfiles, parseHomeUsers, PROFILE_COPY } from "../src/profiles";
import { rememberChoice, savedChoice } from "../src/savedSubtitles";
import { startProfiles, whoIsWatchingScreen } from "../src/screens/whoIsWatching";
import { settingsScreen } from "../src/screens/settings";
import { resetAuth, signedOutKeys } from "../src/serverAuth";
import { pickedLanguages, rememberLanguage } from "../src/showLanguage";
import { memoryKV, Store, type JellyfinLikeConfig, type PlexConfig } from "../src/store";
import { rememberedVersion, rememberVersion } from "../src/versionChoices";

/* eslint-disable @typescript-eslint/no-explicit-any */
const m = (f: unknown) => f as ReturnType<typeof vi.fn>;
const PLEX: PlexConfig = { kind: "plex", baseUrl: "http://plex.test", token: "OWNER-PLEX", machineId: "pm", serverName: "Home", userName: "Alex", accountToken: "OWNER-ACCOUNT" };
const JF: JellyfinLikeConfig = { kind: "jellyfin", baseUrl: "http://jf.test", token: "OWNER-JF", userId: "jalex", serverId: "js", serverName: "Den", userName: "alex" };
const EMBY: JellyfinLikeConfig = { ...JF, kind: "emby", baseUrl: "http://emby.test", token: "OWNER-EMBY", userId: "ealex", serverId: "es" };
const ID = { product: "LumenPlay", version: "1", deviceName: "d", deviceId: "d" };
const text = (app: App) => app.top!.el.textContent || "";
const flush = async () => { for (let i = 0; i < 40; i++) await Promise.resolve(); await new Promise((r) => setTimeout(r, 0)); };

function fakes(): ProfileServers {
  return {
    plexHome: vi.fn(async () => ({ uuid: "u1", usernames: {}, users: [
      { kind: "plex" as const, id: "u1", name: "Alex" }, { kind: "plex" as const, id: "u2", name: "Sam" }, { kind: "plex" as const, id: "u3", name: "Mia", needsPin: true }] })),
    plexSwitch: vi.fn(async (_c, u, pin) => { if (u.needsPin && pin !== "1234") throw new WrongPin(); return { token: `${u.name}-PLEX`, accountToken: `${u.name}-ACCOUNT`, userName: u.name }; }),
    publicUsers: vi.fn(async (c) => (c.kind === "jellyfin" ? [{ kind: "jellyfin" as const, id: "jsam", name: "sam" }, { kind: "jellyfin" as const, id: "jravi", name: "Ravi" }] : [])),
    works: vi.fn(async () => "yes" as const),
  };
}
let app: App, people: Profiles, servers: ProfileServers;
const who = (id: string) => people.find(id)!;
const tokens = () => app.store.servers().map((c) => c.token);
const everything = () => Object.keys(localStorage).map((k) => `${k}=${localStorage.getItem(k)}`).join("\n");

beforeEach(async () => {
  localStorage.clear(); sessionStorage.clear();
  setActiveProfile(OWNER); setProfileCount(1); resetAuth(); resetFavorites(); useKids(memoryKids());
  vi.stubGlobal("fetch", vi.fn(async () => new Response("{}", { status: 200 })));
  app = new App(document.createElement("div"), "");
  app.store.save(PLEX); app.store.save(JF);
  servers = fakes();
  people = useProfileServers(app, servers);
  await people.refresh();
  for (const f of [jf.quickConnectInitiate, jf.quickConnectApproved, jf.authenticateWithQuickConnect, jf.authenticateByName]) m(f).mockReset();
});
afterEach(() => { app.reset({ el: document.createElement("div"), action: () => true }); vi.useRealTimers(); vi.unstubAllGlobals(); useKids(null); setActiveProfile(OWNER); setProfileCount(1); });
const signInSam = async () => { expect(await people.select(who("p:u2"))).toMatchObject({ t: "signIn", kind: "jellyfin" }); return people.signedIn("jellyfin", { token: "SAM-JF", userId: "jsam", userName: "sam" }); };

describe("who there is", () => {
  it("Plex Home and Jellyfin users as one list, kept for the next start", () => {
    expect(people.list.map((p) => p.id)).toEqual([OWNER, "p:u2", "p:u3", "j:jravi"]);
    expect(app.store.people.list()).toEqual(people.list);
    expect(decodeProfiles("{broken")).toEqual([]);
  });
  it("a server that doesn't answer keeps its people", async () => {
    m(servers.plexHome).mockRejectedValue(new Error("down")); m(servers.publicUsers).mockRejectedValue(new Error("down"));
    await people.refresh();
    expect(people.list.map((p) => p.id)).toEqual([OWNER, "p:u2", "p:u3", "j:jravi"]);
  });
  it("one user: no list kept, no question, nothing stored differently", async () => {
    m(servers.plexHome).mockResolvedValue({ uuid: "u1", users: [], usernames: {} }); m(servers.publicUsers).mockResolvedValue([]);
    await people.refresh();
    expect(people.several).toBe(false);
    expect(people.start(false)).toBe(false);
    expect(tokens()).toEqual(["OWNER-PLEX", "OWNER-JF"]);
    expect(Object.keys(localStorage).filter((k) => /profile/i.test(k))).toEqual([]);
    expect(homeCacheTag([{ kind: "plex", serverId: "pm" } as any])).toBe("plex:pm");
  });
});

describe("switching", () => {
  it("to a Plex Home user and their Jellyfin user: their sign-ins, then Jellyfin without asking again", async () => {
    expect(await signInSam()).toEqual({ t: "done" });
    expect(tokens()).toEqual(["Sam-PLEX", "SAM-JF"]);
    expect((app.store.servers()[1] as JellyfinLikeConfig).userId).toBe("jsam");
    expect(app.store.servers()[1].baseUrl).toBe(JF.baseUrl);
    await people.select(who(OWNER));
    expect(tokens()).toEqual(["OWNER-PLEX", "OWNER-JF"]);
    expect(await people.select(who("p:u2"))).toEqual({ t: "done" });
    expect(tokens()).toEqual(["Sam-PLEX", "SAM-JF"]);
    expect(servers.plexSwitch).toHaveBeenCalledTimes(1);
  });
  it("until everything is there the last person's servers stay", async () => {
    await people.select(who("p:u2"));
    expect(activeProfile()).toBe(OWNER);
    expect(tokens()).toEqual(["OWNER-PLEX", "OWNER-JF"]);
  });
  it("a server they have no user on isn't there", async () => {
    await people.select(who("j:jravi"));
    await people.signedIn("jellyfin", { token: "RAVI-JF", userId: "jravi", userName: "Ravi" });
    expect(tokens()).toEqual(["RAVI-JF"]);
  });
  it("a PIN: asked every time, and no Plex token of theirs is kept", async () => {
    expect(await people.select(who("p:u3"))).toEqual({ t: "pin", wrong: false });
    expect(await people.select(who("p:u3"), { pin: "9999" })).toEqual({ t: "pin", wrong: true });
    expect(activeProfile()).toBe(OWNER);
    expect(await people.select(who("p:u3"), { pin: "1234" })).toEqual({ t: "done" });
    expect(tokens()).toEqual(["Mia-PLEX"]);
    expect(everything()).not.toContain("Mia-");
    expect(everything()).not.toContain("1234");
    await people.select(who(OWNER));
    expect(await people.select(who("p:u3"))).toEqual({ t: "pin", wrong: false });
  });
  it("without Jellyfin, for now", async () => {
    await people.select(who("p:u2"));
    expect(people.canSkip()).toBe(true);
    expect(await people.skip("jellyfin")).toEqual({ t: "done" });
    expect(tokens()).toEqual(["Sam-PLEX"]);
    await people.select(who("j:jravi"));
    expect(people.canSkip()).toBe(false);
  });
  it("a refused sign-in is asked for again; no answer isn't a refusal", async () => {
    await signInSam();
    await people.select(who(OWNER));
    m(servers.works).mockResolvedValue("unknown");
    expect((await people.select(who("p:u2"))).t).toBe("done");
    m(servers.works).mockResolvedValue("no");
    expect((await people.select(who("p:u2"))).t).toBe("signIn");
  });
  it("plex.tv says no: words, and nobody is switched", async () => {
    m(servers.plexSwitch).mockRejectedValue(new Error("x"));
    expect(await people.select(who("p:u2"))).toEqual({ t: "failed", message: PROFILE_COPY.cantSwitch("Sam") });
    expect(activeProfile()).toBe(OWNER);
  });
  it("an older pick's answer doesn't count", async () => {
    const first = people.select(who("p:u2"));
    people.cancel();
    expect(await first).toEqual({ t: "gone" });
    expect(activeProfile()).toBe(OWNER);
  });
});

describe("what is whose", () => {
  it("version, subtitle, Home rows, requests and the Home tag stay with each person; other settings are shared", async () => {
    rememberVersion("t", "mine", false); rememberChoice("i", "s", { mode: "off" } as any);
    app.store.setSettings({ syncProgress: true, homeRows: [{ key: "continue", enabled: true }] });
    app.store.setRequestServer("mine");
    await signInSam();
    expect([rememberedVersion("t", false), savedChoice("i", "s"), app.store.requestServer()]).toEqual([null, null, null]);
    expect(homeCacheTag([{ kind: "plex", serverId: "pm" } as any])).toBe("plex:pm@p_u2");
    expect(app.store.settings().homeRows).toEqual([{ key: "continue", enabled: true }]); // theirs start as the owner's
    rememberVersion("t", "sams", false);
    app.store.setSettings({ ...app.store.settings(), syncProgress: false, homeRows: [{ key: "continue", enabled: false }] });
    expect(app.store.settings().homeRows![0].enabled).toBe(false);
    await people.select(who(OWNER));
    expect(rememberedVersion("t", false)).toBe("mine");
    expect(app.store.settings()).toMatchObject({ syncProgress: false, homeRows: [{ key: "continue", enabled: true }] });
    expect(app.store.requestServer()).toBe("mine");
  });
  it("the language picked for a show: each person's own, Kids' too; gone with the person", async () => {
    const show = { key: "k", id: "1", kind: "jellyfin", serverId: "js", type: "episode", title: "E", seriesTitle: "The Show", providerIds: {} } as any;
    rememberLanguage(show, { audio: { language: "jpn" } });
    await signInSam();
    expect(pickedLanguages(show)).toEqual({});
    rememberLanguage(show, { audio: { language: "fra" } });
    await setUpKids({ maxAge: 6, showUnrated: false }, "1234"); // (from Sam's)
    setKidsActive(true);
    expect(pickedLanguages(show)).toEqual({});
    rememberLanguage(show, { audio: { language: "deu" } });
    setKidsActive(false);
    expect(pickedLanguages(show).audio).toEqual({ language: "fra" });
    removeKids();
    await people.remove(who("p:u2"));
    expect(pickedLanguages(show).audio).toEqual({ language: "jpn" });
    expect(everything()).not.toContain("fra");
  });
  it("a setting changed by someone else doesn't touch the owner's Home rows", async () => {
    await signInSam();
    app.store.setSettings({ ...app.store.settings(), cardSize: "xl" });
    expect(Object.keys(localStorage).some((k) => k.indexOf("homeRows") >= 0)).toBe(false);
  });
  it("saved Home rows and hearts go at the switch", async () => {
    localStorage.setItem("lp.homeCache", "x");
    await signInSam();
    expect(localStorage.getItem("lp.homeCache")).toBeNull();
    expect(favoritesBook().servers).toEqual([]);
  });
  it("removing somebody deletes their sign-ins and everything of theirs", async () => {
    await signInSam();
    rememberVersion("t", "sams", false);
    expect(people.signedInHere(who("p:u2"))).toBe(true);
    await people.remove(who("p:u2"));
    expect(activeProfile()).toBe(OWNER);
    expect(tokens()).toEqual(["OWNER-PLEX", "OWNER-JF"]);
    expect(everything()).not.toMatch(/SAM-JF|Sam-PLEX|Sam-ACCOUNT|@p_u2/);
    expect(people.signedInHere(who("p:u2"))).toBe(false);
  });
  it("gone from Plex Home: their sign-ins go, and the owner is watching", async () => {
    await signInSam();
    people.onGone = vi.fn();
    m(servers.plexHome).mockResolvedValue({ uuid: "u1", users: [], usernames: {} });
    await people.refresh();
    expect(activeProfile()).toBe(OWNER);
    expect(people.onGone).toHaveBeenCalled();
    expect(everything()).not.toMatch(/Sam-PLEX|@p_u2/);
  });
  it("signed out of a server, or another one there: nobody's old token stays", async () => {
    await signInSam();
    await people.select(who(OWNER));
    app.store.save({ ...JF, serverId: "other" });
    expect(everything()).not.toContain("SAM-JF");
    expect(everything()).toContain("Sam-PLEX");
    app.store.remove("plex"); app.store.remove("jellyfin");
    expect(everything()).not.toMatch(/Sam-|OWNER-/);
  });
  it("Emby: each their own user too", async () => {
    app.store.save(EMBY);
    await flush();
    expect(await people.add("emby", { token: "NOOR-EMBY", userId: "enoor", userName: "Noor" })).toBeNull();
    expect(await people.select(who("e:enoor"))).toEqual({ t: "done" });
    expect(tokens()).toEqual(["NOOR-EMBY"]);
    expect(await people.add("emby", { token: "x", userId: "ealex", userName: "alex" })).toContain("already");
  });
  it("browser: plex.tv account tokens live in the tab's session only", () => {
    const kv = memoryKV(), session = memoryKV(), s = new ProfileStore(kv, session);
    s.save("p:a", "plex", "plex:pm", { token: "S", accountToken: "ACCOUNT", userName: "A" });
    expect(kv.getItem("lumenplay.profileSignIns.v1@p_a")).not.toContain("ACCOUNT");
    expect(s.signIns("p:a", { plex: "plex:pm" }).plex).toEqual({ token: "S", accountToken: "ACCOUNT", userName: "A", server: "plex:pm" });
    expect(s.signIns("p:a", { plex: "plex:else" })).toEqual({});
    s.forget("p:a");
    expect(session.getItem("lumenplay.plexAccountToken@p_a")).toBeNull();
  });
});

describe("launch", () => {
  const again = () => { setActiveProfile(OWNER); app.store.watchAs(null); people = useProfileServers(app, servers); return people; };
  it("asks who is watching; or goes on as the last one, unless a PIN is needed", async () => {
    expect(again().start(false)).toBe(true);
    await signInSam();
    expect(again().start(false)).toBe(true);
    expect(again().start(true)).toBe(false);
    expect(tokens()).toEqual(["Sam-PLEX", "SAM-JF"]);
    await people.select(who("p:u3"), { pin: "1234" });
    expect(again().start(true)).toBe(true);
    expect(tokens()).toEqual(["OWNER-PLEX", "OWNER-JF"]);
  });
  it("a browser tab's reload isn't a launch", () => {
    const kv = memoryKV(), session = memoryKV(), s = new ProfileStore(kv, session);
    expect(s.last(true)).toBeNull();
    s.remember("p:a");
    expect(s.last(true)).toBe("p:a");
    expect(new ProfileStore(kv, memoryKV()).last(true)).toBeNull();
  });
  it("Kids stays on, with the servers it was set up with", async () => {
    await signInSam();
    await setUpKids({ maxAge: 6, showUnrated: false }, "4711");
    setKidsActive(true);
    expect(kidsBase()).toBe("p:u2");
    expect(again().start(false)).toBe(false);
    expect(kidsActive()).toBe(true);
    expect(tokens()).toEqual(["Sam-PLEX", "SAM-JF"]);
  });
});

describe("Kids", () => {
  const on = async () => { await setUpKids({ maxAge: 6, showUnrated: false }, "4711"); expect(people.toKids()).toBeNull(); };
  it("nobody gets past it without its PIN", async () => {
    await on();
    for (const p of people.list) expect(await people.select(p)).toEqual({ t: "kidsPin" });
    expect(kidsActive()).toBe(true);
    expect((await people.select(who("p:u3"), { leaveKids: true })).t).toBe("pin"); // theirs as well
    expect(kidsActive()).toBe(true);
    expect((await people.select(who("p:u3"), { leaveKids: true, pin: "1234" })).t).toBe("done");
    expect(kidsActive()).toBe(false);
  });
  it("started by someone else it shows the servers it was set up with", async () => {
    await on();
    await people.select(who(OWNER), { leaveKids: true });
    await signInSam();
    expect(people.toKids()).toBeNull();
    expect(tokens()).toEqual(["OWNER-PLEX", "OWNER-JF"]);
  });
  it("isn't set up by somebody with a PIN, and its people aren't removed under it", async () => {
    await signInSam(); await on();
    expect(await people.remove(who("p:u2"))).toContain("Kids");
    expect(people.signedInHere(who("p:u2"))).toBe(true);
    await people.select(who("p:u3"), { leaveKids: true, pin: "1234" });
    expect(people.noKids()).toBe(PROFILE_COPY.KIDS_PIN_PROFILE);
  });
  it("a setup from before there were people is the owner's", () => {
    const kv = memoryKids(); kv.setItem(KIDS_KEY, JSON.stringify({ maxAge: 6, showUnrated: false, pin: "x", active: true })); useKids(kv);
    expect(kidsConfig()!.broken).toBeUndefined();
    expect(kidsBase()).toBe(OWNER);
  });
});

describe("the screens", () => {
  const tile = (name: string) => Array.from(app.top!.el.querySelectorAll(".who-tile")).filter((t) => t.querySelector(".who-name")!.textContent === name)[0] as HTMLElement;
  const type = (digits: string) => { for (const d of digits) window.dispatchEvent(new KeyboardEvent("keydown", { keyCode: d.charCodeAt(0) } as any)); };
  it("at launch: Home isn't there before a pick; Back goes on as the owner", async () => {
    expect(startProfiles(app, false)).toBe(true);
    app.reset(whoIsWatchingScreen(app, true));
    expect(app.top!.gates).toBe(true);
    expect(text(app)).toContain("Sam");
    app.dispatch("back", false);
    await flush();
    expect(app.top!.el.classList.contains("home")).toBe(true);
    expect(activeProfile()).toBe(OWNER);
  });
  it("a PIN: wrong, then right, then Home", async () => {
    app.reset(whoIsWatchingScreen(app, true));
    app.click(tile("Mia"));
    await flush();
    expect(text(app)).toContain("Enter PIN for Mia");
    expect(text(app)).not.toContain("Forgot");
    type("1111"); await flush();
    expect(text(app)).toContain(PROFILE_COPY.WRONG_PIN);
    type("1234"); await flush();
    expect(app.top!.el.classList.contains("home")).toBe(true);
    expect(activeProfile()).toBe("p:u3");
  });
  it("a first Jellyfin sign-in with a code: only that person's approval counts", async () => {
    m(jf.quickConnectInitiate).mockResolvedValue({ secret: "s", code: "123456" });
    m(jf.quickConnectApproved).mockResolvedValue(true);
    m(jf.authenticateWithQuickConnect).mockResolvedValueOnce({ token: "OWNER-NEW", userId: "jalex", userName: "alex", serverId: "js" }).mockResolvedValue({ token: "RAVI-JF", userId: "jravi", userName: "Ravi", serverId: "js" });
    app.reset(whoIsWatchingScreen(app, true));
    app.click(tile("Ravi"));
    await flush();
    expect(text(app)).toContain("Sign in as Ravi on Jellyfin");
    expect(text(app)).toContain("123456");
    expect(text(app)).not.toContain("Continue without");
    await vi.waitFor(() => expect(text(app)).toContain(PROFILE_COPY.otherApproved("alex", "Ravi")), { timeout: 4000 });
    expect(app.store.ownerServers()[1].token).toBe("OWNER-NEW"); // (Jellyfin ended the one before)
    app.click(app.top!.el.querySelector('[data-role="again"]'));
    await vi.waitFor(() => expect(activeProfile()).toBe("j:jravi"), { timeout: 4000 });
    expect(app.top!.el.classList.contains("home")).toBe(true);
  }, 10_000);
  it("Settings: who, add, remove; another person doesn't sign servers in or out", async () => {
    app.reset(settingsScreen(app, "home"));
    for (const id of ["who", "who:add"]) expect(app.top!.el.querySelector(`[data-row="${id}"]`)).not.toBeNull();
    expect(text(app)).toContain("On launch");
    expect(app.top!.el.querySelector('[data-row="who:remove"]')).toBeNull();
    await signInSam();
    app.reset(settingsScreen(app, "home"));
    expect(app.top!.el.querySelector('[data-row="who:remove"]')).not.toBeNull();
    app.reset(settingsScreen(app, "servers"));
    expect(text(app)).not.toContain("Sign out");
    expect(text(app)).toContain("Alex connects and signs out of servers.");
  });
});

describe("the requests (plex.tv and the servers)", () => {
  const calls = () => m(fetch).mock.calls as Array<[string, RequestInit]>;
  const real = profileServers(ID);
  const answer = (f: (url: string) => [number, unknown]) => vi.stubGlobal("fetch", vi.fn(async (u: string) => { const [status, body] = f(u); return new Response(JSON.stringify(body), { status }); }));
  it("switch: the PIN in the body, tokens in headers, the server's own token for them", async () => {
    answer((u) => (/switch$/.test(u) ? [201, { authToken: "NEW" }] : [200, [{ clientIdentifier: "pm", accessToken: "SERVER" }]]));
    expect(await real.plexSwitch(PLEX, { kind: "plex", id: "u3", name: "Mia", needsPin: true }, "1234")).toEqual({ token: "SERVER", accountToken: "NEW", userName: "Mia" });
    const [url, req] = calls()[0];
    expect(url).toBe("https://plex.tv/api/v2/home/users/u3/switch");
    expect(req).toMatchObject({ method: "POST", body: "pin=1234", headers: { "X-Plex-Token": "OWNER-ACCOUNT" } });
    for (const [u] of calls()) expect(u).not.toMatch(/1234|NEW|OWNER/);
  });
  it("a refused PIN is a wrong PIN; the list takes https pictures only", async () => {
    answer((u) => [/switch$/.test(u) ? 403 : 200, {}]);
    await expect(real.plexSwitch(PLEX, { kind: "plex", id: "u3", name: "Mia" }, "1")).rejects.toBeInstanceOf(WrongPin);
    await expect(real.plexSwitch(PLEX, { kind: "plex", id: "u2", name: "Sam" })).rejects.not.toBeInstanceOf(WrongPin);
    expect(parseHomeUsers({ users: [{ uuid: "a", title: "A", thumb: "http://x/y", protected: true }, { title: "no id" }] }).users).toEqual([{ kind: "plex", id: "a", name: "A", needsPin: true }]);
  });
  it("trying a kept sign-in says nothing about the one in use", async () => {
    answer(() => [401, {}]);
    expect(await real.works({ ...JF, baseUrl: "http://192.168.0.5:8096" }, "OLD", "jsam")).toBe("no");
    expect(signedOutKeys()).toEqual([]);
    vi.stubGlobal("fetch", vi.fn(async () => { throw new TypeError("offline"); }));
    expect(await real.works({ ...JF, baseUrl: "http://192.168.0.5:8096" }, "OLD", "jsam")).toBe("unknown");
  });
});

it("a store nobody else uses reads and writes what it always did", () => {
  const kv = memoryKV(), s = new Store(kv, null);
  s.save(PLEX);
  s.setSettings({ syncProgress: true, homeRows: [{ key: "continue", enabled: true }] });
  expect(JSON.parse(kv.getItem("lumenplay.servers.v1")!)).toEqual([PLEX]);
  expect(JSON.parse(kv.getItem("lumenplay.settings.v1")!).homeRows).toHaveLength(1);
  expect(s.servers()).toEqual([PLEX]);
});
