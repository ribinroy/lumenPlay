import { describe, expect, it } from "vitest";
import { checkForUpdate, describe as describeUpdate, isNewer, pickRelease } from "../src/update";

describe("Check for updates", () => {
  it("compares versions like the Android updater", () => {
    expect(isNewer("0.10.1", "0.9.3")).toBe(true);
    expect(isNewer("v0.2.0", "0.1.0")).toBe(true);
    expect(isNewer("0.1.0", "0.1.0")).toBe(false);
    expect(isNewer("0.1.0", "0.1.0-dev")).toBe(false);
    expect(isNewer("0.1", "0.1.0")).toBe(false);
    expect(isNewer("1.0.0-beta", "0.9")).toBe(true);
  });

  it("finds the TV package and its version in a release", () => {
    const rel = { tag_name: "v0.3.3", html_url: "https://github.com/x", assets: [
      { name: "lumenplay-0.3.3.apk", browser_download_url: "https://g/a.apk", size: 1 },
      { name: "com.ribin.lumenplay_0.2.0_all.ipk", browser_download_url: "https://g/b.ipk", size: 2 },
    ] };
    expect(pickRelease(rel, "ipk")).toEqual({ version: "0.2.0", asset: { name: "com.ribin.lumenplay_0.2.0_all.ipk", url: "https://g/b.ipk", size: 2 }, page: "https://github.com/x" });
    expect(pickRelease(rel, "wgt")).toBeNull();
    expect(pickRelease({ ...rel, prerelease: true }, "ipk")).toBeNull();
    expect(pickRelease({ tag_name: "v0.4.0", assets: [{ name: "LumenPlay.wgt", browser_download_url: "https://g/c.wgt" }] }, "wgt")?.version).toBe("0.4.0");
  });

  it("says whether a newer package exists, and never throws", async () => {
    const rel = { tag_name: "v0.3.3", assets: [{ name: "lumenplay-0.3.3.apk", browser_download_url: "https://g/a.apk" }] };
    expect(await checkForUpdate("0.1.0", "ipk", async () => rel)).toEqual({ kind: "upToDate", latest: undefined });
    const tv = { tag_name: "v0.3.4", assets: [{ name: "com.ribin.lumenplay_0.2.0_all.ipk", browser_download_url: "https://g/b.ipk" }] };
    const s = await checkForUpdate("0.1.0", "ipk", async () => tv);
    expect(s.kind).toBe("available");
    expect(describeUpdate(s, "ipk")).toBe("Version 0.2.0 available — install the new .ipk on this TV");
    expect(await checkForUpdate("0.1.0", "ipk", async () => { throw new Error("offline"); })).toEqual({ kind: "failed", message: "Couldn't check for updates" });
  });
});
