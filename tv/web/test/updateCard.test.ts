/** The "a new version is out" card: where it shows, how the remote reaches it, Later, and what each build asks. */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App, type Screen } from "../src/app";
import { memoryKids, useKids } from "../src/kidsState";
import { P, withPref } from "../src/prefs";
import { topNav, type NavTab } from "../src/ui/chrome";
import { Focus } from "../src/ui/focus";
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

  it("never takes the focus; right from the header's last stop does, up gives it back", async () => {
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
