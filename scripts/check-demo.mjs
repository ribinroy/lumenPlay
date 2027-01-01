#!/usr/bin/env node
/**
 * Is the demo data (fictional titles, servers, art) in a finished build?
 *   node scripts/check-demo.mjs out <file or folder>…   fails when any of it is: everything people install
 *   node scripts/check-demo.mjs in  <file or folder>…   fails when any of it is missing: the website, debug APKs
 * Looks inside .apk / .wgt (zip) and .ipk (ar + gzip). Node's standard library only. Runs in ci.yml,
 * release.yml, pages.yml, the Docker build and tv/scripts/package.mjs.
 *
 * MARKERS are words of the demo found in the web's AND Android's (the "in" runs hold them to that,
 * so a renamed title can't quietly blind the "out" runs). New demo data: add one of its words.
 */
import { readdirSync, readFileSync, realpathSync, statSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { gunzipSync, inflateRawSync } from "node:zlib";

export const MARKERS = [
  "The Glass Orchard", "greenhouse her grandmother built", "Paper Lanterns", "Saltwater Hymn", "Starfall Academy", "The Harbor Line", // titles
  "Night Radio TV", // Live TV
  "Building the Greenhouse", // extras
  "Oslo Hours", // music
  "Rainy Kitchen Tapes", // music folders
  "Cloud Library", // the sign-in's recent servers
  "Four shy accountants", // the request server
];
/** In every build, demo or not: proof that the reader really saw its contents. */
const CONTROL = "LumenPlay";

/** Calls [see] with each file inside [data], however it is packed. */
function unpack(name, data, see) {
  if (data.length > 22 && data.readUInt32LE(0) === 0x04034b50) return unzip(name, data, see);
  if (data.subarray(0, 8).toString("latin1") === "!<arch>\n") return unar(name, data, see);
  if (data.length > 18 && data[0] === 0x1f && data[1] === 0x8b) return unpack(name.replace(/\.gz$/, ""), gunzipSync(data), see);
  see(name, data); // (a .tar holds its files as they are)
}

function unzip(name, data, see) {
  const end = data.lastIndexOf(Buffer.from([0x50, 0x4b, 5, 6]));
  if (end < 0) throw new Error(`${name}: a zip without its directory`);
  let p = data.readUInt32LE(end + 16);
  for (let n = data.readUInt16LE(end + 10); n > 0; n--) {
    if (data.readUInt32LE(p) !== 0x02014b50) throw new Error(`${name}: damaged zip directory`);
    const method = data.readUInt16LE(p + 10), size = data.readUInt32LE(p + 20), nameLen = data.readUInt16LE(p + 28);
    const at = data.readUInt32LE(p + 42);
    const entry = data.subarray(p + 46, p + 46 + nameLen).toString("utf8");
    p += 46 + nameLen + data.readUInt16LE(p + 30) + data.readUInt16LE(p + 32);
    const from = at + 30 + data.readUInt16LE(at + 26) + data.readUInt16LE(at + 28);
    const raw = data.subarray(from, from + size);
    if (method !== 0 && method !== 8) throw new Error(`${name}!${entry}: compression ${method} is not supported`);
    unpack(`${name}!${entry}`, method === 8 ? inflateRawSync(raw) : raw, see);
  }
}

function unar(name, data, see) {
  for (let p = 8; p + 60 <= data.length;) {
    const head = data.subarray(p, p + 60).toString("latin1"), size = Number(head.slice(48, 58));
    unpack(`${name}!${head.slice(0, 16).trim()}`, data.subarray(p + 60, p + 60 + size), see);
    p += 60 + size + (size % 2);
  }
}

function walk(path, see) {
  if (statSync(path).isDirectory()) for (const f of readdirSync(path).sort()) walk(join(path, f), see);
  else unpack(path, readFileSync(path), see);
}

/** What is wrong with the build at [path] (empty: nothing); [mode] "out" = without the demo, "in" = with it. */
export function demoProblems(mode, path) {
  const found = new Map();
  let control = false;
  walk(path, (name, data) => {
    if (data.includes(CONTROL)) control = true;
    for (const m of MARKERS) if (data.includes(m) && !found.has(m)) found.set(m, name);
  });
  if (!control) return [`${path}: "${CONTROL}" is nowhere in it — not a LumenPlay build, or it can't be read`];
  return mode === "out"
    ? [...found].map(([m, name]) => `demo data in a build that must not have it: "${m}" in ${name}`)
    : MARKERS.filter((m) => !found.has(m)).map((m) => `the demo is missing from ${path}: "${m}"`);
}

if (process.argv[1] && realpathSync(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const [mode, ...paths] = process.argv.slice(2);
  if ((mode !== "out" && mode !== "in") || !paths.length) {
    console.error("usage: check-demo.mjs out|in <file or folder>…");
    process.exit(2);
  }
  const problems = paths.flatMap((p) => demoProblems(mode, p));
  for (const p of problems) console.error(`${process.env.GITHUB_ACTIONS ? "::error::" : ""}${p}`);
  if (problems.length) process.exit(1);
  console.log(`${paths.join(", ")}: ${mode === "out" ? "no demo data" : "the demo is in"}`);
}
