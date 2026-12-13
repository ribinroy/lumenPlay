import { describe, expect, it } from "vitest";
import { blurHashPixels, colorsPixels, ultraBlurList } from "../src/ambientHints";
import { parseItem } from "../src/api/jellyfin";
import { parseMetadata } from "../src/api/plex";
import { pickColor } from "../src/screens/ambientColor";

const B83 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#$%*+,-.:;=?@[]^_{|}~";
const e83 = (v: number, n: number) => { let s = ""; for (let i = n - 1; i >= 0; i--) s += B83[Math.floor(v / Math.pow(83, i)) % 83]; return s; };
const rgb = (hex: string) => [parseInt(hex.slice(1, 3), 16), parseInt(hex.slice(3, 5), 16), parseInt(hex.slice(5, 7), 16)];

describe("ambient colour from server metadata (when the art's pixels can't be read)", () => {
  it("decodes a BlurHash: a 1×1 hash is its average colour everywhere", () => {
    const hash = "00" + e83((200 << 16) | (50 << 8) | 60, 4); // size 1×1, no AC components
    const px = blurHashPixels(hash, 4, 3)!;
    expect(px).toHaveLength(4 * 3 * 4);
    expect([px[0], px[1], px[2], px[3]]).toEqual([200, 50, 60, 255]);
    expect(pickColor(px)).not.toBe("");
  });

  it("decodes a real multi-component BlurHash and rejects malformed ones", () => {
    const px = blurHashPixels("LEHV6nWB2yk8pyo0adR*.7kCMdnj")!; // the reference hash (4×3 components)
    expect(px).toHaveLength(8 * 6 * 4);
    expect(px.some((v, i) => i % 4 !== 3 && v > 0)).toBe(true);
    expect(blurHashPixels("LEHV6nWB2yk8")).toBeNull(); // wrong length for its size flag
    expect(blurHashPixels(undefined)).toBeNull();
  });

  it("reads Plex UltraBlur colours (object or array) and weighs the corners equally", () => {
    const o = { topLeft: "c0392b", topRight: "#c0392b", bottomLeft: "2c3e50", bottomRight: "nope" };
    expect(ultraBlurList(o)).toEqual(["c0392b", "c0392b", "2c3e50"]);
    expect(ultraBlurList([o])).toEqual(["c0392b", "c0392b", "2c3e50"]);
    expect(ultraBlurList(undefined)).toBeUndefined();
    const c = rgb(pickColor(colorsPixels(["c0392b", "c0392b", "c0392b", "c0392b"])));
    expect(c[0]).toBeGreaterThan(c[2]); // a red pick for red corners
  });

  it("parsers keep the hints: Jellyfin the poster's BlurHash, Plex UltraBlur + the poster path", () => {
    const jf = parseItem({ Id: "m1", Type: "Movie", Name: "X", ImageTags: { Primary: "t1" }, ImageBlurHashes: { Primary: { t0: "other", t1: "LEHV6nWB2yk8pyo0adR*.7kCMdnj" } } },
      { kind: "jellyfin", baseUrl: "http://jf", serverId: "s", serverName: "S" })!;
    expect(jf.blurHash).toBe("LEHV6nWB2yk8pyo0adR*.7kCMdnj");
    const px = parseMetadata({ ratingKey: "7", type: "movie", title: "Y", thumb: "/library/metadata/7/thumb/1", UltraBlurColors: { topLeft: "112233", topRight: "445566", bottomLeft: "778899", bottomRight: "aabbcc" } },
      { baseUrl: "http://plex", token: "T", machineId: "m", serverName: "P" })!;
    expect(px.artPath).toBe("/library/metadata/7/thumb/1");
    expect(px.ultraBlur).toEqual(["112233", "445566", "778899", "aabbcc"]);
  });
});
