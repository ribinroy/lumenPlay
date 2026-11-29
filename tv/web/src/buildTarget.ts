/**
 * Build-time facts, fixed by vite.config.ts.
 *
 * `VITE_TARGET=browser` → the public GitHub Pages build; anything else → the webOS / Tizen
 * packages. Code behind `if (BROWSER_BUILD)` is dropped from the TV bundles entirely, so they stay
 * as small as before.
 */
declare const __LP_BROWSER__: boolean;
declare const __LP_OPENSUBTITLES_KEY__: string;
declare const __LP_TEST__: boolean;

export const BROWSER_BUILD: boolean = typeof __LP_BROWSER__ !== "undefined" && __LP_BROWSER__;

/**
 * Browser-only behaviour that unit tests exercise too (they run without VITE_TARGET): code
 * behind `if (BROWSER_OR_TEST)` is still dropped from the TV bundles. Used by the focus
 * highlight gate (ui/focus.ts), which tests turn on explicitly.
 */
export const BROWSER_OR_TEST: boolean = BROWSER_BUILD || (typeof __LP_TEST__ !== "undefined" && __LP_TEST__);

/**
 * The OpenSubtitles API key built into this package ("" = none: the user enters their own in
 * Settings → Subtitles). Always "" in the browser build — a key in a public web page is a key
 * for everyone; vite.config.ts enforces it and fails the build if one slips in.
 */
export const BUILT_IN_OPENSUBTITLES_KEY: string =
  !BROWSER_BUILD && typeof __LP_OPENSUBTITLES_KEY__ !== "undefined" ? __LP_OPENSUBTITLES_KEY__ : "";
