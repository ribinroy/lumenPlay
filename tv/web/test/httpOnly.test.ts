import { readdirSync, readFileSync, statSync } from "fs";
import { join, relative } from "path";
import { afterEach, describe, expect, it, vi } from "vitest";
import { authenticateByName, quickConnectInitiate } from "../src/api/jellyfin";
import { cappedBytes, HttpError, jsonStatus, MAX_JSON_BYTES } from "../src/http";

const id = { deviceId: "dev", product: "LumenPlay", version: "1", deviceName: "TV" };
const reply = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { "Content-Type": "application/json" } });
/** A 200 whose body sends [first] and then never finishes. */
const stalled = (first: string) => new Response(new ReadableStream<Uint8Array>({ start(c) { c.enqueue(new TextEncoder().encode(first)); } }), { status: 200 });
const huge = () => new Response("x".repeat(MAX_JSON_BYTES + 10), { status: 200 });

afterEach(() => { vi.unstubAllGlobals(); vi.useRealTimers(); });

describe("Jellyfin sign-in reads its answer through http.ts (deadline + body cap)", () => {
  it("Quick Connect start: a too-large answer is refused", async () => {
    vi.stubGlobal("fetch", async () => huge());
    await expect(quickConnectInitiate("http://192.168.0.3:8096", id)).rejects.toThrow(/too large/i);
  });

  it("Quick Connect start: older servers (404 on POST) are still asked with GET", async () => {
    const methods: string[] = [];
    vi.stubGlobal("fetch", async (_u: string, init?: RequestInit) => {
      methods.push(init?.method ?? "GET");
      return methods.length === 1 ? new Response("", { status: 404 }) : reply({ Secret: "s", Code: "123456" });
    });
    expect(await quickConnectInitiate("http://192.168.0.3:8096", id)).toEqual({ secret: "s", code: "123456" });
    expect(methods).toEqual(["POST", "GET"]);
  });

  it("Quick Connect start: 401 still says it is turned off", async () => {
    vi.stubGlobal("fetch", async () => new Response("", { status: 401 }));
    await expect(quickConnectInitiate("http://192.168.0.3:8096", id)).rejects.toThrow(/turned off/);
  });

  it("password sign-in: a body that never finishes times out instead of hanging", async () => {
    vi.useFakeTimers();
    vi.stubGlobal("fetch", async () => stalled('{"AccessToken":'));
    const p = authenticateByName("jellyfin", "http://192.168.0.3:8096", id, "me", "pw");
    const seen = p.then(() => null, (e: unknown) => e);
    await vi.advanceTimersByTimeAsync(16_000);
    const e = await seen;
    expect(e).toBeInstanceOf(HttpError);
    expect((e as HttpError).status).toBe(0);
  });

  it("password sign-in: a too-large answer is refused; 401 is still a wrong password", async () => {
    vi.stubGlobal("fetch", async () => huge());
    await expect(authenticateByName("jellyfin", "http://192.168.0.3:8096", id, "me", "pw")).rejects.toThrow(/too large/i);
    vi.stubGlobal("fetch", async () => new Response("", { status: 401 }));
    await expect(authenticateByName("jellyfin", "http://192.168.0.3:8096", id, "me", "pw")).rejects.toThrow("Wrong user name or password.");
  });
});

describe("http helpers", () => {
  it("jsonStatus: the status always, the body only for a 2xx", async () => {
    vi.stubGlobal("fetch", async () => new Response("nope", { status: 500 }));
    expect(await jsonStatus("http://nas/x")).toEqual({ status: 500, ok: false, data: null });
    vi.stubGlobal("fetch", async () => reply({ a: 1 }));
    expect(await jsonStatus("http://nas/x")).toEqual({ status: 200, ok: true, data: { a: 1 } });
  });

  it("cappedBytes: reads up to the cap, refuses more", async () => {
    expect(Array.from(await cappedBytes(new Response(new Uint8Array([1, 2, 3])), 3))).toEqual([1, 2, 3]);
    await expect(cappedBytes(new Response(new Uint8Array([1, 2, 3, 4])), 3)).rejects.toThrow(/too large/i);
    await expect(cappedBytes(new Response("", { headers: { "Content-Length": "99" } }), 3)).rejects.toThrow(/too large/i);
  });
});

/**
 * Every request to a server goes through src/http.ts: the cleartext guard, no redirects for
 * tokens, one deadline for headers + body, capped bodies. A raw fetch / XHR anywhere else skips
 * all of that — this fails CI when one appears. Add to the allowlist only with a reason.
 */
const ALLOWED: Record<string, string> = {
  "http.ts": "the one place that calls fetch",
  "navSound.ts": "XHR of the bundled chime (the TV package's file:// origin; no server, no token)",
  "opensubtitles.ts": "default Fetcher of the OpenSubtitles client — the file is being removed on another branch",
};

function sources(dir: string): string[] {
  const out: string[] = [];
  for (const n of readdirSync(dir)) {
    const p = join(dir, n);
    if (statSync(p).isDirectory()) out.push(...sources(p));
    else if (/\.ts$/.test(n) && !/\.d\.ts$/.test(n)) out.push(p);
  }
  return out;
}

/** [code] without comments (block comments, and line comments not inside a URL's "://"). */
function stripComments(code: string): string {
  return code.replace(/\/\*[\s\S]*?\*\//g, "").replace(/(^|[^:])\/\/.*$/gm, "$1");
}

describe("no request bypasses src/http.ts", () => {
  it("fetch( / XMLHttpRequest only in http.ts (or the explained allowlist)", () => {
    const root = join(__dirname, "..", "src");
    const offenders: string[] = [];
    for (const file of sources(root)) {
      const rel = relative(root, file).split("\\").join("/");
      if (ALLOWED[rel]) continue;
      stripComments(readFileSync(file, "utf8")).split("\n").forEach((line, i) => {
        const call = /(^|[^.\w])fetch\s*\(/.test(line) && !/fetch\s*\(\s*\w+\s*:/.test(line); // not a typed method declaration
        if (call || /\b(window|globalThis|self)\.fetch\b/.test(line) || /\bXMLHttpRequest\b/.test(line)) {
          offenders.push(`${rel}:${i + 1}: ${line.trim()}`);
        }
      });
    }
    expect(offenders).toEqual([]);
  });

  it("the allowlist names only files that exist and still need it", () => {
    const root = join(__dirname, "..", "src");
    for (const rel of Object.keys(ALLOWED)) {
      let code = "";
      try { code = readFileSync(join(root, rel), "utf8"); } catch { continue; } // removed: fine
      expect(/(^|[^.\w])fetch\s*\(|\bXMLHttpRequest\b/.test(stripComments(code)), rel).toBe(true);
    }
  });
});
