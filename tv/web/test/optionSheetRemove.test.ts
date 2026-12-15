import { describe, expect, it } from "vitest";
import { optionSheet } from "../src/ui/sheet";

describe("option sheet: a row's trailing × (recent servers on a phone)", () => {
  it("only rows with remove get one; tapping it closes the sheet and runs it without picking", () => {
    const host = document.createElement("div");
    document.body.appendChild(host);
    const picked: string[] = [];
    const removed: string[] = [];
    let closed = 0;
    const s = optionSheet(host, "Jellyfin server", null, [
      { id: "a", label: "Cloud Library", sub: "jellyfin.example.com · Recent", remove: { label: "Forget a recent server: Cloud Library", run: () => removed.push("a") } },
      { id: "b", label: "Media Room", sub: "192.168.0.20:8096" },
    ], [], (id) => picked.push(id), () => { closed++; });
    const buttons = s.el.querySelectorAll<HTMLButtonElement>(".sheet-remove");
    expect(buttons.length).toBe(1);
    expect(buttons[0].getAttribute("aria-label")).toBe("Forget a recent server: Cloud Library");
    expect(buttons[0].closest(".glass-row")?.textContent).toContain("Cloud Library");
    let reachedDocument = false;
    const spy = () => { reachedDocument = true; };
    document.addEventListener("click", spy);
    buttons[0].click();
    document.removeEventListener("click", spy);
    expect(removed).toEqual(["a"]);
    expect(picked).toEqual([]);
    expect(closed).toBe(1);
    expect(reachedDocument).toBe(false); // ui/pointer.ts's tap = OK never sees it
    host.remove();
  });
});
