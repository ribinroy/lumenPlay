/**
 * Browser build, mouse / trackpad (ui/pointer.ts web rules): hover highlights only — a click
 * selects — except on a title card, whose hover still drives the hero; the TV keeps hover = focus.
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { browseScreen } from "../src/screens/browse";
import { homeScreen } from "../src/screens/home";
import { settingsScreen } from "../src/screens/settings";
import { mirrorFocused } from "../src/ui/hoverCss";
import { installPointer, nativeScroller, scrolledBy, setWebPointer, wheelDelta } from "../src/ui/pointer";

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

const root = document.createElement("div");
document.body.appendChild(root);
const app = new App(root, "?demo");
installPointer(app); // once: its listeners are on the document

let mx = 0;
/** A real mouse move onto [el] (new coordinates each time, as the pointer requires). */
function hover(el: Element): void {
  mx += 7;
  el.dispatchEvent(new MouseEvent("mousemove", { bubbles: true, clientX: mx, clientY: 20 }));
}
function click(el: Element): void {
  el.dispatchEvent(new MouseEvent("click", { bubbles: true, button: 0, detail: 1 }));
}
const navItem = (name: string) =>
  Array.prototype.filter.call(root.querySelectorAll(".set-nav-item"), (n: HTMLElement) => n.textContent === name)[0] as HTMLElement;
const section = () => (root.querySelector(".set-nav-item.selected")?.textContent ?? "");

afterEach(async () => { setWebPointer(false); await tick(450); }); // clear of the OK de-duplication window

describe("web pointer: hover highlights, click selects", () => {
  it("Settings nav: hovering another section only draws the hover look; a click opens it", async () => {
    setWebPointer(true);
    app.reset(settingsScreen(app, "playback"));
    await tick(20);
    expect(section()).toBe("Playback");
    const display = navItem("Display");
    hover(display);
    expect(section()).toBe("Playback"); // hover selects nothing
    expect(display.classList.contains("hover")).toBe(true);
    expect(display.classList.contains("focused")).toBe(false);
    expect(root.querySelector(".set-pane-title")?.textContent).not.toBe("Display");
    hover(navItem("Audio"));
    expect(display.classList.contains("hover")).toBe(false); // one hover at a time
    click(display);
    await tick(20);
    expect(section()).toBe("Display");
  });

  it("TV (Magic Remote): hovering a section still focuses and opens it, as before", async () => {
    app.reset(settingsScreen(app, "playback"));
    await tick(20);
    const display = navItem("Display");
    hover(display);
    expect(display.classList.contains("focused")).toBe(true);
    expect(display.classList.contains("hover")).toBe(false);
    expect(section()).toBe("Display");
  });

  it("Home: hovering a title card still moves the hero (title + details) to it", async () => {
    setWebPointer(true);
    app.reset(homeScreen(app));
    await tick(120);
    const cards = Array.prototype.slice.call(root.querySelectorAll(".home .pcard")) as HTMLElement[];
    expect(cards.length).toBeGreaterThan(2);
    const target = cards[2];
    const title = target.querySelector(".pc-text b")?.textContent;
    hover(target);
    expect(target.classList.contains("focused")).toBe(true);
    // the details settle ~90 ms after a focus (later on a busy CI runner): wait for them, not a fixed tick
    await vi.waitFor(() => expect(root.querySelector(".details .details-content:last-child .hero-title")?.textContent).toBe(title), { timeout: 2000, interval: 30 });
  });

  it("Home: hovering a top-nav tab neither focuses nor opens it", async () => {
    setWebPointer(true);
    app.reset(homeScreen(app));
    await tick(120);
    const focusedBefore = root.querySelector(".home .pcard.focused");
    expect(focusedBefore).not.toBeNull();
    const pill = root.querySelector(".nav-pill") as HTMLElement;
    hover(pill);
    expect(pill.classList.contains("hover")).toBe(true);
    expect(pill.classList.contains("focused")).toBe(false);
    expect(root.querySelector(".home .pcard.focused")).toBe(focusedBefore); // the card keeps focus
    expect(root.querySelector(".home")).not.toBeNull();
  });
});

function wheel(el: Element, deltaX: number, deltaY: number): void {
  el.dispatchEvent(new WheelEvent("wheel", { bubbles: true, cancelable: true, deltaX, deltaY }));
}
const focusedTitle = () => root.querySelector(".pcard.focused .pc-text b")?.textContent ?? null;
const homeRows = () => Array.prototype.slice.call(root.querySelectorAll(".home .row")) as HTMLElement[];

describe("web pointer: the wheel scrolls, focus stays", () => {
  it("Home: sideways over a row scrolls that row; down scrolls the rows; the focused card never changes", async () => {
    setWebPointer(true);
    app.reset(homeScreen(app));
    await tick(150);
    const before = focusedTitle();
    expect(before).not.toBeNull();
    const track = homeRows()[0].querySelector(".track") as HTMLElement;
    const card = track.children[1] as HTMLElement;
    for (let i = 0; i < 6; i++) wheel(card, 40, 2); // a trackpad swipe: many small deltas
    expect(focusedTitle()).toBe(before);
    expect(track.style.transform).toBe("translate3d(-240px, 0px, 0px)");
    wheel(card, -1000, 0); // clamped at the start
    expect(track.style.transform).toBe("translate3d(0px, 0px, 0px)");
    const inner = root.querySelector(".rows-inner") as HTMLElement;
    wheel(card, 0, 120);
    expect(focusedTitle()).toBe(before);
    expect(inner.style.transform).toBe("translate3d(0px, -120px, 0px)");
    // a key snaps back to the focused card's row (TV behaviour) and moves focus
    app.dispatch("right", false);
    expect(inner.style.transform).toBe("translate3d(0px, 0px, 0px)");
    expect(focusedTitle()).not.toBe(before);
  });

  it("Movies grid: the wheel scrolls the grid (the rows scrolled to render), focus stays", async () => {
    setWebPointer(true);
    app.reset(browseScreen(app, "movies"));
    await tick(500);
    const before = focusedTitle();
    expect(before).not.toBeNull();
    const inner = root.querySelector(".bgrid-inner") as HTMLElement;
    const rows = () => (Array.prototype.map.call(inner.querySelectorAll(".pcard"), (c: HTMLElement) => c.getAttribute("data-row")) as string[])
      .filter((r, i, a) => a.indexOf(r) === i);
    const last = rows()[rows().length - 1];
    wheel(inner, 0, 150);
    expect(inner.style.transform).toBe("translate3d(0px, -150px, 0px)");
    expect(focusedTitle()).toBe(before);
    for (let i = 0; i < 40; i++) wheel(inner, 0, 100);
    // stops with the last row at the top; every row scrolled to is in the DOM
    expect(inner.style.transform).toMatch(/^translate3d\(0px, -\d+px, 0px\)$/);
    expect(rows()).toContain(last);
    expect(focusedTitle()).toBe(before);
    // a key moves on from the focused card, and the grid snaps back to it (TV behaviour)
    app.dispatch("right", false);
    expect(inner.style.transform).toBe("translate3d(0px, 0px, 0px)");
  });

  it("TV (Magic Remote): the wheel still steps the focus, as the arrows do", async () => {
    app.reset(homeScreen(app));
    await tick(150);
    const before = focusedTitle();
    const card = homeRows()[0].querySelector(".pcard") as HTMLElement;
    wheel(card, 40, 2);
    expect(focusedTitle()).not.toBe(before);
    expect(root.querySelector(".row-arrow")).toBeNull(); // no mouse arrows on the TV
  });

  it("Home: a row's › / ‹ buttons scroll it; focus stays", async () => {
    // fake timers (Date too): the two clicks are exactly 450 ms apart however busy the machine
    // is, so the second is never taken for the first's duplicate (flaky with a real wait)
    vi.useFakeTimers();
    try {
      setWebPointer(true);
      app.reset(homeScreen(app));
      await vi.advanceTimersByTimeAsync(150);
      const before = focusedTitle();
      const row = homeRows()[0];
      const track = row.querySelector(".track") as HTMLElement;
      click(row.querySelector(".row-arrow.next") as HTMLElement);
      expect(track.style.transform).not.toBe("");
      expect(track.style.transform).not.toBe("translate3d(0px, 0px, 0px)");
      expect(focusedTitle()).toBe(before);
      await vi.advanceTimersByTimeAsync(450); // (the OK de-duplication window)
      click(row.querySelector(".row-arrow.prev") as HTMLElement);
      expect(track.style.transform).toBe("translate3d(0px, 0px, 0px)");
      expect(root.querySelector(".details-screen")).toBeNull();
      await vi.advanceTimersByTimeAsync(450); // clear of the window before real timers return
    } finally {
      vi.useRealTimers();
    }
  });
});

describe("web pointer: one click opens a card", () => {
  it("Home: hovering a card at the row's edge doesn't slide the row away; one click opens its Details", async () => {
    setWebPointer(true);
    app.reset(homeScreen(app));
    await tick(150);
    const track = homeRows()[0].querySelector(".track") as HTMLElement;
    const card = track.children[3] as HTMLElement;
    const title = card.querySelector(".pc-text b")?.textContent ?? "?";
    const at = track.style.transform;
    hover(card); // (jsdom: every box is at 0,0 — the card reads as "at the left edge")
    expect(track.style.transform).toBe(at); // the card stays under the pointer
    click(card);
    await tick(20);
    expect(root.querySelector(".details-screen")?.textContent?.toLowerCase()).toContain(title.toLowerCase()); // (a logo's alt text may be upper case)
  });

  it("TV (Magic Remote): hovering an edge card still slides it into view, as before", async () => {
    app.reset(homeScreen(app));
    await tick(150);
    const track = homeRows()[0].querySelector(".track") as HTMLElement;
    const at = track.style.transform;
    hover(track.children[3] as HTMLElement);
    expect(track.style.transform).not.toBe(at);
  });

  it("Movies grid: one click opens Details", async () => {
    setWebPointer(true);
    app.reset(browseScreen(app, "movies"));
    await tick(500);
    click(root.querySelectorAll(".browse .pcard")[4]);
    await tick(20);
    expect(root.querySelector(".details-screen")).not.toBeNull();
  });
});

describe("web pointer: helpers", () => {
  it("reads wheel deltas in pixels; Shift + wheel is horizontal", () => {
    expect(wheelDelta({ deltaX: 0, deltaY: 30 })).toEqual([0, 30]);
    expect(wheelDelta({ deltaX: 0, deltaY: 3, deltaMode: 1 })).toEqual([0, 120]);
    expect(wheelDelta({ deltaX: 0, deltaY: 100, shiftKey: true })).toEqual([100, 0]);
    expect(wheelDelta({ deltaX: -12, deltaY: 2, shiftKey: true })).toEqual([-12, 2]);
  });

  it("clamps a scroll offset", () => {
    expect(scrolledBy(0, -50, 400)).toBe(0);
    expect(scrolledBy(380, 50, 400)).toBe(400);
    expect(scrolledBy(100, 50, 400)).toBe(150);
    expect(scrolledBy(100, 50, -10)).toBe(0); // nothing to scroll
  });

  it("CSS: each .focused rule gets a .hover twin (never under :not)", () => {
    expect(mirrorFocused(".a { x: y }")).toBe(".a { x: y }");
    expect(mirrorFocused(".chip.focused { color: red }")).toBe(".chip.focused, .chip.hover { color: red }");
    expect(mirrorFocused("@media (min-width: 1px) {\n.a.focused .b, .c { x: y } }"))
      .toBe("@media (min-width: 1px) {\n.a.focused .b, .c, .a.hover .b { x: y } }");
    expect(mirrorFocused(".a:not(.focused) { x: y } .b.focused-ish { x: y }")).toBe(".a:not(.focused) { x: y } .b.focused-ish { x: y }");
    expect(mirrorFocused("/* .x.focused { */ .x.focused::after { o: 1 }")).toBe(" .x.focused::after, .x.hover::after { o: 1 }");
  });
});

describe("web pointer: the wheel never moves focus (browser build); the TV steps as before", () => {
  const sheetFocused = () => root.querySelector(".sheet-layer .focused")?.textContent ?? null;
  /** Settings → Playback, its "Home network quality" picker open (a right-side sheet). */
  async function openPicker(): Promise<HTMLElement> {
    app.reset(settingsScreen(app, "playback"));
    await tick(20);
    const row = root.querySelector('[data-row="r:playback.quality_local"]') as HTMLElement;
    expect(row).not.toBeNull();
    click(row);
    await tick(20);
    const body = root.querySelector(".sheet-layer .sheet-body") as HTMLElement;
    expect(body).not.toBeNull();
    expect(body.querySelectorAll("[data-row]").length).toBeGreaterThan(2);
    return body;
  }
  /** Make [el] a native scroll box with [extra] px to scroll (jsdom lays nothing out). */
  function scrollable(el: HTMLElement, extra = 400): void {
    el.style.overflowY = "auto";
    Object.defineProperty(el, "clientHeight", { configurable: true, get: () => 300 });
    Object.defineProperty(el, "scrollHeight", { configurable: true, get: () => 300 + extra });
  }
  function wheelEvent(el: Element, deltaX: number, deltaY: number): WheelEvent {
    const e = new WheelEvent("wheel", { bubbles: true, cancelable: true, deltaX, deltaY });
    el.dispatchEvent(e);
    return e;
  }
  const focusedRow = () => root.querySelector(".focused")?.getAttribute("data-row") ?? null;

  it("Settings: the wheel over the section page scrolls it; over the nav nothing happens; the focus stays", async () => {
    setWebPointer(true);
    app.reset(settingsScreen(app, "playback"));
    await tick(20);
    const before = focusedRow();
    expect(before).not.toBeNull();
    const scroller = root.querySelector(".set-scroller") as HTMLElement;
    Object.defineProperty(scroller, "offsetHeight", { configurable: true, get: () => 3000 });
    const row = root.querySelector('[data-row="r:playback.quality_local"]') as HTMLElement;
    for (let i = 0; i < 5; i++) expect(wheelEvent(row, 0, 100).defaultPrevented).toBe(true); // a translated page, not native
    expect(scroller.style.transform).toBe("translate3d(0px, -500px, 0px)");
    for (let i = 0; i < 4; i++) { wheelEvent(navItem("Audio"), 0, 100); await tick(130); }
    wheelEvent(navItem("Audio"), 120, 0);
    expect(section()).toBe("Playback"); // no step to the next section
    expect(focusedRow()).toBe(before);
    // keyboard arrows still move the focus
    app.dispatch("down", false);
    expect(focusedRow()).not.toBe(before);
  });

  it("Settings: with a picker open, the wheel scrolls its list natively (no preventDefault) and never steps its focus", async () => {
    setWebPointer(true);
    const body = await openPicker();
    const before = sheetFocused();
    expect(before).not.toBeNull();
    scrollable(body); // styles/browser.css: overflow-y auto
    const rows = body.querySelectorAll("[data-row]");
    expect(wheelEvent(rows[0], 0, 120).defaultPrevented).toBe(false); // the browser scrolls the list
    await tick(130);
    wheelEvent(rows[1], 0, -120);
    expect(sheetFocused()).toBe(before);
    // over the sheet's title (nothing scrolls there): still no step
    const title = root.querySelector(".sheet-layer .sheet-title") as HTMLElement;
    for (let i = 0; i < 4; i++) { wheelEvent(title, 0, 120); await tick(130); }
    expect(sheetFocused()).toBe(before);
    // keyboard arrows still move the focus
    app.dispatch("down", false);
    expect(sheetFocused()).not.toBe(before);
  });

  it("Home: with a card menu open the wheel doesn't step the menu", async () => {
    setWebPointer(true);
    app.reset(homeScreen(app));
    await tick(150);
    const card = root.querySelector(".home .pcard.focused") as HTMLElement;
    expect(app.longPress(card)).toBe(true);
    await tick(20);
    const menuFocused = () => root.querySelector(".cmenu-row.focused")?.textContent ?? null;
    const before = menuFocused();
    expect(before).not.toBeNull();
    for (let i = 0; i < 3; i++) { wheelEvent(root.querySelector(".cmenu") as HTMLElement, 0, 120); await tick(130); }
    expect(menuFocused()).toBe(before);
    app.dispatch("down", false);
    expect(menuFocused()).not.toBe(before);
  });

  it("Home: right after a wheel gesture a hover doesn't focus a title card; later it does", async () => {
    setWebPointer(true);
    app.reset(homeScreen(app));
    await tick(150);
    const before = focusedTitle();
    const target = homeRows()[0].querySelectorAll(".pcard")[2] as HTMLElement;
    wheelEvent(target, 0, 40);
    hover(target); // the pointer jiggles mid-scroll
    expect(focusedTitle()).toBe(before);
    await tick(400);
    hover(target);
    expect(target.classList.contains("focused")).toBe(true);
  });

  it("TV (Magic Remote): with a picker open the wheel still steps its focus, with preventDefault", async () => {
    const body = await openPicker();
    const before = sheetFocused();
    expect(before).not.toBeNull();
    await tick(130);
    const e = wheelEvent(body.querySelectorAll("[data-row]")[0], 0, 120);
    expect(e.defaultPrevented).toBe(true);
    expect(sheetFocused()).not.toBe(before);
  });

  it("TV (Magic Remote): in Settings the wheel still steps the focus", async () => {
    app.reset(settingsScreen(app, "playback"));
    await tick(150);
    const before = focusedRow();
    wheelEvent(navItem("Playback"), 0, 120);
    expect(focusedRow()).not.toBe(before);
  });

  it("nativeScroller: the nearest box that scrolls along the wheel's axis", () => {
    const outer = document.createElement("div");
    const inner = document.createElement("div");
    const leaf = document.createElement("span");
    outer.appendChild(inner); inner.appendChild(leaf); document.body.appendChild(outer);
    expect(nativeScroller(leaf, 0, 100)).toBeNull();
    scrollable(outer);
    expect(nativeScroller(leaf, 0, 100)).toBe(outer);
    expect(nativeScroller(leaf, 100, 0)).toBeNull(); // sideways: outer only scrolls vertically
    expect(nativeScroller(leaf, 0, 100, inner)).toBeNull(); // stops at [stop]
    inner.style.overflowY = "hidden";
    expect(nativeScroller(leaf, 0, 100)).toBe(outer); // overflow hidden isn't a native scroller
    outer.remove();
  });
});
