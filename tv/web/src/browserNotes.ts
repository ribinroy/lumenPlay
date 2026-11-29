/**
 * Notes only the browser build shows (GitHub Pages). Each returns null in the TV builds, so the
 * screens can call them unconditionally; styles in styles/browser.css.
 */
import { BROWSER_BUILD, BUILT_IN_OPENSUBTITLES_KEY } from "./buildTarget";
import { blockedReason, type Blocked } from "./mixedContent";
import { h } from "./ui/dom";

/**
 * Sign-in screens: the browser blocked the server ([kind] from mixedContent.blockedReason).
 * Short on purpose — why, then the three ways out.
 */
export function blockedNote(kind: Blocked): HTMLElement {
  const why = kind === "http"
    ? "This page is secure (https). Browsers don't let secure pages talk to http servers on your network."
    : "Secure pages need your permission and a trusted certificate to reach servers on your network. If the browser asked about local network access, allow it and try again.";
  return h("div", { class: "blocked-note" },
    h("b", { text: kind === "http" ? "Your browser blocked this server" : "Your browser couldn't reach this server" }),
    h("p", { text: why }),
    h("ul", {},
      h("li", { text: "Open the server over https: a reverse proxy with a certificate (Caddy, Nginx Proxy Manager, Tailscale Serve)." }),
      h("li", { text: "Or use LumenPlay on your TV or Android device." }),
      h("li", { text: "Or host this web app yourself over http on the same network." })));
}

/** The note for a failed request to [url], or null when the browser isn't the likely reason. */
export function blockedNoteFor(url: string, err: unknown): HTMLElement | null {
  const b = blockedReason(url, err);
  return b ? blockedNote(b) : null;
}

/** Put [note] (if any) first in [parent] — above the rows, so it's seen without focus scrolling to it. */
export function prepend(parent: HTMLElement, note: HTMLElement | null): void {
  if (note) parent.insertBefore(note, parent.firstChild);
}

/** Settings → Subtitles: subtitle search needs the user's own OpenSubtitles key here. */
export function subtitlesKeyNote(): HTMLElement | null {
  if (!BROWSER_BUILD || BUILT_IN_OPENSUBTITLES_KEY) return null;
  return h("div", { class: "browser-note" },
    h("b", { text: "Online subtitles need your own key" }),
    h("span", { text: "The browser version has no built-in OpenSubtitles key. Get a free API key at opensubtitles.com and add it to search for subtitles. It stays in this browser." }));
}
