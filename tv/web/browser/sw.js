/*
 * The installed web app's service worker (src/pwa.ts registers it, vite.config.ts fills in the two constants).
 * The network comes first, always: a new version shows at once, as without it. The copies made on installing are only
 * for when the site can't be reached. It touches nothing but the app's own files listed here: no server, no media,
 * no sign-in and nothing under seerr/ passes through it or is kept.
 */
const VERSION = "__LP_SW_VERSION__";
const FILES = ["__LP_SW_FILES__"];

const PREFIX = "lumenplay-app-"; // (the origin may be shared with other sites: only these caches are ours)
const CACHE = PREFIX + self.registration.scope + "#" + VERSION;
const OURS = PREFIX + self.registration.scope + "#";
const PAGE = new URL("./", self.registration.scope).href;
const KNOWN = new Set(FILES.map((f) => new URL(f, self.registration.scope).href));
/** A page that isn't there after this long comes from the copy; its files then do so at once. */
const PAGE_MS = 5000;
let awayUntil = 0;

self.addEventListener("install", (e) => {
  e.waitUntil((async () => {
    const c = await caches.open(CACHE);
    await c.addAll([...KNOWN].map((u) => new Request(u, { cache: "reload" })));
    await self.skipWaiting();
  })());
});

self.addEventListener("activate", (e) => {
  e.waitUntil((async () => {
    for (const k of await caches.keys()) if (k.startsWith(OURS) && k !== CACHE) await caches.delete(k);
    await self.clients.claim();
  })());
});

const copyOf = async (url) => (await caches.open(CACHE)).match(url);

async function page(req) {
  const ctl = new AbortController();
  const timer = setTimeout(() => ctl.abort(), PAGE_MS);
  try {
    const r = await fetch(req, { signal: ctl.signal });
    // (a proxy in front answers for a site that is down)
    if (r.status < 500) { awayUntil = 0; return r; }
    return (await copyOf(PAGE)) || r;
  } catch (err) {
    const c = await copyOf(PAGE);
    if (!c) throw err;
    awayUntil = Date.now() + 20000;
    return c;
  } finally { clearTimeout(timer); }
}

async function file(req, url) {
  if (Date.now() < awayUntil) { const c = await copyOf(url); if (c) return c; }
  try {
    const r = await fetch(req);
    if (r.ok) {
      // a self-hosted site's settings change without a new version
      if (url.endsWith("/config.js")) { const keep = r.clone(); (await caches.open(CACHE)).put(url, keep).catch(() => undefined); }
      return r;
    }
    return (await copyOf(url)) || r;
  } catch (err) {
    const c = await copyOf(url);
    if (!c) throw err;
    return c;
  }
}

self.addEventListener("fetch", (e) => {
  const req = e.request;
  if (req.method !== "GET") return;
  const url = new URL(req.url);
  url.search = url.hash = "";
  if (req.mode === "navigate") { if (url.href === PAGE || url.href === PAGE + "index.html") e.respondWith(page(req)); return; }
  if (KNOWN.has(url.href) && !req.headers.has("range")) e.respondWith(file(req, url.href));
});
