import { describe, expect, it } from "vitest";
import { ipFromStatus, neighbours, privateV4 } from "../src/discover";

describe("server discovery", () => {
  it("reads the connected interface's IPv4 from webOS's connection manager", () => {
    const wifi = JSON.stringify({ wired: { state: "disconnected" }, wifi: { state: "connected", ipAddress: "192.168.0.181" } });
    expect(ipFromStatus(wifi)).toBe("192.168.0.181");
    const both = JSON.stringify({ wired: { state: "connected", ipAddress: "10.0.0.7" }, wifi: { state: "connected", ipAddress: "192.168.0.181" } });
    expect(ipFromStatus(both)).toBe("10.0.0.7");
    expect(ipFromStatus("nope")).toBeNull();
  });

  it("only scans private networks", () => {
    expect(privateV4("192.168.1.5")).toBe("192.168.1.5");
    expect(privateV4("172.20.0.2")).toBe("172.20.0.2");
    expect(privateV4("8.8.8.8")).toBeNull();
    expect(privateV4("fe80::1")).toBeNull();
  });

  it("tries the other 253 addresses, router-ish and TV-adjacent ones first", () => {
    const n = neighbours("192.168.0.181");
    expect(n).toHaveLength(253);
    expect(n).not.toContain("192.168.0.181");
    expect(n.slice(0, 2)).toEqual(["192.168.0.1", "192.168.0.180"]);
  });
});
