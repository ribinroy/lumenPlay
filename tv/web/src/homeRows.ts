/**
 * Settings → Home screen (Android HomeRowsSection.kt / HomeRowsConfig): which Home rows show,
 * in what order. The config is a list of { key, enabled } in display order; rows the app knows
 * but the config doesn't list (new rows, a fresh install) follow in their default place. Home
 * applies it with [applyHomeRows]. Pure: unit-tested.
 */
import type { Row } from "./library";
import type { ServerKind } from "./model";
import { getBool, P } from "./prefs";
import type { Settings } from "./store";

export interface RowSetting { key: string; enabled: boolean }

/** The rows the TV app can build, in Android's default order (all on by default). */
export interface RowDef { key: string; title: string; landscape: boolean; source: (kinds: ServerKind[]) => string }

const both = (kinds: ServerKind[]) => (kinds.length > 1 ? (kinds.length > 2 ? "All servers" : "Both servers") : kinds.length ? LABEL[kinds[0]] : "Both servers");
const LABEL: Record<ServerKind, string> = { plex: "Plex", jellyfin: "Jellyfin", emby: "Emby" };

export const ROW_DEFS: RowDef[] = [
  { key: "continue", title: "Continue Watching", landscape: true, source: both },
  { key: "upnext", title: "Up Next", landscape: true, source: () => "Next episodes" },
  { key: "recent", title: "Recently Added", landscape: false, source: both },
  { key: "movies", title: "Movies", landscape: false, source: () => "Merged" },
  { key: "shows", title: "Shows", landscape: false, source: () => "Merged" },
];

export const DEFAULT_ROWS: RowSetting[] = ROW_DEFS.map((d) => ({ key: d.key, enabled: true }));

/** The full, ordered row list: the saved order first (unknown keys dropped), then any missing row. */
export function resolveRows(saved: RowSetting[] | undefined): RowSetting[] {
  const known = ROW_DEFS.map((d) => d.key);
  const out: RowSetting[] = [];
  for (const r of saved ?? []) {
    if (r && known.indexOf(r.key) >= 0 && !out.some((o) => o.key === r.key)) out.push({ key: r.key, enabled: r.enabled !== false });
  }
  DEFAULT_ROWS.forEach((d, i) => {
    if (out.some((o) => o.key === d.key)) return;
    // a row the config doesn't know yet goes after its default predecessor
    const prev = DEFAULT_ROWS.slice(0, i).map((x) => x.key);
    let at = 0;
    out.forEach((o, j) => { if (prev.indexOf(o.key) >= 0) at = j + 1; });
    out.splice(at, 0, { ...d });
  });
  return out;
}

export function toggleRow(rows: RowSetting[], key: string): RowSetting[] {
  return rows.map((r) => (r.key === key ? { key: r.key, enabled: !r.enabled } : r));
}

/** Swap [key] with its neighbour ([delta] −1 = up, +1 = down); unchanged at an end. */
export function moveRow(rows: RowSetting[], key: string, delta: number): RowSetting[] {
  const i = rows.findIndex((r) => r.key === key);
  const j = i + delta;
  if (i < 0 || j < 0 || j >= rows.length) return rows;
  const out = rows.slice();
  const t = out[i]; out[i] = out[j]; out[j] = t;
  return out;
}

/** "Add row": switch [key] on and place it after the last enabled row. */
export function addRow(rows: RowSetting[], key: string): RowSetting[] {
  const row = rows.filter((r) => r.key === key)[0];
  if (!row) return rows;
  const rest = rows.filter((r) => r.key !== key);
  let at = 0;
  rest.forEach((r, i) => { if (r.enabled) at = i + 1; });
  rest.splice(at, 0, { key, enabled: true });
  return rest;
}

/**
 * Home's rows as Settings say: enabled rows in the configured order, items of hidden servers
 * left out (a title another visible server also has stays), watched titles dropped from the
 * library rows when "Hide watched" is on. Rows the settings don't know keep their place at the end.
 */
export function applyHomeRows(rows: Row[], s: Settings): Row[] {
  const hideWatched = getBool(s, P.HIDE_WATCHED);
  const order = resolveRows(s.homeRows);
  const hidden = s.hidden ?? [];
  const visible = (kind: ServerKind, also?: ServerKind[]) => hidden.indexOf(kind) < 0 || (also ?? []).some((k) => hidden.indexOf(k) < 0);
  const lib = ["recent", "movies", "shows"];
  const fix = (r: Row): Row => {
    let items = hidden.length ? r.items.filter((i) => visible(i.kind, i.alsoOn)) : r.items;
    if (hideWatched && lib.indexOf(r.id) >= 0) items = items.filter((i) => !i.played);
    return items === r.items ? r : { ...r, items };
  };
  const out: Row[] = [];
  for (const o of order) {
    if (!o.enabled) continue;
    const r = rows.filter((x) => x.id === o.key)[0];
    if (r) out.push(fix(r));
  }
  for (const r of rows) if (!ROW_DEFS.some((d) => d.key === r.id)) out.push(fix(r));
  return out;
}
