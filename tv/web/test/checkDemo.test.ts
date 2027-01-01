// @vitest-environment node
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { crc32, deflateRawSync } from "node:zlib";
import { afterAll, describe, expect, it } from "vitest";
import { demoProblems, MARKERS } from "../../../scripts/check-demo.mjs";
import { buildIpk } from "../../scripts/ipk.mjs";

// scripts/check-demo.mjs: is the demo data in a finished build? (folder, .ipk, .apk / .wgt)

const dir = mkdtempSync(join(tmpdir(), "lp-check-demo-"));
afterAll(() => rmSync(dir, { recursive: true, force: true }));
const file = (name: string, data: Buffer | string) => { const f = join(dir, name); writeFileSync(f, data); return f; };

function zip(entries: Array<[string, string, boolean]>): Buffer {
  const parts: Buffer[] = [], central: Buffer[] = [];
  let at = 0;
  for (const [name, text, deflate] of entries) {
    const raw = Buffer.from(text), data = deflate ? deflateRawSync(raw) : raw, n = Buffer.from(name);
    const common = Buffer.alloc(26);
    common.writeUInt16LE(20, 0); common.writeUInt16LE(deflate ? 8 : 0, 4); common.writeUInt32LE(crc32(raw), 10);
    common.writeUInt32LE(data.length, 14); common.writeUInt32LE(raw.length, 18); common.writeUInt16LE(n.length, 22);
    const offset = Buffer.alloc(14); offset.writeUInt32LE(at, 10);
    central.push(Buffer.from([0x50, 0x4b, 1, 2, 20, 0]), common, offset, n);
    const local = Buffer.concat([Buffer.from([0x50, 0x4b, 3, 4]), common, n, data]);
    parts.push(local); at += local.length;
  }
  const dirBytes = Buffer.concat(central), end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0); end.writeUInt16LE(entries.length, 8); end.writeUInt16LE(entries.length, 10);
  end.writeUInt32LE(dirBytes.length, 12); end.writeUInt32LE(at, 16);
  return Buffer.concat([...parts, dirBytes, end]);
}

const CLEAN = "var name = 'LumenPlay';", DEMO = `${CLEAN} var titles = ${JSON.stringify(MARKERS)};`;

function ipk(js: string): string {
  const app = mkdtempSync(join(dir, "app-"));
  writeFileSync(join(app, "appinfo.json"), JSON.stringify({ id: "com.example.app", version: "1.0.0", type: "web", main: "index.html", title: "App", icon: "icon.png" }));
  for (const f of ["index.html", "icon.png"]) writeFileSync(join(app, f), "x");
  writeFileSync(join(app, "app.js"), js);
  return file(`${app.slice(-6)}.ipk`, buildIpk({ appDir: app, mtime: 1 }).data);
}

describe("check-demo", () => {
  const folder = (name: string, js: string) => { mkdirSync(join(dir, name, "js"), { recursive: true }); writeFileSync(join(dir, name, "js", "app.js"), js); return join(dir, name); };
  const kinds: Array<[string, (js: string) => string]> = [
    ["folder", (js) => folder(js === CLEAN ? "clean" : "demo", js)],
    [".ipk", ipk],
    [".apk", (js) => file(js === CLEAN ? "clean.apk" : "demo.apk", zip([["res/a.png", "x", false], ["classes.dex", js, true]]))],
  ];
  for (const [kind, make] of kinds) it(`${kind}: with and without the demo`, () => {
    expect(demoProblems("out", make(CLEAN))).toEqual([]);
    expect(demoProblems("in", make(CLEAN))).toHaveLength(MARKERS.length);
    expect(demoProblems("out", make(DEMO))).toHaveLength(MARKERS.length);
    expect(demoProblems("in", make(DEMO))).toEqual([]);
  });

  it("one leaked word fails a build, and names the file inside the package", () => {
    const p = demoProblems("out", file("one.apk", zip([["classes.dex", CLEAN, true], ["assets/x.json", MARKERS[2], true]])));
    expect(p).toHaveLength(1);
    expect(p[0]).toContain("one.apk!assets/x.json");
  });

  it("something it can't read never passes as clean", () => {
    expect(demoProblems("out", file("empty.apk", ""))[0]).toContain("can't be read");
    expect(() => demoProblems("out", join(dir, "missing.apk"))).toThrow();
  });
});
