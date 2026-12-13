/**
 * The whole page in fullscreen (browser build): the top nav's fullscreen icon (ui/chrome.ts) —
 * browsing, Details and the player without the browser's tab / address bars. `html.fs-page`
 * follows the state (the icon swaps enter ↔ leave). Call only behind `BROWSER_BUILD`.
 */
interface FsDoc { webkitFullscreenElement?: Element | null; webkitExitFullscreen?: () => void }
interface FsEl { webkitRequestFullscreen?: () => void }

/** The element in fullscreen (standard or `webkit` prefixed), or null. */
export function fsElement(): Element | null {
  return document.fullscreenElement ?? (document as unknown as FsDoc).webkitFullscreenElement ?? null;
}

/** The page can go fullscreen here (not iPhone Safari). */
export function pageFullscreenSupported(): boolean {
  const root = document.documentElement as HTMLElement & FsEl;
  return typeof root.requestFullscreen === "function" || typeof root.webkitRequestFullscreen === "function";
}

/**
 * Ask for the page in fullscreen: the standard request's promise (not caught: callers react to a
 * refusal), or undefined on the prefixed API. May throw synchronously (no gesture, not allowed).
 */
export function requestPageFullscreen(): Promise<void> | undefined {
  const root = document.documentElement as HTMLElement & FsEl;
  if (typeof root.requestFullscreen === "function") return root.requestFullscreen({ navigationUI: "hide" });
  root.webkitRequestFullscreen?.();
  return undefined;
}

/** Leave fullscreen, whichever API entered it (a refusal is ignored). */
export function exitPageFullscreen(): void {
  try {
    if (document.fullscreenElement && typeof document.exitFullscreen === "function") void document.exitFullscreen().catch(() => undefined);
    else if ((document as unknown as FsDoc).webkitFullscreenElement) (document as unknown as FsDoc).webkitExitFullscreen?.();
  } catch { /* already left */ }
}

/** Enter fullscreen, or leave it (a key press / click is the user gesture browsers require). */
export function togglePageFullscreen(): void {
  if (fsElement()) { exitPageFullscreen(); return; }
  try {
    void requestPageFullscreen()?.catch(() => undefined);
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
