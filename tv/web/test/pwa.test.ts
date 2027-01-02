/** The installable web app: browser/sw.js run with a stand-in for the browser, and its registration (src/pwa.ts). */
import { readFileSync } from "node:fs";
import { describe, expect, it, vi } from "vitest";
import { installPwa } from "../src/pwa";

const SCOPE = "https://x.test/lumenplay/";
type Net = (url: string, signal?: AbortSignal) => Promise<Response>;

function worker(net: Net) {
  const store = new Map<string, Map<string, string>>([["other-site", new Map()], [`lumenplay-app-${SCOPE}#old`, new Map()], ["lumenplay-app-https://x.test/elsewhere/#old", new Map()]]);
  const cache = (n: string) => {
    const m = store.get(n) || new Map<string, string>(); store.set(n, m);
    return {
      addAll: async (rs: Request[]) => { for (const r of rs) m.set(r.url, await (await net(r.url)).text()); },
      match: async (u: string) => (m.has(u) ? new Response(m.get(u)) : undefined),
      put: async (u: string, r: Response) => { m.set(u, await r.text()); },
    };
  };
  const on: Record<string, (e: unknown) => void> = {};
  const self = { registration: { scope: SCOPE }, addEventListener: (t: string, f: (e: unknown) => void) => { on[t] = f; }, skipWaiting: async () => undefined, clients: { claim: async () => undefined } };
  const src = readFileSync("browser/sw.js", "utf8").replace("__LP_SW_VERSION__", "new").replace('["__LP_SW_FILES__"]', '["./","app.js","config.js"]');
  new Function("self", "caches", "fetch", src)(self, { open: async (n: string) => cache(n), keys: async () => [...store.keys()], delete: async (n: string) => store.delete(n) },
    (r: { url: string }, o?: { signal?: AbortSignal }) => net(r.url, o?.signal));
  const life = async (t: string): Promise<void> => { let p: Promise<unknown> = Promise.resolve(); on[t]({ waitUntil: (x: Promise<unknown>) => { p = x; } }); await p; };
  /** What the page gets; "-" = the worker keeps out of it. */
  const get = async (path: string, o: { mode?: string; method?: string; range?: boolean } = {}): Promise<string> => {
    let p: Promise<Response> | null = null;
    on.fetch({ request: { url: new URL(path, SCOPE).href, method: o.method || "GET", mode: o.mode || "no-cors", headers: new Headers(o.range ? { range: "bytes=0-1" } : {}) }, respondWith: (x: Promise<Response>) => { p = x; } });
    return p ? (await (p as Promise<Response>)).text() : "-";
  };
  return { life, get, store };
}
const site = (say: string): Net => async (u) => new Response(`${say} ${new URL(u).pathname}`);
const installed = async () => {
  let net: Net = site("v1");
  const w = worker((u, s) => net(u, s));
  await w.life("install"); await w.life("activate");
  return { ...w, now: (n: Net) => { net = n; } };
};

describe("the service worker", () => {
  it("the network comes first: a new version shows at once", async () => {
    const w = await installed();
    w.now(site("v2"));
    expect([await w.get("./", { mode: "navigate" }), await w.get("app.js")]).toEqual(["v2 /lumenplay/", "v2 /lumenplay/app.js"]);
  });
  it("the site can't be reached, or something in front says so: the copies", async () => {
    const w = await installed();
    w.now(async () => { throw new TypeError("offline"); });
    expect([await w.get("./?demo", { mode: "navigate" }), await w.get("app.js")]).toEqual(["v1 /lumenplay/", "v1 /lumenplay/app.js"]);
    w.now(async () => new Response("bad gateway", { status: 502 }));
    expect(await w.get("./", { mode: "navigate" })).toBe("v1 /lumenplay/");
  });
  it("no answer: the page comes from the copy after five seconds, its files at once", async () => {
    const w = await installed();
    vi.useFakeTimers();
    w.now((_, s) => new Promise((_ok, no) => s?.addEventListener("abort", () => no(new Error("aborted")))));
    const page = w.get("./", { mode: "navigate" });
    await vi.advanceTimersByTimeAsync(5001);
    expect([await page, await w.get("app.js")]).toEqual(["v1 /lumenplay/", "v1 /lumenplay/app.js"]);
    vi.useRealTimers();
  });
  it("keeps out of everything that isn't the app's own file", async () => {
    const w = await installed();
    for (const u of ["seerr/api/v1/request", "https://jellyfin.test/Users/Me", "https://plex.tv/api/v2/user", "/web/index.html", "unknown.js"]) expect(await w.get(u)).toBe("-");
    expect([await w.get("/web/", { mode: "navigate" }), await w.get("app.js", { method: "POST" }), await w.get("app.js", { range: true })]).toEqual(["-", "-", "-"]);
  });
  it("its own older copies go, another site's on the same address stay", async () => {
    const w = await installed();
    expect([...w.store.keys()].sort()).toEqual([`lumenplay-app-${SCOPE}#new`, "lumenplay-app-https://x.test/elsewhere/#old", "other-site"].sort());
  });
  it("a self-hosted site's changed settings are kept for later", async () => {
    const w = await installed();
    w.now(site("changed"));
    await w.get("config.js");
    await new Promise((r) => setTimeout(r, 0));
    w.now(async () => { throw new TypeError("offline"); });
    expect(await w.get("config.js")).toBe("changed /lumenplay/config.js");
  });
});

describe("registering it", () => {
  const nav = () => ({ serviceWorker: { register: vi.fn(async () => ({})) } });
  const win = (isSecureContext: boolean) => ({ isSecureContext, document: { readyState: "complete" } }) as unknown as Window;
  it("on https; not on plain http, nor in a browser without", () => {
    const a = nav(), b = nav();
    installPwa(a as unknown as Navigator, win(true));
    installPwa(b as unknown as Navigator, win(false));
    expect([a.serviceWorker.register.mock.calls, b.serviceWorker.register.mock.calls]).toEqual([[["./sw.js", { updateViaCache: "none" }]], []]);
    expect(() => installPwa({} as Navigator, win(true))).not.toThrow();
  });
});
