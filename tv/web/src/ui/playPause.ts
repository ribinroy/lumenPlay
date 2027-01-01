/**
 * Play ↔ pause: the one icon everywhere play turns into pause (the video player, the trailers, Live TV, casting,
 * all of music). The two lie on each other and cross-fade with a quarter turn (styles.css .pp-i); each is
 * drawn around the middle of its box, the triangle by its centre of mass, so neither wobbles as it turns.
 */
import { h, icon } from "./dom";

/** Puts both into [host] (default: a box of 1 em). [cls]: for each of the two. [playing]: what it shows at first. */
export function playPause(play: string, pause: string, playing: boolean, cls = "", host: HTMLElement = h("span", { class: "pp" })): HTMLElement {
  host.appendChild(icon(pause, `${cls} pp-i pp-pause`.trim()));
  host.appendChild(icon(play, `${cls} pp-i pp-play`.trim()));
  showPlaying(host, playing);
  return host;
}

/** [host] shows pause while it is [playing], else play. The first time at once, each change after that moves. */
export function showPlaying(host: HTMLElement, playing: boolean): void {
  const was = host.getAttribute("data-playing"), now = playing ? "1" : "0";
  if (was === now) return;
  if (was !== null) host.classList.add("pp-live");
  host.setAttribute("data-playing", now);
  host.classList.toggle("paused", !playing);
}
