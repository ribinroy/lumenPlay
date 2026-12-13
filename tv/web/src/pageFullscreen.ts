/**
 * The whole page in fullscreen (browser build): the top nav's fullscreen icon (ui/chrome.ts) —
 * browsing, Details and the player without the browser's tab / address bars. `html.fs-page`
 * follows the state (the icon swaps enter ↔ leave). Call only behind `BROWSER_BUILD`.
 */
interface FsDoc { webkitFullscreenElement?: Element | null; webkitExitFullscreen?: () => void }
interface FsEl { webkitRequestFullscreen?: () => void }

function fsElement(): Element | null {
  return document.fullscreenElement ?? (document as unknown as FsDoc).webkitFullscreenElement ?? null;
}

/** The page can go fullscreen here (not iPhone Safari). */
export function pageFullscreenSupported(): boolean {
  const root = document.documentElement as HTMLElement & FsEl;
  return typeof root.requestFullscreen === "function" || typeof root.webkitRequestFullscreen === "function";
}

/** Enter fullscreen, or leave it (a key press / click is the user gesture browsers require). */
export function togglePageFullscreen(): void {
  const root = document.documentElement as HTMLElement & FsEl;
  try {
    if (fsElement()) {
      if (typeof document.exitFullscreen === "function" && document.fullscreenElement) void document.exitFullscreen().catch(() => undefined);
      else (document as unknown as FsDoc).webkitExitFullscreen?.();
    } else if (typeof root.requestFullscreen === "function") {
      void root.requestFullscreen({ navigationUI: "hide" }).catch(() => undefined);
    } else root.webkitRequestFullscreen?.();
  } catch { /* refused: no gesture, or not allowed here */ }
}

/** Keep `html.fs-page` (and `html.fs-able`: the icon shows) in step; once, at boot. */
export function installPageFullscreen(): void {
  const html = document.documentElement;
  html.classList.toggle("fs-able", pageFullscreenSupported());
  const sync = () => html.classList.toggle("fs-page", !!fsElement());
  sync();
  document.addEventListener("fullscreenchange", sync);
  document.addEventListener("webkitfullscreenchange", sync);
}
