/**
 * Browser build, mouse / trackpad (ui/pointer.ts web rules): hover highlights only — a click
 * selects — except on a title card, whose hover still drives the hero; the TV keeps hover = focus.
 */
import { afterEach, describe, expect, it } from "vitest";
import { App } from "../src/app";
import { homeScreen } from "../src/screens/home";
import { settingsScreen } from "../src/screens/settings";
import { mirrorFocused } from "../src/ui/hoverCss";
import { installPointer, scrolledBy, setWebPointer, wheelDelta } from "../src/ui/pointer";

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
    await tick(150); // (a focus right after another settles its details 90 ms later)
    expect(target.classList.contains("focused")).toBe(true);
    expect(root.querySelector(".details .details-content:last-child .hero-title")?.textContent).toBe(title);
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
