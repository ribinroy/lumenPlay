/**
 * Build-time facts, fixed by vite.config.ts.
 *
 * `VITE_TARGET=browser` → the public GitHub Pages build; anything else → the webOS / Tizen
 * packages. Code behind `if (BROWSER_BUILD)` is dropped from the TV bundles entirely, so they stay
 * as small as before.
 */
declare const __LP_BROWSER__: boolean;
declare const __LP_TEST__: boolean;
declare const __LP_DEMO__: boolean;

export const BROWSER_BUILD: boolean = typeof __LP_BROWSER__ !== "undefined" && __LP_BROWSER__;

/**
 * Browser-only behaviour that unit tests exercise too (they run without VITE_TARGET): code
 * behind `if (BROWSER_OR_TEST)` is still dropped from the TV bundles. Used by the focus
 * highlight gate (ui/focus.ts), which tests turn on explicitly.
 */
export const BROWSER_OR_TEST: boolean = BROWSER_BUILD || (typeof __LP_TEST__ !== "undefined" && __LP_TEST__);

/**
 * `?demo` (fictional servers, titles and art: every file under src named demo*.ts) is in this build: the public
 * website (`VITE_DEMO=1`), the dev server and the tests. Off in everything people install — the LG /
 * Samsung packages and the Docker image: there `app.demo` is the constant false, its branches are
 * dropped, and the build fails if a demo module is still reached (vite.config.ts demoOut).
 */
export const DEMO_BUILD: boolean = typeof __LP_DEMO__ !== "undefined" && __LP_DEMO__;
