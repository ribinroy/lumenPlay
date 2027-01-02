// Runs the script of ci.yml's `android` job (the required check "Android tests") with every combination of
// results its `needs` can have, and checks the one rule: green only when every part passed, or when
// `changes` succeeded, said "not needed" and every part was skipped.
import { spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";

const yml = readFileSync(new URL("../workflows/ci.yml", import.meta.url), "utf8");
const fail = (why) => { console.error(why); process.exit(1); };

const job = yml.match(/^ {2}android:\n((?: {4}.*\n|\n)+)/m)?.[1] ?? fail("no job `android` in ci.yml");
if (!/^ {4}name: Android tests$/m.test(job)) fail("the required check is called `Android tests`");
if (!/^ {4}if: always\(\)$/m.test(job)) fail("the job must always run: skipped counts as passed");

// every android-* job is one of its parts, in needs and in PARTS
const parts = [...yml.matchAll(/^ {2}(android-[\w-]+):$/gm)].map((m) => m[1]);
const needs = job.match(/^ {4}needs: \[(.*)\]$/m)?.[1].split(", ");
if (String(needs) !== String(["changes", ...parts])) fail(`needs: ${needs}, but the parts are ${parts}`);
const given = [...job.match(/^ +PARTS: (.*)$/m)[1].matchAll(/needs\.([\w-]+)\.result/g)].map((m) => m[1]);
if (String(given) !== String(parts)) fail(`PARTS: ${given}, but the parts are ${parts}`);

const script = job.match(/^ {8}run: \|\n((?: {10}.*\n|\n)+)/m)[1].replace(/^ {10}/gm, "");
const RESULTS = ["success", "failure", "cancelled", "skipped"];
const product = (n) => (n ? product(n - 1).flatMap((c) => RESULTS.map((r) => [...c, r])) : [[]]);

let green = 0, all = 0, wrong = 0;
for (const changes of RESULTS) for (const needed of ["true", "false", ""]) for (const combo of product(parts.length)) {
  const want = (combo.every((r) => r === "success") && !(changes === "success" && needed === "false"))
    || (changes === "success" && needed === "false" && combo.every((r) => r === "skipped"));
  // as GitHub runs it: bash -e
  const env = { PATH: process.env.PATH, CHANGES: changes, NEEDED: needed, PARTS: combo.join(" ") };
  const got = spawnSync("bash", ["-e", "-c", script], { env }).status === 0;
  all++;
  if (got) { green++; console.log(`green: changes=${changes} needed=${needed || "unknown"} parts=${combo.join(",")}`); }
  if (got !== want) { wrong++; console.error(`WRONG (${got ? "green" : "red"}): changes=${changes} needed=${needed} parts=${combo}`); }
}
console.log(`${all} combinations, ${green} green, ${wrong} wrong`);
process.exit(wrong ? 1 : 0);
