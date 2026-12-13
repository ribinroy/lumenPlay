import { describe, expect, it } from "vitest";
import { fitHeroParts, hideLineEndDots, metaFit } from "../src/ui/metaFit";
import { detailsContent } from "../src/screens/heroDetails";
import type { MediaItem } from "../src/model";

// Android MetaFitTest's cases: 2025 · 2h 52m · Adventure (soft) · PG-13 · ★ 7.4
const hard = [false, false, true, false, false];
const nat = [40, 60, 90, 50, 45];

describe("metaFit (Android MetaFit.fit)", () => {
  it("fits untouched", () => expect(metaFit(nat, hard, 10, 400, 24)).toEqual(nat));
  it("the soft part shrinks first", () => expect(metaFit(nat, hard, 10, 300, 24)).toEqual([40, 60, 65, 50, 45]));
  it("a soft part too narrow is dropped with its dot", () => expect(metaFit(nat, hard, 10, 240, 24)).toEqual([40, 60, 0, 50, 45]));
  it("then the line is cut at its end: the last part ellipsized, or dropped below the minimum", () => {
    expect(metaFit(nat, hard, 10, 200, 24)).toEqual([40, 60, 0, 50, 0]);
    expect(metaFit(nat, hard, 10, 210, 24)).toEqual([40, 60, 0, 50, 30]);
  });
});

const rect = (el: Element, w: number) => Object.defineProperty(el, "getBoundingClientRect", { value: () => ({ width: w, height: 20, left: 0, right: w, top: 0, bottom: 20, x: 0, y: 0 }) });
const item = (o: Partial<MediaItem>): MediaItem => ({ key: "plex:s:1", kind: "plex", serverId: "s", serverName: "S", id: "1", type: "movie", title: "T", ...o } as MediaItem);

/** The hero's parts with jsdom stand-ins for layout: [natural] text widths, a 20 px dot, [room]. */
function hero(room: number, natural = [44, 76, 110, 62, 52]): HTMLElement {
  const meta = detailsContent(item({ year: 2024, durationMs: 172 * 60_000, genres: ["Adventure", "Action"], rating: "PG-13", score: 7.4 })).querySelector(".hero-meta")!;
  const parts = meta.querySelector(".parts") as HTMLElement;
  document.body.appendChild(meta);
  Array.prototype.forEach.call(parts.querySelectorAll(".t"), (t: Element, i: number) => rect(t, natural[i]));
  Array.prototype.forEach.call(parts.querySelectorAll(".dot"), (d: Element) => rect(d, 20));
  const sum = natural.reduce((a, b) => a + b, 0) + 20 * (natural.length - 1);
  Object.defineProperty(parts, "scrollWidth", { value: sum, configurable: true });
  Object.defineProperty(parts, "clientWidth", { value: Math.min(room, sum), configurable: true });
  return parts;
}
const shown = (parts: HTMLElement) => Array.prototype.filter.call(parts.children, (p: HTMLElement) => p.style.display !== "none")
  .map((p: HTMLElement) => ((p.querySelector(".dot") as HTMLElement | null)?.style.display === "none" ? "" : p.querySelector(".dot") ? "·" : "") + p.querySelector(".t")!.textContent + ((p.querySelector(".t") as HTMLElement).style.maxWidth ? `<${(p.querySelector(".t") as HTMLElement).style.maxWidth}>` : ""));

describe("Home hero meta line: cut like Android's, never a lone '·' (phones)", () => {
  it("a line that fits is left alone", () => {
    const p = hero(1000);
    fitHeroParts(p);
    expect(shown(p)).toEqual(["2024", "·2h 52m", "·Adventure", "·PG-13", "·★ 7.4"]);
  });
  it("narrow: the genre goes (with its dot), then the last part is ellipsized", () => {
    const p = hero(300); // hard parts 234 + 3 dots = 294
    fitHeroParts(p);
    expect(shown(p)).toEqual(["2024", "·2h 52m", "·PG-13", "·★ 7.4"]);
    const q = hero(290); // 290 − (44+20+76+20+62+20) = 48 ≥ the TV's 48 px minimum (24 dp) → the score ellipsized
    fitHeroParts(q);
    expect(shown(q)).toEqual(["2024", "·2h 52m", "·PG-13", "·★ 7.4<48px>"]);
  });
  it("narrower still: a part with no room is dropped with its dot (no trailing '·')", () => {
    const p = hero(250); // 8 px left for the score: dropped
    fitHeroParts(p);
    expect(shown(p)).toEqual(["2024", "·2h 52m", "·PG-13"]);
    // the room comes back (rotation / resize): the full line again
    Object.defineProperty(p, "clientWidth", { value: 1000, configurable: true });
    fitHeroParts(p);
    expect(shown(p)).toEqual(["2024", "·2h 52m", "·Adventure", "·PG-13", "·★ 7.4"]);
  });
});

describe("Details meta row on phones (wrapping): no dot at a line's end", () => {
  it("each part carries the dot after it; a dot before a line break is hidden", () => {
    const row = document.createElement("div");
    const tops = [0, 0, 0, 0, 24, 24];
    ["2024", "2h 52m", "PG-13", "★ 7.4", "Adventure, Action"].forEach((t, i) => {
      const u = document.createElement("span");
      u.className = "mp";
      u.innerHTML = `<span>${t}</span><span class="dot">·</span>`;
      Object.defineProperty(u, "offsetTop", { value: tops[i] });
      row.appendChild(u);
    });
    const marks = document.createElement("span");
    Object.defineProperty(marks, "offsetTop", { value: tops[5] });
    row.appendChild(marks);
    hideLineEndDots(row);
    const vis = Array.prototype.map.call(row.querySelectorAll(".dot"), (d: HTMLElement) => d.style.visibility);
    expect(vis).toEqual(["", "", "", "hidden", ""]);
  });
});
