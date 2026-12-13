/**
 * Settings → Display → Card size preview (Android settings/CardSizePreview.kt): a mini Home row —
 * "Preview" heading, a Continue Watching thumb, then library cards — drawn with Home's real card
 * at the TRUE size of the highlighted card size, with every decoration the current settings show;
 * the first card in the focused look. Only as many cards as fit are shown, none cropped; if even
 * the first two wouldn't fit, the whole stage scales down uniformly and says so. Without Home data
 * (still loading) the cards are placeholders. Settings opens it under the Card size row while the
 * row or its picker has focus (styles/settings.css `.cs-preview`; no animation in lite mode).
 */
import { K } from "../homeRows";
import type { Row } from "../library";
import type { MediaItem } from "../model";
import { h } from "../ui/dom";
import { CARD_SCALE, card, isNew, LAND_H, PORT_H } from "./cards";

/** Widest stage (px; Android 500 dp): what stays visible beside the picker sheet. */
export const STAGE_W = 1000;
const PAD_X = 32;
const GAP = 24;
export const MAX_CARDS = 6;

export interface StageCard { item: MediaItem; landscape: boolean }

/**
 * The preview's titles from Home's rows, as Home shows them (Card artwork, Hide watched): a
 * Continue Watching / Up Next thumb first, then library cards — those with the most decorations
 * first (on two servers, watched, unwatched count, NEW). null = no Home data.
 */
export function stageCards(rows: Row[] | null, landscapeArt: boolean, hideWatched: boolean): StageCard[] | null {
  const list = (rows ?? []).filter((r) => r.items.length > 0);
  if (!list.length) return null;
  const ongoing = (id: string) => id === K.CONTINUE || id === K.UP_NEXT;
  const leadRow = list.filter((r) => ongoing(r.id))[0];
  const lead = leadRow ? leadRow.items[0] : null;
  const library: StageCard[] = [];
  for (const r of list) {
    if (ongoing(r.id)) continue;
    for (const it of r.items) {
      if ((hideWatched && it.played) || (lead && it.key === lead.key) || library.some((c) => c.item.key === it.key)) continue;
      library.push({ item: it, landscape: landscapeArt || r.style === "landscape" });
    }
  }
  if (!lead && !library.length) return null;
  const picks: StageCard[] = [];
  const wants: Array<(i: MediaItem) => boolean> = [
    (i) => (i.alsoOn ?? []).length > 0, (i) => !!i.played, (i) => (i.unwatched ?? 0) > 0, (i) => isNew(i),
  ];
  for (const want of wants) {
    const c = library.filter((x) => want(x.item) && !picks.some((p) => p.item.key === x.item.key))[0];
    if (c) picks.push(c);
  }
  for (const c of library) if (picks.length < MAX_CARDS && !picks.some((p) => p.item.key === c.item.key)) picks.push(c);
  const first: StageCard = lead ? { item: lead, landscape: true } : { item: (picks.shift() as StageCard).item, landscape: true };
  return [first].concat(picks.slice(0, MAX_CARDS - 1));
}

/** Card size at [scale] (px): Home's geometry. */
export function cardSize(landscape: boolean, scale: number): [number, number] {
  const hh = (landscape ? LAND_H : PORT_H) * scale;
  return [Math.round(hh * (landscape ? 16 / 9 : 2 / 3) * 10) / 10, hh];
}

/** How many cards fit at true size (at least two) and the stage's scale-down (1 = actual size). */
export function stageFit(landscapes: boolean[], scale: number): { count: number; used: number; fit: number } {
  const inner = STAGE_W - PAD_X * 2;
  let used = 0;
  let count = 0;
  for (const land of landscapes) {
    const next = used + (count > 0 ? GAP : 0) + cardSize(land, scale)[0];
    if (next > inner && count >= 2) break;
    used = next; count++;
    if (count >= 2 && used > inner) break;
  }
  return { count, used, fit: used > inner ? inner / used : 1 };
}

/** The stage for card size [size] ("s" … "xxl", labelled [label]). */
export function cardSizeStage(cards: StageCard[] | null, size: string, label: string, landscapeArt: boolean): HTMLElement {
  const scale = CARD_SCALE[size] ?? 1;
  const styles = cards ? cards.map((c) => c.landscape) : Array.from({ length: MAX_CARDS }, (_, i) => i === 0 || landscapeArt);
  const { count, used, fit } = stageFit(styles, scale);
  const maxH = Math.max(...styles.slice(0, count).map((l) => cardSize(l, scale)[1]));
  // zoom headroom (the focused card grows 5 % on every side) + Home's gap under the heading
  const padTop = maxH * 0.05 + 26;
  const padBottom = maxH * 0.05 + 16;
  const row = h("div", { class: "cs-cards", style: `transform:scale(${fit})` });
  for (let i = 0; i < count; i++) {
    const [w, hh] = cardSize(styles[i], scale);
    const c = cards ? card(cards[i].item, "cs-preview", styles[i], w, hh, -1) : h("div", { class: "cs-ph", style: `width:${w}px;height:${hh}px` });
    if (cards && i === 0) c.classList.add("focused");
    c.removeAttribute("data-row"); // not focusable: a picture of Home
    if (i > 0) c.style.marginLeft = `${GAP}px`;
    row.appendChild(c);
  }
  const sub = fit < 0.995 ? `${label} · shown at ${Math.floor(fit * 100)} %` : `${label} · actual size`;
  const stageH = 52 + (padTop + padBottom + maxH) * fit;
  return h("div", { class: "cs-stage", style: `width:${Math.max(Math.round(PAD_X * 2 + used * fit), 480)}px;height:${Math.round(stageH)}px` },
    h("div", { class: "cs-head" }, h("b", { text: "Preview" }), h("span", { text: sub })),
    h("div", { style: `padding-top:${Math.round(padTop * fit)}px` }, row));
}
