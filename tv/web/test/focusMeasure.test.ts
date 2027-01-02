import { afterEach, describe, expect, it, vi } from "vitest";
import { Focus } from "../src/ui/focus";

/** Two rows of ten; [measured] = the elements whose box was read. */
function page() {
  const measured = new Set<Element>();
  const root = document.createElement("div");
  for (const row of ["a", "b"]) for (let i = 0; i < 10; i++) {
    const el = document.createElement("div");
    el.setAttribute("data-row", row);
    el.id = `${row}${i}`;
    vi.spyOn(el, "getBoundingClientRect").mockImplementation(() => { measured.add(el); return { left: i * 100 + (row === "b" ? 210 : 0), width: 100 } as DOMRect; });
    root.appendChild(el);
  }
  document.body.appendChild(root);
  return { focus: new Focus(root), at: (id: string) => root.querySelector(`#${id}`) as HTMLElement, measured };
}

describe("Focus.move reads only the boxes it needs (each read can force a layout of the page)", () => {
  afterEach(() => { document.body.innerHTML = ""; });

  it("along a row, and back to a remembered element: none", () => {
    const { focus, at, measured } = page();
    focus.set(at("a4"));
    focus.move("right");
    focus.move("left");
    focus.move("left");
    expect(focus.element?.id).toBe("a3");
    expect(measured.size).toBe(0);
    focus.set(at("b0"));
    expect(focus.move("up")).toBe(true);
    expect(focus.element?.id).toBe("a3");
    expect(measured.size).toBe(0);
  });

  it("into a row for the first time: that row and the focused element, and it lands on the nearest", () => {
    const { focus, at, measured } = page();
    focus.set(at("a4"));
    focus.move("down");
    expect(focus.element?.id).toBe("b2");
    expect([...measured].map((e) => e.id).sort()).toEqual(["a4", "b0", "b1", "b2", "b3", "b4", "b5", "b6", "b7", "b8", "b9"]);
  });
});
