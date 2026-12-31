// @vitest-environment-options { "url": "http://localhost/?demo" }
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { applyHomeRows, enabledKeys, K, resolveRows } from "../src/homeRows";
import { loadHome } from "../src/homeLoad";
import type { MediaItem } from "../src/model";
import { onlineItem } from "../src/serverOffline";
import { findServer, RequestClient, sameOrigin, usersFor } from "../src/requests/client";
import { siteRequestServer } from "../src/requests/connect";
import { DEMO_CONNECTION, DEMO_MADE, DEMO_REQUEST_TITLES, DemoRequests } from "../src/requests/demo";
import { decodeConnection, requestsHub } from "../src/requests/hub";
import { SIGNED_OUT, type RequestConnection, type RequestTitle } from "../src/requests/rules";
import { parseRoute, formatRoute, tabTitle } from "../src/routes";
import { detailsScreen } from "../src/screens/details";
import { searchScreen } from "../src/screens/search";
import { settingsScreen } from "../src/screens/settings";
import { requestsScreen } from "../src/screens/requests";
import { menuOptions } from "../src/ui/cardMenu";

interface Call { url: string; method: string; headers: Record<string, string>; body: unknown; redirect?: string }
let calls: Call[] = [];
let answers: Record<string, [number, unknown] | "down"> = {};
const real = globalThis.fetch;
const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));

beforeEach(() => {
  calls = []; answers = {};
  globalThis.fetch = vi.fn(async (url: string, init: RequestInit = {}) => {
    const u = new URL(url);
    calls.push({ url, method: init.method ?? "GET", headers: (init.headers ?? {}) as Record<string, string>, body: init.body ? JSON.parse(String(init.body)) : undefined, redirect: init.redirect });
    const a = answers[`${init.method ?? "GET"} ${u.host}${u.pathname}`];
    if (!a || a === "down") throw new TypeError("Failed to fetch");
    return new Response(a[0] === 204 ? null : JSON.stringify(a[1]), { status: a[0] });
  }) as unknown as typeof fetch;
});
afterEach(() => { globalThis.fetch = real; });

const connection: RequestConnection = { ...DEMO_CONNECTION, info: { ...DEMO_CONNECTION.info, url: "http://192.168.0.9:5055" }, auth: { type: "key", key: "sekret" } };
const show = { ref: { tv: true, tmdbId: 1399 }, item: { providerIds: { tvdb: "121" } } } as unknown as RequestTitle;
const at = "192.168.0.9:5055/api/v1";

describe("client", () => {
  it("finds the server on its usual port, without a sign-in", async () => {
    answers["GET nas:5055/api/v1/status"] = [200, { version: "3.5.2" }];
    answers["GET nas:5055/api/v1/settings/public"] = [200, { initialized: true, applicationTitle: "Movie Night", mediaServerType: 2 }];
    expect((await findServer("nas")).url).toBe("http://nas:5055");
    await expect(findServer("other")).rejects.toMatchObject({ code: 0, blocked: true });
  });
  it("asks as the chosen user, follows no redirect, keeps the key off public http", async () => {
    answers[`GET ${at}/user`] = [200, { results: [{ id: 2, displayName: "B" }, { id: 1, displayName: "A", permissions: 2 }] }];
    expect((await usersFor(connection.info, " sekret ")).map((u) => u.name)).toEqual(["A", "B"]);
    answers[`GET ${at}/search`] = [200, { results: [] }];
    await new RequestClient(connection).search("Mission: Impossible");
    const c = calls[calls.length - 1];
    expect(c.url).toContain("query=Mission%3A%20Impossible&");
    expect(c.headers["X-API-Key"]).toBe("sekret");
    expect(c.headers["X-API-User"]).toBe("7");
    expect(c.redirect).toBe("error");
    const n = calls.length;
    await expect(new RequestClient({ ...connection, info: { ...connection.info, url: "http://requests.example.com" } }).search("x")).rejects.toThrow(/https/);
    expect(calls.length).toBe(n);
  });
  it("a request is one POST; 202 and refusals are errors in plain words", async () => {
    answers[`POST ${at}/request`] = [201, { id: 5 }];
    const client = new RequestClient(connection);
    await client.request(show, [3, 1], false);
    expect(calls.map((c) => [c.method, c.body])).toEqual([["POST", { mediaType: "tv", mediaId: 1399, tvdbId: 121, is4k: false, seasons: [1, 3] }]]);
    answers[`POST ${at}/request`] = [202, { message: "No seasons available to request" }];
    await expect(client.request(show, [1], false)).rejects.toThrow("There are no seasons left to request.");
    answers[`POST ${at}/request`] = [403, { message: "Series Quota exceeded." }];
    await expect(client.request(show, [1], false)).rejects.toThrow("You've reached the server's limit for show requests.");
    calls = [];
    answers[`POST ${at}/request`] = "down";
    await expect(client.request(show, [1], false)).rejects.toThrow("Couldn't reach the request server.");
    expect(calls.length).toBe(1); // never sent again
  });
  it("cancelling what is already gone is fine", async () => {
    answers[`DELETE ${at}/request/9`] = [404, { message: "Request not found." }];
    await new RequestClient(connection).cancel(9);
  });
  it("my requests look each title up once", async () => {
    answers[`GET ${at}/request`] = [200, { results: [1, 2].map((id) => ({ id, status: 1, type: "movie", requestedBy: { id: 7 }, media: { tmdbId: 603, status: 2 } })) }];
    answers[`GET ${at}/movie/603`] = [200, { id: 603, title: "Night Signal" }];
    const mine = await new RequestClient(connection).mine();
    expect(mine.map((m) => [m.id, m.state, m.cancellable])).toEqual([[1, "REQUESTED", true], [2, "REQUESTED", true]]);
    expect(calls.filter((c) => c.url.indexOf("/movie/") > 0).length).toBe(1);
  });
  it("same address only for a session", () => {
    expect(sameOrigin("https://home.example/seerr", { origin: "https://home.example" })).toBe(true);
    expect(sameOrigin("http://home.example/seerr", { origin: "https://home.example" })).toBe(false);
    expect(sameOrigin("http://nas:5055", { origin: "null" })).toBe(false);
    expect(siteRequestServer("seerr", "http://nas:8095/lumenplay/?x#/settings")).toBe("http://nas:8095/lumenplay/seerr");
    expect(siteRequestServer("javascript:alert(1)", "http://nas/")).toBe("");
    expect(siteRequestServer(undefined, "http://nas/")).toBe("");
  });
});

describe("hub", () => {
  const fake = (demo: boolean, stored: string | null = null) => {
    let raw = stored;
    return { demo, store: { requestServer: () => raw, setRequestServer: (r: string | null) => { raw = r; } }, raw: () => raw } as unknown as App & { raw(): string | null };
  };
  it("nothing connected: nothing is asked", async () => {
    const hub = requestsHub(fake(false));
    expect(hub.connected).toBe(false);
    await expect(hub.search("x")).rejects.toThrow();
    expect(calls.length).toBe(0);
    expect(decodeConnection("{}")).toBeNull();
    expect(decodeConnection("nonsense")).toBeNull();
  });
  it("a second press while the first is on its way sends nothing", async () => {
    const hub = requestsHub(fake(false, JSON.stringify(connection)));
    answers[`POST ${at}/request`] = [201, {}];
    const [a, b] = await Promise.all([hub.request(show, [1], false), hub.request(show, [1], true)]);
    expect([a, b]).toEqual([true, false]);
    expect(calls.length).toBe(1);
  });
  it("a refused sign-in is remembered until a call works; disconnect forgets it", async () => {
    const app = fake(false, JSON.stringify(connection));
    const hub = requestsHub(app);
    answers[`GET ${at}/search`] = [403, { message: "You do not have permission to access this endpoint" }];
    await expect(hub.search("x")).rejects.toThrow(SIGNED_OUT);
    expect(hub.signedOut).toBe(true);
    answers[`GET ${at}/search`] = [200, { results: [] }];
    await hub.search("x");
    expect(hub.signedOut).toBe(false);
    hub.disconnect();
    expect(hub.connected).toBe(false);
    expect(app.raw()).toBeNull();
  });
});

describe("home rows", () => {
  it("offered only with a request server, never on by default, kept while disconnected", () => {
    expect(resolveRows(undefined, { kinds: ["plex"] }).some((r) => r.key === K.REQUESTS_MINE)).toBe(false);
    const on = resolveRows(undefined, { kinds: ["plex"], requests: true });
    expect(on.filter((r) => r.key.indexOf("requests_") === 0)).toEqual([{ key: K.REQUESTS_TRENDING, enabled: false }, { key: K.REQUESTS_MINE, enabled: false }]);
    expect(enabledKeys([{ key: K.REQUESTS_MINE, enabled: true }], { kinds: ["plex"] })).toContain(K.REQUESTS_MINE);
  });
  it("loads them from the request server", async () => {
    const items = await new DemoRequests().trending();
    const rows = await loadHome([], [K.REQUESTS_TRENDING, K.REQUESTS_MINE], { nextUp: {}, watchedAnywhere: false, requests: { name: "Movie Night", trending: async () => items, mineRow: async () => { throw new Error("down"); } } });
    expect(rows.map((r) => [r.id, r.title, r.subtitle])).toEqual([[K.REQUESTS_TRENDING, "Trending", "From Movie Night"]]);
  });
  it("its titles belong to no media server: an offline or hidden one doesn't take them", async () => {
    const item = (await new DemoRequests().trending())[0];
    expect(onlineItem(item, ["jellyfin"])).toBe(item);
    const rows = applyHomeRows([{ id: K.MOVIES, title: "", items: [item] }], { syncProgress: true, hidden: ["jellyfin"] });
    expect(rows[0].items).toEqual([item]);
  });
});

describe("screens (demo)", () => {
  const app = () => { const root = document.createElement("div"); document.body.appendChild(root); return new App(root); };
  const labels = (el: HTMLElement) => Array.from(el.querySelectorAll(".det-actions .lumen-btn")).map((b) => b.textContent);
  const item = (id: string): Promise<MediaItem> => new DemoRequests().trending().then((l) => l.filter((x) => x.id === id)[0]);

  it("a movie: one press asks once, then waits; cancel needs two", async () => {
    const a = app();
    const s = detailsScreen(a, await item("movie:995001"));
    a.push(s);
    await wait(400);
    expect(labels(s.el)).toEqual(["Request", "Request in 4K", "My requests"]);
    const spy = vi.spyOn(requestsHub(a), "request");
    s.action("ok", false); s.action("ok", false); s.action("ok", true);
    expect(spy).toHaveBeenCalledTimes(1);
    await wait(1000);
    expect(s.el.querySelector(".req-state b")!.textContent).toBe("Requested");
    expect(labels(s.el)).toEqual(["Request in 4K", "My requests", "Cancel request"]);
    expect(s.el.querySelector(".focused")!.textContent).toBe("My requests");
    const cancel = vi.spyOn(requestsHub(a), "cancel");
    s.action("right", false); s.action("ok", false);
    expect(cancel).not.toHaveBeenCalled();
    s.action("ok", false);
    expect(cancel).toHaveBeenCalledTimes(1);
    await wait(400);
    expect(labels(s.el)[0]).toBe("Request");
  });
  it("a show: nothing is sent until seasons are picked", async () => {
    const a = app();
    const s = detailsScreen(a, await item("tv:995002"));
    a.push(s);
    await wait(400);
    expect(labels(s.el)[0]).toBe("Request more seasons");
    const spy = vi.spyOn(requestsHub(a), "request");
    s.action("ok", false);
    const rows = () => Array.from(s.el.querySelectorAll(".req-seasons .glass-row")).map((r) => r.querySelector(".toggle") ? (r.querySelector(".toggle.on") ? "on" : "off") : r.lastElementChild!.textContent);
    expect(rows()).toEqual(["off", "Available", "off", "off"]);
    s.action("right", false); s.action("ok", false); // "Pick a season": nothing
    expect(spy).not.toHaveBeenCalled();
    s.action("down", false); s.action("ok", false);
    expect(rows()).toEqual(["on", "Available", "on", "on"]);
    s.action("right", false);
    expect(s.el.querySelector(".sheet-panel .focused")!.textContent).toBe("Request all 2 seasons");
    s.action("ok", false); s.action("ok", false);
    expect(spy.mock.calls.map((c) => [c[1], c[2]])).toEqual([[[2, 3], false]]);
    await wait(1000);
    expect(labels(s.el)[0]).toBe("My requests");
  });
  it("my requests: newest first; one waiting may be cancelled", async () => {
    const a = app();
    const s = requestsScreen(a);
    a.push(s);
    await wait(50);
    const names = () => Array.from(s.el.querySelectorAll(".req-row")).map((r) => [r.querySelector("b")!.textContent, r.querySelector(".req-pill")!.textContent]);
    expect(names()).toEqual([["The Paper Tiger Club", "Requested"], ["Lantern Coast", "Approved"], ["North of Winter", "Available"], ["The Violet Hour", "Declined"]]);
    s.action("ok", false);
    s.action("down", false); s.action("ok", false);
    await wait(50);
    expect(names().length).toBe(3);
  });
  it("the card menu only opens it", async () => {
    const it0 = await item("movie:995001");
    (["home", "grid", "episodes"] as const).forEach((p) => expect(menuOptions(it0, p).map((o) => o.id)).toEqual(["open"]));
  });
});

describe("no request server", () => {
  beforeEach(() => history.replaceState(null, "", "/?demo&requests=0"));
  afterEach(() => history.replaceState(null, "", "/?demo"));
  it("shows only the entry in Settings: no search row, no Home rows", async () => {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const a = new App(root);
    a.reset(searchScreen(a));
    const input = root.querySelector("input");
    if (input) { input.value = "ha"; input.dispatchEvent(new Event("input", { bubbles: true })); }
    else for (const k of ["h", "a"]) a.click(Array.from(root.querySelectorAll<HTMLElement>(".key")).filter((x) => x.textContent!.toLowerCase() === k)[0]);
    await wait(900);
    expect(root.textContent).toContain("Movies");
    expect(root.textContent).not.toContain("Not in your library");
    a.reset(settingsScreen(a, "home"));
    await wait(100);
    expect(root.textContent).toContain("Collections");
    expect(root.textContent).not.toContain("My requests");
    a.reset(settingsScreen(a, "servers"));
    await wait(100);
    expect(root.querySelector('[data-row="requests"]')!.textContent).toMatch(/^Requests.*Connect/);
  });
});

describe("routes", () => {
  it("round trip", () => {
    for (const r of ["request/movie/603", "request/tv/1399", "requests"]) expect(formatRoute(parseRoute(`#/${r}`)!)).toBe(r);
    expect(parseRoute("#/request/person/5")).toBeNull();
    expect(parseRoute("#/request/tv/x")).toBeNull();
    expect(tabTitle("requests")).toBe("My requests — LumenPlay");
    expect(tabTitle("request/movie/603", "Night Signal")).toBe("Night Signal — LumenPlay");
  });
});

it("demo data is complete", () => { for (const m of DEMO_MADE) expect(DEMO_REQUEST_TITLES.some((t) => t.id === m.ref)).toBe(true); });
