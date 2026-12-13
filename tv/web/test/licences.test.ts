/**
 * Settings → About → Open-source licences (src/licences.ts): every runtime dependency is listed,
 * the texts are the same files Android ships (app/src/main/assets/licenses), and Manrope's
 * OFL.txt ships next to the fonts.
 */
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { App } from "../src/app";
import { settingsScreen } from "../src/screens/settings";
import { COMPONENTS, paragraphs, shippedComponents, summary, textsFor } from "../src/licences";
import { LICENCE_TEXTS } from "../src/licenceTexts";

const read = (...p: string[]) => readFileSync(join(process.cwd(), ...p), "utf8");
const pkg = JSON.parse(read("package.json")) as { license?: string; dependencies: Record<string, string> };

describe("open-source licences", () => {
  it("every runtime dependency (package.json dependencies) is listed", () => {
    for (const dep of Object.keys(pkg.dependencies)) {
      expect(COMPONENTS.some((c) => c.pkg === dep), `${dep} is shipped but not in licences.ts COMPONENTS`).toBe(true);
    }
  });

  it("package.json points at the repo licence", () => {
    expect(pkg.license).toBe("SEE LICENSE IN ../../LICENSE");
  });

  it("hls.js is listed only for the browser build (the TV build has no hls.js)", () => {
    expect(shippedComponents(true).map((c) => c.name)).toContain("hls.js");
    expect(shippedComponents(false).map((c) => c.name)).not.toContain("hls.js");
    expect(textsFor(shippedComponents(false))).toEqual(["apache-2.0", "ofl-1.1", "mit"]);
    expect(summary(COMPONENTS[0])).toBe("SIL Open Font License 1.1 · The Manrope Project Authors — The typeface");
  });

  // the Docker image builds tv/web alone (no app/): this parity check runs in CI's web job
  it.skipIf(!existsSync(join(process.cwd(), "..", "..", "app", "src", "main", "assets", "licenses")))("Apache 2.0 and Manrope's OFL are the same files Android ships", () => {
    expect(LICENCE_TEXTS["apache-2.0"]).toBe(read("..", "..", "app", "src", "main", "assets", "licenses", "Apache-2.0.txt"));
    expect(LICENCE_TEXTS["ofl-1.1"]).toBe(read("..", "..", "app", "src", "main", "assets", "licenses", "OFL-Manrope.txt"));
    expect(LICENCE_TEXTS.mit).toContain("Permission is hereby granted, free of charge");
  });

  it("Manrope's OFL.txt ships next to the fonts", () => {
    const ofl = read("public", "fonts", "OFL.txt");
    expect(ofl).toBe(LICENCE_TEXTS["ofl-1.1"]);
    expect(ofl.startsWith("Copyright 2018 The Manrope Project Authors")).toBe(true);
  });

  it("paragraphs fold hard line wraps, as on Android", () => {
    expect(paragraphs("a\n  b\n\n\nc\n")).toEqual(["a b", "c"]);
    expect(paragraphs(LICENCE_TEXTS["apache-2.0"]).length).toBeGreaterThan(20);
  });

  it("Settings → About → Open-source licences opens the list, then the texts (Down reads on)", async () => {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset(settingsScreen(app, "about"));
    await new Promise((r) => setTimeout(r, 50));
    app.dispatch("right", false); // into the pane: About focuses the version row
    for (let i = 0; i < 5 && root.querySelector(".focused")?.getAttribute("data-row") !== "about:licences"; i++) app.dispatch("down", false);
    expect(root.querySelector(".focused")?.getAttribute("data-row")).toBe("about:licences");
    app.dispatch("ok", false);
    await new Promise((r) => setTimeout(r, 50)); // the texts load on demand
    const rows = Array.from(root.querySelectorAll(".licence-row")).map((r) => r.querySelector("b")?.textContent);
    expect(rows).toEqual(shippedComponents(false).map((c) => c.name)); // vitest runs the TV build's list
    expect(root.querySelectorAll(".licence-para").length).toBeGreaterThan(40);
    expect(root.textContent).toContain("APACHE LICENSE 2.0");
    const inSheet = () => root.querySelector(".sheet-layer .focused");
    expect(inSheet()?.getAttribute("data-row")).toBe("lic0");
    for (let i = 0; i < rows.length; i++) app.dispatch("down", false);
    expect(inSheet()?.classList.contains("licence-para")).toBe(true);
    root.remove();
  });
});
