/**
 * Builds an LG webOS .ipk for a web app ("type": "web" in appinfo.json) with Node's standard
 * library only, in place of LG's `ares-package` (@webos-tools/cli), whose dependency tree we no
 * longer want in CI / the release.
 *
 * An .ipk is a Debian-style `ar` archive, exactly as ares-package writes it:
 *   debian-binary   "2.0\n"
 *   control.tar.gz  ./control — Package / Version / … (ares-package's fields and values)
 *   data.tar.gz     usr/palm/applications/<id>/…   the app folder
 *                   usr/palm/packages/<id>/packageinfo.json   {"id","version","app"}
 * Differences from ares-package, on purpose:
 *   - no JS minification (ares-package runs terser over every .js by default; our bundle is
 *     already minified by vite, and a second minifier is one more thing that can break it);
 *   - deterministic: entries sorted, owner 0:0 (root), modes 0755 / 0644, and one timestamp
 *     (`mtime`, default SOURCE_DATE_EPOCH, else now) for every tar entry and ar member;
 *   - Installed-Size counts file bytes + 4096 per directory (what ares-package's recursive lstat
 *     sum gives on a Linux runner; it is informational, opkg does not enforce it).
 * Not supported (LumenPlay uses none; the packager fails loudly rather than build something
 * different): appinfo.json "exclude", package.properties file modes, symlinks, services,
 * resource packs, signing.
 */
import { existsSync, lstatSync, mkdirSync, readdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { gzipSync } from "node:zlib";

// The control file, field for field as ares-package 3.2.6 writes it (lib/package.js createControlFile)
function controlFile({ id, version, installedSize }) {
  return [
    `Package: ${id}`,
    `Version: ${version}`,
    "Section: misc",
    "Priority: optional",
    "Architecture: all",
    `Installed-Size: ${installedSize}`,
    "Maintainer: N/A <nobody@example.com>",
    "Description: This is a webOS application.",
    "webOS-Package-Format-Version: 2",
    "webOS-Packager-Version: x.y.x",
    "",
  ].join("\n");
}

// ares-package's own rules (checkAppInfo + ApplicationDescription.schema's required fields)
const ID_RULE = /^[a-z0-9.+-]+$/;
const VERSION_RULE = /^([1-9]\d{0,8}|\d)\.([1-9]\d{0,8}|\d)\.([1-9]\d{0,8}|\d)$/;
const REQUIRED = ["id", "version", "type", "main", "title", "icon"];
// ares-package always leaves these out of the app folder
const EXCLUDED = (name) => name === ".DS_Store" || /\.ipk$/i.test(name) || name === "package.properties";

/** Reads and checks <appDir>/appinfo.json; returns it. */
export function readAppInfo(appDir) {
  const file = join(appDir, "appinfo.json");
  if (!existsSync(file)) throw new Error(`${file} is missing`);
  const info = JSON.parse(readFileSync(file, "utf8").replace(/^﻿/, ""));
  for (const key of REQUIRED) {
    if (typeof info[key] !== "string" || info[key] === "") throw new Error(`appinfo.json: "${key}" is required`);
  }
  if (!ID_RULE.test(info.id)) throw new Error(`appinfo.json: id "${info.id}" may only use a-z 0-9 . + -`);
  if (!VERSION_RULE.test(info.version)) throw new Error(`appinfo.json: version "${info.version}" must be MAJOR.MINOR.PATCH`);
  if (info.type !== "web") throw new Error(`appinfo.json: type "${info.type}" — only "web" apps are packaged here`);
  if (info.exclude !== undefined) throw new Error('appinfo.json: "exclude" is not supported by this packager');
  for (const key of ["main", "icon", "largeIcon"]) {
    if (info[key] !== undefined && !existsSync(join(appDir, info[key]))) throw new Error(`appinfo.json: ${key} "${info[key]}" does not exist`);
  }
  return info;
}

/** The app folder's files and directories, relative, sorted, directories before their contents. */
function walk(appDir, rel = "") {
  const out = [];
  const names = readdirSync(join(appDir, rel)).sort();
  for (const name of names) {
    if (EXCLUDED(name)) continue;
    // opkg does not handle non-ASCII names (ares-package refuses them too)
    if (!/^[\x20-\x7e]+$/.test(name)) throw new Error(`non-ASCII file name: ${join(rel, name)}`);
    const path = rel ? `${rel}/${name}` : name;
    const st = lstatSync(join(appDir, path));
    if (st.isSymbolicLink()) throw new Error(`symlinks are not supported: ${path}`);
    if (st.isDirectory()) {
      out.push({ path, dir: true });
      out.push(...walk(appDir, path));
    } else if (st.isFile()) {
      out.push({ path, dir: false, exec: (st.mode & 0o111) !== 0 });
    }
  }
  return out;
}

// ---------------------------------------------------------------------------------------------
// ustar
// ---------------------------------------------------------------------------------------------
function octal(n, width) {
  // width includes the terminating NUL
  const s = n.toString(8);
  if (s.length > width - 1) throw new Error(`tar: ${n} does not fit in ${width - 1} octal digits`);
  return s.padStart(width - 1, "0") + "\0";
}

function put(buf, offset, width, str) {
  const bytes = Buffer.from(str, "ascii");
  if (bytes.length > width) throw new Error(`tar: "${str}" is longer than ${width} bytes`);
  bytes.copy(buf, offset);
}

// a path over 100 bytes goes into ustar's 155-byte prefix (split at a "/"), as node-tar does
function splitPath(path) {
  if (Buffer.byteLength(path) <= 100) return ["", path];
  for (let i = path.length - 1; i > 0; i--) {
    if (path[i] !== "/") continue;
    const prefix = path.slice(0, i), name = path.slice(i + 1);
    if (prefix.length <= 155 && name.length <= 100 && name.length > 0) return [prefix, name];
  }
  throw new Error(`tar: path too long for ustar: ${path}`);
}

function tarHeader({ path, dir, mode, size, mtime }) {
  const h = Buffer.alloc(512);
  const [prefix, name] = splitPath(dir ? `${path}/` : path);
  put(h, 0, 100, name);
  put(h, 100, 8, octal(mode, 8));
  put(h, 108, 8, octal(0, 8)); // uid
  put(h, 116, 8, octal(0, 8)); // gid
  put(h, 124, 12, octal(size, 12));
  put(h, 136, 12, octal(mtime, 12));
  h.fill(0x20, 148, 156); // checksum is computed with its own field as spaces
  put(h, 156, 1, dir ? "5" : "0");
  put(h, 257, 6, "ustar\0");
  put(h, 263, 2, "00");
  put(h, 265, 32, "root");
  put(h, 297, 32, "root");
  put(h, 329, 8, octal(0, 8)); // devmajor
  put(h, 337, 8, octal(0, 8)); // devminor
  put(h, 345, 155, prefix);
  let sum = 0;
  for (const b of h) sum += b;
  put(h, 148, 8, octal(sum, 7) + " ");
  return h;
}

/** entries: [{ path, dir, mode, data? }] → a ustar archive (two zero blocks at the end). */
export function tar(entries, mtime) {
  const parts = [];
  for (const e of entries) {
    const data = e.dir ? Buffer.alloc(0) : e.data;
    parts.push(tarHeader({ path: e.path, dir: e.dir, mode: e.mode, size: data.length, mtime }));
    if (data.length) {
      parts.push(data);
      const pad = (512 - (data.length % 512)) % 512;
      if (pad) parts.push(Buffer.alloc(pad));
    }
  }
  parts.push(Buffer.alloc(1024));
  return Buffer.concat(parts);
}

// ---------------------------------------------------------------------------------------------
// ar (common format, as ares-package / dpkg-deb write it: no "/" after member names)
// ---------------------------------------------------------------------------------------------
function field(value, width) {
  const s = String(value);
  if (s.length > width) throw new Error(`ar: "${s}" is longer than ${width}`);
  return s.padEnd(width, " ");
}

export function ar(members, mtime) {
  const parts = [Buffer.from("!<arch>\n", "ascii")];
  for (const { name, data } of members) {
    const header = field(name, 16) + field(mtime, 12) + field(0, 6) + field(0, 6) + field("100644", 8) + field(data.length, 10) + "`\n";
    parts.push(Buffer.from(header, "ascii"), data);
    if (data.length % 2) parts.push(Buffer.from("\n", "ascii"));
  }
  return Buffer.concat(parts);
}

// ---------------------------------------------------------------------------------------------

function defaultMtime() {
  const env = process.env.SOURCE_DATE_EPOCH;
  if (env && /^\d+$/.test(env)) return Number(env);
  return Math.floor(Date.now() / 1000);
}

/** Builds the .ipk in memory: { fileName, data, appInfo, installedSize }. */
export function buildIpk({ appDir, mtime = defaultMtime() }) {
  const info = readAppInfo(appDir);
  const { id, version } = info;
  const appRoot = `usr/palm/applications/${id}`;
  const pkgRoot = `usr/palm/packages/${id}`;
  const packageInfo = Buffer.from(JSON.stringify({ id, version, app: id }, null, 2) + "\n");

  const entries = [
    { path: "usr", dir: true },
    { path: "usr/palm", dir: true },
    { path: "usr/palm/applications", dir: true },
    { path: appRoot, dir: true },
  ];
  for (const f of walk(appDir)) {
    entries.push(f.dir
      ? { path: `${appRoot}/${f.path}`, dir: true }
      : { path: `${appRoot}/${f.path}`, dir: false, exec: f.exec, data: readFileSync(join(appDir, f.path)) });
  }
  entries.push(
    { path: "usr/palm/packages", dir: true },
    { path: pkgRoot, dir: true },
    { path: `${pkgRoot}/packageinfo.json`, dir: false, data: packageInfo },
  );
  for (const e of entries) e.mode = e.dir || e.exec ? 0o755 : 0o644;

  // ares-package: the recursive lstat size of its data/ staging folder (itself included)
  const dirs = entries.filter((e) => e.dir).length + 1;
  const installedSize = entries.reduce((n, e) => n + (e.dir ? 0 : e.data.length), 0) + 4096 * dirs;

  const gz = (buf) => gzipSync(buf, { level: 9 });
  const dataTgz = gz(tar(entries, mtime));
  const controlTgz = gz(tar([{ path: "control", dir: false, mode: 0o644, data: Buffer.from(controlFile({ id, version, installedSize })) }], mtime));
  const data = ar([
    { name: "debian-binary", data: Buffer.from("2.0\n") },
    { name: "control.tar.gz", data: controlTgz },
    { name: "data.tar.gz", data: dataTgz },
  ], mtime);
  return { fileName: `${id}_${version}_all.ipk`, data, appInfo: info, installedSize };
}

/** Writes <outDir>/<id>_<version>_all.ipk (ares-package's name); returns its path. */
export function writeIpk({ appDir, outDir, mtime }) {
  const { fileName, data } = buildIpk({ appDir, mtime });
  mkdirSync(outDir, { recursive: true });
  const file = join(outDir, fileName);
  writeFileSync(file, data);
  return file;
}
