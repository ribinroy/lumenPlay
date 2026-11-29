/**
 * Top-nav routing (nav/LumenPlayRoot.kt openTab): Movies / Shows / Search sit one level above
 * Home — switching between them swaps the top screen, so Back always returns Home; Home pops
 * back to the root; Settings opens on top.
 */
import type { App, Screen } from "../app";
import type { NavTab } from "../ui/chrome";
import { browseScreen } from "./browse";
import { searchScreen } from "./search";
import { settingsScreen } from "./settings";

const tabScreens = new WeakSet<Screen>();

export function openTab(app: App, tab: NavTab): void {
  if (tab === "settings") { app.push(settingsScreen(app)); return; }
  if (tab === "home") { while (app.depth > 1) app.pop(); return; }
  const s = tab === "search" ? searchScreen(app) : browseScreen(app, tab);
  tabScreens.add(s);
  const top = app.top;
  if (top && tabScreens.has(top)) app.replaceTop(s);
  else app.push(s);
}
