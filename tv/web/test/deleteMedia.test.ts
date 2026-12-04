/**
 * Delete (admins only): the services against a faked fetch (endpoints, methods, tokens in
 * headers, permission probes, 401 / 403 → "not allowed"), the hold-to-confirm button, the card
 * menu entry and the whole sheet flow in demo mode (nothing is sent anywhere). The pure rules
 * are replayed from spec/cases/delete.json (sharedSpec.test.ts).
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { deleteError, JellyfinDeleteService, PlexDeleteService } from "../src/api/deleteMedia";
import { App } from "../src/app";
import { demoLibrary } from "../src/demo";
import { HttpError } from "../src/http";
import { canDeleteTitle, deleteCopiesOf, hideDeleted, onMediaDeleted, primeDeleteCaps, resetDeletes, runDelete } from "../src/mediaDelete";
import type { MediaItem } from "../src/model";
import { menuOptions } from "../src/ui/cardMenu";
import { deleteSheet, holdToConfirm } from "../src/ui/deleteSheet";

const id = { product: "LumenPlay", version: "0", deviceName: "t", deviceId: "d" };
const plexCfg = { kind: "plex" as const, baseUrl: "http://plex:32400", token: "ptok", machineId: "m1", serverName: "Home Server", userName: "u" };
const jfCfg = { kind: "jellyfin" as const, baseUrl: "http://jf:8096", token: "jtok", userId: "u1", serverId: "s1", serverName: "Media Room", userName: "u" };
const item = (o: Partial<MediaItem>): MediaItem => ({ key: "plex:m1:42", kind: "plex", serverId: "m1", serverName: "Home Server", id: "42", type: "movie", title: "T", providerIds: {}, ...o });

interface Call { method: string; url: string; headers: Record<string, string> }
function stub(routes: Record<string, unknown>): Call[] {
  const calls: Call[] = [];
  vi.stubGlobal("fetch", (url: string, init: { method?: string; headers?: Record<string, string> }) => {
    const u = new URL(url);
    const call = { method: init.method ?? "GET", url: u.host + u.pathname + u.search, headers: init.headers ?? {} };
    calls.push(call);
    const r = routes[`${call.method} ${u.host}${u.pathname}`];
    if (typeof r === "number") return Promise.resolve(new Response("", { status: r }));
    return Promise.resolve(r === undefined ? new Response("", { status: 404 }) : new Response(r === null ? "" : JSON.stringify(r), { status: 200 }));
  });
  return calls;
}
afterEach(() => { vi.unstubAllGlobals(); vi.useRealTimers(); resetDeletes(); });

describe("PlexDeleteService", () => {
  it("DELETE /library/metadata/{ratingKey} for every level, the token in a header only", async () => {
    const calls = stub({ "DELETE plex:32400/library/metadata/42": null, "DELETE plex:32400/library/metadata/7": null });
    const svc = new PlexDeleteService(plexCfg, id);
    await svc.remove(item({}));
    await svc.remove(item({ id: "7", type: "season" }));
    expect(calls.map((c) => `${c.method} ${c.url}`)).toEqual(["DELETE plex:32400/library/metadata/42", "DELETE plex:32400/library/metadata/7"]);
    expect(calls.every((c) => c.headers["X-Plex-Token"] === "ptok" && c.url.indexOf("ptok") < 0)).toBe(true);
  });
  it("access: admin (/:/prefs answers) AND allowMediaDeletion; asked once", async () => {
    const calls = stub({ "GET plex:32400/:/prefs": { MediaContainer: { Setting: [{ id: "allowMediaDeletion", value: true }] } } });
    const svc = new PlexDeleteService(plexCfg, id);
    expect(await svc.access()).toEqual({ access: "everywhere" });
    expect(await svc.access()).toEqual({ access: "everywhere" });
    expect(calls.length).toBe(1);
    stub({ "GET plex:32400/:/prefs": { MediaContainer: { Setting: [{ id: "allowMediaDeletion", value: false }] } } });
    expect(await new PlexDeleteService(plexCfg, id).access()).toEqual({ access: "denied", reason: "deletion-off" });
  });
  it("a shared user (401) is not an admin; a server that doesn't answer is asked again", async () => {
    stub({ "GET plex:32400/:/prefs": 401 });
    expect(await new PlexDeleteService(plexCfg, id).access()).toEqual({ access: "denied", reason: "not-admin" });
    stub({ "GET plex:32400/:/prefs": 503 });
    const svc = new PlexDeleteService(plexCfg, id);
    expect(await svc.access()).toEqual({ access: "denied", reason: "unreachable" });
    stub({ "GET plex:32400/:/prefs": { MediaContainer: { Setting: [{ id: "allowMediaDeletion", value: "1" }] } } });
    expect(await svc.access()).toEqual({ access: "everywhere" });
  });
  it("403 on DELETE → not allowed", async () => {
    stub({ "DELETE plex:32400/library/metadata/42": 403 });
    const e = await new PlexDeleteService(plexCfg, id).remove(item({})).catch((x) => x);
    expect(deleteError(e, "plex")).toBe("Not allowed: Plex refused to delete it.");
  });
});

describe("JellyfinDeleteService (and Emby)", () => {
  it("DELETE /Items/{id}; the policy decides access; ancestors are the library ids", async () => {
    const calls = stub({
      "DELETE jf:8096/Items/ep9": null,
      "GET jf:8096/Users/u1": { Policy: { IsAdministrator: true, EnableContentDeletion: false, EnableContentDeletionFromFolders: ["lib-A"] } },
      "GET jf:8096/Items/ep9/Ancestors": [{ Id: "season" }, { Id: "lib-A" }],
    });
    const svc = new JellyfinDeleteService(jfCfg, id);
    expect(await svc.access()).toEqual({ access: "folders", folders: ["liba"] });
    expect(await svc.libraryIds(item({ id: "ep9" }))).toEqual(["season", "lib-A"]);
    await svc.remove(item({ id: "ep9" }));
    expect(calls.map((c) => `${c.method} ${c.url}`)).toEqual(["GET jf:8096/Users/u1", "GET jf:8096/Items/ep9/Ancestors?userId=u1", "DELETE jf:8096/Items/ep9"]);
    expect(calls.every((c) => c.headers["X-Emby-Token"] === "jtok" && c.url.indexOf("jtok") < 0)).toBe(true);
    expect(new JellyfinDeleteService({ ...jfCfg, kind: "emby" }, id).server).toBe("emby:s1");
  });
  it("a non-admin with deletion is denied; 401 on DELETE → not allowed", async () => {
    stub({ "GET jf:8096/Users/u1": { Policy: { IsAdministrator: false, EnableContentDeletion: true } }, "DELETE jf:8096/Items/m": 401 });
    const svc = new JellyfinDeleteService(jfCfg, id);
    expect(await svc.access()).toEqual({ access: "denied", reason: "not-admin" });
    const e = await svc.remove(item({ id: "m" })).catch((x) => x);
    expect(e).toBeInstanceOf(HttpError);
    expect(deleteError(e, "jellyfin")).toBe("Not allowed: Jellyfin refused to delete it.");
  });
});

describe("hold to confirm", () => {
  function button(): HTMLElement {
    const b = document.createElement("div");
    b.innerHTML = '<span class="del-fill"></span><span class="del-label"></span>';
    return b;
  }
  it("fires only after the full hold; letting go early does nothing", () => {
    vi.useFakeTimers();
    const done = vi.fn();
    const hold = holdToConfirm(button(), 2000, done);
    hold.start(); vi.advanceTimersByTime(1500); hold.stop();
    vi.advanceTimersByTime(5000);
    expect(done).not.toHaveBeenCalled();
    hold.start(); vi.advanceTimersByTime(1999);
    expect(done).not.toHaveBeenCalled();
    vi.advanceTimersByTime(1);
    expect(done).toHaveBeenCalledTimes(1);
    hold.stop(); hold.start(); vi.advanceTimersByTime(3000);
    expect(done).toHaveBeenCalledTimes(1); // once
  });
});

// ── the app side, in demo mode (fake servers: nothing is sent, nothing is deleted) ───────────

function demoApp(): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  return { app: new App(root, "?demo"), root };
}
const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

describe("Delete in demo mode", () => {
  it("menus offer Delete only once a server allows it; collections never", async () => {
    const { app } = demoApp();
    const movie = demoLibrary("plex").movies[0];
    expect(canDeleteTitle(movie)).toBe(false); // not asked yet
    await primeDeleteCaps(app);
    expect(canDeleteTitle(movie)).toBe(true);
    expect(menuOptions(movie, "home", false, true).map((o) => o.id)).toContain("delete");
    expect(menuOptions(movie, "home", false, false).map((o) => o.id)).not.toContain("delete");
    expect(menuOptions({ ...movie, type: "collection" }, "grid", false, true).map((o) => o.id)).not.toContain("delete");
  });
  it("every server's copy, greyed where it can't go; only ticked copies are deleted and then hidden", async () => {
    const { app } = demoApp();
    const show = demoLibrary("plex").shows.filter((s) => demoLibrary("jellyfin").shows.some((j) => j.poster === s.poster))[0];
    const copies = await deleteCopiesOf(app, show);
    expect(copies.map((c) => c.item.kind)).toEqual(["plex", "jellyfin"]);
    expect(copies.map((c) => c.reason)).toEqual([undefined, "folder"]); // demo Jellyfin: films only
    const heard: MediaItem[][] = [];
    onMediaDeleted((d) => heard.push(d));
    expect(await runDelete(app, copies, [])).toEqual([]); // nothing ticked → nothing
    const results = await runDelete(app, copies, [copies[0].item.key]);
    expect(results.map((r) => r.ok)).toEqual([true]);
    expect(heard).toEqual([[copies[0].item]]);
    const card = { ...show, versions: copies.map((c) => c.item) };
    expect(hideDeleted([card]).map((c) => c.key)).toEqual([copies[1].item.key]);
  });
  it("the sheet: pick (none ticked) → confirm (Cancel focused) → hold → results", async () => {
    const { app, root } = demoApp();
    await primeDeleteCaps(app);
    const movie = demoLibrary("plex").movies.filter((m) => demoLibrary("jellyfin").movies.some((j) => j.poster === m.poster))[0];
    let gone: MediaItem[] | null = null;
    const sheet = deleteSheet(app, root, movie, (d) => { gone = d; });
    await tick(10);
    const rows = Array.from(sheet.el.querySelectorAll(".del-row"));
    expect(rows.length).toBe(2);
    expect(rows.some((r) => r.classList.contains("ticked"))).toBe(false);
    // Continue with nothing ticked stays put
    const cont = () => Array.from(sheet.el.querySelectorAll(".pill-btn")).filter((b) => b.textContent === "Continue")[0] as HTMLElement;
    expect(cont().classList.contains("off")).toBe(true);
    sheet.action("ok"); // the first row: tick it
    expect(rows[0].classList.contains("ticked")).toBe(true);
    sheet.action("down"); sheet.action("down"); // → the buttons row
    sheet.action("right");
    sheet.action("ok"); // Continue
    expect(sheet.el.querySelector(".del-warning")?.textContent).toBe("This deletes the files from the server's disk. It can't be undone.");
    expect(sheet.el.querySelector(".focused")?.textContent).toBe("Cancel");
    const hold = sheet.el.querySelector(".del-hold") as HTMLElement;
    hold.dispatchEvent(new Event("mousedown"));
    await tick(300);
    hold.dispatchEvent(new Event("mouseup")); // let go early: nothing
    await tick(50);
    expect(sheet.el.querySelector(".del-warning")).not.toBeNull();
    hold.dispatchEvent(new Event("mousedown"));
    await tick(2100 + 800);
    expect(sheet.el.querySelector(".idf-results")?.getAttribute("data-line")).toBe("Plex ✓");
    sheet.close();
    expect(gone).toEqual([movie]);
  }, 10_000);
});
