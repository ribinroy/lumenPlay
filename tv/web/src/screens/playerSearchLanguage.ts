/**
 * Subtitles → "Search online…" → the language (Android SubtitleLanguage.kt): the control in the
 * search sheet's header and the language list it opens. The list scrolls natively (wheel, touch);
 * the arrow keys keep their row in view ([keepInView]).
 */
import type { SearchLanguages } from "../searchLanguages";
import { h, icon } from "../ui/dom";

const CHEVRON = '<path d="M6 9L12 15L18 9" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/>';

/** The header's control: the languages being searched ("English · German ▾"). */
export function languageChip(languages: string): HTMLElement {
  return h("div", { class: "os-chip", "data-row": "os-language" }, h("span", { class: "os-chip-label", text: languages }), icon(CHEVRON, "os-chip-glyph"));
}

/** The language list as a sheet of its own, in the search sheet's place. */
export function languageSheet(langs: SearchLanguages, sheetRow: (label: string, tag: string | null, selected: boolean) => HTMLElement): { box: HTMLElement; rows: HTMLElement[]; list: HTMLElement } {
  const rows = langs.rows.map(([label, tag], i) => sheetRow(label, tag, i === langs.selectedRow));
  const list = h("div", { class: "ol-list" }, ...rows);
  return { box: h("div", { class: "os-panel ol-panel" }, h("div", { class: "tp-label", text: "SUBTITLE LANGUAGE" }), list), rows, list };
}

/** Scroll [list] just far enough to show [row]. */
export function keepInView(list: HTMLElement, row: HTMLElement | undefined): void {
  if (!row) return;
  const top = row.offsetTop; // (within the list: it is positioned)
  if (top < list.scrollTop) list.scrollTop = top;
  else if (top + row.offsetHeight > list.scrollTop + list.clientHeight) list.scrollTop = top + row.offsetHeight - list.clientHeight;
}
