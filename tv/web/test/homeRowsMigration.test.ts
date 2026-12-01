import { describe, expect, it } from "vitest";
import { K, migrateHomeRows, migrateRowKeys, resolveRows } from "../src/homeRows";
import { Store, type KV, type Settings } from "../src/store";

const base: Settings = { syncProgress: true };

describe("Home row keys: legacy web keys → Android's", () => {
  it("renames continue / upnext / recent, keeping order and on/off", () => {
    const old = [{ key: "movies", enabled: true }, { key: "upnext", enabled: false }, { key: "continue", enabled: true },
      { key: "genre:Drama", enabled: true }, { key: "recent", enabled: false }];
    expect(migrateRowKeys(old)).toEqual([{ key: "movies", enabled: true }, { key: K.UP_NEXT, enabled: false },
      { key: K.CONTINUE, enabled: true }, { key: "genre:Drama", enabled: true }, { key: K.RECENT, enabled: false }]);
    expect([K.CONTINUE, K.UP_NEXT, K.RECENT]).toEqual(["continue_watching", "up_next", "recently_added"]);
  });

  it("is idempotent and returns the same array / settings when nothing changes", () => {
    const old = [{ key: "continue", enabled: false }, { key: "shows", enabled: true }];
    const once = migrateRowKeys(old);
    expect(migrateRowKeys(once)).toBe(once);
    expect(migrateRowKeys(undefined)).toBeUndefined();
    const s: Settings = { ...base, homeRows: once };
    expect(migrateHomeRows(s)).toBe(s);
    expect(migrateHomeRows(base)).toBe(base);
  });

  it("drops a legacy entry when the new key is saved too (the new one wins)", () => {
    expect(migrateRowKeys([{ key: "continue", enabled: true }, { key: "continue_watching", enabled: false }]))
      .toEqual([{ key: "continue_watching", enabled: false }]);
  });

  it("resolves a never-migrated config with the new keys", () => {
    expect(resolveRows([{ key: "recent", enabled: false }]).map((r) => `${r.key}=${r.enabled ? 1 : 0}`))
      .toEqual(["continue_watching=1", "up_next=1", "recently_added=0", "movies=1", "shows=1"]);
  });

  it("migrates what is saved in browser storage", () => {
    const m = new Map<string, string>();
    const kv: KV = { getItem: (k) => m.get(k) ?? null, setItem: (k, v) => void m.set(k, v), removeItem: (k) => void m.delete(k) };
    const store = new Store(kv);
    store.setSettings({ ...base, cardSize: "xl", homeRows: [{ key: "upnext", enabled: true }, { key: "continue", enabled: false }] });
    const s = store.settings(), next = migrateHomeRows(s);
    expect(next).not.toBe(s);
    store.setSettings(next);
    expect(store.settings()).toEqual({ ...base, cardSize: "xl", homeRows: [{ key: "up_next", enabled: true }, { key: "continue_watching", enabled: false }] });
    expect(migrateHomeRows(store.settings()).homeRows).toEqual(store.settings().homeRows);
  });
});
