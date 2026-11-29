import { afterEach, describe, expect, it } from "vitest";
import { App, type Screen } from "../src/app";
import { LongPress, moved, nearestScroll, SLOP } from "../src/mobile/gestures";
import { formFactor, mobileOverride, mobileWanted, modeClasses, orientation } from "../src/mobile/mode";
import { enableHighlightGate, Focus, hideHighlight, highlightHidden, noteTouch, revealHighlight, showFocused, TOUCH_MOUSE_MS } from "../src/ui/focus";

const vp = (width: number, height: number, coarse: boolean, search = "") => ({ width, height, coarse, search });

describe("mobile mode detection", () => {
  it("phones and tablets (touch) get it, in both orientations", () => {
    expect(mobileWanted(vp(390, 844, true))).toBe(true);
    expect(mobileWanted(vp(844, 390, true))).toBe(true);
    expect(mobileWanted(vp(412, 915, true))).toBe(true);
    expect(mobileWanted(vp(820, 1180, true))).toBe(true);
    expect(mobileWanted(vp(1180, 820, true))).toBe(true);
    expect(mobileWanted(vp(1366, 1024, true))).toBe(true); // 12.9" iPad Pro
  });

  it("desktops keep the TV stage; a very narrow window gets mobile", () => {
    expect(mobileWanted(vp(1440, 900, false))).toBe(false);
    expect(mobileWanted(vp(1024, 700, false))).toBe(false);
    expect(mobileWanted(vp(759, 900, false))).toBe(true);
    expect(mobileWanted(vp(1920, 1080, true))).toBe(false); // a touch TV / big touch screen
  });

  it("?mobile= forces it either way", () => {
    expect(mobileOverride("")).toBeNull();
    expect(mobileOverride("?demo")).toBeNull();
    expect(mobileOverride("?mobile")).toBe(true);
    expect(mobileOverride("?demo&mobile=1")).toBe(true);
    expect(mobileOverride("?mobile=0&demo")).toBe(false);
    expect(mobileOverride("?mobile=off")).toBe(false);
    expect(mobileOverride("?mobiles=1")).toBeNull();
    expect(mobileWanted(vp(1440, 900, false, "?mobile=1"))).toBe(true);
    expect(mobileWanted(vp(390, 844, true, "?mobile=0"))).toBe(false);
  });

  it("form factor, orientation and the html classes", () => {
    expect(formFactor(390, 844)).toBe("phone");
    expect(formFactor(844, 390)).toBe("phone");
    expect(formFactor(820, 1180)).toBe("tablet");
    expect(orientation(390, 844)).toBe("portrait");
    expect(orientation(844, 390)).toBe("landscape");
    expect(modeClasses(vp(390, 844, true))).toEqual(["m", "m-phone", "m-portrait"]);
    expect(modeClasses(vp(1180, 820, true))).toEqual(["m", "m-tablet", "m-landscape"]);
    expect(modeClasses(vp(1440, 900, false))).toEqual([]);
  });
});

describe("touch gestures", () => {
  function clock() {
    let fn: (() => void) | null = null;
    return { c: { set: (f: () => void) => { fn = f; return 1; }, clear: () => { fn = null; } }, fire: () => { const f = fn; fn = null; if (f) f(); }, get armed() { return fn !== null; } };
  }

  it("a finger held still fires the long press once; lifting reports it", () => {
    const k = clock();
    let n = 0;
    const lp = new LongPress(() => n++, k.c);
    lp.start(100, 100);
    expect(lp.pending).toBe(true);
    lp.move(103, 104); // within the slop
    k.fire();
    expect(n).toBe(1);
    expect(lp.end()).toBe(true);
  });

  it("a pan, an early lift or a second finger cancel it", () => {
    const k = clock();
    let n = 0;
    const lp = new LongPress(() => n++, k.c);
    lp.start(100, 100);
    lp.move(100, 100 + SLOP + 1);
    expect(k.armed).toBe(false);
    lp.start(10, 10);
    expect(lp.end()).toBe(false);
    expect(k.armed).toBe(false);
    lp.start(10, 10, 2);
    expect(k.armed).toBe(false);
    expect(n).toBe(0);
  });

  it("moved() uses the slop radius", () => {
    expect(moved(0, 0, 6, 8)).toBe(false); // 10 px exactly
    expect(moved(0, 0, 7, 8)).toBe(true);
  });

  it("nearestScroll moves only as far as needed", () => {
    expect(nearestScroll(0, 300, 50, 100)).toBe(0); // visible: stays
    expect(nearestScroll(0, 300, 280, 100)).toBe(80); // past the end: aligns the end
    expect(nearestScroll(200, 300, 100, 50)).toBe(100); // before the start: aligns the start
    expect(nearestScroll(0, 300, 280, 100, 16)).toBe(96);
    expect(nearestScroll(0, 300, 500, 400)).toBe(500); // bigger than the view: its start
  });
});

describe("browser: no focus highlight until a key press", () => {
  afterEach(() => { enableHighlightGate(false); document.body.innerHTML = ""; });

  function page() {
    const root = document.createElement("div");
    root.innerHTML = '<div data-row="r">A</div><div data-row="r">B</div>';
    document.body.appendChild(root);
    const [a, b] = Array.prototype.slice.call(root.querySelectorAll("[data-row]")) as HTMLElement[];
    return { root, a, b, focus: new Focus(root) };
  }

  it("off (TV): focusing draws the highlight at once", () => {
    const { a, focus } = page();
    focus.set(a);
    expect(a.classList.contains("focused")).toBe(true);
    expect(highlightHidden()).toBe(false);
  });

  it("focus is tracked but not drawn; the first key reveals it where it is", () => {
    enableHighlightGate();
    const { a, b, focus } = page();
    focus.set(a);
    expect(focus.element).toBe(a);
    expect(a.classList.contains("focused")).toBe(false);
    focus.move("right"); // focus still moves underneath (screens keep their logic)
    expect(focus.element).toBe(b);
    expect(b.classList.contains("focused")).toBe(false);
    expect(highlightHidden()).toBe(true);
    expect(revealHighlight()).toBe(true);
    expect(b.classList.contains("focused")).toBe(true);
    expect(a.classList.contains("focused")).toBe(false);
    expect(highlightHidden()).toBe(false);
    focus.set(a); // after the reveal, focus draws as on the TV
    expect(a.classList.contains("focused")).toBe(true);
  });

  it("a mouse hover shows it; a touch hides it and its emulated hover doesn't bring it back", () => {
    enableHighlightGate();
    const { a, b, focus } = page();
    focus.set(a);
    focus.set(b, true); // real mouse hover
    expect(b.classList.contains("focused")).toBe(true);
    const t = Date.now();
    noteTouch(t);
    expect(b.classList.contains("focused")).toBe(false);
    expect(focus.element).toBe(b);
    focus.set(a, true); // the tap's emulated mousemove / click
    expect(a.classList.contains("focused")).toBe(false);
    noteTouch(t - TOUCH_MOUSE_MS - 1); // long after the touch: a real mouse again
    focus.set(b, true);
    expect(b.classList.contains("focused")).toBe(true);
  });

  it("every screen change hides it again", () => {
    enableHighlightGate();
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    const screen = (): Screen & { focus: Focus; card: HTMLElement } => {
      const el = document.createElement("div");
      el.innerHTML = '<div data-row="r">card</div>';
      const card = el.firstChild as HTMLElement;
      const focus = new Focus(el);
      return { el, focus, card, action: () => false, enter() { focus.first(); } };
    };
    const home = screen();
    app.reset(home);
    expect(home.focus.element).toBe(home.card);
    expect(home.card.classList.contains("focused")).toBe(false);
    revealHighlight();
    expect(home.card.classList.contains("focused")).toBe(true);
    const movies = screen();
    app.push(movies);
    expect(movies.card.classList.contains("focused")).toBe(false);
    app.pop(); // back on Home: its card isn't drawn as selected either
    expect(home.card.classList.contains("focused")).toBe(false);
    expect(home.focus.element).toBe(home.card);
  });

  it("showFocused (a menu restoring its card) respects the gate", () => {
    enableHighlightGate();
    const { a, focus } = page();
    focus.set(a);
    a.classList.remove("focused");
    showFocused(a);
    expect(a.classList.contains("focused")).toBe(false);
    hideHighlight();
    expect(revealHighlight()).toBe(true);
    expect(a.classList.contains("focused")).toBe(true);
  });
});
