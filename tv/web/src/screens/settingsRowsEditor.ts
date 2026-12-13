/** Settings → Home screen's row editor pieces that need no screen state: ▲▼ buttons, preview tiles, key caps, the FLIP slide. */
import { moveButtons } from "../mobile/settingsNav";
import type { RowSetting } from "../homeRows";
import { h } from "../ui/dom";
import { CHEV_UP, svg } from "./settingsIcons";

/** Mobile mode: ▲ / ▼ buttons of a Home row (the touch way to reorder; see settings.ts pointerClick), off at the ends. */
export function moveKeys(rows: RowSetting[], key: string): HTMLElement {
  const can = moveButtons(rows, key);
  const btn = (dir: "up" | "down", on: boolean) => {
    const b = h("span", { class: `hr-mv ${dir}${on ? "" : " off"}`, "data-mv": dir, role: "button", "aria-label": dir === "up" ? "Move up" : "Move down" });
    b.appendChild(svg("0 0 24 24", "hr-mv-glyph", CHEV_UP));
    return b;
  };
  return h("span", { class: "hr-moves" }, btn("up", can.up), btn("down", can.down));
}

/** The live preview's strip of card tiles. */
export function tiles(landscape: boolean, accent: boolean): HTMLElement {
  const strip = h("div", { class: `hp-tiles${accent ? " accent" : ""}` });
  const w = landscape ? 63 : 24.5;
  for (let x = 0; x < 420; x += w + 5) strip.appendChild(h("i", { style: `width:${w}px` }));
  return strip;
}
export const keycap = (t: string) => h("span", { class: "keycap", text: t });

/** FLIP, second half: rows that moved slide from their old place ([before]: offsets by row key; Android's animateItem placement spring). */
export function flipLast(scroller: HTMLElement, before: Record<string, number>): void {
  if (!Object.keys(before).length) return;
  setTimeout(() => {
    Array.prototype.forEach.call(scroller.querySelectorAll(".home-row[data-key]"), (n: HTMLElement) => {
      const b = before[n.getAttribute("data-key") ?? ""];
      if (b === undefined || b === n.offsetTop) return;
      n.classList.add("flip");
      n.style.top = `${b - n.offsetTop}px`;
      void n.offsetWidth;
      n.classList.remove("flip");
      n.style.top = "";
    });
  }, 0);
}
