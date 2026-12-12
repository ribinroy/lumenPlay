/**
 * Settings → Display → Weather location (screens/settings.ts + ui/weatherSheet.ts; Android
 * WeatherLocationSheet): the row's value, the sheet's Automatic / search / pick, the remote and
 * the mouse. Demo mode; Open-Meteo's geocoding is faked (no network).
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { ACTION_WEATHER_LOCATION } from "../src/prefs";
import { settingsScreen } from "../src/screens/settings";
import { installPointer } from "../src/ui/pointer";
import { savedPlace, setSavedPlace, WEATHER_LOCATION as T } from "../src/weather";

const ROW = `r:${ACTION_WEATHER_LOCATION}`;
const KOCHI = { name: "Kochi", admin1: "Kerala", country: "India", country_code: "IN", latitude: 9.9312, longitude: 76.2673 };
const KOCHI_JP = { name: "Kōchi", admin1: "Kōchi", country: "Japan", country_code: "JP", latitude: 33.5597, longitude: 133.5311 };

let root: HTMLElement;
let app: App;
let asked: string[];
let answer: () => Response;

beforeEach(() => {
  vi.useFakeTimers();
  localStorage.clear();
  asked = [];
  answer = () => new Response(JSON.stringify({ results: [KOCHI, KOCHI_JP] }), { status: 200, headers: { "Content-Type": "application/json" } });
  vi.stubGlobal("fetch", vi.fn(async (url: string) => {
    asked.push(new URL(url).searchParams.get("name") ?? url);
    return answer();
  }));
  root = document.createElement("div");
  document.body.appendChild(root);
  app = new App(root, "?demo");
});
afterEach(() => { root.remove(); vi.unstubAllGlobals(); vi.useRealTimers(); });

const row = () => root.querySelector(`[data-row="${ROW}"]`) as HTMLElement | null;
const focused = () => ((sheet() && sheet()!.querySelector(".focused")) || root.querySelector(".settings-screen .focused")) as HTMLElement | null;
const sheet = () => root.querySelector(".sheet-layer") as HTMLElement | null;
const input = () => sheet()!.querySelector("input") as HTMLInputElement;
const status = () => (sheet()!.querySelector(".wl-status") as HTMLElement);
const results = () => Array.from(sheet()!.querySelectorAll(".wl-results .glass-row")) as HTMLElement[];

async function openDisplay(): Promise<void> {
  app.reset(settingsScreen(app, "display"));
  await vi.advanceTimersByTimeAsync(50);
  app.dispatch("right", false); // into the pane
}

async function openSheet(): Promise<void> {
  await openDisplay();
  for (let i = 0; i < 40 && !(row() && row()!.classList.contains("focused")); i++) app.dispatch("down", false);
  expect(row()!.classList.contains("focused")).toBe(true);
  app.dispatch("ok", false);
  await vi.advanceTimersByTimeAsync(10);
  expect(sheet()).not.toBeNull();
}

function type(text: string): void {
  input().value = text;
  input().dispatchEvent(new Event("input", { bubbles: true }));
}

describe("Settings → Display → Weather location", () => {
  it("the row follows the Screensaver row and shows Automatic, or the saved place", async () => {
    await openDisplay();
    const ids = Array.from(root.querySelectorAll(".set-page [data-row]")).map((n) => n.getAttribute("data-row"));
    expect(ids.indexOf(ROW)).toBe(ids.indexOf("r:display.screensaver") + 1);
    expect(row()!.textContent).toContain(T.title);
    expect(row()!.textContent).toContain(T.summary);
    expect(row()!.querySelector(".value-pill")!.textContent).toContain("Automatic");
    setSavedPlace({ lat: 9.9312, lon: 76.2673, city: "Kochi, Kerala", country: "India", countryCode: "IN" });
    await openDisplay();
    expect(row()!.querySelector(".value-pill")!.textContent).toContain("Kochi, Kerala, India");
  });

  it("the sheet: Automatic marked, the field focused, a hint until 2 letters are typed", async () => {
    await openSheet();
    const auto = sheet()!.querySelector('[data-row="auto"]') as HTMLElement;
    expect(auto.textContent).toContain(T.automatic);
    expect(auto.classList.contains("selected")).toBe(true);
    expect(focused()!.getAttribute("data-row")).toBe("q");
    expect(status().textContent).toBe(T.typeMore);
    type("k");
    await vi.advanceTimersByTimeAsync(1000);
    expect(status().textContent).toBe(T.typeMore);
    expect(asked).toEqual([]);
  });

  it("typing searches once, 400 ms after the last key; results show city over country; OK picks and closes", async () => {
    await openSheet();
    type("ko");
    expect(status().textContent).toBe(T.searching);
    expect(status().querySelector(".spinner")).not.toBeNull();
    await vi.advanceTimersByTimeAsync(200);
    type("koc");
    await vi.advanceTimersByTimeAsync(399);
    expect(asked).toEqual([]);
    await vi.advanceTimersByTimeAsync(10);
    expect(asked).toEqual(["koc"]);
    expect(status().style.display).toBe("none");
    expect(results().map((r) => r.textContent)).toEqual(["Kochi, KeralaIndia", "KōchiJapan"]);
    app.dispatch("down", false); // field → first result
    expect(focused()).toBe(results()[0]);
    app.dispatch("down", false);
    expect(focused()).toBe(results()[1]);
    app.dispatch("up", false);
    app.dispatch("up", false); // back to the field
    expect(focused()!.getAttribute("data-row")).toBe("q");
    app.dispatch("up", false);
    expect(focused()!.getAttribute("data-row")).toBe("auto");
    app.dispatch("down", false);
    app.dispatch("down", false);
    app.dispatch("ok", false);
    expect(savedPlace()).toEqual({ lat: 9.9312, lon: 76.2673, city: "Kochi, Kerala", country: "India", countryCode: "IN" });
    await vi.advanceTimersByTimeAsync(300);
    expect(sheet()).toBeNull();
    expect(row()!.querySelector(".value-pill")!.textContent).toContain("Kochi, Kerala, India");
    expect(row()!.classList.contains("focused")).toBe(true);
  });

  it("the saved place is marked in the results; Automatic forgets it", async () => {
    setSavedPlace({ lat: 33.5597, lon: 133.5311, city: "Kōchi", country: "Japan", countryCode: "JP" });
    await openSheet();
    expect((sheet()!.querySelector('[data-row="auto"]') as HTMLElement).classList.contains("selected")).toBe(false);
    type("kochi");
    await vi.advanceTimersByTimeAsync(500);
    expect(results().map((r) => r.classList.contains("selected"))).toEqual([false, true]);
    app.dispatch("up", false); // field → Automatic
    app.dispatch("ok", false);
    expect(savedPlace()).toBeNull();
    await vi.advanceTimersByTimeAsync(300);
    expect(sheet()).toBeNull();
    expect(row()!.querySelector(".value-pill")!.textContent).toContain("Automatic");
  });

  it("nothing found, or the search fails: one line says so", async () => {
    await openSheet();
    answer = () => new Response(JSON.stringify({ generationtime_ms: 0.1 }), { status: 200, headers: { "Content-Type": "application/json" } });
    type("xqzx");
    await vi.advanceTimersByTimeAsync(500);
    expect(status().textContent).toBe(T.noResults);
    expect(results()).toEqual([]);
    answer = () => { throw new TypeError("Failed to fetch"); };
    type("kochi");
    await vi.advanceTimersByTimeAsync(500);
    expect(status().textContent).toBe(T.noResults);
  });

  it("an older answer never replaces a newer query's", async () => {
    await openSheet();
    let release: (() => void) | null = null;
    answer = () => new Response(JSON.stringify({ results: [KOCHI] }), { status: 200, headers: { "Content-Type": "application/json" } });
    vi.stubGlobal("fetch", vi.fn(async (url: string) => {
      const name = new URL(url).searchParams.get("name");
      if (name === "kochi") await new Promise<void>((r) => { release = r; });
      return name === "kochi"
        ? new Response(JSON.stringify({ results: [KOCHI] }), { status: 200 })
        : new Response(JSON.stringify({ results: [KOCHI_JP] }), { status: 200 });
    }));
    type("kochi");
    await vi.advanceTimersByTimeAsync(450); // asked, waiting
    type("kōchi");
    await vi.advanceTimersByTimeAsync(450);
    expect(results().map((r) => r.textContent)).toEqual(["KōchiJapan"]);
    (release as unknown as () => void)();
    await vi.advanceTimersByTimeAsync(10);
    expect(results().map((r) => r.textContent)).toEqual(["KōchiJapan"]);
  });

  it("Enter in the field searches at once and moves to the first result; Back closes the sheet", async () => {
    await openSheet();
    app.dispatch("ok", false); // OK on the field: the keyboard (the input takes focus)
    expect(document.activeElement).toBe(input());
    type("kochi");
    input().dispatchEvent(new KeyboardEvent("keydown", { keyCode: 13, bubbles: true }));
    await vi.advanceTimersByTimeAsync(10);
    expect(asked).toEqual(["kochi"]);
    expect(document.activeElement).not.toBe(input());
    expect(focused()).toBe(results()[0]);
    app.dispatch("back", false);
    await vi.advanceTimersByTimeAsync(300);
    expect(sheet()).toBeNull();
    expect(savedPlace()).toBeNull(); // nothing picked
    expect(row()!.classList.contains("focused")).toBe(true);
  });

  it("a click on a result picks it (mouse / Magic Remote)", async () => {
    installPointer(app); // its listeners are on the document: once, in the last test
    await openSheet();
    type("kochi");
    await vi.advanceTimersByTimeAsync(500);
    results()[1].dispatchEvent(new MouseEvent("click", { bubbles: true, button: 0, detail: 1 }));
    await vi.advanceTimersByTimeAsync(300);
    expect(savedPlace()?.city).toBe("Kōchi");
    expect(sheet()).toBeNull();
  });
});
