/**
 * Now playing comes out of the bar and goes back into it. On a big screen the bar's small cover grows to the
 * large one while the rest comes in around it; on a phone the page is a sheet from the bottom; with no bar in
 * sight it fades in, a little lower than its place. All of it are transitions between two states (music.css
 * .np-far), so Back on the way in turns round from where things just are. It is the page's own cover that flies:
 * there is nothing to clean up if another page comes in between. A finger on the bar pulls the sheet up ([Hand]).
 */
import type { Screen } from "../app";
import { h } from "../ui/dom";

/** Where a picture is: its middle and width, in window pixels. */
export interface Spot { x: number; y: number; w: number;
  /** Only a piece of it is to be seen, on the Music page's card: how much is cut off above and below, and left and right, its corners, and what it melts into (r, g, b). */
  cut?: { top: number; side: number; radius: number; tone: string } }
type Way = "fly" | "sheet" | "rise" | "fade";
const WAYS: Way[] = ["fly", "sheet", "rise", "fade"];
export const ARRIVE_MS = 440, LEAVE_MS = 360, FADE_MS = 180;

/** [a, e, f] of an element's transform: its scale and where it is moved. */
export function movedBy(el: HTMLElement): [number, number, number] {
  const m = /matrix\(([^)]+)\)/.exec(getComputedStyle(el).transform || "");
  const v = m ? m[1].split(",").map(Number) : [];
  return v.length === 6 ? [v[0] || 1, v[4], v[5]] : [1, 0, 0];
}

/** A finger holds the sheet: [at] = how far up it is (0..1). Let go, it opens; taken back by App.pop it goes down from there. */
export interface Hand { at: number; move?(at: number): void; open?(): void }

export interface ArriveDeps {
  el: HTMLElement;
  art: HTMLElement;
  /** The bar's cover at rest; null = the bar isn't there. */
  spot(): Spot | null;
  /** The bar's own cover is away with this page. */
  lend(away: boolean): void;
  phone(): boolean;
}

export const calm = (): boolean => {
  const c = document.documentElement.classList;
  return c.contains("lite") || c.contains("still") || typeof window.matchMedia === "function" && !!window.matchMedia("(prefers-reduced-motion: reduce)")?.matches;
};

/** [from]: the bar was there when the page was asked for. */
export function arrival(d: ArriveDeps, from: boolean, hand?: Hand): NonNullable<Screen["over"]> {
  const c = d.el.classList;
  let timer: ReturnType<typeof setTimeout> | undefined, way: Way | null = null, melt: HTMLElement | null = null;
  const pick = (spot: Spot | null, bar: boolean): Way => (calm() ? "fade" : bar && d.phone() ? "sheet" : spot ? "fly" : "rise");
  function aim(s: Spot): void {
    const r = d.art.getBoundingClientRect(), [a, e, f] = movedBy(d.art), k = r.width / (d.art.offsetWidth * a) || 1;
    const set = (n: string, v: string): void => d.el.style.setProperty(n, v);
    set("--fx", `${((s.x - r.left - r.width / 2) / k + e).toFixed(1)}px`);
    set("--fy", `${((s.y - r.top - r.height / 2) / k + f).toFixed(1)}px`);
    const fs = s.w / (d.art.offsetWidth * k) || 0.15, cut = s.cut;
    set("--fs", fs.toFixed(4));
    if (!cut) return;
    const own = (n: number): string => `${(n / k / fs).toFixed(1)}px`;
    set("--ft", own(cut.top)); set("--fl", own(cut.side)); set("--fr", own(cut.radius));
    if (!melt || melt.parentNode !== d.art) { whole(); d.art.appendChild(melt = h("i", { class: "np-melt" })); }
    melt.style.setProperty("--tone", cut.tone);
  }
  function whole(): void { if (melt && melt.parentNode) melt.parentNode.removeChild(melt); melt = null; }
  function be(w: Way, s: Spot | null = null): void { way = w; c.toggle("np-card", w === "fly" && !!s && !!s.cut); for (const x of WAYS) c.toggle(`np-${x}`, x === w); d.lend(w === "fly"); }
  function after(ms: number, then: () => void): void {
    if (timer) clearTimeout(timer);
    timer = setTimeout(() => { timer = undefined; way = null; for (const x of WAYS) c.remove(`np-${x}`); c.remove("np-card"); whole(); d.lend(false); then(); }, ms);
  }
  return {
    enter(done) {
      if (hand) {
        const at = (v: number): void => d.el.style.setProperty("--up", v.toFixed(4));
        at(hand.at);
        be("sheet");
        c.add("np-hand");
        hand.move = at;
        hand.open = () => { if (!c.contains("np-hand")) return; void d.el.offsetWidth; c.remove("np-hand"); after(ARRIVE_MS, done); };
        return;
      }
      const spot = from && !d.phone() ? d.spot() : null;
      const w = pick(spot, from);
      if (spot && w === "fly") aim(spot);
      c.add("np-set", "np-far");
      be(w, spot);
      void d.el.offsetWidth;
      c.remove("np-set");
      c.remove("np-far");
      after(way === "fade" ? FADE_MS : ARRIVE_MS, done);
    },
    leave(done) {
      const bar = d.spot(), spot = d.phone() ? null : bar;
      const w = pick(spot, !!bar);
      if (spot && w === "fly") aim(spot);
      if (w !== way) { be(w, spot); void d.el.offsetWidth; }
      c.add("np-far", "np-gone");
      c.remove("np-hand");
      after(w === "fade" ? FADE_MS : LEAVE_MS, done);
    },
  };
}
