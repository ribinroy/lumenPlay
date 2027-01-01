/** The mini player by remote: how the focus gets there and back, its three stops, Back; and what phones keep. */
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App, type Screen } from "../src/app";
import { memoryKids, useKids } from "../src/kidsState";
import { installMusicBar, type MusicBar } from "../src/music/bar";
import { miniBack, type BackAt, type BackTo } from "../src/music/miniBack";
import { credited, type Album, type Track } from "../src/music/model";
import { subtitle } from "../src/music/parts";
import { nowPlayingScreen } from "../src/music/nowPlaying";
import { installMusic, music } from "../src/music/store";
import { detailsScreen } from "../src/screens/details";
import { homeScreen } from "../src/screens/home";
import { demoPlayable } from "../src/demo";
import { noteInput } from "../src/idle";
import { optionSheet } from "../src/ui/optionSheet";
import { h } from "../src/ui/dom";
import { installUpdateCard, type UpdateCard } from "../src/ui/updateCard";
import { topNav } from "../src/ui/chrome";
import { Focus } from "../src/ui/focus";

class FakeAudio {
  src = ""; volume = 1; muted = false; preload = ""; currentTime = 0; duration = 100; ended = false;
  play(): Promise<void> { return Promise.resolve(); }
  pause(): void { /* */ } load(): void { /* */ } removeAttribute(): void { /* */ } addEventListener(): void { /* */ }
}
const wait = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms));
const song = (i: number): Track => ({ type: "track", refs: [{ kind: "plex", serverId: "demo-plex", id: `harbour-songs/${i}` }], title: `T${i}`, artist: "A", album: "B", durationMs: 100_000 });

/** Two rows of two; what it does with Back is nothing, as the tabs. */
function page(tab: boolean): Screen & { focus: Focus; cell(i: number): HTMLElement } {
  const cells = [0, 1, 2, 3].map((i) => h("div", { "data-row": `r${i >> 1}`, text: `c${i}` }));
  const el = h("div", { class: "screen" }, ...cells), focus = new Focus(el);
  focus.set(cells[0]);
  return {
    el, focus, tabPage: tab, cell: (i) => cells[i],
    action(a) { if (a === "up" || a === "down" || a === "left" || a === "right") { focus.move(a); return true; } return false; },
  };
}

let app: App, bar: MusicBar;
/** What is drawn with the focus, in the page and in the mini player. */
const lit = (): string => Array.from(document.querySelectorAll(".focused")).filter((e) => !e.closest(".np-gone")).map((e) => e.getAttribute("data-do") || e.getAttribute("data-row") + ":" + e.textContent).join(" ");
const press = (...keys: Parameters<App["dispatch"]>[0][]): string => { for (const k of keys) app.dispatch(k, false); return lit(); };
const start = (): void => music(app).player.play([song(0), song(1), song(2)], 0, false);

beforeEach(() => {
  useKids(memoryKids()); localStorage.clear(); vi.stubGlobal("Audio", FakeAudio); URL.createObjectURL = () => "blob:x";
  document.documentElement.className = "";
  document.body.innerHTML = "<div id=r></div>";
  app = new App(document.getElementById("r")!, "?demo");
  installMusic(app, { stopForPlayback: vi.fn(), unblock: vi.fn() }, () => undefined);
  bar = installMusicBar(app);
});
afterEach(() => { useKids(null); vi.unstubAllGlobals(); document.documentElement.className = ""; });

describe("the shared cases", () => {
  const { cases } = JSON.parse(readFileSync(join(__dirname, "../../../spec/cases/mini-player.json"), "utf8")) as { cases: Array<BackAt & { name: string; expect: BackTo }> };
  for (const c of cases) it(c.name, () => expect(miniBack(c)).toBe(c.expect));
});

describe("Down", () => {
  it("past the last row gets there, a held one doesn't; Up and Back give the focus back to where it was", () => {
    const p = page(false);
    app.reset(page(true)); app.push(p); start();
    expect(press("down", "right")).toBe("r1:c3");
    app.dispatch("down", true);
    expect(lit()).toBe("r1:c3");
    expect(press("down")).toBe("open");
    expect(press("down", "down")).toBe("open");
    expect(press("up")).toBe("r1:c3");
    expect(press("down", "back")).toBe("r1:c3");
    expect(app.top).toBe(p);
  });
  it("stays on the page without music", () => {
    app.reset(page(true));
    expect(press("down", "down", "down")).toBe("r1:c2");
  });
  it("doesn't leave an open menu", () => {
    const p = page(true);
    app.reset(p); start();
    const sheet = optionSheet(p.el, "Sort", ["One"], 0, () => undefined, () => undefined);
    const own = p.action, open = true;
    p.action = (a, r) => (open ? sheet.action(a) : own(a, r));
    press("down", "down", "down");
    expect(bar.el.querySelector(".focused")).toBe(null);
  });
  it("a page that loads anew meanwhile draws no second focus, and takes it up where it is by then", () => {
    const p = page(true);
    app.reset(p); start();
    press("down", "down");
    p.focus.set(p.cell(1));
    expect(lit()).toBe("open");
    expect(press("up")).toBe("r0:c1");
  });
  it("the pointer on the page takes the focus along", () => {
    const p = page(true);
    app.reset(p); start();
    press("down", "down");
    p.focus.set(p.cell(1), true);
    expect(lit()).toBe("r0:c1");
    expect(press("down")).toBe("r1:c2");
  });
  it("from Home's last row and back", async () => {
    noteInput(0);
    app.reset(homeScreen(app)); start();
    await wait(1300); // the demo's rows, one after the other
    expect(app.top!.el.querySelector(".pcard.focused")).not.toBe(null);
    let last = "";
    for (let i = 0; i < 40 && lit() !== "open"; i++) { last = lit(); press("down"); }
    expect(lit()).toBe("open");
    expect(app.top!.el.querySelector(".pcard.focused")).toBe(null);
    expect(press("up")).toBe(last);
    expect(app.top!.el.querySelectorAll(".pcard.focused").length).toBe(1);
  });
});

describe("its three stops", () => {
  it("cover and names, play / pause, next: and the ends are walls", () => {
    app.reset(page(true)); start();
    const p = music(app).player;
    press("down", "down");
    expect([press("left"), press("right"), press("right"), press("right")]).toEqual(["open", "toggle", "next", "next"]);
    press("ok");
    expect(p.track!.title).toBe("T1");
    press("left", "ok");
    expect([p.on, bar.el.querySelector('[data-do="toggle"]')!.getAttribute("aria-label")]).toEqual([false, "Play"]);
    press("left", "ok");
    expect(app.top!.ownsMusic).toBe(true);
  });
  it("never takes the focus by itself", () => {
    app.reset(page(true)); start();
    music(app).player.next();
    expect(lit()).toBe("r0:c0");
  });
});

describe("Back", () => {
  it("on a tab page goes there first, wherever the focus was; Up goes back to that place", () => {
    app.reset(page(true)); app.push(page(true)); start();
    press("right");
    expect(press("back")).toBe("open");
    expect(press("up")).toBe("r0:c1");
  });
  it("the second one is the page's own", () => {
    const root = page(true);
    app.reset(root); app.push(page(true)); start();
    press("back");
    app.dispatch("back", true); // still held: nothing
    expect(app.depth).toBe(2);
    press("back");
    expect([app.top === root, lit()]).toEqual([true, "r0:c0"]);
  });
  it("a details page goes back at once", async () => {
    const root = page(true);
    app.reset(root); app.push(detailsScreen(app, demoPlayable("paper-lanterns")!)); start();
    await wait(20);
    press("back");
    expect([app.top === root, lit()]).toEqual([true, "r0:c0"]);
  });
  it("without music nothing changes", () => {
    const root = page(true);
    app.reset(root); app.push(page(true));
    press("back");
    expect([app.top === root, lit()]).toEqual([true, "r0:c0"]);
  });
  it("what a page closes itself comes first", () => {
    const p = page(true), own = p.action;
    let open = true;
    p.action = (a, r) => (a === "back" && open ? (open = false, true) : own(a, r));
    app.reset(p); start();
    expect([press("back"), press("back")]).toEqual(["r0:c0", "open"]);
  });
});

describe("Back with the update card showing too", () => {
  let card: UpdateCard, root: Screen;
  beforeEach(async () => {
    root = page(true);
    const home = page(true);
    home.el.append(topNav("home").el);
    app.reset(root); app.push(home); start();
    press("right");
    card = installUpdateCard(app, { version: "99.0.0", how: "tv" });
    await card.check();
  });
  afterEach(() => card.stop());
  const inCard = (): boolean => !!card.el.querySelector(".focused");

  it("the card first, then the mini player, then the page's own", async () => {
    vi.useFakeTimers({ now: Date.now() + 5000, toFake: ["Date"] }); // no key for a while: it takes the focus
    try {
      await wait(400);
      expect([card.shown, inCard()]).toEqual([true, true]);
      expect([press("back"), card.shown, app.depth]).toEqual(["r0:c1", false, 2]);
      expect([press("back"), app.depth]).toEqual(["open", 2]);
      press("back");
      expect([app.top === root, lit()]).toEqual([true, "r0:c0"]);
    } finally { vi.useRealTimers(); }
  });
  it("a card without the focus stays; Up from the mini player goes to the page, not to it", () => {
    expect([card.shown, inCard()]).toEqual([true, false]);
    expect(press("back")).toBe("open");
    expect([press("up"), card.shown, inCard()]).toEqual(["r0:c1", true, false]);
  });
});

describe("what it no longer has is on Now playing", () => {
  const does = (el: HTMLElement): (string | null)[] => Array.from(el.querySelectorAll(".np-left .mu-controls [data-row]:not([data-disabled])")).map((e) => e.getAttribute("aria-label"));
  it("Stop at the end of the row; it closes the page and offers Undo", async () => {
    const root = page(true);
    app.reset(root); start();
    const np = nowPlayingScreen(app);
    app.push(np);
// (a Plex song has no heart; the volume is the browser's)
    expect(does(np.el).slice(-7)).toEqual(["Shuffle", "Previous", np.el.querySelector(".mu-btn.main")!.getAttribute("aria-label"), "Next", "Repeat", "Mute", "Volume", "Stop"].slice(-7));
    window.dispatchEvent(new KeyboardEvent("keydown"));
    press("right", "right", "right", "right", "right"); // (next, repeat, the TVs' mute, the browser's volume)
    expect(np.el.querySelector(".focused")!.getAttribute("aria-label")).toBe("Stop");
    press("ok");
    expect([app.top === root, music(app).player.track, document.querySelector(".mu-stopped")!.classList.contains("on"), lit()]).toEqual([true, null, true, "undo:Undo"]);
    press("ok");
    expect([music(app).player.track!.title, lit()]).toEqual(["T0", "toggle"]);
    expect(press("up")).toBe("r0:c0");
  });
});

describe("mute, where the volume is the TV's", () => {
  it("is the music's alone, stays on for the next songs, is seen in the mini player, and ends with Stop", () => {
    app.reset(page(true)); start();
    const p = music(app).player, np = nowPlayingScreen(app);
    app.push(np);
    const key = np.el.querySelector<HTMLElement>(".np-mute")!;
    expect(key.getAttribute("aria-label")).toBe("Mute");
    press("right", "right", "right", "ok");
    expect([p.muted, key.getAttribute("aria-label"), key.classList.contains("lit"), bar.el.classList.contains("muted")]).toEqual([true, "Unmute", true, true]);
    p.next();
    expect([p.muted, localStorage.getItem("lumenplay.music.volume.v1")]).toEqual([true, null]);
    press("ok");
    expect(p.muted).toBe(false);
    press("ok");
    p.stop();
    expect([p.muted, bar.el.classList.contains("muted")]).toEqual([false, false]);
  });
});

describe("phones keep their bar", () => {
  const stops = (): (string | null)[] => { const out = [bar.el.querySelector(".focused")!.getAttribute("data-do")]; for (;;) { press("right"); const d = bar.el.querySelector(".focused")!.getAttribute("data-do"); if (d === out[out.length - 1]) return out; out.push(d); } };
  it("with Stop, and previous where there is room", () => {
    document.documentElement.className = "m m-phone";
    app.reset(page(false)); start();
    expect(press("down", "down")).toBe("toggle");
    press("left");
    expect(stops()).toEqual(["open", "toggle", "next", "stop"]);
    document.documentElement.className = "m";
    press("left", "left", "left", "left");
    expect(stops()).toEqual(["open", "prev", "toggle", "next", "stop"]);
  });
  it("its style sheet shows them, the mini player's hides them", () => {
    const css = (f: string): string => readFileSync(join(__dirname, "../src/styles", f), "utf8");
    expect(css("music.css")).toContain('.mu-bar [data-do="prev"], .mu-bar [data-do="stop"] { display: none; }');
    expect(css("mobile/music.css")).toContain('html.m .mu-bar [data-do="prev"], html.m .mu-bar [data-do="stop"] { display: flex; }');
  });
});

describe("a song that names nobody", () => {
  const nobody = (by: string): Track => ({ ...song(9), title: "Alone", artist: by });
  const text = (): HTMLElement => bar.el.querySelector(".mu-bar-text")!;
  it("has no second line in the mini player, and the name stands in the middle; the next one's is back", () => {
    app.reset(page(true));
    music(app).player.play([nobody(" "), song(1), nobody("")], 0, false);
    expect([text().classList.contains("solo"), bar.el.querySelector(".mu-bar-artist")!.textContent]).toEqual([true, ""]);
    music(app).player.next();
    expect([text().classList.contains("solo"), bar.el.querySelector(".mu-bar-artist")!.textContent]).toEqual([false, "A"]);
    expect(bar.el.querySelector(".mu-bar-artist")!.classList.contains("mu-rolls")).toBe(true); // (it comes in like the name)
    music(app).player.next();
    expect(text().classList.contains("solo")).toBe(true);
  });
  it("on Now playing its line is no stop, and the queue's row has only the name", () => {
    app.reset(page(true));
    music(app).player.play([nobody(""), song(1)], 0, false);
    const np = nowPlayingScreen(app);
    app.push(np);
    expect(np.el.querySelector(".np-under")!.classList.contains("solo")).toBe(true);
    const line = np.el.querySelector(".np-artist")!;
    expect(line.hasAttribute("data-disabled")).toBe(true);
    expect(np.el.querySelector(".np-row .mu-song-names")!.children.length).toBe(1);
    expect(np.el.querySelector(".np-row")!.getAttribute("aria-label")).toBe("Alone");
    music(app).player.next();
    expect([np.el.querySelector(".np-under")!.classList.contains("solo"), line.hasAttribute("data-disabled"), line.textContent]).toEqual([false, false, "A"]);
  });
  it("the seek line and the names above it are within reach of the arrows", () => {
    app.reset(page(true)); start();
    const np = nowPlayingScreen(app);
    app.push(np);
    const row = (): string | null => np.el.querySelector(".focused")!.getAttribute("data-row");
    const way: Array<string | null> = [];
    for (let i = 0; i < 4; i++) { press("up"); way.push(row()); }
    expect(way.slice(0, 3)).toEqual(["np-s", "np-a", "np-t"]);
    press("down");
    for (let i = 0; i < 3; i++) press("down");
    expect(row()).toBe("np-c");
  });
  it("an album's own artist stands in", () => {
    const album: Album = { type: "album", refs: [{ kind: "plex", serverId: "s", id: "al" }], title: "B", artist: "The Band" };
    expect(credited([nobody(" "), song(1)], album).map((t) => t.artist)).toEqual(["The Band", "A"]);
    expect(credited([nobody("")], { ...album, artist: "" })[0].artist).toBe("");
    expect(subtitle({ ...album, artist: "  " })).toBe("");
  });
  it("the two lines are as close as on Android: no margins that become one", () => {
    const css = readFileSync(join(__dirname, "../src/styles/music.css"), "utf8");
    expect(css).toContain(".mu-bar-text, .np-names { position: relative; display: flex; flex-direction: column; }");
  });
});
