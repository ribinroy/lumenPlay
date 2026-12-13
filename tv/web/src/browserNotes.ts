/**
 * Notes only the browser build shows (GitHub Pages): why a server can't be reached from a web
 * page. Styles in styles/browser.css.
 */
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
