/**
 * Notes only the browser build shows (GitHub Pages). Each returns null in the TV builds, so the
 * screens can call them unconditionally; styles in styles/browser.css.
 */
import { BROWSER_BUILD, BUILT_IN_OPENSUBTITLES_KEY } from "./buildTarget";
import { h } from "./ui/dom";

/** Settings → Subtitles: subtitle search needs the user's own OpenSubtitles key here. */
export function subtitlesKeyNote(): HTMLElement | null {
  if (!BROWSER_BUILD || BUILT_IN_OPENSUBTITLES_KEY) return null;
  return h("div", { class: "browser-note" },
    h("b", { text: "Online subtitles need your own key" }),
    h("span", { text: "The browser version has no built-in OpenSubtitles key. Get a free API key at opensubtitles.com and enter it here. It stays in this browser." }));
}
