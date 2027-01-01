#!/usr/bin/env node
/**
 * Package the built web app (tv/web/dist) for a TV:
 *   node tv/scripts/package.mjs webos   → tv/build/webos/ + tv/build/com.ribin.lumenplay_<version>_all.ipk
 *   node tv/scripts/package.mjs tizen   → tv/build/tizen/ (+ .wgt when the Tizen CLI is installed)
 * The .ipk is built by ipk.mjs (Node's standard library only, no LG CLI); the .wgt by Samsung's
 * CLI, which also signs it.
 */
import { cpSync, existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import { execFileSync } from "node:child_process";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { demoProblems } from "../../scripts/check-demo.mjs";
import { writeIpk } from "./ipk.mjs";

const here = dirname(fileURLToPath(import.meta.url));
const tv = join(here, "..");
const target = process.argv[2];
if (target !== "webos" && target !== "tizen") {
  console.error("usage: package.mjs webos|tizen");
  process.exit(2);
}
const dist = join(tv, "web", "dist");
if (!existsSync(join(dist, "index.html"))) {
  console.error("tv/web/dist is missing — run `npm run build` in tv/web first.");
  process.exit(1);
}
// a package never carries the `?demo` titles and art (a dist built with VITE_DEMO=1 does)
const demo = demoProblems("out", dist);
if (demo.length) {
  console.error(`${demo.join("\n")}\nBuild again without VITE_DEMO.`);
  process.exit(1);
}
const platformDir = join(tv, target === "webos" ? "lg-webos" : "samsung-tizen");
const out = join(tv, "build", target);
rmSync(out, { recursive: true, force: true });
mkdirSync(out, { recursive: true });
cpSync(dist, out, { recursive: true });
for (const f of readdirSync(platformDir)) {
  if (f === "README.md") continue;
  cpSync(join(platformDir, f), join(out, f), { recursive: true });
}
// The manifests' version is the one the built app shows (dist/version.txt, written by vite.config.ts
// from the latest release tag), so a package and its app never disagree.
const version = readFileSync(join(dist, "version.txt"), "utf8").trim();
rmSync(join(out, "version.txt"), { force: true }); // not part of the package
if (!/^\d+\.\d+\.\d+$/.test(version)) {
  console.error(`tv/web/dist/version.txt "${version}" must be MAJOR.MINOR.PATCH`);
  process.exit(1);
}
if (target === "webos") {
  const f = join(out, "appinfo.json");
  const info = JSON.parse(readFileSync(f, "utf8"));
  info.version = version;
  writeFileSync(f, JSON.stringify(info, null, 2) + "\n");
} else {
  const f = join(out, "config.xml");
  const xml = readFileSync(f, "utf8");
  const widgetVersion = /(<widget\b[^>]*?\sversion=")[^"]*"/;
  if (!widgetVersion.test(xml)) {
    console.error("config.xml: no version attribute on <widget>");
    process.exit(1);
  }
  writeFileSync(f, xml.replace(widgetVersion, `$1${version}"`));
}
if (target === "tizen") {
  // Samsung's TV Web API (AVPlay) comes from the TV itself: load it before the app
  const index = join(out, "index.html");
  const html = readFileSync(index, "utf8");
  writeFileSync(index, html.replace('<script defer src="./app.js">', '<script src="$WEBAPIS/webapis/webapis.js"></script>\n  <script defer src="./app.js">'));
}
console.log(`staged ${target} app in ${out}`);

function has(cmd) {
  try { execFileSync(process.platform === "win32" ? "where" : "which", [cmd], { stdio: "ignore" }); return true; } catch { return false; }
}

if (target === "webos") {
  // one timestamp for every entry: SOURCE_DATE_EPOCH, else the commit's time (same tree → same .ipk)
  let mtime;
  if (!/^\d+$/.test(process.env.SOURCE_DATE_EPOCH ?? "")) {
    try {
      mtime = Number(execFileSync("git", ["log", "-1", "--format=%ct"], { cwd: tv, encoding: "utf8", stdio: ["ignore", "pipe", "ignore"] }).trim()) || undefined;
    } catch { /* no git: now */ }
  }
  const ipk = writeIpk({ appDir: out, outDir: join(tv, "build"), mtime });
  console.log(`ipk written: ${ipk} — install: ares-install -d <tv> ${ipk}`);
} else {
  if (has("tizen")) {
    // needs a signing profile made once in Tizen Studio's Certificate Manager (Samsung certificate)
    execFileSync("tizen", ["package", "-t", "wgt", "-s", process.env.TIZEN_PROFILE ?? "LumenPlay", "--", out], { stdio: "inherit" });
    console.log("wgt written into tv/build/tizen — install: tizen install -n LumenPlay.wgt -t <tv>");
  } else {
    console.log("Tizen CLI not found: install Tizen Studio (TV extensions + Samsung certificate), then run this again.");
  }
}
