/** Up from the first song: the page goes all the way up, so the top fade never lies over the cover. */
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { memoryKids, useKids } from "../src/kidsState";
import { installMusic } from "../src/music/store";
import { musicPage } from "../src/music/page";

const wait = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms));
let app: App;
beforeEach(() => {
  useKids(memoryKids()); localStorage.clear(); URL.createObjectURL = () => "blob:x";
  vi.stubGlobal("Audio", class { volume = 1; src = ""; currentTime = 0; duration = 100; play() { return Promise.resolve(); } pause() {} load() {} removeAttribute() {} addEventListener() {} });
  document.body.innerHTML = "<div id=r></div>";
  Object.defineProperty(HTMLElement.prototype, "clientWidth", { configurable: true, get: () => 1700 });
  app = new App(document.getElementById("r")!, "?demo");
  installMusic(app, { stopForPlayback: vi.fn(), unblock: vi.fn() }, () => undefined);
});
afterEach(() => { useKids(null); vi.unstubAllGlobals(); delete (HTMLElement.prototype as unknown as Record<string, unknown>).clientWidth; });

it("an album: from the first song up to its buttons is up to 0, from the third to the second is not", async () => {
  const page = musicPage(app, "album", { kind: "plex", serverId: "demo-plex", id: "paper-weather" });
  app.push(page);
  await wait(60);
  const box = page.el.querySelector<HTMLElement>(".mu-scroll")!, went: number[] = [];
  Object.defineProperty(box, "clientHeight", { get: () => 968 });
  box.scrollTo = ((o: ScrollToOptions) => { went.push(o.top!); box.scrollTop = o.top!; }) as typeof box.scrollTo;
  // as measured on the LG: the buttons 308 below the page's top, the songs from 432 on, each 72
  const y = (e: HTMLElement): number => { const s = e.closest<HTMLElement>(".mu-song"); return s ? 432 + parseFloat(s.style.top || "0") : 308; };
  Object.defineProperty(HTMLElement.prototype, "offsetTop", { configurable: true, get(this: HTMLElement) { return this.classList.contains("mu-song") || this.hasAttribute("data-row") ? y(this) : 0; } });
  Object.defineProperty(HTMLElement.prototype, "offsetParent", { configurable: true, get: () => box });
  try {
    const at = (): HTMLElement => page.el.querySelector<HTMLElement>(".focused")!;
    for (let i = 0; i < 3; i++) app.dispatch("down", false);
    expect(at().classList.contains("mu-song")).toBe(true);
    box.scrollTop = 560; went.length = 0;
    app.dispatch("up", false);
    expect([at().classList.contains("mu-song"), went[went.length - 1] > 0]).toEqual([true, true]);
    app.dispatch("up", false);
    while (at().classList.contains("mu-song")) app.dispatch("up", false);
    expect(went[went.length - 1]).toBe(0);
    expect(box.scrollTop).toBe(0);
  } finally { delete (HTMLElement.prototype as unknown as Record<string, unknown>).offsetTop; delete (HTMLElement.prototype as unknown as Record<string, unknown>).offsetParent; }
});
