/**
 * Top-nav routing (nav/LumenPlayRoot.kt openTab): Movies / Shows / Search sit one level above
 * Home — switching between them swaps the top screen, so Back always returns Home; Home pops
 * back to the root; Settings opens on top.
 */
import { whoIsWatchingScreen } from "./whoIsWatching";
import type { App, Screen } from "../app";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { togglePageFullscreen } from "../pageFullscreen";
import type { NavTab } from "../ui/chrome";
import { highlightHidden, revealHighlight } from "../ui/focus";
import { browseScreen } from "./browse";
import { liveTvBlocked } from "../live/store";
import { liveScreen } from "./live";
import { musicScreen } from "./music";
import { musicBlocked } from "../music/store";
import { searchScreen } from "./search";
import { settingsScreen } from "./settings";

const tabScreens = new WeakSet<Screen>();

export function openTab(app: App, tab: NavTab): void {
  if (tab === "fullscreen") { if (BROWSER_BUILD) togglePageFullscreen(); return; } // not a screen: the page goes fullscreen
  if (tab === "settings") { app.push(settingsScreen(app)); return; }
  if (tab === "profiles") { app.push(whoIsWatchingScreen(app)); return; }
  if (tab === "home") { while (app.depth > 1) app.pop(); return; }
  // browser: Movies / Shows opened from the nav keep the nav focused on the new tab, and a
  // highlight the user could see (keyboard, mouse) stays visible there. TV: unchanged.
  const keep = BROWSER_OR_TEST && tab !== "search" && !highlightHidden();
  // Movies / Shows / Favorites share the browse grid
  if (tab === "live" && liveTvBlocked()) { openTab(app, "home"); return; } // a stale tab, #/live
  if (tab === "music" && musicBlocked()) { openTab(app, "home"); return; }
  const s = tab === "search" ? searchScreen(app) : tab === "live" ? liveScreen(app, BROWSER_OR_TEST) : tab === "music" ? musicScreen(app, BROWSER_OR_TEST) : browseScreen(app, tab, BROWSER_OR_TEST);
  tabScreens.add(s);
  const top = app.top;
  if (top && tabScreens.has(top)) app.replaceTop(s);
  else app.push(s);
  if (keep) revealHighlight();
}
