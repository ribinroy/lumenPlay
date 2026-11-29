#!/usr/bin/env node
/**
 * Screenshots of the browser build in phone / tablet sizes, with real device emulation (CSS
 * viewport, DPR, touch, `pointer: coarse`) through the Chrome DevTools Protocol — headless
 * Chrome's --window-size alone can't go below ~500 px wide and doesn't emulate touch.
 *
 *   VITE_TARGET=browser npx vite build          (in tv/web)
 *   npx vite preview --port 8765 --strictPort   (or any static server on tv/web/dist)
 *   node tv/scripts/mobile-shots.mjs <outDir> [name=WxH@query[#js]] …
 *
 * Each shot: `name=390x844@demo&nointro&still` (the query after `?`); a size ending in `d`
 * (`1440x900d`) is a desktop: no touch, fine pointer. Optional `#js` runs in the
 * page after it settles, before the capture (e.g. `#document.querySelector('.home').scrollTop=600`).
 * Without shots, the default set: Home at 390×844, 844×390, 412×915, 820×1180, 1180×820.
 * Env: BASE (default http://localhost:8765/), CHROME (Chrome binary), WAIT (ms, default 2500).
 * Mobile mode is detected for real here (touch + coarse pointer); add `mobile=1` to force it.
 */
import { spawn } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

const CHROME = process.env.CHROME ?? "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome";
const BASE = process.env.BASE ?? "http://localhost:8765/";
const WAIT = Number(process.env.WAIT ?? 2500);
const out = process.argv[2];
if (!out) { console.error("usage: mobile-shots.mjs <outDir> [name=WxH[d]@query[#js]] …"); process.exit(1); }
const Q = "demo&nointro&still";
const shots = (process.argv.length > 3 ? process.argv.slice(3) : [
  `home-390x844=390x844@${Q}`, `home-844x390=844x390@${Q}`, `home-412x915=412x915@${Q}`,
  `home-820x1180=820x1180@${Q}`, `home-1180x820=1180x820@${Q}`,
]).map((s) => {
  const m = /^([^=]+)=(\d+)x(\d+)(d?)@([^#]*)(?:#(.*))?$/.exec(s);
  if (!m) throw new Error(`bad shot: ${s}`);
  return { name: m[1], w: +m[2], h: +m[3], desktop: m[4] === "d", query: m[5], js: m[6] };
});
mkdirSync(out, { recursive: true });

const profile = mkdtempSync(join(tmpdir(), "lp-shots-"));
const chrome = spawn(CHROME, ["--headless=new", "--disable-gpu", "--hide-scrollbars", "--no-first-run", `--user-data-dir=${profile}`, "--remote-debugging-port=0", "about:blank"], { stdio: ["ignore", "ignore", "pipe"] });
const wsUrl = await new Promise((res, rej) => {
  let buf = "";
  chrome.stderr.on("data", (d) => { buf += d; const m = /DevTools listening on (ws:\/\/\S+)/.exec(buf); if (m) res(m[1]); });
  setTimeout(() => rej(new Error("Chrome didn't start")), 15000);
});
const port = new URL(wsUrl).port;
const targets = await (await fetch(`http://127.0.0.1:${port}/json`)).json();
const ws = new WebSocket(targets.find((t) => t.type === "page").webSocketDebuggerUrl);
await new Promise((r) => ws.addEventListener("open", r, { once: true }));
let id = 0;
const pending = new Map();
ws.addEventListener("message", (e) => {
  const msg = JSON.parse(e.data);
  if (msg.id && pending.has(msg.id)) { pending.get(msg.id)(msg); pending.delete(msg.id); }
});
const send = (method, params = {}) => new Promise((res, rej) => {
  const n = ++id;
  pending.set(n, (m) => (m.error ? rej(new Error(`${method}: ${m.error.message}`)) : res(m.result)));
  ws.send(JSON.stringify({ id: n, method, params }));
});
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

await send("Page.enable");
for (const s of shots) {
  const mobile = !s.desktop;
  await send("Emulation.setDeviceMetricsOverride", { width: s.w, height: s.h, deviceScaleFactor: 2, mobile, screenOrientation: s.w > s.h ? { type: "landscapePrimary", angle: 90 } : { type: "portraitPrimary", angle: 0 } });
  await send("Emulation.setTouchEmulationEnabled", mobile ? { enabled: true, maxTouchPoints: 5 } : { enabled: false });
  await send("Emulation.setEmitTouchEventsForMouse", { enabled: mobile, configuration: "mobile" });
  await send("Page.navigate", { url: "about:blank" });
  await sleep(100);
  await send("Page.navigate", { url: `${BASE}?${s.query}` });
  await sleep(WAIT);
  if (s.js) { await send("Runtime.evaluate", { expression: s.js, awaitPromise: true }); await sleep(800); }
  const { data } = await send("Page.captureScreenshot", { format: "png" });
  const file = join(out, `${s.name}.png`);
  writeFileSync(file, Buffer.from(data, "base64"));
  console.log(file);
}
ws.close();
chrome.kill();
await sleep(300);
rmSync(profile, { recursive: true, force: true });
