import { describe, expect, it } from "vitest";
import { addressSheet } from "../src/ui/sheet";

describe("manual server address sheet", () => {
  it("puts Cancel first, then Connect (as every confirm); Down from the field lands on Connect", () => {
    const host = document.createElement("div");
    document.body.appendChild(host);
    let closed = false;
    const s = addressSheet(host, "Jellyfin server address", "hint", async () => null, () => { closed = true; });
    const btns = Array.prototype.map.call(s.el.querySelectorAll(".sheet-actions .pill-btn"), (b: Element) => b.textContent) as string[];
    expect(btns).toEqual(["Cancel", "Connect"]);
    expect(s.el.querySelector(".sheet-field")?.classList.contains("focused")).toBe(true);
    s.action("down");
    expect(s.el.querySelector(".pill-btn.focused")?.textContent).toBe("Connect");
    s.action("left");
    expect(s.el.querySelector(".pill-btn.focused")?.textContent).toBe("Cancel");
    s.action("ok");
    expect(closed).toBe(true);
    host.remove();
  });
});
