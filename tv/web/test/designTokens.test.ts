// @vitest-environment node
import { execFileSync } from "node:child_process";
import { existsSync, mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";

// design/tokens.json is the one source of design values; LumenTokens.kt and styles/tokens.css are
// generated from it and committed. This fails when someone edited tokens.json (or a generated
// file) without re-running the generator. Skipped where the repo root isn't there (tv/docker
// copies only tv/web).
const ROOT = fileURLToPath(new URL("../../../", import.meta.url));
const GENERATOR = join(ROOT, "design/generate.mjs");
const OUTPUTS = [
  "app/src/main/java/com/ribin/lumenplay/ui/theme/LumenTokens.kt",
  "tv/web/src/styles/tokens.css",
];

describe.skipIf(!existsSync(GENERATOR))("design tokens", () => {
  it("generated files match design/tokens.json (run `node design/generate.mjs`)", () => {
    const out = mkdtempSync(join(tmpdir(), "lumen-tokens-"));
    try {
      execFileSync(process.execPath, [GENERATOR, "--out", out], { stdio: "pipe" });
      for (const f of OUTPUTS) {
        expect(readFileSync(join(ROOT, f), "utf8"), f).toBe(readFileSync(join(out, f), "utf8"));
      }
    } finally {
      rmSync(out, { recursive: true, force: true });
    }
  });

  it("styles.css pulls the generated tokens in first", () => {
    const css = readFileSync(join(ROOT, "tv/web/src/styles.css"), "utf8");
    expect(css.trimStart().startsWith('@import "./styles/tokens.css";')).toBe(true);
  });
});
