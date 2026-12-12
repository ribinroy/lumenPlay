/**
 * Browser build: Settings → Display → Weather location shows on desktops, and not in mobile mode
 * (no screensaver there — Android hides it on phones too: PhoneSettingsRules).
 */
import { afterEach, describe, expect, it, vi } from "vitest";

vi.mock("../src/buildTarget", () => ({ BROWSER_BUILD: true, BROWSER_OR_TEST: true, BUILT_IN_OPENSUBTITLES_KEY: "" }));

const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));

async function displayRows(): Promise<string[]> {
  const { App } = await import("../src/app");
  const { settingsScreen } = await import("../src/screens/settings");
  const root = document.createElement("div");
  document.body.appendChild(root);
  const app = new App(root, "?demo");
  app.reset(settingsScreen(app, "display"));
  await tick(20);
  const ids = Array.from(root.querySelectorAll(".set-page [data-row]")).map((n) => n.getAttribute("data-row") ?? "");
  root.remove();
  return ids;
}

afterEach(() => { document.documentElement.classList.remove("m", "m-phone"); });

describe("browser build: the Weather location row", () => {
  it("desktop: shown after the Screensaver row", async () => {
    const ids = await displayRows();
    expect(ids.indexOf("r:action.weather_location")).toBe(ids.indexOf("r:display.screensaver") + 1);
  });

  it("mobile mode: hidden", async () => {
    document.documentElement.classList.add("m", "m-phone");
    const ids = await displayRows();
    expect(ids).not.toContain("r:action.weather_location");
    expect(ids).toContain("r:display.theme_music"); // the rest of the pane stays
  });
});
