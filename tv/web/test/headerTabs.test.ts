/**
 * Search · settings in the header of the pages pushed over the tabs (Details, Person, Collection;
 * Android HeaderTabs): Up from the page's top row reaches them, Left / Right move between them,
 * Down returns, OK opens Search / Settings on top, Back returns to the page. A click works too.
 */
import { describe, expect, it } from "vitest";
import { App } from "../src/app";
import { demoLibrary } from "../src/demo";
import type { MediaItem } from "../src/model";
import { collectionScreen } from "../src/screens/collection";
import { detailsScreen } from "../src/screens/details";
import { personScreen } from "../src/screens/person";
import { headerTabs, keptFor, topNav } from "../src/ui/chrome";
import { focusableAt } from "../src/ui/pointer";

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

function demoApp(): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?demo");
  app.reset({ el: document.createElement("div"), action: () => false });
  return { app, root };
}

const focusedTab = (root: HTMLElement) => root.querySelector(".hdr-tab.focused")?.getAttribute("data-tab") ?? null;

describe("header search · settings", () => {
  it("the icons: search then settings (no fullscreen outside the browser build), left of the avatars", () => {
    const t = headerTabs();
    expect(Array.from(t.pills.values())).toEqual(["search", "settings"]);
    expect(t.el.querySelectorAll('.nav-pill[data-row="hdr"] svg.nav-icon').length).toBe(2);
    expect(t.el.querySelector('[data-tab="search"]')?.getAttribute("aria-label")).toBe("Search");
    expect(t.el.querySelector('[data-tab="settings"]')?.getAttribute("aria-label")).toBe("Settings");
  });

  it("Details: Up from the buttons → search, Right → settings, Down → back to the buttons", async () => {
    const { app, root } = demoApp();
    app.push(detailsScreen(app, demoLibrary("plex").movies[0]));
    await tick(30);
    const status = root.querySelector(".details-screen .hdr-status") as HTMLElement;
    expect(status.firstElementChild?.classList.contains("hdr-tabs")).toBe(true);
    expect(root.querySelector(".det-actions .focused")?.getAttribute("data-role")).toBe("play");
    app.dispatch("up", false);
    expect(focusedTab(root)).toBe("search");
    app.dispatch("right", false);
    expect(focusedTab(root)).toBe("settings");
    app.dispatch("right", false);
    expect(focusedTab(root)).toBe("settings"); // the last icon (no fullscreen on a TV)
    app.dispatch("down", false);
    expect(root.querySelector(".det-actions .focused")?.getAttribute("data-role")).toBe("play");
    app.dispatch("up", false);
    expect(focusedTab(root)).toBe("settings"); // remembered
  });

  it("Details: OK on search opens Search, OK on settings opens Settings; Back returns to the page", async () => {
    const { app, root } = demoApp();
    app.push(detailsScreen(app, demoLibrary("plex").movies[0]));
    await tick(30);
    app.dispatch("up", false);
    app.dispatch("ok", false);
    expect(root.querySelector(".screen.search")).not.toBeNull();
    await tick(30); // Search focuses its keyboard once shown
    app.dispatch("back", false);
    expect(root.querySelector(".screen.search")).toBeNull();
    expect(root.querySelector(".details-screen")).not.toBeNull();
    expect(focusedTab(root)).toBe("search");
    app.dispatch("right", false);
    app.dispatch("ok", false);
    expect(root.querySelector(".settings-screen")).not.toBeNull();
    app.dispatch("back", false);
    expect(root.querySelector(".settings-screen")).toBeNull();
    expect(root.querySelector(".details-screen")).not.toBeNull();
  });

  it("Details: a click on settings opens Settings (mouse / Magic Remote / touch)", async () => {
    const { app, root } = demoApp();
    app.push(detailsScreen(app, demoLibrary("plex").movies[0]));
    await tick(30);
    const hit = focusableAt(root.querySelector('.hdr-tab[data-tab="settings"]'));
    expect(hit).not.toBeNull();
    hit!.focus.set(hit!.el, true);
    app.dispatch("ok", false);
    expect(root.querySelector(".settings-screen")).not.toBeNull();
  });

  it("Person: Up from the first row → the header, Down returns to the card", async () => {
    const { app, root } = demoApp();
    app.push(personScreen(app, { kind: "jellyfin", serverId: "demo-jellyfin", id: "mara-ellison", name: "Mara Ellison", role: "actor" }));
    await tick(400);
    const card = root.querySelector(".person-screen .pcard.focused");
    expect(card).not.toBeNull();
    app.dispatch("up", false);
    expect(focusedTab(root)).toBe("search");
    app.dispatch("right", false);
    expect(focusedTab(root)).toBe("settings");
    app.dispatch("down", false);
    expect(root.querySelector(".person-screen .pcard.focused")).toBe(card);
    app.dispatch("up", false);
    app.dispatch("left", false);
    app.dispatch("ok", false);
    expect(root.querySelector(".screen.search")).not.toBeNull();
    await tick(30); // Search focuses its keyboard once shown
    app.dispatch("back", false);
    expect(root.querySelector(".person-screen")).not.toBeNull();
  });

  it("Collection: the header (it had none) with the icons; Up / Down / OK", async () => {
    const { app, root } = demoApp();
    const p = demoLibrary("plex");
    const col: MediaItem = { ...p.movies[0], key: "plex:demo-plex:col-sea-and-shore", id: "col-sea-and-shore", type: "collection", title: "Sea & Shore Collection" };
    app.push(collectionScreen(app, col));
    await tick(400);
    expect(root.querySelector(".collection-screen .hdr-status .hdr-tabs")).not.toBeNull();
    app.dispatch("up", false);
    expect(focusedTab(root)).toBe("search");
    app.dispatch("right", false);
    app.dispatch("ok", false);
    expect(root.querySelector(".settings-screen")).not.toBeNull();
    app.dispatch("back", false);
    expect(focusedTab(root)).toBe("settings");
    app.dispatch("down", false);
    expect(focusedTab(root)).toBeNull();
  });
});

describe("the header's icons", () => {
  it("every tab has one and its name for screen readers", () => {
    const el = topNav("home", true, true, true).el;
    expect(Array.from(el.querySelectorAll(".nav-tab")).map((p) => `${p.getAttribute("aria-label")}${p.querySelectorAll("svg").length}`)).toEqual(["Home1", "Movies1", "Shows1", "Live TV1", "Music1", "Favorites1"]);
  });
  it("names right of the mouse stay open, those left of it fold", () => {
    expect(keptFor("music", [], "favorites", "home")).toEqual(["favorites"]);
    expect(keptFor("movies", ["favorites"], "music", "shows")).toEqual(["shows", "music", "favorites"]);
    expect(keptFor("favorites", ["shows", "music"], "live", "home")).toEqual([]);
  });
});
