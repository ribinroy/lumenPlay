/**
 * OK on an episode no server has (Details; Android MissingEpisodeInfo): its title, when it airs
 * and its overview in the card menu's sheet. One row, Close: there is nothing to play or mark.
 */
import { cardLook } from "../prefs";
import { serverMarks } from "../serverMarks";
import { missingSheetSub, missingTitle, type MissingEpisode } from "../missingEpisodes";
import type { CardMenu } from "./cardMenu";
import { h, serverGlyph } from "./dom";
import { Focus, showFocused } from "./focus";

export function missingInfo(host: HTMLElement, e: MissingEpisode, card: HTMLElement | null, closed: () => void): CardMenu {
  if (card) card.classList.remove("focused");
  // Display → Hide unwatched episode summaries applies here too
  const text = cardLook().hideSummaries ? "" : (e.overview ?? "").trim();
  const row = h("div", { class: "cmenu-row", "data-row": "m0" }, h("span", { class: "cmenu-label", text: "Close" }));
  const panel = h("div", { class: "cmenu" },
    h("div", { class: "cmenu-head" },
      serverMarks() ? h("span", { class: "cmenu-badge" }, serverGlyph(e.kind, "cmenu-glyph")) : null,
      h("div", { class: "cmenu-titles" }, h("b", { text: missingTitle(e) }), h("span", { text: missingSheetSub(e) }))),
    text ? h("div", { class: "cmenu-body", text }) : null,
    row);
  const el = h("div", { class: "sheet-layer cmenu-layer" }, h("div", { class: "cmenu-scrim" }), panel);
  const focus = new Focus(panel);
  let open = true;
  const close = () => {
    if (!open) return;
    open = false;
    if (el.parentNode) el.parentNode.removeChild(el);
  };
  const done = () => { close(); if (card && card.isConnected) showFocused(card); closed(); };
  host.appendChild(el);
  focus.set(row);
  void el.offsetWidth;
  el.classList.add("in");
  return {
    el,
    action(a, repeat) {
      if (!open) return false;
      if ((a === "back" || a === "ok") && !repeat) done();
      return true;
    },
    close,
  };
}
