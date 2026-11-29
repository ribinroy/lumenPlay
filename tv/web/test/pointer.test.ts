import { describe, expect, it } from "vitest";
import { Focus } from "../src/ui/focus";
import { focusableAt, isDuplicateOk, OK_DEDUPE_MS, throttleOk, WHEEL_STEP_MS, wheelDir } from "../src/ui/pointer";

describe("pointer: wheel", () => {
  it("maps deltas to the dominant axis", () => {
    expect(wheelDir(0, 100)).toBe("down");
    expect(wheelDir(0, -3)).toBe("up");
    expect(wheelDir(120, 10)).toBe("right");
    expect(wheelDir(-40, 39)).toBe("left");
    expect(wheelDir(5, -5)).toBe("up"); // a tie goes vertical
    expect(wheelDir(0, 0)).toBeNull();
  });

  it("throttles to one step per 120 ms", () => {
    expect(WHEEL_STEP_MS).toBe(120);
    expect(throttleOk(0, 1000)).toBe(true);
    expect(throttleOk(1000, 1050)).toBe(false);
    expect(throttleOk(1000, 1119)).toBe(false);
    expect(throttleOk(1000, 1120)).toBe(true);
    expect(throttleOk(1000, 900)).toBe(true); // clock went back: don't lock up
    expect(throttleOk(1000, 1060, 50)).toBe(true);
  });

  it("drops an OK that doubles one of the other kind", () => {
    expect(isDuplicateOk(0, 5000)).toBe(false);
    expect(isDuplicateOk(5000, 5100)).toBe(true);
    expect(isDuplicateOk(5000, 5000 + OK_DEDUPE_MS)).toBe(false);
    expect(isDuplicateOk(5000, 4000)).toBe(false);
  });
});

describe("pointer: focus lookup", () => {
  function page(): { root: HTMLElement; a: HTMLElement; b: HTMLElement; off: HTMLElement; panel: HTMLElement; inSheet: HTMLElement } {
    const root = document.createElement("div");
    root.innerHTML = `<div data-row="r"><span class="inner">A</span></div><div data-row="r">B</div><div data-row="r" data-disabled>off</div>
      <div class="sheet-layer"><div class="panel"><div data-row="s">in sheet</div></div></div>`;
    document.body.appendChild(root);
    const rows = root.querySelectorAll("[data-row]");
    return { root, a: rows[0] as HTMLElement, b: rows[1] as HTMLElement, off: rows[2] as HTMLElement,
      panel: root.querySelector(".panel") as HTMLElement, inSheet: rows[3] as HTMLElement };
  }

  it("finds the owning engine — a sheet's own inside it, the latest per root", () => {
    const p = page();
    const old = new Focus(p.root);
    const pageFocus = new Focus(p.root); // a screen replacing its engine (onboarding pages)
    const sheetFocus = new Focus(p.panel);
    expect(Focus.of(p.a)).toBe(pageFocus);
    expect(Focus.of(p.a)).not.toBe(old);
    expect(Focus.of(p.inSheet)).toBe(sheetFocus);
    expect(Focus.of(document.body)).toBeNull();

    const hit = focusableAt(p.a.querySelector(".inner"));
    expect(hit && hit.el).toBe(p.a);
    expect(hit && hit.focus).toBe(pageFocus);
    expect(focusableAt(p.off)).toBeNull(); // data-disabled
    expect(focusableAt(p.root)).toBeNull();
    expect(focusableAt(null)).toBeNull();
    expect(pageFocus.has(p.inSheet)).toBe(false); // the page's engine skips the sheet
    expect(sheetFocus.has(p.inSheet)).toBe(true);
  });

  it("tells onChange the focus came from the pointer", () => {
    const p = page();
    const seen: Array<[string, boolean]> = [];
    const f = new Focus(p.root, (el, fromPointer) => seen.push([el.textContent ?? "", fromPointer]));
    f.set(p.b, true);
    f.move("left");
    expect(seen).toEqual([["B", true], ["A", false]]);
    expect(p.a.classList.contains("focused")).toBe(true);
    expect(p.b.classList.contains("focused")).toBe(false);
  });
});
