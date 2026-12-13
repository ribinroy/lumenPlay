import { afterEach, describe, expect, it } from "vitest";
import { App } from "../src/app";
import { clearHomeCache, readHomeCache, writeHomeCache } from "../src/homeCache";
import type { Row } from "../src/library";
import type { MediaItem } from "../src/model";
import { asTitle } from "../src/titleIdentity";
import { homeScreen } from "../src/screens/home";

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));
const movie = (id: string, extra: Partial<MediaItem> = {}): MediaItem =>
  ({ key: `jellyfin:s:${id}`, id, kind: "jellyfin", serverId: "s", serverName: "J", type: "movie", title: `T${id}`, providerIds: {}, ...extra } as MediaItem);
const row = (id: string, n: number): Row => ({ id, title: id, items: Array.from({ length: n }, (_, i) => movie(`${id}${i}`)), style: "portrait" });

afterEach(() => { clearHomeCache(); try { localStorage.clear(); } catch { /* none */ } });

describe("Home disk cache (Android HomeCache)", () => {
  it("round-trips the rows for the same servers only", () => {
    const rows = [row("continue_watching", 2), row("movies", 3)];
    expect(writeHomeCache("jellyfin:s", rows)).toBe(true);
    expect(readHomeCache("jellyfin:s")).toEqual(rows);
    expect(readHomeCache("plex:m,jellyfin:s")).toBeNull(); // another sign-in: none
  });

  it("unreadable or old data means no cache", () => {
    localStorage.setItem("lp.homeCache", "{oops");
    expect(readHomeCache("jellyfin:s")).toBeNull();
    localStorage.setItem("lp.homeCache", JSON.stringify({ v: 0, tag: "jellyfin:s", rows: [] }));
    expect(readHomeCache("jellyfin:s")).toBeNull();
  });

  it("size-capped: long rows are trimmed, a Home still too big isn't stored", () => {
    const big = [row("movies", 60)];
    const one = JSON.stringify({ v: 1, tag: "t", rows: [row("movies", 16)] }).length;
    expect(writeHomeCache("t", big, [], localStorage, one + 10)).toBe(true);
    expect(readHomeCache("t")![0].items.length).toBe(16);
    expect(writeHomeCache("t", big, [], localStorage, 100)).toBe(false);
    expect(readHomeCache("t")).toBeNull(); // (the old snapshot goes too)
  });

  it("a title on both servers (it lists itself in its versions) is stored, and reads back as itself", () => {
    const plex = movie("p1", { key: "plex:m:p1", kind: "plex", serverId: "m" });
    const merged = asTitle([movie("j1"), plex]);
    expect(merged.versions![0]).toBe(merged); // the cycle the TV hit: JSON.stringify threw in Home's load
    const rows: Row[] = [{ ...row("continue_watching", 1), items: [merged, movie("j2")] }];
    expect(() => writeHomeCache("t", rows)).not.toThrow();
    expect(readHomeCache("t")).not.toBeNull();
    const back = readHomeCache("t")![0].items[0];
    expect(back.versions![0]).toBe(back);
    expect(back.versions![1]).toEqual(plex);
    expect(back.alsoOn).toEqual(["plex"]);
  });

  it("anything JSON can't hold: not stored, never throws (Home's load goes on)", () => {
    const odd = [{ ...row("movies", 1), items: [movie("1", { extra: BigInt(1) } as never)] }];
    expect(() => writeHomeCache("t", odd)).not.toThrow();
    expect(writeHomeCache("t", odd)).toBe(false);
  });

  it("never stores a server token", () => {
    const leaky = [{ ...row("movies", 1), items: [movie("1", { poster: "http://nas/art?X-Plex-Token=secret123" })] }];
    expect(writeHomeCache("t", leaky, ["secret123"])).toBe(false);
    expect(readHomeCache("t")).toBeNull();
  });
});

describe("Home first load (Android HomeSkeletonRows / DetailsSkeleton)", () => {
  it("shows skeleton rows and details bars until the first rows land, not a loading text", async () => {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset(homeScreen(app));
    expect(root.querySelectorAll(".home-skel .sk-card").length).toBeGreaterThan(0);
    expect(root.querySelector(".details-content.skel")).not.toBeNull();
    expect(root.textContent).not.toContain("Loading your libraries");
    await tick(700);
    expect(root.querySelector(".home .pcard")).not.toBeNull();
    expect(root.querySelector(".home-skel")).toBeNull(); // faded out and gone
    expect(root.querySelector(".details-content.skel")).toBeNull();
    root.remove();
  });
});
