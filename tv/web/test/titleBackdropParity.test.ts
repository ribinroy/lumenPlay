// @vitest-environment node
import { existsSync, readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import { BD_H, BD_W, DEBOUNCE_MS, SHIFT, STALE_MS } from "../src/ui/titleBackdrop";

// Android draws the same backdrop (components/TitleBackdrop.kt): the mask stops, opacity, box and timings
// must stay in step. Skipped where the repo root isn't there (tv/docker copies only tv/web).
const KT = fileURLToPath(new URL("../../../app/src/main/java/com/ribin/lumenplay/ui/components/TitleBackdrop.kt", import.meta.url));
describe.skipIf(!existsSync(KT))("parity with Android's TitleBackdrop.kt", () => {
  const kt = existsSync(KT) ? readFileSync(KT, "utf8") : "";
  const css = readFileSync(fileURLToPath(new URL("../src/styles.css", import.meta.url)), "utf8");
  const rule = css.slice(css.indexOf(".title-bd {"), css.indexOf("}", css.indexOf(".title-bd {")));
  /** `listOf(0f to 0f, 0.18f to 0.06f, …)` → [[0, 0], [0.18, 0.06], …] */
  const ktStops = (name: string): number[][] => {
    const m = new RegExp(`${name} = listOf\\((.+)\\)\\n`).exec(kt);
    return m ? m[1].split(",").map((p) => p.replace(/f/g, "").split(" to ").map(Number)) : [];
  };
  /** `linear-gradient(90deg, rgba(0, 0, 0, .06) 18%, #000 75%)` → [[0.18, 0.06], [0.75, 1]] */
  const cssStops = (deg: string): number[][] => {
    const start = rule.indexOf(`linear-gradient(${deg}, `) + `linear-gradient(${deg}, `.length;
    const body = rule.slice(start, rule.indexOf("%)", start) + 1);
    return body.split(/,\s*(?=rgba|#)/).map((s) => {
      const a = /rgba\(0, 0, 0, ([\d.]+)\)/.exec(s);
      const at = /\s([\d.]+)%?$/.exec(s.trim());
      return [at ? Number(at[1]) / 100 : 0, a ? Number(a[1]) : 1];
    });
  };
  it("mask stops", () => {
    expect(cssStops("90deg")).toEqual(ktStops("MASK_X"));
    expect(cssStops("180deg")).toEqual(ktStops("MASK_Y"));
    expect(ktStops("MASK_X").length).toBeGreaterThan(2);
  });
  it("opacity, box and timings", () => {
    const num = (re: RegExp, s: string) => Number((re.exec(s) || [])[1]);
    expect(num(/BACKDROP_ALPHA = ([\d.]+)f/, kt)).toBe(num(/opacity: ([\d.]+);/, rule));
    expect(num(/BACKDROP_W = (\d+)\.dp/, kt) * 2).toBe(BD_W);
    expect(num(/BACKDROP_H = (\d+)\.dp/, kt) * 2).toBe(BD_H);
    expect(num(/width: (\d+)px/, rule)).toBe(BD_W);
    expect(num(/height: (\d+)px/, rule)).toBe(BD_H);
    expect(num(/DEBOUNCE_MS = (\d+)L/, kt)).toBe(DEBOUNCE_MS);
    expect(num(/STALE_MS = (\d+)L/, kt)).toBe(STALE_MS);
  });
  it("slide with the move: offset and durations (the details block's)", () => {
    const num = (re: RegExp, s: string) => Number((re.exec(s) || [])[1]);
    const layer = (sel: string) => { const i = css.indexOf(sel); return css.slice(i, css.indexOf("}", i)); };
    expect(num(/BACKDROP_SHIFT = (\d+)\.dp/, kt) * 2).toBe(SHIFT);
    expect(num(/SLIDE_IN_MS = (\d+)/, kt)).toBe(num(/transform \.(\d+)s/, layer(".title-bd-layer {")) * 10);
    expect(num(/SLIDE_OUT_MS = (\d+)/, kt)).toBe(num(/transform \.(\d+)s/, layer(".title-bd-layer.out {")) * 10);
    // the details block's own slide (DetailsBlock.kt: slideIn tween(230), slideOut tween(170), 12.dp)
    expect(css).toMatch(/\.details-content \{[^}]*transform \.23s/);
    expect(css).toMatch(/\.details-content\.out \{[^}]*transform \.17s/);
  });
});
