/**
 * Settings "press OK again" confirmations (Android SettingsSections ActionRow / ServersSection
 * sign-out): armed by the first OK, disarmed by themselves after 3 s. Demo mode; fake timers.
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { ACTION_RESET_SETTINGS } from "../src/prefs";
import { ARM_MS, settingsScreen } from "../src/screens/settings";

afterEach(() => { vi.useRealTimers(); });

describe("Settings confirmations", () => {
  it("Reset all settings: the first OK arms it, 3 s later it disarms by itself", async () => {
    vi.useFakeTimers();
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset(settingsScreen(app, "advanced"));
    await vi.advanceTimersByTimeAsync(50);
    app.dispatch("right", false); // into the pane
    const id = `r:${ACTION_RESET_SETTINGS}`;
    const row = () => root.querySelector(`[data-row="${id}"]`) as HTMLElement;
    for (let i = 0; i < 40 && !(row() && row().classList.contains("focused")); i++) app.dispatch("down", false);
    expect(row().classList.contains("focused")).toBe(true);
    app.dispatch("ok", false);
    expect(row().textContent).toContain("Press OK again to confirm");
    await vi.advanceTimersByTimeAsync(ARM_MS - 100);
    expect(row().textContent).toContain("Press OK again to confirm");
    await vi.advanceTimersByTimeAsync(200);
    expect(row().textContent).not.toContain("Press OK again");
    expect(row().classList.contains("focused")).toBe(true); // focus stays on the row
    root.remove();
  });

  it("entering About focuses the version row, not Check for updates (Android defaultFocusKey)", async () => {
    vi.useFakeTimers();
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset(settingsScreen(app, "about"));
    await vi.advanceTimersByTimeAsync(50);
    app.dispatch("right", false);
    expect((root.querySelector(".focused") as HTMLElement).getAttribute("data-row")).toBe("about:version");
    root.remove();
  });
});
