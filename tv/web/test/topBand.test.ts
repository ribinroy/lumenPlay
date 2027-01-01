import { readFileSync } from "node:fs";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { bandShown, scrollsPage, syncBand } from "../src/mobile/topBand";

const css = (f: string) => readFileSync(join(__dirname, `../src/styles/mobile/${f}.css`), "utf8");

/** A screen with [inner] scrollers in it, all at the top. */
function screen(cls: string, ...inner: string[]): HTMLElement {
  const el = document.createElement("div");
  el.className = `screen ${cls}`;
  for (const c of inner) { const n = document.createElement("div"); n.className = c; el.appendChild(n); }
  document.body.appendChild(el);
  return el;
}
const at = (el: HTMLElement, sel: string, y: number) => { (sel ? el.querySelector(sel)! : el).scrollTop = y; syncBand(el); return el.classList.contains("m-under"); };

beforeEach(() => { document.documentElement.className = "m m-phone"; });
afterEach(() => { document.body.innerHTML = ""; document.documentElement.className = ""; });

describe("the band behind the phone header", () => {
  it("isn't there at the top, comes with the content and goes again", () => {
    const el = screen("home");
    expect([0, 300, 0].map((y) => at(el, "", y))).toEqual([false, true, false]);
  });

  it("doesn't flicker around its threshold (Android TopBandTest)", () => {
    const run = (...ys: number[]) => { let was = false; return ys.map((y) => (was = bandShown(was, y))); };
    expect(run(6, 9, 7, 5, 8)).toEqual([false, true, true, true, true]);
    expect(run(20, 3, 5, 8, 9)).toEqual([true, false, false, false, true]);
  });

  it("follows the page inside Music and Settings; on a phone only the Settings page in front", () => {
    expect(at(screen("mu", "mu-scroll"), ".mu-scroll", 50)).toBe(true);
    const set = screen("settings-screen", "set-side", "set-pane2");
    expect(at(set, ".set-side", 200)).toBe(true);
    set.classList.add("m-detail"); // a section opens over the scrolled list
    expect(at(set, ".set-pane2", 0)).toBe(false);
    expect(at(set, ".set-pane2", 90)).toBe(true);
    document.documentElement.className = "m m-tablet"; // side by side: either
    expect(at(set, ".set-pane2", 0)).toBe(true);
  });

  it("fades while scrolling, but is right at once on a page opened elsewhere", () => {
    const el = screen("home");
    el.scrollTop = 300;
    syncBand(el, true);
    expect(el.className).toBe("screen home m-band-cut m-under");
    at(el, "", 0);
    expect(el.className).toBe("screen home");
    expect(css("base")).toMatch(/\.m-band-cut \.hdr-logo::before, html\.m \.m-band-cut \.squery::before \{ transition: none; \}/);
  });

  it("ignores rails and sheets", () => {
    const el = screen("home", "track", "sheet-body");
    expect(scrollsPage(el)).toBe(true);
    expect(scrollsPage(el.querySelector(".track"))).toBe(false);
    expect(scrollsPage(el.querySelector(".sheet-body"))).toBe(false);
    expect(scrollsPage(document)).toBe(false);
  });

  it("the style sheets show it only then, and never over Search's field or the chips", () => {
    expect(css("base")).toMatch(/\.hdr-logo::before \{[^}]*opacity: 0;/);
    expect(css("base")).toMatch(/html\.m \.m-under \.hdr-logo::before \{ opacity: 1; \}/);
    // Search: one band, the field's own, which reaches up behind the header
    expect(css("search")).toMatch(/\.search \.hdr-logo::before \{ display: none; \}/);
    expect(css("search")).toMatch(/\.search\.m-under \.squery::before \{ opacity: 1; \}/);
    expect(css("search")).toMatch(/html\.m \.squery \{[^}]*position: sticky;/);
    // Movies, Shows, Favorites: it ends where the chips stick
    expect(css("browse")).toMatch(/\.browse \.hdr-logo::before \{ height: var\(--m-top\);/);
  });
});
