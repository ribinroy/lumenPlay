/**
 * The details block over Home / Browse / Collection rows (Android DetailsBlock.kt): source line,
 * title (or its logo), the meta line with progress bar + time left, and the overview.
 */
import { fromRequests } from "../requests/rules";
import { KIND_LABEL, progress, type MediaItem } from "../model";
import { summaryHidden } from "../prefs";
import { serverMarks } from "../serverMarks";
import { h, serverGlyph } from "../ui/dom";
import { fitHeroParts, keepFitted } from "../ui/metaFit";
import { titleOrLogo } from "../ui/titleLogo";
import { cardTitle, metaParts, timeLeft } from "./titleText";

export function detailsContent(item: MediaItem): HTMLElement {
  // one server: no "JELLYFIN" source label (the line keeps its height: chips only)
  const src = h("div", { class: "hero-source" }, fromRequests(item) ? h("span", { class: "src", text: item.type === "show" ? "SHOW" : "MOVIE" })
    : serverMarks() ? h("span", { class: "src", text: KIND_LABEL[item.kind].toUpperCase() }) : null);
  for (const chip of item.chips ?? []) src.appendChild(h("span", { class: "chip-t", text: chip }));
  const other = (item.alsoOn ?? [])[0];
  if (other) src.appendChild(h("span", { class: "also" }, "also on", serverGlyph(other, "also-mark"), KIND_LABEL[other]));
  const meta = h("div", { class: "hero-meta" });
  // each part carries its leading dot, so a part squeezed to nothing takes its dot with it; a
  // line too long for its room is cut at its end like Android's (no lone "·", ui/metaFit.ts)
  const parts = h("span", { class: "parts" });
  metaParts(item).forEach((p, i) => {
    parts.appendChild(h("span", { class: p.soft ? "part soft" : "part" }, i > 0 ? h("span", { class: "dot", text: "·" }) : null, h("span", { class: "t", text: p.text })));
  });
  meta.appendChild(parts);
  keepFitted(meta, () => fitHeroParts(parts));
  // the bar shows exactly when there is a time left to show; both keep their room (styles.css)
  const tl = item.played ? null : timeLeft(item);
  if (tl) {
    meta.appendChild(h("span", { class: "prog" }, h("i", { style: `width:${(progress(item) * 100).toFixed(2)}%` })));
    meta.appendChild(h("span", { class: "left", text: tl }));
  }
  // Display → Hide unwatched episode summaries (Format.summaryHidden)
  const overview = summaryHidden(item) ? "" : (item.overview ?? "").replace(/\n/g, " ").trim();
  return h("div", { class: "details-content" },
    // the title's logo replaces the name once loaded (ui/titleLogo.ts); the name's box keeps the layout
    homeLogo(titleOrLogo(item.versions || [item], cardTitle(item),
      h("div", { class: "hero-head" }, src, h("div", { class: "hero-title", text: cardTitle(item) })),
      undefined, serverMarks() && !fromRequests(item) ? logoBadge(item) : undefined)), meta,
    overview ? h("div", { class: "hero-text", text: overview }) : null);
}

/**
 * [host]'s block replaced by what [build] makes: the old one slides out against the direction of
 * travel ([dx], [dy]: -1, 0 or 1) and leaves, the new one cross-fades in with a 12 dp slide.
 */
export function swapDetails(host: HTMLElement, dx: number, dy: number, build: () => HTMLElement): void {
  const old = host.lastElementChild as HTMLElement | null;
  if (old) {
    old.style.transform = `translate3d(${-dx * 24}px, ${-dy * 24}px, 0)`;
    old.classList.add("out");
    setTimeout(() => { if (old.parentNode) old.parentNode.removeChild(old); }, 180);
  }
  const node = build();
  node.style.transform = `translate3d(${dx * 24}px, ${dy * 24}px, 0)`;
  node.classList.add("pre");
  host.appendChild(node);
  void node.offsetWidth;
  node.classList.remove("pre");
  node.style.transform = "";
}

/** The server mark(s) over the logo's top-left corner (Android LogoServerBadge). */
function logoBadge(item: MediaItem): HTMLElement {
  const b = h("div", { class: "logo-badge" }, serverGlyph(item.kind, "logo-badge-mark"));
  const other = (item.alsoOn ?? [])[0];
  if (other) b.appendChild(serverGlyph(other, "logo-badge-mark"));
  return b;
}

/** Home: the logo replaces the source line AND the name, top-aligned in their joint box with
 *  space left below it (styles.css `.tl-home`, Android TitleLogo.HOME_HEIGHT_FACTOR). */
function homeLogo(wrap: HTMLElement): HTMLElement { wrap.classList.add("tl-home"); return wrap; }
