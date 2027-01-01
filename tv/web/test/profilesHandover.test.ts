/** What must not pass from one person of the household to the next: sign-ins held by caches and answers on their way. Fakes only. */
import { readdirSync, readFileSync, statSync } from "node:fs";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { resetFavorites } from "../src/favoritesStore";
import { matchAllowed, matchServices, primeMatchCaps, resetMatchCaps } from "../src/identify";
import { kidsActive, kidsBase, memoryKids, setKidsActive, setUpKids, useKids } from "../src/kidsState";
import { installLiveTv, liveTv } from "../src/live/store";
import { deleteServices, resetDeletes } from "../src/mediaDelete";
import type { MediaItem } from "../src/model";
import { change, forgetHearts, hearted, readStarts, saw } from "../src/music/heartBook";
import { installMusic, music, musicBlocked } from "../src/music/store";
import { Profiles, useProfileServers } from "../src/profileManager";
import { activeProfile, OWNER, setActiveProfile, setProfileCount, waitForPick } from "../src/profileScope";
import { PlexSignInGone, profileServers, WrongPin, type ProfileServers } from "../src/profileServers";
import { PROFILE_COPY } from "../src/profiles";
import { browseScreen } from "../src/screens/browse";
import { startProfiles, whoIsWatchingScreen } from "../src/screens/whoIsWatching";
import { resetAuth, signedOutKeys } from "../src/serverAuth";
import { configKey, Store, type JellyfinLikeConfig, type PlexConfig } from "../src/store";
import { setWatched } from "../src/watched";

/* eslint-disable @typescript-eslint/no-explicit-any */
const m = (f: unknown) => f as ReturnType<typeof vi.fn>;
const PLEX: PlexConfig = { kind: "plex", baseUrl: "http://10.0.0.4:32400", token: "OWNER-PLEX", machineId: "pm", serverName: "Home", userName: "Alex", accountToken: "OWNER-ACCOUNT" };
const JF: JellyfinLikeConfig = { kind: "jellyfin", baseUrl: "http://10.0.0.5:8096", token: "OWNER-JF", userId: "jalex", serverId: "js", serverName: "Den", userName: "alex" };
const ID = { product: "LumenPlay", version: "1", deviceName: "d", deviceId: "d" };
const flush = async () => { for (let i = 0; i < 60; i++) await Promise.resolve(); await new Promise((r) => setTimeout(r, 0)); };
const SAM_JF = { token: "SAMS--JF", userId: "jsam", userName: "sam" }; // (as long as the owner's token)

let app: App, people: Profiles, servers: ProfileServers;
/** Every request: "METHOD url token". */
let sent: string[];
/** Holds the answers to requests it is true for until [release]. */
let hold: (line: string) => boolean;
let release: () => void;
const who = (id: string) => people.find(id)!;
const text = () => app.top!.el.textContent || "";
const tile = (name: string) => Array.from(app.top!.el.querySelectorAll(".who-tile")).filter((t) => t.querySelector(".who-name")!.textContent === name)[0] as HTMLElement;
const type = (digits: string) => { for (const d of digits) window.dispatchEvent(new KeyboardEvent("keydown", { keyCode: d.charCodeAt(0) } as any)); };
const lan = (of: RegExp) => sent.filter((l) => of.test(l));

function answer(url: string, token: string): unknown {
  const owner = token.indexOf("OWNER") >= 0;
  if (/\/Users\/\w+$/.test(url)) return { Policy: { IsAdministrator: owner, EnableLiveTvAccess: true } };
  if (/LiveTv\/Channels$/.test(url)) return { Items: [{ Id: "c1", Name: owner ? "Owner's" : "Theirs", ChannelNumber: "1" }], TotalRecordCount: 1 };
  if (/Views$/.test(url)) return { Items: [{ Id: "lib", Name: "Movies", CollectionType: "movies" }], TotalRecordCount: 1 };
  return { Items: [], TotalRecordCount: 0 };
}
beforeEach(async () => {
  localStorage.clear(); sessionStorage.clear();
  setActiveProfile(OWNER); setProfileCount(1); resetAuth(); resetFavorites(); resetMatchCaps(); resetDeletes(); useKids(memoryKids());
  sent = []; hold = () => false;
  let waiting: Array<() => void> = [];
  release = () => { const w = waiting; waiting = []; hold = () => false; for (const f of w) f(); };
  vi.stubGlobal("fetch", vi.fn(async (u: string, init: RequestInit = {}) => {
    const line = `${init.method || "GET"} ${u} ${JSON.stringify(init.headers || {})}`;
    sent.push(line);
    if (hold(line)) await new Promise<void>((r) => waiting.push(r));
    return new Response(JSON.stringify(answer(u.split("?")[0], line)), { status: 200 });
  }));
  app = new App(document.createElement("div"), "");
  app.store.save(PLEX); app.store.save(JF);
  servers = {
    plexHome: vi.fn(async () => ({ uuid: "u1", usernames: { u2: "sammy" }, users: [{ kind: "plex" as const, id: "u1", name: "Alex" }, { kind: "plex" as const, id: "u2", name: "Sam" }, { kind: "plex" as const, id: "u3", name: "Mia", needsPin: true }] })),
    plexSwitch: vi.fn(async (_c, u, pin) => { if (u.needsPin && pin !== "1234") throw new WrongPin(); return { token: "SAMS--PLEX", accountToken: "SAMS-ACCOUNT", userName: u.name }; }),
    publicUsers: vi.fn(async () => [{ kind: "jellyfin" as const, id: "jsam", name: "sammy" }, { kind: "jellyfin" as const, id: "jravi", name: "Ravi" }]),
    works: vi.fn(async () => "yes" as const),
  };
  people = useProfileServers(app, servers);
  await people.refresh();
});
afterEach(() => { release(); app.reset({ el: document.createElement("div"), action: () => true }); vi.unstubAllGlobals(); useKids(null); setActiveProfile(OWNER); setProfileCount(1); });
const toSam = async () => { const r = await people.select(who("p:u2")); return r.t === "signIn" ? people.signedIn("jellyfin", SAM_JF) : r; };
const toRavi = async () => { const r = await people.select(who("j:jravi")); return r.t === "signIn" ? people.signedIn("jellyfin", { token: "RAVI--JF", userId: "jravi", userName: "Ravi" }) : r; };
/** The app starts again with what is kept. */
const restart = (): App => { setActiveProfile(OWNER); setProfileCount(1); app = new App(document.createElement("div"), ""); people = useProfileServers(app, servers); return app; };

describe("caches that hold a sign-in", () => {
  it("Identify and Delete: the next person's own rights and token", async () => {
    await primeMatchCaps(app);
    expect(matchAllowed(app, "jellyfin:js")).toBe(true);
    const before = matchServices(app), deletes = deleteServices(app);
    await toSam();
    expect(matchAllowed(app, "jellyfin:js")).toBe(false);
    expect(matchServices(app)).not.toBe(before);
    expect(deleteServices(app)).not.toBe(deletes);
    sent = [];
    await primeMatchCaps(app);
    expect(matchAllowed(app, "jellyfin:js")).toBe(false);
    expect(lan(/OWNER/)).toEqual([]);
    expect(lan(/SAMS--JF/).length).toBeGreaterThan(0);
  });
  it("another token of the same length is another sign-in", () => {
    const a = matchServices(app), d = deleteServices(app);
    app.store.save({ ...JF, token: "OTHER-JF" });
    expect(matchServices(app)).not.toBe(a);
    expect(deleteServices(app)).not.toBe(d);
  });
  it("an answer about the owner that comes late isn't the next person's", async () => {
    hold = (l) => /\/Users\/jalex/.test(l);
    const asked = primeMatchCaps(app);
    await toSam();
    release();
    await asked;
    expect(matchAllowed(app, "jellyfin:js")).toBe(false);
  });
  it("music's hearts: a late answer or a refused change of the last person shows nothing", async () => {
    const ref = { kind: "jellyfin" as const, serverId: "js", id: "song" }, since = readStarts();
    let done!: () => void;
    const write = change({ ...ref, id: "two" }, true, () => new Promise<void>((r) => { done = r; }));
    await flush();
    forgetHearts();
    saw(ref, true, since);
    done(); await write;
    saw({ ...ref, id: "two" }, false, readStarts());
    expect([hearted(ref), hearted({ ...ref, id: "two" })]).toEqual([false, false]);
    saw(ref, true, readStarts());
    expect(hearted(ref)).toBe(true);
  });
});

it("Movies: genre, filters and letter of the last person are gone for the next one", async () => {
  const open = async () => { app.push(browseScreen(app, "movies")); await flush(); };
  const chip = (name: string) => Array.from(app.top!.el.querySelectorAll(".bchips .fchip, .fchip")).filter((c) => c.textContent!.indexOf(name) === 0)[0] as HTMLElement;
  await open();
  app.click(chip("Filter"));
  app.click(chip("Unwatched"));
  app.click(chip("Done"));
  expect(chip("Filter").textContent).toContain("Unwatched");
  app.pop();
  await open();
  expect(chip("Filter").textContent).toContain("Unwatched"); // (still the same person)
  app.pop();
  sent = [];
  await toSam();
  await open();
  expect(chip("Filter").textContent).not.toContain("Unwatched");
  expect(lan(/IsUnplayed|IsPlayed=false|OWNER/)).toEqual([]);
});

/** Reading the channels (not: is there any). */
const CHANNELS = /LiveTv\/Channels(?!\S*Limit=1&)(?!\S*Limit=1 )/;
describe("after a restart as another person", () => {
  it("Music, Live TV and the sign-in checks use their sign-ins, not the owner's", async () => {
    await toSam();
    restart();
    installLiveTv(app, () => undefined);
    installMusic(app, { stopForPlayback: () => undefined, unblock: () => undefined }, () => undefined);
    await flush();
    sent = [];
    expect(people.start(true)).toBe(false);
    await flush();
    expect(lan(/OWNER/)).toEqual([]);
    expect(lan(/SAMS--JF/).length).toBeGreaterThan(0);
    expect((music(app) as any).users).toContain("jsam");
    expect((music(app) as any).users).not.toContain("jalex");
    expect((liveTv(app) as any).sessions.map((s: any) => s.cfg.userId)).toEqual(["jsam"]);
  });
  it("main.ts: who is watching is known before Live TV and Music ask anybody", () => {
    const main = readFileSync(join(__dirname, "../src/main.ts"), "utf8");
    const at = (s: string) => { const i = main.indexOf(s); expect(i).toBeGreaterThan(0); return i; };
    expect(at("= startProfiles(")).toBeLessThan(at("\ninstallLiveTv("));
    expect(at("= startProfiles(")).toBeLessThan(at("\ninstallMusic("));
  });
  it("no music before somebody is picked at launch: the owner's queue isn't for whoever holds the remote", async () => {
    installMusic(app, { stopForPlayback: () => undefined, unblock: () => undefined }, () => undefined);
    app.reset(whoIsWatchingScreen(app, true));
    expect(musicBlocked()).toBe(true);
    await people.select(who(OWNER));
    expect(musicBlocked()).toBe(false);
    await setUpKids({ maxAge: 6, showUnrated: false }, "4711");
    app.reset(whoIsWatchingScreen(app, true));
    expect(people.toKids()).toBeNull();
    setKidsActive(false);
    expect(musicBlocked()).toBe(false);
  });
  it("nor is it asked for: music starts behind the closed gate, and comes with the pick", async () => {
    expect(readFileSync(join(__dirname, "../src/main.ts"), "utf8")).toMatch(/if \(ask\) waitForPick\(\);[\s\S]*installMusic\(app/);
    waitForPick();
    const check = vi.spyOn(music(app), "check"), asked = (): number => lan(/Views|sections|Items/).length;
    sent = [];
    installMusic(app, { stopForPlayback: () => undefined, unblock: () => undefined }, () => undefined);
    await flush();
    expect([check.mock.calls.length, asked(), music(app).active]).toEqual([1, 0, false]);
    await people.select(who(OWNER));
    await flush();
    expect(check.mock.calls.length).toBe(2);
    expect(asked()).toBeGreaterThan(0);
  });
  it("Live TV: channels being read for the last person aren't the next one's", async () => {
    const live = installLiveTv(app, () => undefined);
    await flush();
    hold = (l) => CHANNELS.test(l);
    live.refresh();
    await flush();
    expect(lan(CHANNELS)).toHaveLength(1);
    await toSam();
    release();
    await flush();
    expect(live.channels).toBeNull();
    live.refresh();
    await flush();
    expect(live.channels!.map((c) => c.name)).toEqual(["Theirs"]);
  });
});

it("Mark as watched goes to the account it was pressed in, also when somebody else takes over meanwhile", async () => {
  const film = { key: "jellyfin:js:f", kind: "jellyfin", serverId: "js", serverName: "Den", id: "f", type: "movie", title: "F", providerIds: {} } as unknown as MediaItem;
  hold = () => true;
  const marked = setWatched(app, film, true);
  await flush();
  hold = () => false;
  await toSam();
  release();
  await marked;
  const writes = lan(/^POST .*PlayedItems/);
  expect(writes).toHaveLength(1);
  expect(writes[0]).toContain("jalex");
  expect(writes[0]).toContain("OWNER-JF");
});

describe("Kids whose profile isn't there", () => {
  const kidsOfRavi = async () => { await toRavi(); await setUpKids({ maxAge: 6, showUnrated: false }, "4711"); setKidsActive(true); expect(kidsBase()).toBe("j:jravi"); };
  it("its sign-ins are gone: the picker, not the owner's library; anybody else takes the PIN", async () => {
    await kidsOfRavi();
    app.store.people.forget("j:jravi");
    restart();
    expect(startProfiles(app, true)).toBe(true);
    expect(kidsActive()).toBe(true);
    app.reset(whoIsWatchingScreen(app, true));
    app.click(tile("Kids"));
    await flush();
    expect(app.top!.gates).toBe(true);
    expect(text()).toContain(PROFILE_COPY.KIDS_BASE);
    app.dispatch("back", false);
    await flush();
    expect(app.top!.el.classList.contains("home")).toBe(false);
    expect(kidsActive()).toBe(true);
    type("4711");
    await vi.waitFor(() => expect(app.top!.el.classList.contains("home")).toBe(true));
    expect([kidsActive(), activeProfile()]).toEqual([false, OWNER]);
  });
  it("gone from the household while Kids is on: the picker, and with the PIN Kids works again", async () => {
    await kidsOfRavi();
    startProfiles(app, true);
    await flush();
    m(servers.publicUsers).mockResolvedValue([]); app.store.people.drop([{ kind: "jellyfin", id: "jravi", name: "Ravi" }]);
    await people.refresh();
    expect(people.find("j:jravi")).toBeUndefined();
    expect(kidsActive()).toBe(true);
    expect(app.top!.gates).toBe(true);
    expect(people.toKids()).toBe(PROFILE_COPY.KIDS_GONE); // without the PIN nobody else's servers are used
    expect((await people.select(people.list[0], { leaveKids: true })).t).toBe("done");
    expect(people.toKids()).toBeNull();
    expect([kidsActive(), kidsBase()]).toEqual([true, OWNER]);
  });
});

it("no \\p{…} is written as a literal: Samsung 2019 (Chrome 63) can't read one", () => {
  const files = (d: string): string[] => ([] as string[]).concat(...readdirSync(d).map((f) => { const p = join(d, f); return statSync(p).isDirectory() ? files(p) : /\.ts$/.test(f) ? [p] : []; }));
  const bad = files(join(__dirname, "../src")).filter((f) => readFileSync(f, "utf8").split("\n").some((l) => !/^\s*(\*|\/\/|\/\*)/.test(l) && /(^|[^\\])\\[pP]\{/.test(l)));
  expect(bad).toEqual([]);
});
it("names pair and keys are made where \\p{…} can't be read", async () => {
  const Real = RegExp;
  vi.resetModules();
  vi.stubGlobal("RegExp", new Proxy(Real, { construct(t, [p, f]) { if (String(p).indexOf("\\p{") >= 0) throw new SyntaxError("Invalid escape"); return new t(p, f); } }));
  const scope = await import("../src/profileScope"), pure = await import("../src/profiles");
  expect(scope.profileSuffix("p:a1-B2")).toBe("@p_a1-B2");
  const list = pure.buildProfiles({ owner: { plex: { kind: "plex", id: "1", name: "A" } }, home: [{ kind: "plex", id: "2", name: "Zoë M." }], usernames: {}, jellyfin: [{ kind: "jellyfin", id: "j", name: "zoë m" }], emby: [] });
  expect(list.map((p) => p.id)).toEqual(["owner", "p:2"]);
});

it("plex.tv away: people known by their Plex user name stay one person", async () => {
  expect(people.list.map((p) => p.id)).toEqual([OWNER, "p:u2", "p:u3", "j:jravi"]);
  await toSam();
  m(servers.plexHome).mockRejectedValue(new Error("down"));
  await people.refresh();
  expect(people.list.map((p) => p.id)).toEqual([OWNER, "p:u2", "p:u3", "j:jravi"]);
  expect(who("p:u2").jellyfin!.id).toBe("jsam");
});

describe("a Plex sign-in that has run out", () => {
  const mia = { kind: "plex" as const, id: "u3", name: "Mia", needsPin: true };
  const plexTv = (account: number) => vi.stubGlobal("fetch", vi.fn(async (u: string) => new Response("{}", { status: /switch$/.test(u) ? 401 : account })));
  it("isn't a wrong PIN", async () => {
    const real = profileServers(ID);
    plexTv(401);
    await expect(real.plexSwitch(PLEX, mia, "1234")).rejects.toBeInstanceOf(PlexSignInGone);
    plexTv(200);
    await expect(real.plexSwitch(PLEX, mia, "9999")).rejects.toBeInstanceOf(WrongPin);
    plexTv(500);
    await expect(real.plexSwitch(PLEX, mia, "9999")).rejects.toBeInstanceOf(WrongPin);
  });
  it("is said as such", async () => {
    m(servers.plexSwitch).mockRejectedValue(new PlexSignInGone());
    const r = await people.select(who("p:u3"), { pin: "1234" });
    expect(r).toMatchObject({ t: "failed" });
    expect((r as any).message).toContain(PROFILE_COPY.PLEX_AGAIN);
  });
});

describe("a sign-in by somebody kept already", () => {
  it("replaces theirs: the server ends the older one of this device", async () => {
    await toRavi();
    await people.select(who(OWNER));
    people.renew("jellyfin", { token: "RAVI-NEW", userId: "jravi", userName: "Ravi" });
    expect(app.store.people.signIns("j:jravi", { jellyfin: configKey(JF) }).jellyfin!.token).toBe("RAVI-NEW");
    people.renew("jellyfin", { token: "OWNER-NEW", userId: "jalex", userName: "alex" });
    expect(app.store.servers().map((c) => c.token)).toEqual(["OWNER-PLEX", "OWNER-NEW"]);
  });
  it("also of who is watching, at once; a stranger's is kept nowhere", async () => {
    await toRavi();
    people.renew("jellyfin", { token: "RAVI-NEW", userId: "jravi", userName: "Ravi" });
    expect(app.store.servers().map((c) => c.token)).toEqual(["RAVI-NEW"]);
    people.renew("jellyfin", { token: "STRANGER", userId: "jx", userName: "X" });
    people.renew("jellyfin", { token: "SAM-NOT-KEPT", userId: "jsam", userName: "sam" });
    const all = Object.keys(localStorage).map((k) => localStorage.getItem(k)).join();
    expect(all).not.toMatch(/STRANGER|SAM-NOT-KEPT/);
  });
  it("Settings → Add someone with a person who is there: theirs is renewed", async () => {
    expect(await people.add("jellyfin", { token: "OWNER-NEW", userId: "jalex", userName: "alex" })).toContain("already");
    expect(app.store.servers()[1].token).toBe("OWNER-NEW");
  });
});

it("another tab signs in to another server: this person's token never goes there", async () => {
  await toSam();
  new Store(localStorage, sessionStorage).save({ ...JF, serverId: "other", baseUrl: "http://10.0.0.9:8096", token: "OWNER-2" });
  expect(app.store.servers().map((c) => c.token)).toEqual(["SAMS--PLEX"]);
  expect(JSON.stringify(app.store.servers())).not.toContain("SAMS--JF");
});

it("the logo and a PIN page over the picker at launch: Home stays shut", () => {
  app.reset(whoIsWatchingScreen(app, true));
  app.click(tile("Mia"));
  return flush().then(() => {
    expect(app.depth).toBe(2);
    expect(app.gated).toBe(true);
    expect(readFileSync(join(__dirname, "../src/main.ts"), "utf8")).toMatch(/hdr-logo[\s\S]{0,200}app\.gated\) return/);
    expect(signedOutKeys()).toEqual([]);
  });
});
