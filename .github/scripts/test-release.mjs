// What release.yml publishes when something fails, without a tag. Two parts:
//   1. the jobs: every one fails (or is cancelled) in turn, for a tag and for a dry run, by GitHub's rules
//      for `needs` and `if`; checked is which publishing jobs would still run;
//   2. the publishing jobs' own scripts, with files that are not what was built, and with a fake `gh` and
//      `skopeo`.
// It reads the workflow as text: the repo's root has no npm packages. An `if` it doesn't know is an error.
import { spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import { mkdtempSync, mkdirSync, readFileSync, writeFileSync, chmodSync, existsSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

const yml = readFileSync(new URL("../workflows/release.yml", import.meta.url), "utf8");
let bad = 0;
const check = (what, ok, more = "") => { if (!ok) bad++; console.log(`${ok ? "ok   " : "WRONG"} ${what}${ok ? "" : ` ${more}`}`); };

const jobs = {};
for (const m of yml.slice(yml.indexOf("\njobs:\n")).matchAll(/^ {2}([\w-]+):\n((?: {4}.*\n|\n| {2}#.*\n)*)/gm)) {
  const text = m[2].split("\n").filter((l) => !/^\s*#/.test(l)).join("\n");
  const needs = text.match(/^ {4}needs: \[?([^\]\n]*)\]?$/m)?.[1].split(", ") ?? [];
  const perms = text.match(/^ {4}permissions:\n((?: {6}.*\n)+)/m)?.[1] ?? "";
  jobs[m[1]] = { text, needs, cond: text.match(/^ {4}if: (.*)$/m)?.[1] ?? "", writes: /: write/.test(perms) };
}
const publishing = ["publish", "publish-music", "publish-image", "provenance", "site"];
check("the jobs with a write token are the publishing ones", String(Object.keys(jobs).filter((j) => jobs[j].writes)) === String(publishing));

const TAG = "github.event_name == 'push' && startsWith(github.ref, 'refs/tags/v')";
/** The jobs that run and succeed, when `broken` ends as `how`. */
function run(event, broken, how = "failure") {
  const result = {};
  const ancestors = (j) => jobs[j].needs.flatMap((n) => [n, ...ancestors(n)]);
  for (const j of Object.keys(jobs)) { // in the file's order, needs first
    if (jobs[j].needs.some((n) => !(n in result))) throw new Error(`${j} comes before what it needs`);
    const fine = ancestors(j).every((n) => result[n] === "success"); // the implicit success()
    const on = {
      "": fine,
      [TAG]: fine && event === "tag",
      [`\${{ !cancelled() && ${TAG} && needs.publish.result == 'success' }}`]: event === "tag" && result.publish === "success",
      "github.event_name == 'workflow_dispatch'": fine && event === "dry run",
    }[jobs[j].cond];
    if (on === undefined) throw new Error(`${j}: unknown if: ${jobs[j].cond}`);
    result[j] = !on ? "skipped" : j === broken ? how : "success";
  }
  return Object.keys(result).filter((j) => result[j] === "success");
}
const published = (...a) => run(...a).filter((j) => publishing.includes(j)).join(" ");
check("all well: everything is published", published("tag") === publishing.join(" "), published("tag"));
for (const how of ["failure", "cancelled"]) {
  for (const j of ["version", "tests", "lint", "web-tests", "apk", "webos-ipk", "publish"]) check(`${j} ${how}: nothing is published`, published("tag", j, how) === "", published("tag", j, how));
  for (const j of ["music-apk", "publish-music"]) check(`${j} ${how}: all but LumenMusic`, published("tag", j, how) === "publish publish-image provenance site", published("tag", j, how));
  for (const j of ["image", "publish-image"]) check(`${j} ${how}: all but the image`, published("tag", j, how) === "publish publish-music provenance site", published("tag", j, how));
}
check("dry run: nothing is published", published("dry run") === "" && run("dry run").includes("dry-run"));
for (const j of Object.keys(jobs)) check(`dry run, ${j} fails: nothing is published`, published("dry run", j) === "");

// who gets what
for (const [j, { text, needs }] of Object.entries(jobs)) {
  const secrets = /\$\{\{[^}]*secrets\./.test(text);
  check(`${j}: signing secrets only in the two APK jobs`, secrets === ["apk", "music-apk"].includes(j));
  if (secrets) {
    const steps = text.split(/^ {6}- /m).filter((s) => s.includes("secrets."));
    check(`${j}: each step with a secret runs for a push only`, steps.every((s) => /^ {8}if: github\.event_name == 'push'$/m.test(s)));
    check(`${j}: no npm`, !/\bnpm\b|setup-node/.test(text));
  }
  if (publishing.includes(j)) check(`${j}: runs nothing of this repo`, !/checkout@|gradlew|\bnpm\b|node |uses: \.\//.test(text) && needs.length > 0);
}
check("write tokens are given per job, not for all", /^permissions:\n {2}contents: read\n\njobs:/m.test(yml));

// ---- the scripts ----
const script = (job, step) => {
  const s = jobs[job].text.split(/^ {6}- /m).find((x) => x.startsWith(`name: ${step}\n`)) ?? (() => { throw new Error(`no step "${step}" in ${job}`); })();
  return s.match(/^ {8}run: (?!\|)(.*)$/m)?.[1] ?? s.match(/^ {8}run: \|\n((?: {10}.*\n|\n)+)/m)[1].replace(/^ {10}/gm, "");
};
const sha = (t) => createHash("sha256").update(t).digest("hex");
function exec(job, step, files, env, tools = {}) {
  const dir = mkdtempSync(join(tmpdir(), "release-")), bin = join(dir, "bin"), work = join(dir, "work");
  mkdirSync(bin); mkdirSync(work);
  for (const [f, t] of Object.entries(files)) writeFileSync(join(work, f), t);
  for (const [f, t] of Object.entries(tools)) { writeFileSync(join(bin, f), `#!/bin/bash\necho "${f} $*" >> "${dir}/calls"\n${t}\n`); chmodSync(join(bin, f), 0o755); }
  // macOS: its own sha256sum knows no --strict
  if (process.platform === "darwin") { writeFileSync(join(bin, "sha256sum"), '#!/bin/bash\nexec shasum -a 256 "$@"\n'); chmodSync(join(bin, "sha256sum"), 0o755); }
  const r = spawnSync("bash", ["-eo", "pipefail", "-c", script(job, step)], { cwd: work, encoding: "utf8", env: { PATH: `${bin}:${process.env.PATH}`, HOME: dir, ...env } });
  return { ok: r.status === 0, out: r.stdout + r.stderr, has: (f) => existsSync(join(work, f)), calls: existsSync(join(dir, "calls")) ? readFileSync(join(dir, "calls"), "utf8").trim().split("\n") : [] };
}
const V = "0.7.0", names = [`lumenplay-${V}.apk`, `lumenplay-${V}-lg-webos.ipk`];
const same = "They are the files that were built", env = { VERSION_NAME: V, APK_SHA256: sha("a"), IPK_SHA256: sha("i") };
let r = exec("publish", same, { [names[0]]: "a", [names[1]]: "i" }, env);
check("publish: the files that were built go on", r.ok && r.has("lumenplay.apk"), r.out);
check("publish: another APK stops it", !exec("publish", same, { [names[0]]: "x", [names[1]]: "i" }, env).ok);
check("publish: another .ipk stops it", !exec("publish", same, { [names[0]]: "a", [names[1]]: "x" }, env).ok);
check("publish: a missing file stops it", !exec("publish", same, { [names[0]]: "a" }, env).ok);
check("publish: a missing checksum stops it", !exec("publish", same, { [names[0]]: "a", [names[1]]: "i" }, { ...env, APK_SHA256: "" }).ok);

const mEnv = { NAMED: `lumenmusic-${V}.apk`, APK_SHA256: sha("m") };
check("publish-music: the file that was built goes on", exec("publish-music", "It is the file that was built", { [mEnv.NAMED]: "m" }, mEnv).ok);
check("publish-music: another one stops it", !exec("publish-music", "It is the file that was built", { [mEnv.NAMED]: "x" }, mEnv).ok);

const iEnv = { VERSION_NAME: V, IMAGE_SHA256: sha("t"), GH_TOKEN: "t", GITHUB_ACTOR: "a", GITHUB_REPOSITORY_OWNER: "Owner" };
r = exec("publish-image", "Push it", { "image.tar": "t" }, iEnv, { skopeo: "cat > /dev/null" });
const copies = r.calls.filter((c) => c.startsWith("skopeo copy")).map((c) => c.split(" ").pop());
check("publish-image: the version, then latest", r.ok && String(copies) === `docker://ghcr.io/owner/lumenplay-web:${V},docker://ghcr.io/owner/lumenplay-web:latest`, r.out + copies);
r = exec("publish-image", "Push it", { "image.tar": "x" }, iEnv, { skopeo: "exit 0" });
check("publish-image: another image is not pushed", !r.ok && r.calls.length === 0);
r = exec("publish-image", "Push it", { "image.tar": "t" }, iEnv, { skopeo: 'case "$*" in copy*) exit 1 ;; *) cat > /dev/null ;; esac' });
check("publish-image: latest stays when the version's push fails", !r.ok && !r.calls.some((c) => c.endsWith(":latest")));

const gh = (fail) => `case "$*" in *"${fail}"*) exit 1 ;; esac\nwhile [ $# -gt 0 ]; do [ "$1" = --dir ] && { mkdir -p "$2"; echo x > "$2/$(echo "$GITHUB_REF_NAME$RANDOM").apk"; }; shift; done`;
const pEnv = { GITHUB_REF_NAME: `v${V}`, GITHUB_REPOSITORY: "o/r", GH_TOKEN: "t", MUSIC_TAG: `lumenmusic-v${V}`, MUSIC_RESULT: "success" };
const dl = "Download the release's APKs and .ipk";
r = exec("provenance", dl, {}, pEnv, { gh: gh("nothing fails") });
check("provenance: both releases' files", r.ok && r.calls.length === 2, r.out);
r = exec("provenance", dl, {}, { ...pEnv, MUSIC_RESULT: "failure", MUSIC_TAG: "" }, { gh: gh("nothing fails") });
check("provenance: without LumenMusic, LumenPlay's", r.ok && r.calls.length === 1 && r.out.includes("::warning::"), r.out);
r = exec("provenance", dl, {}, pEnv, { gh: gh("lumenmusic-v") });
check("provenance: LumenMusic's can't be had: LumenPlay's", r.ok && r.out.includes("::warning::"), r.out);
check("provenance: LumenPlay's can't be had: fails", !exec("provenance", dl, {}, pEnv, { gh: gh(`download v${V}`) }).ok);

console.log(bad ? `${bad} wrong` : "all as it should be");
process.exit(bad ? 1 : 0);
