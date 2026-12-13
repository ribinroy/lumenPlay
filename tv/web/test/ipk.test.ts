// @vitest-environment node
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { gunzipSync } from "node:zlib";
import { afterAll, describe, expect, it } from "vitest";
import { buildIpk, writeIpk } from "../../scripts/ipk.mjs";

// tv/scripts/ipk.mjs builds the LG webOS .ipk (in place of LG's ares-package). These tests build a
// tiny app and read the package back with their own ar / gzip / tar parsers, then (where the
// system has them) with `ar` and `tar`.

interface ArMember { name: string; mtime: number; uid: number; gid: number; mode: string; data: Buffer }
function parseAr(buf: Buffer): ArMember[] {
  expect(buf.subarray(0, 8).toString("latin1")).toBe("!<arch>\n");
  const out: ArMember[] = [];
  let p = 8;
  while (p < buf.length) {
    const h = buf.subarray(p, p + 60).toString("latin1");
    expect(h.slice(58, 60)).toBe("`\n");
    const size = Number(h.slice(48, 58).trim());
    out.push({
      name: h.slice(0, 16).trimEnd(),
      mtime: Number(h.slice(16, 28).trim()),
      uid: Number(h.slice(28, 34).trim()),
      gid: Number(h.slice(34, 40).trim()),
      mode: h.slice(40, 48).trim(),
      data: buf.subarray(p + 60, p + 60 + size),
    });
    p += 60 + size + (size % 2);
  }
  expect(p).toBe(buf.length);
  return out;
}

interface TarEntry { path: string; type: string; mode: number; uid: number; gid: number; uname: string; gname: string; mtime: number; data: Buffer }
function parseTar(buf: Buffer): TarEntry[] {
  const str = (o: number, n: number) => buf.subarray(o, o + n).toString("latin1").split("\0")[0];
  const num = (o: number, n: number) => parseInt(str(o, n).trim() || "0", 8);
  const out: TarEntry[] = [];
  let p = 0;
  while (p + 512 <= buf.length) {
    if (buf.subarray(p, p + 512).every((b) => b === 0)) break;
    // checksum: sum of the header with the checksum field as spaces
    let sum = 0;
    for (let i = 0; i < 512; i++) sum += i >= 148 && i < 156 ? 0x20 : buf[p + i];
    expect(num(p + 148, 8)).toBe(sum);
    expect(str(p + 257, 6)).toBe("ustar");
    const prefix = str(p + 345, 155), name = str(p + 0, 100);
    const size = num(p + 124, 12);
    out.push({
      path: prefix ? `${prefix}/${name}` : name,
      type: str(p + 156, 1),
      mode: num(p + 100, 8),
      uid: num(p + 108, 8),
      gid: num(p + 116, 8),
      mtime: num(p + 136, 12),
      uname: str(p + 265, 32),
      gname: str(p + 297, 32),
      data: buf.subarray(p + 512, p + 512 + size),
    });
    p += 512 + Math.ceil(size / 512) * 512;
  }
  // the end-of-archive marker: two zero blocks
  expect(buf.length - p).toBeGreaterThanOrEqual(1024);
  return out;
}

const tmp = mkdtempSync(join(tmpdir(), "lumenplay-ipk-"));
afterAll(() => rmSync(tmp, { recursive: true, force: true }));

const LONG_DIR = "assets/" + "a-rather-long-folder-name/".repeat(3);
function fakeApp(appinfo: Record<string, unknown> = {}): string {
  const dir = mkdtempSync(join(tmp, "app-"));
  mkdirSync(join(dir, "fonts"));
  mkdirSync(join(dir, LONG_DIR), { recursive: true });
  writeFileSync(join(dir, "appinfo.json"), JSON.stringify({
    id: "com.example.app", version: "1.2.3", vendor: "Me", type: "web", main: "index.html", title: "App", icon: "icon.png", ...appinfo,
  }));
  writeFileSync(join(dir, "index.html"), "<!doctype html><title>App</title>\n");
  writeFileSync(join(dir, "icon.png"), Buffer.from([0x89, 0x50, 0x4e, 0x47, 1, 2, 3]));
  writeFileSync(join(dir, "fonts", "f.ttf"), Buffer.alloc(1500, 7));
  writeFileSync(join(dir, LONG_DIR, "deep-file-name.txt"), "deep\n");
  writeFileSync(join(dir, ".DS_Store"), "junk");
  writeFileSync(join(dir, "old_1.0.0_all.ipk"), "junk");
  return dir;
}

const MTIME = 1_765_000_000;

describe("webOS .ipk packager", () => {
  const appDir = fakeApp();
  const { fileName, data, installedSize } = buildIpk({ appDir, mtime: MTIME });
  const members = parseAr(data);
  const member = (name: string) => members.find((m) => m.name === name)!.data;

  it("is an ar archive of debian-binary, control.tar.gz, data.tar.gz (ares-package's order and headers)", () => {
    expect(fileName).toBe("com.example.app_1.2.3_all.ipk");
    expect(members.map((m) => m.name)).toEqual(["debian-binary", "control.tar.gz", "data.tar.gz"]);
    for (const m of members) expect(m).toMatchObject({ mtime: MTIME, uid: 0, gid: 0, mode: "100644" });
    expect(member("debian-binary").toString()).toBe("2.0\n");
  });

  it("writes ares-package's control fields", () => {
    const control = parseTar(gunzipSync(member("control.tar.gz")));
    expect(control.map((e) => e.path)).toEqual(["control"]);
    expect(control[0].data.toString()).toBe([
      "Package: com.example.app",
      "Version: 1.2.3",
      "Section: misc",
      "Priority: optional",
      "Architecture: all",
      `Installed-Size: ${installedSize}`,
      "Maintainer: N/A <nobody@example.com>",
      "Description: This is a webOS application.",
      "webOS-Package-Format-Version: 2",
      "webOS-Packager-Version: x.y.x",
      "",
    ].join("\n"));
  });

  it("puts the app under usr/palm/applications/<id> and a packageinfo.json under usr/palm/packages/<id>", () => {
    const entries = parseTar(gunzipSync(member("data.tar.gz")));
    const app = "usr/palm/applications/com.example.app";
    const deep = `${app}/${LONG_DIR}deep-file-name.txt`;
    expect(deep.length).toBeGreaterThan(100); // goes through the ustar prefix field
    expect(entries.map((e) => e.path)).toEqual([
      "usr/", "usr/palm/", "usr/palm/applications/", `${app}/`,
      `${app}/appinfo.json`,
      `${app}/assets/`,
      `${app}/assets/a-rather-long-folder-name/`,
      `${app}/assets/a-rather-long-folder-name/a-rather-long-folder-name/`,
      `${app}/assets/a-rather-long-folder-name/a-rather-long-folder-name/a-rather-long-folder-name/`,
      deep,
      `${app}/fonts/`, `${app}/fonts/f.ttf`,
      `${app}/icon.png`, `${app}/index.html`,
      "usr/palm/packages/", "usr/palm/packages/com.example.app/",
      "usr/palm/packages/com.example.app/packageinfo.json",
    ]); // .DS_Store and old .ipk files are left out, as ares-package does
    for (const e of entries) {
      expect(e).toMatchObject({ uid: 0, gid: 0, uname: "root", gname: "root", mtime: MTIME });
      expect(e.type).toBe(e.path.endsWith("/") ? "5" : "0");
      expect(e.mode).toBe(e.path.endsWith("/") ? 0o755 : 0o644);
    }
    const file = (p: string) => entries.find((e) => e.path === p)!.data;
    expect(file(`${app}/fonts/f.ttf`)).toEqual(Buffer.alloc(1500, 7));
    expect(file(deep).toString()).toBe("deep\n");
    expect(JSON.parse(file("usr/palm/packages/com.example.app/packageinfo.json").toString()))
      .toEqual({ id: "com.example.app", version: "1.2.3", app: "com.example.app" });
    const bytes = entries.reduce((n, e) => n + e.data.length, 0);
    expect(installedSize).toBe(bytes + 4096 * (entries.filter((e) => e.type === "5").length + 1));
  });

  it("is reproducible: same input and mtime, same bytes", () => {
    expect(buildIpk({ appDir, mtime: MTIME }).data.equals(data)).toBe(true);
  });

  it("refuses an appinfo.json ares-package would refuse (or that it doesn't support)", () => {
    expect(() => buildIpk({ appDir: fakeApp({ id: "Com.Example" }) })).toThrow(/id/);
    expect(() => buildIpk({ appDir: fakeApp({ version: "1.2" }) })).toThrow(/version/);
    expect(() => buildIpk({ appDir: fakeApp({ title: undefined }) })).toThrow(/title/);
    expect(() => buildIpk({ appDir: fakeApp({ main: "missing.html" }) })).toThrow(/main/);
    expect(() => buildIpk({ appDir: fakeApp({ exclude: ["x"] }) })).toThrow(/exclude/);
  });

  const has = (cmd: string) => { try { execFileSync("which", [cmd], { stdio: "ignore" }); return true; } catch { return false; } };
  it.skipIf(!has("ar") || !has("tar"))("can be read by the system's ar and tar", () => {
    const out = join(tmp, "out");
    const ipk = writeIpk({ appDir, outDir: out, mtime: MTIME });
    expect(ipk).toBe(join(out, "com.example.app_1.2.3_all.ipk"));
    expect(execFileSync("ar", ["t", ipk], { encoding: "utf8" }).trim().split("\n")).toEqual(["debian-binary", "control.tar.gz", "data.tar.gz"]);
    const x = join(tmp, "x");
    mkdirSync(x);
    execFileSync("ar", ["x", ipk], { cwd: x });
    expect(execFileSync("tar", ["tzf", "control.tar.gz"], { cwd: x, encoding: "utf8" }).trim()).toBe("control");
    const list = execFileSync("tar", ["tzf", "data.tar.gz"], { cwd: x, encoding: "utf8" }).trim().split("\n");
    expect(list).toContain(`usr/palm/applications/com.example.app/${LONG_DIR}deep-file-name.txt`);
    expect(list).toContain("usr/palm/packages/com.example.app/packageinfo.json");
    expect(execFileSync("tar", ["xzOf", "data.tar.gz", "usr/palm/applications/com.example.app/index.html"], { cwd: x, encoding: "utf8" }))
      .toBe("<!doctype html><title>App</title>\n");
  });
});
