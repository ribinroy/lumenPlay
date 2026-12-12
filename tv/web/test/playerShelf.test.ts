import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { demoPlayable } from "../src/demo";
import { playerScreen } from "../src/screens/player";

function mount(title: string): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?demo");
  app.reset({ el: document.createElement("div"), action: () => false });
  const it = demoPlayable(title)!;
  app.push(playerScreen(app, it, 600_000)); // an explicit start (no resume prompt)
  return { app, root };
}

const flush = async () => { await vi.advanceTimersByTimeAsync(0); };
const focusedCard = (root: HTMLElement) => root.querySelector(".eshelf .pcard.focused");
const cardText = (c: Element | null) => (c ? c.querySelector(".pc-text span")!.textContent : null);

describe("Player episode shelf (demo)", () => {
  beforeEach(() => { vi.useFakeTimers(); });
  afterEach(() => { vi.useRealTimers(); document.body.innerHTML = ""; });

  it("Down from the controls opens it at the playing episode; ←/→ move across seasons; Up / Back return", async () => {
    const { app, root } = mount("northern-static:s1e7");
    await flush();
    const player = root.querySelector(".player") as HTMLElement;
    expect(player.classList.contains("osd-on")).toBe(true);
    expect(root.querySelector(".es-hint")).not.toBeNull();
    app.dispatch("down", false); // play / pause is the bottom row → the shelf
    await flush();
    expect(player.classList.contains("shelf-on")).toBe(true);
    // the playing one first, focused, tagged; the controls lose their focus look
    expect(cardText(focusedCard(root))).toBe("S1 · E7 · 52m");
    expect(focusedCard(root)!.querySelector(".es-playing")!.textContent).toBe("PLAYING");
    expect(root.querySelector(".osd .focused:not(.pcard)")).toBeNull();
    const labels = Array.prototype.map.call(root.querySelectorAll(".es-cell .es-label:not(.es-sticky)"), (l: Element) => l.textContent);
    expect(labels.slice(0, 3)).toEqual(["SEASON 1", "", "SEASON 2"]);
    // demo marks: S1 E8 is watched (before the Continue Watching episode S2 E4, which has progress)
    const cards = root.querySelectorAll(".eshelf .pcard");
    expect(cards[1].querySelector(".pc-watched")).not.toBeNull();
    expect(cards[5].querySelector(".pc-bar")).not.toBeNull();
    app.dispatch("right", false);
    app.dispatch("right", false);
    expect(cardText(focusedCard(root))).toBe("S2 · E1 · 52m");
    app.dispatch("left", false);
    expect(cardText(focusedCard(root))).toBe("S1 · E8 · 52m");
    // the OSD doesn't hide while the shelf has focus
    await vi.advanceTimersByTimeAsync(6000);
    expect(player.classList.contains("osd-on")).toBe(true);
    app.dispatch("up", false);
    expect(player.classList.contains("shelf-on")).toBe(false);
    expect(root.querySelector(".osd .ib.big.focused")).not.toBeNull();
    // again, then Back: closes; Back again hides the OSD as before
    app.dispatch("down", false);
    expect(player.classList.contains("shelf-on")).toBe(true);
    app.dispatch("back", false);
    expect(player.classList.contains("shelf-on")).toBe(false);
    expect(player.classList.contains("osd-on")).toBe(true);
    app.dispatch("back", false);
    expect(player.classList.contains("osd-on")).toBe(false);
    app.top!.destroy!();
  });

  it("OK plays the chosen episode (the current one is closed first, as Up Next)", async () => {
    const { app, root } = mount("northern-static:s1e7");
    await flush();
    const first = app.top;
    app.dispatch("down", false);
    app.dispatch("right", false);
    app.dispatch("right", false);
    app.dispatch("ok", false);
    expect(app.top).not.toBe(first);
    expect(root.querySelector(".osd-sub")!.textContent).toContain("S2 · E1");
    app.top!.destroy!();
  });

  it("OK on the playing card just closes the shelf", async () => {
    const { app, root } = mount("northern-static:s1e7");
    await flush();
    const first = app.top;
    app.dispatch("down", false);
    app.dispatch("ok", false);
    expect(app.top).toBe(first);
    expect(root.querySelector(".player")!.classList.contains("shelf-on")).toBe(false);
    app.top!.destroy!();
  });

  it("a movie has no shelf: Down stays on the controls", async () => {
    const { app, root } = mount("paper-lanterns");
    await flush();
    app.dispatch("down", false);
    expect(root.querySelector(".eshelf")).toBeNull();
    expect(root.querySelector(".es-hint")).toBeNull();
    expect(root.querySelector(".osd .ib.big.focused")).not.toBeNull();
    app.top!.destroy!();
  });
});
