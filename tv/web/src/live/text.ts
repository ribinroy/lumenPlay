/** Guide times, texts and channel logos as Live TV's screens show them (Android ui/live/LiveParts.kt). */
import { clockAt } from "../prefs";
import { daysAhead, wallDate } from "../timeZone";
import { h } from "../ui/dom";
import { channelLabel, type LiveChannel, type LiveProgram } from "./guide";

const DAYS = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];
const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];

export function rangeText(p: LiveProgram): string { return `${clockAt(p.startMs)} – ${clockAt(p.endMs)}`; }

/** "Today", "Tomorrow", "Thu 1 Jan". */
export function dayText(ms: number, nowMs: number): string {
  const ahead = daysAhead(ms, nowMs);
  if (ahead === 0) return "Today";
  if (ahead === 1) return "Tomorrow";
  const d = wallDate(ms);
  return `${DAYS[d.getUTCDay()]} ${d.getUTCDate()} ${MONTHS[d.getUTCMonth()]}`;
}

/** "20:15 – 21:00 · 45 min · Episode name". */
export function metaText(p: LiveProgram | null, nowMs: number): string {
  if (!p) return "No programme information";
  const day = dayText(p.startMs, nowMs);
  return [day === "Today" ? null : day, rangeText(p), `${Math.max(1, Math.floor((p.endMs - p.startMs) / 60_000))} min`, p.episodeTitle].filter(Boolean).join(" · ");
}

/** A channel's logo, whole (never cropped); its name's initials until it is there, or without one. */
export function channelLogo(c: LiveChannel): HTMLElement {
  const initials = c.name.split(" ").filter(Boolean).slice(0, 2).map((w) => w.charAt(0)).join("").toUpperCase();
  const box = h("div", { class: "ch-logo" }, h("span", { text: initials }));
  if (c.logo) {
    const img = document.createElement("img");
    img.alt = "";
    img.onload = () => { box.classList.add("has"); };
    img.onerror = () => { if (img.parentNode) img.parentNode.removeChild(img); };
    img.src = c.logo;
    box.appendChild(img);
  }
  return box;
}

/** "5  Harbour One" and a heart for a favourite. */
export function channelName(c: LiveChannel, number: boolean): HTMLElement {
  return h("div", { class: "ch-name" }, h("span", { text: number ? channelLabel(c) : c.name }), c.favorite ? h("i", { text: "♥" }) : null);
}

/** How far a programme is: a thin track, white like the cards' own. */
export function progressBar(fraction: number): HTMLElement {
  return h("div", { class: "ch-prog" }, h("i", { style: `transform:scaleX(${fraction.toFixed(4)})` }));
}

/** [text] with its line breaks (and the blanks around them) as single spaces; quick for a guide's text made of blanks alone too. */
export const oneLine = (text: string): string => text.replace(/\s+/g, (w) => (w.indexOf("\n") >= 0 ? " " : w));
