/**
 * Settings and sign-in forms in mobile mode (browser build): pure helpers, unit-tested.
 * Call them ONLY behind `BROWSER_BUILD && …` so they stay out of the TV packages.
 *
 * - Settings layout: on phones the section nav is a page of its own (the list) and a section
 *   opens as a pushed page (the detail) — Back returns to the list, Back on the list leaves
 *   Settings. Tablets keep nav + pane side by side; desktops / TVs the TV layout.
 * - Home-screen rows editor: ▲ / ▼ buttons per row instead of "hold OK, then ▲▼".
 * - Phone keyboards: the right type / inputmode / autocomplete / enterkeyhint for a sheet field.
 */
import { moveRow, type RowSetting } from "../homeRows";

export type SettingsLayout = "tv" | "split" | "stack";
export type SettingsView = "list" | "detail";

/** The layout for the `<html>` mode classes (src/mobile/mode.ts). */
export function settingsLayout(classes: { contains(c: string): boolean }): SettingsLayout {
  if (!classes.contains("m")) return "tv";
  return classes.contains("m-phone") ? "stack" : "split";
}

/**
 * What Back does in Settings: "list" = close the section page (phones), "nav" = focus the section
 * nav (TV / tablets, focus in the pane), "leave" = not handled here (the app pops Settings).
 */
export function settingsBack(layout: SettingsLayout, view: SettingsView, onNav: boolean): "list" | "nav" | "leave" {
  if (layout === "stack") return view === "detail" ? "list" : "leave";
  return onNav ? "leave" : "nav";
}

/** Which ▲ / ▼ buttons a Home row gets: none at the ends. */
export function moveButtons(rows: RowSetting[], key: string): { up: boolean; down: boolean } {
  const i = rows.findIndex((r) => r.key === key);
  return { up: i > 0, down: i >= 0 && i < rows.length - 1 };
}

/** A ▲ (−1) / ▼ (+1) tap: the new order, or null when the row can't move that way. */
export function touchMove(rows: RowSetting[], key: string, delta: -1 | 1): RowSetting[] | null {
  const next = moveRow(rows, key, delta);
  return next === rows ? null : next;
}

/** Attributes for a sheet's text field on a phone keyboard. */
export interface FieldHints {
  type: string;
  inputmode: string;
  autocomplete: string;
  enterkeyhint: string;
}

/**
 * The keyboard a sheet field wants, from its label / placeholder (the sheets in ui/sheet.ts know
 * no more than that): server addresses get the URL keyboard, user names / passwords what a
 * password manager understands, keys plain text with no autofill. [last] = the field submits.
 * [section] keeps different sign-ins apart (Emby vs other sign-ins) in password managers.
 */
export function fieldHints(label: string, placeholder: string, secret: boolean, last: boolean, section = ""): FieldHints {
  const l = `${label} ${placeholder}`.toLowerCase();
  const enterkeyhint = last ? "go" : "next";
  const sec = section ? `section-${section} ` : "";
  if (secret) return { type: "password", inputmode: "text", autocomplete: `${sec}current-password`, enterkeyhint };
  if (/address|server|:\d{2,5}\b|https?:/.test(l)) return { type: "url", inputmode: "url", autocomplete: "url", enterkeyhint };
  if (/user/.test(l)) return { type: "text", inputmode: "text", autocomplete: `${sec}username`, enterkeyhint };
  return { type: "text", inputmode: "text", autocomplete: "off", enterkeyhint };
}

/** Put [hints] on [input] (mobile keyboards; desktops ignore inputmode / enterkeyhint). */
export function applyFieldHints(input: HTMLInputElement, hints: FieldHints): void {
  input.type = hints.type;
  input.setAttribute("inputmode", hints.inputmode);
  input.setAttribute("autocomplete", hints.autocomplete);
  input.setAttribute("enterkeyhint", hints.enterkeyhint);
  input.setAttribute("autocorrect", "off");
}
