/**
 * Browser build: the site can be installed as an app and opens without a connection (browser/manifest.json,
 * browser/sw.js). Only on https or localhost: browsers have no service worker elsewhere, and nothing changes there.
 */
export function installPwa(nav: Navigator = navigator, win: Window = window): void {
  if (!("serviceWorker" in nav) || !win.isSecureContext) return;
  const go = (): void => { nav.serviceWorker.register("./sw.js", { updateViaCache: "none" }).catch(() => undefined); };
  // (after the page: its first load shares the line with nothing)
  if (win.document.readyState === "complete") go(); else win.addEventListener("load", go, { once: true });
}
