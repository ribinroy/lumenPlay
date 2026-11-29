import { describe, expect, it } from "vitest";
import { gridChanged, MIN_COLS, mobileGrid, visibleRows } from "../src/mobile/grid";

// widths are the grid's inner width: viewport − 2 × gutter (16 px phones, 28 px tablets)
describe("mobile poster grid geometry", () => {
  it("3 columns on portrait phones, more on landscape phones and tablets", () => {
    expect(mobileGrid(390 - 32, 12, 112).cols).toBe(3);
    expect(mobileGrid(412 - 32, 12, 112).cols).toBe(3);
    expect(mobileGrid(844 - 32, 12, 104).cols).toBe(7);
    expect(mobileGrid(820 - 56, 16, 144).cols).toBe(5);
    expect(mobileGrid(1180 - 56, 16, 144).cols).toBe(7);
  });

  it("never fewer than MIN_COLS, even on a tiny or unmeasured grid", () => {
    expect(mobileGrid(200, 12, 112).cols).toBe(MIN_COLS);
    const g = mobileGrid(0, 12, 112);
    expect(g.cols).toBe(MIN_COLS);
    expect(g.cellW).toBeGreaterThan(0);
  });

  it("cells share the width exactly, 2:3 posters, rows a pitch apart", () => {
    const g = mobileGrid(358, 12, 112);
    expect(g.cellW * g.cols + g.gapX * (g.cols - 1)).toBeCloseTo(358, 6);
    expect(g.cellH).toBeCloseTo(g.cellW * 1.5, 6);
    expect(g.pitch).toBeCloseTo(g.cellH + g.gapY, 6);
    expect(g.gapX).toBe(12);
  });

  it("re-lays out only when the geometry really changes (or the mode flips)", () => {
    const a = mobileGrid(358, 12, 112);
    expect(gridChanged(a, mobileGrid(358.2, 12, 112))).toBe(false);
    expect(gridChanged(a, mobileGrid(812, 12, 104))).toBe(true);
    expect(gridChanged(null, a)).toBe(true);
    expect(gridChanged(a, null)).toBe(true);
    expect(gridChanged(null, null)).toBe(false);
  });
});

describe("mobile grid virtualisation window", () => {
  it("the visible rows plus a buffer each side, clamped", () => {
    // 200 px rows, a 700 px viewport scrolled 1000 px into the grid: rows 5–8 visible
    expect(visibleRows(1000, 700, 200, 100)).toEqual({ first: 5, lo: 2, hi: 11 });
    expect(visibleRows(1000, 700, 200, 100, 1)).toEqual({ first: 5, lo: 4, hi: 9 });
  });

  it("a grid starting below the top counts from row 0; the end clamps to the last row", () => {
    expect(visibleRows(-300, 700, 200, 100)).toEqual({ first: 0, lo: 0, hi: 5 });
    expect(visibleRows(5000, 700, 200, 10)).toEqual({ first: 9, lo: 6, hi: 9 });
  });

  it("no rows: an empty window", () => {
    const v = visibleRows(0, 700, 200, 0);
    expect(v.hi).toBeLessThan(v.lo);
  });
});
