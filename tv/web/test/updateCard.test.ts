/** The "a new version is out" card: where it shows, how the remote reaches it, Later, and what each build asks. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App, type Screen } from "../src/app";
import { memoryKids, useKids } from "../src/kidsState";
import { P, withPref } from "../src/prefs";
import { topNav, type NavTab } from "../src/ui/chrome";
import { enableHighlightGate, Focus, revealHighlight } from "../src/ui/focus";
import { setWebPointer } from "../src/ui/pointer";
import { installUpdateCard, type UpdateCard } from "../src/ui/updateCard";
import { keepFound, readFound } from "../src/update";
import { newerForServer, newerPage } from "../src/updateNotice";

const release = (version: string) => ({ tag_name: `v${version}`, html_url: "https://g/r", assets: [{ name: `lumenplay-${version}-lg-webos.ipk`, browser_download_url: "https://g/a.ipk", size: 1 }] });

describe("update card", () => {
  let app: App, card: UpdateCard, asked: string[], answer: () => Response;
  const page = (tab: NavTab): { s: Screen; focus: Focus; pills: HTMLElement[] } => {
    const nav = topNav(tab), el = document.createElement("div");
    const banner = document.createElement("div");
    banner.className = "signout-banner";
    el.append(nav.el, banner);
    return { s: { el, action: () => false }, focus: new Focus(el), pills: Array.from(nav.pills.keys()).filter((p) => !p.hasAttribute("data-disabled")) };
  };
  const btn = (): HTMLElement => card.el.querySelector(".upd-btn") as HTMLElement;
  beforeEach(() => {
    useKids(memoryKids()); localStorage.clear();
    document.body.innerHTML = "<div id=r></div>";
    asked = []; answer = () => new Response(JSON.stringify(release("99.0.0")));
    vi.stubGlobal("fetch", (u: string) => { asked.push(String(u)); return Promise.resolve(answer()); });
    app = new App(document.getElementById("r")!, "");
    card = installUpdateCard(app);
  });
  afterEach(() => { card.stop(); app.reset({ el: document.createElement("div"), action: () => false }); useKids(null); vi.unstubAllGlobals(); });

  it("shows on a tab's page, over nothing else, and not again for an hour's checks", async () => {
    app.reset(page("home").s);
    await card.check();
    expect([card.shown, card.el.querySelector("b")!.textContent, !!card.el.querySelector(".qr-svg"), btn().textContent]).toEqual([true, "LumenPlay 99.0.0 is available", true, "OK"]);
    await card.check();
    expect(asked.length).toBe(1);
    for (const tab of ["live", "search", "settings"] as NavTab[]) { app.reset(page(tab).s); expect(card.shown).toBe(false); }
    app.reset({ el: document.createElement("div"), action: () => false });
    expect(card.shown).toBe(false);
    app.reset(page("movies").s);
    expect(card.shown).toBe(true);
    app.push({ ...page("home").s, playsVideo: true });
    expect(card.shown).toBe(false);
  });

  it("right from the header's last stop leads to it, up gives the focus back", async () => {
    const p = page("home");
    app.reset(p.s);
    await card.check();
    const last = p.pills[p.pills.length - 1];
    p.focus.set(p.pills[0]);
    expect(app.dockKeys!("right")).toBe(false);
    p.focus.set(last);
    app.dispatch("right", false);
    expect([btn().classList.contains("focused"), last.classList.contains("focused")]).toEqual([true, false]);
    app.dispatch("up", false);
    expect([btn().classList.contains("focused"), last.classList.contains("focused"), card.shown]).toEqual([false, true, true]);
    app.dispatch("right", false);
    app.dispatch("back", false);
    expect([card.shown, last.classList.contains("focused"), app.depth]).toEqual([false, true, 1]);
  });

  it("OK keeps that version quiet, over a restart too; a newer one is told at once", async () => {
    app.reset(page("home").s);
    await card.check();
    btn().click();
    expect(card.shown).toBe(false);
    card.stop();
    card = installUpdateCard(app);
    await card.check();
    expect([card.shown, asked.length]).toEqual([false, 1]);
    keepFound({ version: "99.0.1", asset: { name: "a", url: "https://g/a", size: 1 }, page: "" });
    await card.check();
    expect(card.shown).toBe(true);
  });

  it("is silent when turned off, in no answer's case, and behind Home's own notice", async () => {
    app.store.setSettings(withPref(app.store.settings(), P.UPDATE_NOTICE, false));
    app.reset(page("home").s);
    await card.check();
    expect([card.shown, asked.length]).toEqual([false, 0]);
    app.store.setSettings(withPref(app.store.settings(), P.UPDATE_NOTICE, true));
    answer = () => new Response("", { status: 403 });
    await card.check();
    expect([card.shown, asked.length, readFound("0.0.1")]).toEqual([false, 1, null]);
    localStorage.clear();
    answer = () => new Response(JSON.stringify(release("99.0.0")));
    const p = page("home");
    p.s.el.querySelector(".signout-banner")!.classList.add("on");
    app.reset(p.s);
    await card.check();
    expect(card.shown).toBe(false);
    p.s.el.querySelector(".signout-banner")!.classList.remove("on");
    await Promise.resolve();
    expect(card.shown).toBe(true);
  });

  describe("the focus", () => {
    let p: ReturnType<typeof page>;
    const on = (e: HTMLElement): boolean => e.classList.contains("focused");
    const pass = (ms: number): void => { vi.advanceTimersByTime(ms); };
    beforeEach(async () => {
      vi.useFakeTimers({ now: 1_800_000_000_000 });
      card.stop();
      card = installUpdateCard(app);
      p = page("home");
      app.reset(p.s);
      p.focus.set(p.pills[1]);
      await card.check();
    });
    afterEach(() => { enableHighlightGate(false); setWebPointer(false); vi.useRealTimers(); });

    it("it takes it when it appears; OK then answers and the focus is back where it was", () => {
      pass(1500);
      expect([on(btn()), on(p.pills[1])]).toEqual([true, false]);
      pass(700);
      app.dispatch("ok", false);
      expect([card.shown, on(p.pills[1]), document.querySelectorAll(".focused").length]).toEqual([false, true, 1]);
    });

    it("Back is Later, and the focus is back where it was", () => {
      pass(1500);
      app.dispatch("back", false);
      expect([card.shown, on(p.pills[1]), app.depth]).toEqual([false, true, 1]);
    });

    it("waits while keys are pressed", () => {
      for (let i = 0; i < 10; i++) { document.dispatchEvent(new KeyboardEvent("keydown", { keyCode: 39 } as KeyboardEventInit)); pass(500); expect(on(btn())).toBe(false); }
      pass(800);
      expect(on(btn())).toBe(true);
    });

    it("an early OK and a held one do nothing", () => {
      pass(1300);
      expect(on(btn())).toBe(true);
      app.dispatch("ok", false);
      pass(2000);
      app.dispatch("ok", true);
      expect([card.shown, on(btn())]).toEqual([true, true]);
      app.dispatch("ok", false);
      expect(card.shown).toBe(false);
    });

    it("any arrow out of it goes back to the page; then it doesn't grab again, on Home again neither", () => {
      for (const a of ["left", "right", "up", "down"] as const) {
        card.stop(); card = installUpdateCard(app); void card.check();
        pass(1500);
        expect(on(btn())).toBe(true);
        app.dispatch(a, false);
        expect([a, on(btn()), on(p.pills[1]), card.shown]).toEqual([a, false, true, true]);
      }
      pass(10_000);
      expect(on(btn())).toBe(false);
      app.push({ el: document.createElement("div"), action: () => false });
      app.pop();
      pass(10_000);
      expect([card.shown, on(btn())]).toEqual([true, false]);
    });

    it("not under a menu: only once that is closed", () => {
      const menu = document.createElement("div");
      menu.className = "sheet-layer in";
      p.s.el.append(menu);
      pass(5000);
      expect([card.shown, on(btn())]).toEqual([true, false]);
      menu.remove();
      pass(500);
      expect(on(btn())).toBe(true);
    });

    it("the page moving its focus meanwhile shows no second one, and gets it back there", async () => {
      pass(1500);
      p.focus.set(p.pills[2]);
      await Promise.resolve();
      expect([on(p.pills[2]), on(btn())]).toEqual([false, true]);
      app.dispatch("down", false);
      expect([on(p.pills[2]), on(btn())]).toEqual([true, false]);
    });

    it("pointing at the page lets go of it: a click there never answers the card", () => {
      pass(1500);
      expect(on(btn())).toBe(true);
      p.pills[2].dispatchEvent(new MouseEvent("mousedown", { bubbles: true }));
      expect([on(btn()), on(p.pills[1]), card.shown]).toEqual([false, true, true]);
    });

    it("a browser: only while the keyboard is in use, never with the mouse", () => {
      setWebPointer(true);
      enableHighlightGate();
      pass(5000);
      expect(on(btn())).toBe(false);
      document.dispatchEvent(new KeyboardEvent("keydown", { keyCode: 39 } as KeyboardEventInit));
      revealHighlight();
      document.dispatchEvent(new MouseEvent("mousemove", { bubbles: true, clientX: 5, clientY: 5 }));
      pass(5000);
      expect(on(btn())).toBe(false);
      document.dispatchEvent(new KeyboardEvent("keydown", { keyCode: 39 } as KeyboardEventInit));
      pass(1500);
      expect(on(btn())).toBe(true);
    });
  });
});

describe("where a newer version is looked for", () => {
  it("an open page asks its own site", async () => {
    const read = (status: number, text: string) => () => Promise.resolve({ status, text });
    expect(await newerPage("0.6.0", read(200, "0.6.1\n"))).toEqual({ version: "0.6.1", how: "reload" });
    expect(await newerPage("0.6.0", read(200, "0.6.0"))).toBeNull();
    expect(await newerPage("0.6.0", read(200, "<!doctype html>"))).toBeNull();
    expect(await newerPage("0.6.0", read(404, "9.9.9"))).toBeNull();
    expect(await newerPage("0.6.0", () => Promise.reject(new Error("offline")))).toBeNull();
  });
  it("a self-hosted copy asks for the release", async () => {
    expect(await newerForServer("0.6.0", () => Promise.resolve({ tag_name: "v0.6.1" }))).toEqual({ version: "0.6.1", how: "server" });
    expect(await newerForServer("0.6.0", () => Promise.resolve({ tag_name: "v0.6.1", prerelease: true }))).toBeNull();
    expect(await newerForServer("0.6.0", () => Promise.reject(new Error("offline")))).toBeNull();
  });
});
