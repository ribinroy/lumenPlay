/**
 * The person page (Android :core library/People.kt + person/PersonScreen.kt): cast / crew ids in
 * both parsers, the cross-server match + header merge, the servers' person + filmography
 * requests against fetch fakes (never a real server), the route, and the page in demo mode
 * (Details' cast tile and Search's People row open it; Back returns).
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { JellyfinApi, parseItem, parsePersonDetails } from "../src/api/jellyfin";
import { PlexApi, parseMetadata } from "../src/api/plex";
import { App } from "../src/app";
import { demoLibrary } from "../src/demo";
import { age, buildPage, formatDate, lifeLine, loadPersonPage, matchRefs, personLinks, personRef, roleLabel, type PersonDetails } from "../src/person";
import { formatRoute, parseRoute, personRoute } from "../src/routes";
import { detailsScreen } from "../src/screens/details";
import { personScreen, personSourcesFor } from "../src/screens/person";
import type { PersonRef } from "../src/search";
import { focusableAt } from "../src/ui/pointer";

const id = { deviceId: "dev-1", product: "LumenPlay", version: "1", deviceName: "TV" };
const plexCfg = { kind: "plex" as const, baseUrl: "http://plex:32400", token: "ptok", machineId: "m1", serverName: "Home Server", userName: "u" };
const jfCfg = { kind: "jellyfin" as const, baseUrl: "http://jf:8096", token: "jtok", userId: "u1", serverId: "s1", serverName: "Media Room", userName: "u" };
const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));
const ref = (o: Partial<PersonRef>): PersonRef => ({ kind: "plex", serverId: "m1", id: "1", name: "N", ...o });

const JF_PERSON = {
  Id: "p1", Name: "Actor One", Type: "Person", Overview: " An actor. ",
  PremiereDate: "1970-02-03T00:00:00.0000000Z", EndDate: "0001-01-01T00:00:00.0000000Z",
  ProductionLocations: ["Lyon, France"], ProviderIds: { Imdb: "nm0000001", Tmdb: "31" }, ImageTags: { Primary: "tag1" },
};

afterEach(() => { vi.unstubAllGlobals(); });

describe("person ids in the parsers", () => {
  it("Plex Role / Director tags carry their tag id + the server (none when PMS sent none)", () => {
    const m = parseMetadata({
      ratingKey: "101", type: "movie", title: "X",
      Role: [{ id: 30561, tag: "Actor One", role: "Hero" }, { tag: "Actor Two", role: "Villain" }],
      Director: [{ id: "4242", tag: "Some Director" }],
    }, plexCfg)!;
    expect(m.people!.map((p) => [p.name, p.id, p.kind, p.serverId, p.job])).toEqual([
      ["Actor One", "30561", "plex", "m1", "actor"], ["Actor Two", undefined, "plex", "m1", "actor"], ["Some Director", "4242", "plex", "m1", "director"],
    ]);
  });

  it("Jellyfin People[].Id + the server; the type becomes the job", () => {
    const m = parseItem({
      Id: "m1", Type: "Movie", Name: "X",
      People: [{ Id: "p1", Name: "Actor One", Role: "Hero", Type: "Actor" }, { Id: "p2", Name: "Dir", Type: "Director" }, { Name: "No Id", Type: "Writer" }],
    }, jfCfg)!;
    expect(m.people!.map((p) => [p.id, p.kind, p.serverId, p.job])).toEqual([["p1", "jellyfin", "s1", "actor"], ["p2", "jellyfin", "s1", "director"], [undefined, "jellyfin", "s1", "writer"]]);
  });

  it("Jellyfin person details: born / died ('0001-…' = unknown), birthplace, bio, photo, nm / TMDb ids", () => {
    const d = parsePersonDetails(JF_PERSON, jfCfg)!;
    expect(d).toMatchObject({ id: "p1", name: "Actor One", overview: "An actor.", birthDate: "1970-02-03", birthPlace: "Lyon, France", imdb: "nm0000001", tmdb: "31" });
    expect(d.deathDate).toBeUndefined();
    expect(d.photo).toBe("http://jf:8096/Items/p1/Images/Primary?maxHeight=480&tag=tag1&quality=90");
    expect(parsePersonDetails({ Id: "x" }, jfCfg)).toBeNull();
    expect(parsePersonDetails({ Id: "x", Name: "Y", ProviderIds: { Imdb: "tt0000001" } }, jfCfg)!.imdb).toBeUndefined();
  });
});

describe("person page shaping (PersonPageBuilder)", () => {
  it("a cast entry's ref needs an id and a server (the item's when the person has none)", () => {
    expect(personRef({ name: "A" }, { kind: "plex", serverId: "m1" })).toBeNull();
    expect(personRef({ name: "A", id: "7", job: "director" }, { kind: "plex", serverId: "m1" })).toEqual({ kind: "plex", serverId: "m1", id: "7", name: "A", photo: undefined, role: "director" });
  });

  it("matches the other servers by name, one per server; Plex refs lose their section", () => {
    const start = ref({ kind: "jellyfin", serverId: "s1", id: "p1", name: "Zendaya" });
    const out = matchRefs(start, [
      ref({ id: "11", name: "ZENDAYA", sectionId: "1", role: "actor" }), ref({ id: "11", name: "Zendaya", sectionId: "2" }),
      ref({ id: "12", name: "Zendaya Double" }), ref({ kind: "jellyfin", serverId: "s1", id: "p9", name: "Zendaya" }),
    ]);
    expect(out.map((r) => [r.kind, r.id, r.sectionId])).toEqual([["jellyfin", "p1", undefined], ["plex", "11", undefined]]);
  });

  it("the first value of each field wins; links, dates, age and the life line", () => {
    const d: PersonDetails = { kind: "jellyfin", serverId: "s1", id: "p1", name: "Z", overview: "  Bio ", birthDate: "1996-09-01", birthPlace: "Oakland, California, USA", imdb: "nm3918035", tmdb: "505710" };
    const p = buildPage("Z", [ref({ photo: "https://x/z.jpg" })], [d], { movies: [], shows: [] }, 0);
    expect(p.overview).toBe("Bio");
    expect(p.photo).toBe("https://x/z.jpg");
    expect(p.links.map((l) => l.url)).toEqual(["https://www.imdb.com/name/nm3918035", "https://www.themoviedb.org/person/505710"]);
    expect(lifeLine(p, "2026-12-12")).toBe("Born 1 September 1996 in Oakland, California, USA · Age 30");
    expect(lifeLine({ ...p, birthPlace: undefined, deathDate: "2020-01-01" }, "2026-12-12")).toBe("Born 1 September 1996 · Died 1 January 2020 (aged 23)");
    expect(formatDate("x")).toBe("x");
    expect(age("1996-12-13", undefined, "2026-12-12")).toBe(29);
    expect(personLinks("tt1", "abc")).toEqual([]);
    expect([roleLabel(ref({ role: "director" })), roleLabel(ref({ role: undefined }))]).toEqual(["DIRECTOR", "CAST & CREW"]);
  });

  it("the route: person/<kind>/<id>/<name>[/role], and back", () => {
    expect(personRoute({ kind: "jellyfin", id: "p 1", name: "Ada Lane" })).toBe("person/jellyfin/p%201/Ada%20Lane");
    expect(personRoute({ kind: "plex", id: "7", name: "D", role: "director" })).toBe("person/plex/7/D/director");
    expect(parseRoute("#/person/jellyfin/p%201/Ada%20Lane")).toEqual({ name: "person", kind: "jellyfin", id: "p 1", person: "Ada Lane", role: undefined });
    const r = parseRoute("#/person/plex/7/D/director")!;
    expect(formatRoute(r)).toBe("person/plex/7/D/director");
    expect(parseRoute("#/person/plex/7")).toBeNull();
  });
});

interface Call { url: URL; headers: Record<string, string>; method: string }

function fakeFetch(): Call[] {
  const calls: Call[] = [];
  vi.stubGlobal("fetch", (u: string, init: RequestInit = {}) => {
    const url = new URL(u);
    calls.push({ url, headers: (init.headers ?? {}) as Record<string, string>, method: init.method ?? "GET" });
    const send = (body: unknown, status = 200) => Promise.resolve(new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } }));
    if (url.host === "plex:32400") {
      if (url.pathname === "/library/sections") return send({ MediaContainer: { Directory: [{ key: "1", title: "Movies", type: "movie" }, { key: "2", title: "TV", type: "show" }, { key: "3", title: "Music", type: "artist" }] } });
      if (url.pathname === "/library/sections/1/all") return send({ MediaContainer: { size: 1, totalSize: 1, Metadata: [{ ratingKey: "101", type: "movie", title: "Dune", year: 2021, originallyAvailableAt: "2021-10-22", Guid: [{ id: "imdb://tt1160419" }] }] } });
      if (url.pathname === "/library/sections/2/all") return send({}, 500); // one section down: the other still answers
      if (url.pathname === "/hubs/search") return send({ MediaContainer: { Hub: [] } });
    }
    if (url.host === "jf:8096") {
      if (url.pathname === "/Persons") return send({ Items: [{ Id: "p1", Name: "Actor One" }, { Id: "p2", Name: "Actor Two" }] });
      if (url.pathname === "/Users/u1/Items/p1") return send(JF_PERSON);
      if (url.pathname === "/Users/u1/Items") return send({ Items: [
        { Id: "j-dune", Type: "Movie", Name: "Dune", ProductionYear: 2021, PremiereDate: "2021-10-22T00:00:00Z", ProviderIds: { Imdb: "tt1160419" } },
        { Id: "j-show", Type: "Series", Name: "A Show", ProductionYear: 2019 },
      ] });
    }
    return send({}, 404);
  });
  return calls;
}

describe("person requests (fetch fakes)", () => {
  it("Plex without a section asks every movie + show section by the tag id (a failing one is skipped)", async () => {
    const calls = fakeFetch();
    const got = await new PlexApi(plexCfg, id).personTitles(ref({ id: "30561", role: "director" }));
    expect(got.map((t) => t.id)).toEqual(["101"]);
    const asked = calls.filter((c) => /\/all$/.test(c.url.pathname));
    expect(asked.map((c) => c.url.pathname).sort()).toEqual(["/library/sections/1/all", "/library/sections/2/all"]);
    expect(asked.every((c) => c.url.searchParams.get("director") === "30561")).toBe(true);
    expect(calls.every((c) => c.method === "GET" && c.url.search.indexOf("ptok") < 0)).toBe(true);
  });

  it("Jellyfin: /Persons to match, /Users/{uid}/Items/{id} for the details, PersonIds for the titles", async () => {
    const calls = fakeFetch();
    const api = new JellyfinApi(jfCfg, id);
    expect((await api.findPeople("Actor One")).map((p) => p.id)).toEqual(["p1", "p2"]);
    expect(calls[0].url.searchParams.get("searchTerm")).toBe("Actor One");
    expect((await api.personDetails(ref({ kind: "jellyfin", serverId: "s1", id: "p1" })))!.birthPlace).toBe("Lyon, France");
    expect(calls[1].url.searchParams.get("Fields")).toContain("ProductionLocations");
    expect(calls.every((c) => c.method === "GET" && c.url.search.indexOf("jtok") < 0)).toBe(true);
  });

  it("loadPersonPage: a Plex cast entry finds the Jellyfin person, merges the titles and the header", async () => {
    const calls = fakeFetch();
    const apis = [new PlexApi(plexCfg, id), new JellyfinApi(jfCfg, id)];
    const app = { demo: false, apis: () => apis } as unknown as App;
    const page = await loadPersonPage(personSourcesFor(app), ref({ id: "30561", name: "Actor One", role: "actor" }));
    expect(page.refs.map((r) => [r.kind, r.id])).toEqual([["plex", "30561"], ["jellyfin", "p1"]]);
    expect(page.overview).toBe("An actor.");
    expect(page.movies.map((t) => t.title)).toEqual(["Dune"]);
    expect((page.movies[0].versions ?? []).length).toBe(2); // the same title on both servers, once
    expect(page.shows.map((t) => t.title)).toEqual(["A Show"]);
    expect(calls.some((c) => c.url.pathname === "/Users/u1/Items" && c.url.searchParams.get("PersonIds") === "p1")).toBe(true);
  });
});

describe("the person page (demo)", () => {
  function demoApp(): { app: App; root: HTMLElement } {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset({ el: document.createElement("div"), action: () => false });
    return { app, root };
  }

  it("Details' cast tile opens it: face, name, life line, bio, links, then the titles; Back returns to the tile", async () => {
    const { app, root } = demoApp();
    const p = demoLibrary("plex").movies[0];
    app.push(detailsScreen(app, p));
    await tick(30);
    const tile = root.querySelectorAll(".det-cast .person")[1] as HTMLElement;
    const name = tile.querySelector("b")!.textContent!;
    const hit = focusableAt(tile);
    hit?.focus.set(hit.el, true);
    app.dispatch("ok", false);
    const page = root.querySelector(".person-screen") as HTMLElement;
    expect(page).not.toBeNull();
    expect(page.querySelector(".pp-name")!.textContent).toBe(name);
    expect(page.querySelector(".pp-source span")!.textContent).toBe("ACTOR");
    await tick(400);
    expect(page.querySelector(".pp-life")!.textContent).toMatch(/^Born \d+ \w+ \d{4} in /);
    expect(page.querySelector(".pp-bio")!.textContent).toContain(name);
    expect(page.querySelector(".pp-links")!.textContent).toBe("IMDb·TMDb");
    const heads = Array.prototype.map.call(page.querySelectorAll(".row-head b"), (b: Element) => b.textContent);
    expect(heads[0]).toBe("Movies");
    expect(page.querySelectorAll(".pp-marks .col-mark").length).toBe(2); // both demo servers know them
    expect(page.querySelector(".pcard.focused")).not.toBeNull();
    app.dispatch("back", false);
    expect(root.querySelector(".person-screen")).toBeNull();
    expect(root.querySelector(".det-cast .person.focused b")?.textContent).toBe(name);
  });

  it("OK on a title opens its Details; Down moves to Shows and slides the page", async () => {
    const { app, root } = demoApp();
    app.push(personScreen(app, { kind: "jellyfin", serverId: "demo-jellyfin", id: "mara-ellison", name: "Mara Ellison", role: "actor" }));
    await tick(400);
    const rows = root.querySelectorAll(".person-screen .row");
    if (rows.length > 1) {
      app.dispatch("down", false);
      expect(rows[1].classList.contains("active")).toBe(true);
      expect((root.querySelector(".pp-page") as HTMLElement).style.transform).toContain("translate3d");
      app.dispatch("up", false);
    }
    const title = root.querySelector(".person-screen .pcard.focused .pc-text b")!.textContent!;
    app.dispatch("ok", false);
    await tick(400); // holdOk: a short press opens on release / after the hold window
    expect(root.querySelector(".det-title-main")?.textContent).toBe(title.toUpperCase());
  });
});
