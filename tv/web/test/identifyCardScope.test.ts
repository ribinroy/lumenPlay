/**
 * Identify / Refresh / Unmatch from a card that knows only one copy (Continue Watching: the one
 * in progress) still goes to EVERY server that has the title (TODO item 8) — as Details does.
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { demoLibrary } from "../src/demo";
import { resetMatchCaps, resolveMatchTargets } from "../src/identify";
import { planMatch } from "../src/matchPlan";
import type { MediaItem } from "../src/model";
import { Store } from "../src/store";
import { serverOf } from "../src/titleIdentity";
import { openCardMenu } from "../src/ui/cardMenu";

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

function demoApp(): { app: App; root: HTMLElement } {
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?demo");
  app.reset({ el: document.createElement("div"), action: () => false });
  return { app, root };
}

/** The Plex Continue Watching copy of The Glass Orchard, alone (no `versions`), as the card has it. */
function plexOnlyCard(): MediaItem {
  const t = demoLibrary("plex").cw.filter((i) => i.title === "The Glass Orchard")[0];
  expect(t).toBeDefined();
  return { ...t, versions: undefined };
}

describe("a card with one copy acts on every server", () => {
  afterEach(() => { vi.unstubAllGlobals(); resetMatchCaps(); });

  it("demo: resolves the Jellyfin copy too, and the plan has a step per server", async () => {
    const { app } = demoApp();
    const targets = await resolveMatchTargets(app, plexOnlyCard());
    expect(targets.map(serverOf)).toEqual(["plex:demo-plex", "jellyfin:demo-jellyfin"]);
    expect(planMatch("refresh", targets, () => true).map((s) => serverOf(s.target))).toEqual(["plex:demo-plex", "jellyfin:demo-jellyfin"]);
  });

  it("demo: card menu → Identify… says Plex and Jellyfin and applies on both", async () => {
    const { app, root } = demoApp();
    const menu = openCardMenu({ app, host: root, item: plexOnlyCard(), place: "home", card: null, play: () => undefined, changed: () => undefined, closed: () => undefined });
    const rows = Array.prototype.map.call(root.querySelectorAll(".cmenu-row"), (e: HTMLElement) => e.textContent) as string[];
    const at = rows.indexOf("Identify…");
    expect(at).toBeGreaterThan(0);
    for (let i = 0; i < at; i++) menu.action("down", false);
    menu.action("ok", false);
    await tick(10);
    const sheet = root.querySelector(".idf-layer") as HTMLElement;
    expect(sheet.querySelector(".sheet-sub")?.textContent).toBe("The Glass Orchard (2024) · on Plex and Jellyfin");
    await tick(400);
    menu.action("ok", false); // the first candidate → confirm
    expect(sheet.querySelector(".idf-confirm")?.textContent).toContain("on Plex and Jellyfin?");
    menu.action("ok", false); // Apply
    await tick(1500);
    expect(sheet.querySelector(".idf-results")?.getAttribute("data-line")).toBe("Plex ✓ · Jellyfin ✓");
    menu.close();
  });

  it("signed in: a Plex-only card finds the Jellyfin copy by its ids (fake servers)", async () => {
    const kv = new Map<string, string>();
    const store = new Store({ getItem: (k) => kv.get(k) ?? null, setItem: (k, v) => void kv.set(k, v), removeItem: (k) => void kv.delete(k) });
    store.save({ kind: "jellyfin", baseUrl: "http://jf", token: "t", userId: "u", serverId: "s1", serverName: "Media Room", userName: "u" });
    store.save({ kind: "plex", baseUrl: "http://plex", token: "p", machineId: "m1", serverName: "Home Server", userName: "u" });
    const app = new App(document.createElement("div"), "");
    (app as unknown as { store: Store }).store = store;
    vi.stubGlobal("fetch", (url: string) => {
      const json = (o: unknown) => Promise.resolve(new Response(JSON.stringify(o)));
      if (url.indexOf("http://plex/library/metadata/1") === 0) {
        return json({ MediaContainer: { Metadata: [{ ratingKey: "1", type: "movie", title: "The Glass Orchard", year: 2024, Guid: [{ id: "imdb://tt9000101" }] }] } });
      }
      if (url.indexOf("http://jf/Users/u/Items") === 0 && url.indexOf("AnyProviderIdEquals") > 0) {
        return json({ Items: [{ Id: "a", Type: "Movie", Name: "The Glass Orchard", ProductionYear: 2024, ProviderIds: { Imdb: "tt9000101" } }] });
      }
      return Promise.resolve(new Response("", { status: 404 }));
    });
    // the card: in progress on Plex, no ids on the row item
    const card: MediaItem = { key: "plex:m1:1", kind: "plex", serverId: "m1", serverName: "Home Server", id: "1", type: "movie", title: "The Glass Orchard", year: 2024, providerIds: {}, positionMs: 1000 };
    const targets = await resolveMatchTargets(app, card);
    expect(targets.map(serverOf)).toEqual(["plex:m1", "jellyfin:s1"]);
    expect(targets[1].id).toBe("a");
    expect(planMatch("unmatch", targets, () => true).map((s) => s.step)).toEqual(["unmatch", "unmatch"]);
    // nothing answers: the card's own copy, never an error
    vi.stubGlobal("fetch", () => Promise.reject(new Error("offline")));
    expect((await resolveMatchTargets(app, card)).map(serverOf)).toEqual(["plex:m1"]);
  });
});
