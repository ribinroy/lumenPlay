import { existsSync, readFileSync } from "fs";
import { join } from "path";
import { describe, expect, it } from "vitest";

// The Docker image's help text (tv/docker/help.txt, printed by `docker run --rm <image> help`)
// is quoted verbatim in the main README's "Docker" section: the two must not drift apart.
// (Skipped inside the Docker build, whose context has only tv/web: no README there.)
const root = join(__dirname, "..", "..", "..");
const present = existsSync(join(root, "README.md")) && existsSync(join(root, "tv", "docker", "help.txt"));

describe.skipIf(!present)("Docker help text", () => {
  const read = (...p: string[]) => readFileSync(join(root, ...p), "utf8");
  const help = present ? read("tv", "docker", "help.txt").replace(/\n+$/, "") : "";
  const readme = present ? read("README.md") : "";

  it("README → Docker quotes tv/docker/help.txt as it is", () => {
    expect(readme).toContain("## Docker");
    expect(readme).toContain("```text\n" + help + "\n```");
  });

  it("names the settings the start-up script reads", () => {
    const script = read("tv", "docker", "40-lumenplay-config.sh");
    for (const v of ["LUMENPLAY_SERVERS", "JELLYFIN_URL", "SEERR_URL"]) {
      expect(script).toContain(v);
      expect(help).toContain(v);
    }
  });
});

describe.skipIf(!present)("the Docker image's web server", () => {
  const conf = present ? readFileSync(join(root, "tv", "docker", "nginx.conf"), "utf8") : "";
  it("lets no other site show the app in a frame, and says so on every answer", () => {
    expect(conf).toContain(`add_header Content-Security-Policy "frame-ancestors 'self'" always;`);
    expect(conf).toContain('add_header X-Frame-Options "SAMEORIGIN" always;');
    expect(conf).toContain('add_header X-Content-Type-Options "nosniff" always;');
    // without this, a location with an add_header of its own (Cache-Control) would drop them
    expect(conf).toMatch(/^ {2}add_header_inherit merge;/m);
  });
  it("YouTube's trailers are still told the address (they refuse to play without)", () => {
    expect(conf).toContain('add_header Referrer-Policy "strict-origin-when-cross-origin" always;');
  });
});
