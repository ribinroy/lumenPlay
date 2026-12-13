/**
 * Finding Jellyfin / Emby servers on the home network. Android does it with a UDP broadcast
 * (port 7359); TV web apps can't send UDP, so instead: ask the TV for its own IP (webOS: the
 * connection manager service; Tizen: webapis.network), then try every address of that /24 on
 * the servers' default port with a plain GET of /System/Info/Public (no auth header, so no CORS
 * preflight), many at once with a short timeout. Servers show up as they answer.
 */
import { isEmby, type PublicInfo } from "./api/jellyfin";
import { json } from "./http";
import { platform, type Platform } from "./platform";

export interface Found { url: string; host: string; info: PublicInfo; emby: boolean }

type PalmBridge = { onservicecallback: (msg: string) => void; call(uri: string, params: string): void; cancel?: () => void };
type Win = Window & {
  PalmServiceBridge?: new () => PalmBridge;
  webapis?: { network?: { getIp(): string } };
};

/**
 * The TV's own IPv4 address on the LAN, or null (unknown / not a private address). Always null
 * in a web browser: a website must never probe its visitors' networks, so nothing is scanned.
 */
export async function localIp(win: Win = window as Win, p: Platform = platform): Promise<string | null> {
  if (p === "browser") return null;
  try {
    if (p === "tizen") return privateV4(win.webapis?.network?.getIp() ?? "");
    if (p === "webos" && win.PalmServiceBridge) {
      const Bridge = win.PalmServiceBridge;
      const msg = await new Promise<string>((res) => {
        const b = new Bridge();
        const t = setTimeout(() => res(""), 3000);
        b.onservicecallback = (m) => { clearTimeout(t); res(m); };
        b.call("luna://com.webos.service.connectionmanager/getStatus", "{}");
      });
      return ipFromStatus(msg);
    }
  } catch { /* fall through */ }
  return null;
}

/** webOS connection manager status → the connected interface's IPv4 (wired first). */
export function ipFromStatus(msg: string): string | null {
  try {
    const o = JSON.parse(msg) as Record<string, { state?: string; ipAddress?: string } | undefined>;
    for (const k of ["wired", "wifi"]) {
      const n = o[k];
      if (n?.state === "connected" && n.ipAddress) { const ip = privateV4(n.ipAddress); if (ip) return ip; }
    }
  } catch { /* not JSON */ }
  return null;
}

/** [ip] if it is a private IPv4 (10/8, 172.16/12, 192.168/16), else null. */
export function privateV4(ip: string): string | null {
  const m = /^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/.exec(ip.trim());
  if (!m) return null;
  const [a, b] = [Number(m[1]), Number(m[2])];
  const ok = a === 10 || (a === 172 && b >= 16 && b <= 31) || (a === 192 && b === 168);
  return ok ? ip.trim() : null;
}

/** Every other address of [ip]'s /24, nearest numbers first (servers tend to sit near the router or the TV). */
export function neighbours(ip: string): string[] {
  const parts = ip.split(".");
  const own = Number(parts[3]);
  const base = parts.slice(0, 3).join(".");
  const out: string[] = [];
  for (let i = 1; i <= 254; i++) if (i !== own) out.push(`${base}.${i}`);
  return out.sort((x, y) => {
    const a = Number(x.split(".")[3]), b = Number(y.split(".")[3]);
    return Math.min(a, Math.abs(a - own)) - Math.min(b, Math.abs(b - own));
  });
}

export interface Scan { cancel(): void; done: Promise<void> }

/**
 * Scans the TV's network for Jellyfin / Emby servers; [onFound] is called once per server as
 * it answers. [onNoNetwork] = the TV's address couldn't be read (type the address instead).
 */
export function scanForServers(onFound: (f: Found) => void, onNoNetwork: () => void, port = 8096, timeoutMs = 1500, parallel = 48): Scan {
  let cancelled = false;
  const controllers = new Set<AbortController>();
  const done = (async () => {
    const ip = await localIp();
    if (!ip) { if (!cancelled) onNoNetwork(); return; }
    const queue = neighbours(ip);
    const seen = new Set<string>();
    const probe = async (host: string) => {
      const ctl = new AbortController();
      controllers.add(ctl);
      try {
        const url = `http://${host}:${port}`;
        // http.json: one deadline for answer + body, which is capped (a stray device can't stall or flood a probe)
        const o = await json<Record<string, unknown>>(`${url}/System/Info/Public`, { signal: ctl.signal, timeoutMs });
        if (!o.Id && !o.ServerName) return;
        const info: PublicInfo = { id: String(o.Id ?? ""), name: String(o.ServerName ?? host), product: String(o.ProductName ?? ""), version: String(o.Version ?? ""), url };
        if (cancelled || seen.has(info.id || host)) return;
        seen.add(info.id || host);
        onFound({ url, host, info, emby: isEmby(info) });
      } catch { /* nothing there */ } finally {
        controllers.delete(ctl);
      }
    };
    const worker = async () => { while (!cancelled && queue.length) await probe(queue.shift()!); };
    await Promise.all(Array.from({ length: parallel }, worker));
  })();
  return {
    cancel() { cancelled = true; controllers.forEach((c) => c.abort()); },
    done,
  };
}
