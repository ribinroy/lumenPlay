/** The whole menu also on the pages opened from Music (Android: MusicFrame): an album, an artist, a playlist, a folder. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { memoryKids, useKids } from "../src/kidsState";
import { musicPage } from "../src/music/page";
import { installMusic } from "../src/music/store";
import { nowPlayingScreen } from "../src/music/nowPlaying";
import { musicScreen } from "../src/screens/music";

const wait = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms));
let app: App;
const ref = { kind: "plex" as const, serverId: "demo-plex", id: "paper-weather" };
const lit = (): string => { const f = app.top!.el.querySelector(".focused"); return f ? f.getAttribute("data-tab") || f.getAttribute("data-view") || f.getAttribute("data-row") || "?" : ""; };
const shape = (): string[] => app.stackView().map((s) => s.el.className.replace(/^screen /, "").split(" ").slice(0, 2).join(" "));
beforeEach(async () => {
  useKids(memoryKids()); localStorage.clear(); URL.createObjectURL = () => "blob:x";
  vi.stubGlobal("Audio", class { volume = 1; src = ""; currentTime = 0; duration = 100; play() { return Promise.resolve(); } pause() {} load() {} removeAttribute() {} addEventListener() {} });
  Object.defineProperty(HTMLElement.prototype, "clientWidth", { configurable: true, get: () => 1700 });
  document.body.innerHTML = "<div id=r></div>";
  app = new App(document.getElementById("r")!, "?demo");
  installMusic(app, { stopForPlayback: vi.fn(), unblock: vi.fn() }, () => undefined);
  app.reset({ el: document.createElement("div"), action: () => false });
  app.push(musicScreen(app));
  await wait(40);
  app.push(musicPage(app, "album", ref));
  await wait(40);
});
afterEach(() => { useKids(null); vi.unstubAllGlobals(); delete (HTMLElement.prototype as unknown as Record<string, unknown>).clientWidth; });

describe("the menu on a music page", () => {
  it("one header, Music marked; Up from the top row goes to Music, Down returns", () => {
    const el = app.top!.el;
    expect([el.querySelectorAll(".topnav").length, el.querySelectorAll(".hdr-tabs").length, el.querySelector(".nav-pill.active")!.getAttribute("data-tab")]).toEqual([1, 0, "music"]);
    app.dispatch("right", false);
    const was = el.querySelector(".focused");
    app.dispatch("up", false);
    if (lit() === "by") app.dispatch("up", false);
    expect(lit()).toBe("music");
    app.dispatch("down", false);
    expect(el.querySelector(".focused")!.closest(".mu-head-text")).toBe(was!.closest(".mu-head-text"));
  });
  it("OK on Music: the tab as it was left, also from deeper; Back then goes Home", async () => {
    const tab = app.stackView()[1];
    app.push(musicPage(app, "artist", { ...ref, id: "ada-lowell" }));
    await wait(20);
    for (let i = 0; i < 4 && lit() !== "music"; i++) app.dispatch("up", false);
    app.dispatch("ok", false);
    expect([app.top === tab, app.depth]).toEqual([true, 2]);
  });
  it("another entry opens that tab in Music's place; Search and Settings stand on top, Back is the album again", () => {
    for (let i = 0; i < 4 && lit() !== "music"; i++) app.dispatch("up", false);
    const album = app.top;
    for (let i = 0; i < 5 && lit() !== "search"; i++) app.dispatch("right", false);
    app.dispatch("ok", false);
    expect(app.depth).toBe(4);
    app.pop();
    expect(app.top).toBe(album);
    for (let i = 0; i < 8 && lit() !== "movies"; i++) app.dispatch("left", false);
    app.dispatch("ok", false);
    expect([app.depth, app.top!.el.querySelector(".nav-pill.active")!.getAttribute("data-tab")]).toEqual([2, "movies"]);
  });
  it("opened from a link, without the tab under it: Music opens it", () => {
    app.reset({ el: document.createElement("div"), action: () => false });
    app.push(musicPage(app, "album", ref));
    for (let i = 0; i < 4 && lit() !== "music"; i++) app.dispatch("up", false);
    app.dispatch("ok", false);
    expect(shape().slice(1)).toEqual(["mu mu-tab"]);
  });
  it("Now playing keeps its own header", () => {
    app.push(nowPlayingScreen(app));
    expect([app.top!.el.querySelectorAll(".topnav").length, app.top!.el.querySelectorAll(".hdr-tabs").length]).toEqual([0, 1]);
  });
});
