import { describe, expect, it } from "vitest";
import { addRow, applyHomeRows, DEFAULT_ROWS, moveRow, resolveRows, toggleRow } from "../src/homeRows";
import type { Row } from "../src/library";
import type { MediaItem } from "../src/model";
import { P, withPref } from "../src/prefs";
import type { Settings } from "../src/store";

const base: Settings = { syncProgress: true };

function item(id: string, extra: Partial<MediaItem> = {}): MediaItem {
  return { key: `plex:s:${id}`, kind: "plex", serverId: "s", serverName: "S", id, type: "movie", title: id, providerIds: {}, ...extra };
}
const row = (id: string, items: MediaItem[]): Row => ({ id, title: id, items });

describe("Home rows (Settings → Home screen)", () => {
  it("resolves the default order and keeps a saved order, dropping unknown keys", () => {
    expect(resolveRows(undefined).map((r) => r.key)).toEqual(["continue_watching", "up_next", "recently_added", "movies", "shows"]);
    const saved = [{ key: "movies", enabled: true }, { key: "bogus", enabled: true }, { key: "continue_watching", enabled: false }];
    const r = resolveRows(saved);
    expect(r.map((x) => x.key)).toEqual(["movies", "continue_watching", "up_next", "recently_added", "shows"]);
    expect(r[1].enabled).toBe(false);
  });

  it("puts a row the config doesn't know after its default predecessor", () => {
    const r = resolveRows([{ key: "shows", enabled: true }, { key: "continue_watching", enabled: true }]);
    expect(r.map((x) => x.key)).toEqual(["shows", "continue_watching", "up_next", "recently_added", "movies"]);
  });

  it("moves a row up / down and stops at the ends", () => {
    const r = DEFAULT_ROWS;
    expect(moveRow(r, "up_next", -1).map((x) => x.key).slice(0, 2)).toEqual(["up_next", "continue_watching"]);
    expect(moveRow(r, "continue_watching", -1)).toBe(r);
    expect(moveRow(r, "shows", 1)).toBe(r);
    expect(moveRow(r, "recently_added", 1).map((x) => x.key)).toEqual(["continue_watching", "up_next", "movies", "recently_added", "shows"]);
  });

  it("toggles, and Add row switches a row on after the last enabled one", () => {
    let r = toggleRow(DEFAULT_ROWS, "up_next");
    r = toggleRow(r, "shows");
    expect(r.filter((x) => !x.enabled).map((x) => x.key)).toEqual(["up_next", "shows"]);
    const added = addRow(r, "up_next");
    expect(added.map((x) => x.key)).toEqual(["continue_watching", "recently_added", "movies", "up_next", "shows"]);
    expect(added.filter((x) => x.key === "up_next")[0].enabled).toBe(true);
  });

  it("applies order, switched-off rows, hidden servers and Hide watched to Home", () => {
    const rows = [
      row("continue_watching", [item("a"), item("b", { kind: "jellyfin", key: "jf:b" })]),
      row("recently_added", [item("c", { played: true }), item("d")]),
      row("movies", [item("e")]),
      row("extra", [item("f")]),
    ];
    const s: Settings = { ...base, homeRows: [{ key: "movies", enabled: true }, { key: "recently_added", enabled: true }, { key: "continue_watching", enabled: false }], hidden: ["jellyfin"] };
    expect(applyHomeRows(rows, s).map((r) => r.id)).toEqual(["movies", "recently_added", "extra"]);
    const s2: Settings = withPref({ ...base, hidden: ["jellyfin"] }, P.HIDE_WATCHED, true);
    const out = applyHomeRows(rows, s2);
    expect(out[0].items.map((i) => i.id)).toEqual(["a"]);
    expect(out.filter((r) => r.id === "recently_added")[0].items.map((i) => i.id)).toEqual(["d"]);
    // a title another visible server also has stays
    const both = [row("continue_watching", [item("g", { kind: "jellyfin", alsoOn: ["plex"] })])];
    expect(applyHomeRows(both, { ...base, hidden: ["jellyfin"] })[0].items).toHaveLength(1);
  });
});
