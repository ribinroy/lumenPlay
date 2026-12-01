import { afterEach, describe, expect, it, vi } from "vitest";
import { cappedText, json, MAX_JSON_BYTES } from "../src/http";

afterEach(() => { vi.unstubAllGlobals(); });

function streamed(chunks: Uint8Array[], stall = false): Response {
  let i = 0;
  const body = new ReadableStream<Uint8Array>({
    pull(c) {
      if (i < chunks.length) c.enqueue(chunks[i++]);
      else if (!stall) c.close();
      else return new Promise<void>(() => undefined); // the server stops sending
    },
  });
  return new Response(body, { status: 200 });
}

describe("http", () => {
  it("reads a body under the cap, refuses one over it (declared or streamed)", async () => {
    expect(await cappedText(new Response('{"a":1}'))).toBe('{"a":1}');
    await expect(cappedText(new Response("x", { headers: { "Content-Length": String(MAX_JSON_BYTES + 1) } }))).rejects.toThrow("too large");
    const chunk = new Uint8Array(512 * 1024);
    await expect(cappedText(streamed([chunk, chunk, chunk, chunk, chunk]))).rejects.toThrow("too large");
    expect((await cappedText(streamed([chunk, chunk]))).length).toBe(1024 * 1024);
  });

  it("json: the timeout still runs while the body is read", async () => {
    vi.stubGlobal("fetch", () => Promise.resolve(streamed([new TextEncoder().encode('{"a":')], true)));
    await expect(json("http://192.168.0.2/", { timeoutMs: 50 })).rejects.toThrow("timeout");
  });
});
