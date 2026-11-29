import { describe, expect, it } from "vitest";
import { CARDS, DURATION, card, firstContentShown, front, introWanted, launchIntro, zoom } from "../src/launchIntro";

// ported from app/src/test/.../ui/components/LaunchIntroTest.kt
describe("launch intro pose engine", () => {
  const end = DURATION;

  it("last frame is the static logo", () => {
    const f = front(end);
    // front card: rotate(8) about (50,56) → its bottom-left corner (26,74) lands here
    expect(f.angle).toBeCloseTo(8, 4);
    expect(Math.abs(f.x - 23.73)).toBeLessThan(0.01);
    expect(Math.abs(f.y - 70.48)).toBeLessThan(0.01);
    expect(zoom(end)).toBe(1);
    for (const c of CARDS) {
      const r = card(end, c, f)!;
      expect(r.pose.x).toBeCloseTo(c.home.x, 9);
      expect(r.pose.y).toBeCloseTo(c.home.y, 9);
      expect(r.pose.angle).toBe(c.home.angle);
      expect(r.alpha).toBe(1);
    }
  });

  it("first swing keeps the corner pinned and hides the cards", () => {
    for (const t of [0, 0.5, 0.7]) {
      const f = front(t);
      expect(f.x).toBe(22);
      expect(f.y).toBe(69);
      expect(card(t, CARDS[0], f)).toBeNull();
    }
    expect(Math.abs(front(0.78).angle - -20)).toBeLessThan(0.01);
  });

  it("cards are left behind in order", () => {
    let t = 0.78;
    while (!(front(t).angle > -5)) t += 0.005;
    const f = front(t);
    const amber = CARDS[0], cyan = CARDS[2];
    const a = card(t, amber, f)!.pose;
    expect(a.x).toBeCloseTo(amber.home.x, 9);
    expect(a.y).toBeCloseTo(amber.home.y, 9);
    expect(a.angle).toBe(amber.home.angle);
    expect(card(t, cyan, f)!.pose.angle).toBe(f.angle);
  });

  it("zooms in from nothing with an overshoot", () => {
    expect(zoom(0)).toBeCloseTo(0, 9);
    expect(zoom(0.3)).toBeGreaterThan(1);
  });
});

describe("launch intro gating", () => {
  it("is skipped for deep previews, screenshots, tests and reduced motion", () => {
    expect(introWanted("", false)).toBe(true);
    expect(introWanted("?demo", false)).toBe(true);
    expect(introWanted("?demo&screen=welcome", false)).toBe(false);
    expect(introWanted("?demo&keys=down,ok", false)).toBe(false);
    expect(introWanted("?nointro", false)).toBe(false);
    expect(introWanted("?demo&still", false)).toBe(false);
    expect(introWanted("", true)).toBe(false);
  });

  it("waits for the first screen's first content", () => {
    const root = document.createElement("div");
    expect(firstContentShown(root)).toBe(false);
    root.innerHTML = '<div class="screen home"><div class="details"><div class="details-content empty"><div class="hero-title"></div></div></div><div class="track"></div></div>';
    expect(firstContentShown(root)).toBe(false); // still loading
    root.querySelector(".track")!.appendChild(document.createElement("div"));
    expect(firstContentShown(root)).toBe(true); // cards
    root.innerHTML = '<div class="screen home"><div class="details-content empty"><div class="hero-title">Good evening</div></div></div>';
    expect(firstContentShown(root)).toBe(true); // loaded, nothing to show
    root.innerHTML = '<div class="screen onb"></div>';
    expect(firstContentShown(root)).toBe(true); // Welcome
  });
});

describe("launch intro overlay", () => {
  it("a key skips it, is swallowed (key-up too), and the overlay fades away", async () => {
    const stage = document.createElement("div");
    const root = document.createElement("div");
    stage.appendChild(root);
    document.body.appendChild(stage);
    launchIntro({ stage, root, search: "" });
    expect(stage.querySelector(".intro")).not.toBeNull();
    const seen: string[] = [];
    const listen = (e: Event) => seen.push(e.type);
    document.addEventListener("keydown", listen);
    document.addEventListener("keyup", listen);
    document.dispatchEvent(new KeyboardEvent("keydown", { keyCode: 13, bubbles: true }));
    await new Promise((r) => setTimeout(r, 600));
    expect(stage.querySelector(".intro")).toBeNull();
    document.dispatchEvent(new KeyboardEvent("keyup", { keyCode: 13, bubbles: true }));
    expect(seen).toEqual([]); // neither the skipping key nor its key-up reached the app
    document.dispatchEvent(new KeyboardEvent("keydown", { keyCode: 40, bubbles: true }));
    expect(seen).toEqual(["keydown"]); // afterwards keys work again
    document.removeEventListener("keydown", listen);
    document.removeEventListener("keyup", listen);
    stage.remove();
  });
});
