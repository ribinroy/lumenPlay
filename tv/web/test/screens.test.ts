import { describe, expect, it } from "vitest";
import { App } from "../src/app";
import { browseScreen } from "../src/screens/browse";
import { searchScreen } from "../src/screens/search";
import { focusableAt } from "../src/ui/pointer";

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

function demoApp(): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  return { app: new App(root, "?demo"), root };
}

describe("Movies grid (demo): remote + Magic Remote pointer", () => {
  it("loads the merged grid, moves with the remote, hover focuses a card, a click on a chip opens its sheet", async () => {
    const { app, root } = demoApp();
    app.reset({ el: document.createElement("div"), action: () => false });
    const s = browseScreen(app, "movies");
    app.push(s);
    await tick(50);
    const cards = root.querySelectorAll(".browse .pcard");
    expect(cards.length).toBeGreaterThan(6);
    expect(root.querySelector(".bcount")?.textContent).toBe("18 films");
    expect(cards[0].classList.contains("focused")).toBe(true);
    app.dispatch("right", false);
    expect(cards[1].classList.contains("focused")).toBe(true);
    // pointer: a card is a focusable [data-row] of the screen's Focus engine
    const hit = focusableAt(cards[3]);
    expect(hit).not.toBeNull();
    hit?.focus.set(hit.el, true);
    expect(cards[3].classList.contains("focused")).toBe(true);
    // click the Sort chip → the picker; click "A–Z" → sorted A–Z, focus back on the chip
    const sortChip = Array.prototype.filter.call(root.querySelectorAll(".fchip"), (c: Element) => /Sort/.test(c.textContent ?? ""))[0] as HTMLElement;
    app.click(sortChip);
    const rows = root.querySelectorAll(".osheet-row");
    expect(rows).toHaveLength(5);
    app.click(rows[1]);
    await tick(50);
    expect((root.querySelector(".fchip.focused") as HTMLElement).textContent).toContain("A–Z");
    expect(root.querySelector(".browse .pcard .pc-text b")?.textContent).toBe("The Cartographer's Daughter"); // sorted without its article
    app.dispatch("back", false); // Back pops the tab
    expect(root.querySelector(".browse")).toBeNull();
  });
});

describe("Search (demo): on-screen keyboard + results", () => {
  it("types with the keys (remote and pointer), finds titles and people", async () => {
    const { app, root } = demoApp();
    app.reset({ el: document.createElement("div"), action: () => false });
    app.push(searchScreen(app));
    await tick(10);
    const key = (label: string) => Array.prototype.filter.call(root.querySelectorAll(".skey"), (k: Element) => k.textContent === label)[0] as HTMLElement;
    // the TV packages keep the on-screen keyboard (the browser build's full-width field: searchBrowser.test.ts)
    expect(root.querySelectorAll(".skey")).toHaveLength(36 + 4);
    expect(root.querySelector(".search.sfull")).toBeNull();
    expect(root.querySelector(".sfield-icon")).toBeNull();
    expect(key("a").classList.contains("focused")).toBe(true);
    app.dispatch("down", false);
    app.dispatch("ok", false); // g
    app.click(key("l")); // pointer click = focus + OK
    expect(root.querySelector(".squery-text")?.textContent).toBe("gl");
    await tick(600);
    const heads = Array.prototype.map.call(root.querySelectorAll(".srow .row-head b"), (b: Element) => b.textContent);
    expect(heads).toEqual(["Movies", "Shows", "Episodes", "Not in your library"]);
    // ⌫ then "ma" → people; Right from the last column enters the results
    app.click(key("clear"));
    expect(root.querySelector(".squery-text")?.textContent).toBe("Search");
    app.click(key("m"));
    app.click(key("a"));
    await tick(600);
    expect(Array.prototype.map.call(root.querySelectorAll(".ptile-name"), (n: Element) => n.textContent)).toEqual(["Mara Ellison", "Mateo Brandt"]);
    const tile = root.querySelector(".ptile") as HTMLElement;
    app.click(tile); // a person → their page
    await tick(50);
    expect(root.querySelector(".person-screen .pp-name")?.textContent).toBe("Mara Ellison");
    app.dispatch("back", false); // Back: the results again, on the People row
    expect(root.querySelector(".person-screen")).toBeNull();
    expect(root.querySelector(".ptile.focused")).not.toBeNull();
    expect(root.querySelector(".srecent-row span")?.textContent).toBe("ma");
  });

  it("recent searches are a chip row above the keys: focused on open, Up from the top row returns to them", async () => {
    sessionStorage.setItem("lumenplay.search.recent.v1", JSON.stringify(["glass", "ma", "harbor"])); // demo: the session's list
    const { app, root } = demoApp();
    app.reset({ el: document.createElement("div"), action: () => false });
    app.push(searchScreen(app));
    await tick(10);
    const kb = root.querySelector(".skb") as HTMLElement;
    const chips = Array.prototype.slice.call(root.querySelectorAll(".srecent-row")) as HTMLElement[];
    const key = (label: string) => Array.prototype.filter.call(root.querySelectorAll(".skey"), (k: Element) => k.textContent === label)[0] as HTMLElement;
    const focusedText = () => (root.querySelector(".search .focused") as HTMLElement | null)?.textContent;
    expect(chips.map((c) => c.textContent)).toEqual(["glass", "ma", "harbor"]);
    // above the keys (first in the keyboard panel), one line, no "RECENT" label (that's the browser build's)
    expect(kb.firstElementChild?.classList.contains("srecent")).toBe(true);
    expect(root.querySelector(".srecent-label")).toBeNull();
    // nothing typed yet: the first chip has the focus
    expect(chips[0].classList.contains("focused")).toBe(true);
    // Right along the chips, Down into the keys' top row
    app.dispatch("right", false);
    expect(focusedText()).toBe("ma");
    app.dispatch("down", false);
    expect(key("a").classList.contains("focused")).toBe(true);
    // Up from any key on the top row: back to the chip focused last; Down: to the key it left
    app.dispatch("right", false);
    app.dispatch("right", false);
    app.dispatch("right", false); // d
    app.dispatch("up", false);
    expect(focusedText()).toBe("ma");
    app.dispatch("down", false);
    expect(key("d").classList.contains("focused")).toBe(true);
    // Left at the first chip stays there
    app.dispatch("up", false);
    app.dispatch("left", false);
    app.dispatch("left", false);
    expect(focusedText()).toBe("glass");
    // OK runs it; the chips stay (dimmed) so the keys never jump
    app.dispatch("ok", false);
    expect(root.querySelector(".squery-text")?.textContent).toBe("glass");
    expect(root.querySelector(".srecent")?.classList.contains("dim")).toBe(true);
    expect(root.querySelectorAll(".srecent-row")).toHaveLength(3);
    sessionStorage.removeItem("lumenplay.search.recent.v1");
  });
});
