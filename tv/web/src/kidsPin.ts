/**
 * The Kids PIN, kept only as a salted slow hash (core KidsPin.kt, the same record:
 * `pbkdf2-sha256$<iterations>$<salt hex>$<hash hex>`). Web Crypto where there is one; a page on
 * plain http (not localhost) has no `crypto.subtle`, so PBKDF2 runs in JavaScript there, in
 * slices and with fewer iterations (a TV's CPU).
 */
export const PIN_LENGTH = 4;
export const ITERATIONS = 100_000;
export const ITERATIONS_JS = 20_000;
const PREFIX = "pbkdf2-sha256";

export const validPin = (pin: string): boolean => /^[0-9]{4}$/.test(pin);

const hex = (b: Uint8Array): string => Array.prototype.map.call(b, (x: number) => (x < 16 ? "0" : "") + x.toString(16)).join("");
function unhex(s: string): Uint8Array | null {
  if (!s || s.length % 2 || !/^[0-9a-f]+$/i.test(s)) return null;
  const out = new Uint8Array(s.length / 2);
  for (let i = 0; i < out.length; i++) out[i] = parseInt(s.substr(i * 2, 2), 16);
  return out;
}
const subtle = (): SubtleCrypto | null => (typeof crypto !== "undefined" && crypto.subtle ? crypto.subtle : null);

export async function hashPin(pin: string, salt?: Uint8Array, iterations: number = subtle() ? ITERATIONS : ITERATIONS_JS): Promise<string> {
  const s = salt ?? crypto.getRandomValues(new Uint8Array(16));
  return `${PREFIX}$${iterations}$${hex(s)}$${hex(await derive(pin, s, iterations))}`;
}

/** False for a wrong PIN and for a record that can't be read. */
export async function verifyPin(pin: string, record: string | null | undefined): Promise<boolean> {
  const p = (record ?? "").split("$");
  if (!validPin(pin) || p.length !== 4 || p[0] !== PREFIX || !/^\d{1,8}$/.test(p[1])) return false;
  const iterations = Number(p[1]);
  const salt = unhex(p[2]), want = unhex(p[3]);
  if (iterations < 1 || iterations > 10_000_000 || !salt || !want || want.length !== 32) return false;
  const got = await derive(pin, salt, iterations);
  let diff = 0;
  for (let i = 0; i < 32; i++) diff |= got[i] ^ want[i];
  return diff === 0;
}

async function derive(pin: string, salt: Uint8Array, iterations: number): Promise<Uint8Array> {
  const pw = new Uint8Array(pin.length);
  for (let i = 0; i < pin.length; i++) pw[i] = pin.charCodeAt(i);
  const s = subtle();
  if (!s) return pbkdf2Js(pw, salt, iterations);
  const key = await s.importKey("raw", pw, "PBKDF2", false, ["deriveBits"]);
  return new Uint8Array(await s.deriveBits({ name: "PBKDF2", hash: "SHA-256", salt: salt as BufferSource, iterations }, key, 256));
}

// ── PBKDF2-HMAC-SHA256 without Web Crypto (one 32-byte block; [salt] up to 47 bytes) ─────

const K = new Int32Array(64), H0 = new Int32Array(8);
(() => {
  const frac = (x: number) => ((x - Math.floor(x)) * 4294967296) | 0;
  let n = 0;
  for (let c = 2; n < 64; c++) {
    let prime = true;
    for (let d = 2; d * d <= c; d++) if (c % d === 0) { prime = false; break; }
    if (!prime) continue;
    if (n < 8) H0[n] = frac(Math.sqrt(c));
    K[n++] = frac(Math.cbrt(c));
  }
})();
const W = new Int32Array(64);

/** One SHA-256 block (16 words of [m]) from state [h] into [out]. */
function compress(h: Int32Array, m: Int32Array, out: Int32Array): void {
  for (let i = 0; i < 16; i++) W[i] = m[i];
  for (let i = 16; i < 64; i++) {
    const x = W[i - 15], y = W[i - 2];
    W[i] = (W[i - 16] + W[i - 7] + (((x >>> 7) | (x << 25)) ^ ((x >>> 18) | (x << 14)) ^ (x >>> 3)) + (((y >>> 17) | (y << 15)) ^ ((y >>> 19) | (y << 13)) ^ (y >>> 10))) | 0;
  }
  let a = h[0], b = h[1], c = h[2], d = h[3], e = h[4], f = h[5], g = h[6], z = h[7];
  for (let i = 0; i < 64; i++) {
    const t1 = (z + (((e >>> 6) | (e << 26)) ^ ((e >>> 11) | (e << 21)) ^ ((e >>> 25) | (e << 7))) + ((e & f) ^ (~e & g)) + K[i] + W[i]) | 0;
    const t2 = ((((a >>> 2) | (a << 30)) ^ ((a >>> 13) | (a << 19)) ^ ((a >>> 22) | (a << 10))) + ((a & b) ^ (a & c) ^ (b & c))) | 0;
    z = g; g = f; f = e; e = (d + t1) | 0; d = c; c = b; b = a; a = (t1 + t2) | 0;
  }
  out[0] = (h[0] + a) | 0; out[1] = (h[1] + b) | 0; out[2] = (h[2] + c) | 0; out[3] = (h[3] + d) | 0;
  out[4] = (h[4] + e) | 0; out[5] = (h[5] + f) | 0; out[6] = (h[6] + g) | 0; out[7] = (h[7] + z) | 0;
}

/** [bytes] (≤ 55) as the last block of a message that already had one 64-byte block. */
function lastBlock(bytes: Uint8Array): Int32Array {
  const m = new Int32Array(16);
  const put = (i: number, v: number) => { m[i >> 2] |= v << (24 - (i & 3) * 8); };
  bytes.forEach((v, i) => put(i, v));
  put(bytes.length, 0x80);
  m[15] = (64 + bytes.length) * 8;
  return m;
}

/** Exported for the tests: the same answer as Web Crypto. */
export async function pbkdf2Js(password: Uint8Array, salt: Uint8Array, iterations: number, slice = 2000): Promise<Uint8Array> {
  const pad = (x: number): Int32Array => {
    const m = new Int32Array(16);
    for (let i = 0; i < 64; i++) m[i >> 2] |= ((i < password.length ? password[i] : 0) ^ x) << (24 - (i & 3) * 8);
    const out = new Int32Array(8);
    compress(H0, m, out);
    return out;
  };
  const inner = pad(0x36), outer = pad(0x5c);
  const first = new Uint8Array(salt.length + 4);
  first.set(salt);
  first[salt.length + 3] = 1;
  const u = new Int32Array(8), h = new Int32Array(8);
  const m = new Int32Array(16);
  m[8] = 0x80000000 | 0;
  m[15] = (64 + 32) * 8;
  compress(inner, lastBlock(first), h);
  m.set(h);
  compress(outer, m, u);
  const t = Int32Array.from(u);
  for (let i = 1; i < iterations; i++) {
    m.set(u);
    compress(inner, m, h);
    m.set(h);
    compress(outer, m, u);
    for (let j = 0; j < 8; j++) t[j] ^= u[j];
    if (i % slice === 0) await new Promise<void>((r) => setTimeout(r, 0)); // the screen stays alive
  }
  const out = new Uint8Array(32);
  for (let i = 0; i < 32; i++) out[i] = (t[i >> 2] >>> (24 - (i & 3) * 8)) & 255;
  return out;
}
