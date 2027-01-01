/** Details' version choice (Android DetailsViewModel.defaultIndex / select): remembered copy, else the best. */
import { beforeEach, describe, expect, it } from "vitest";
import { App } from "../src/app";
import { demoTitle } from "../src/router";
import type { MediaItem } from "../src/model";
import { pickFile } from "../src/playableFiles";
import { serverChoiceKey, versionTitleKey } from "../src/policies";
import { detailsScreen } from "../src/screens/details";
import { rememberedVersion, rememberVersion } from "../src/versionChoices";

function twoCopies(): MediaItem {
  const m = demoTitle("plex", "pm0")!;
  const plex: MediaItem = { ...m, providerIds: { imdb: "tt0113277" }, media: { resolution: "1080p", audio: "5.1" } };
  const jf: MediaItem = { ...plex, kind: "jellyfin", serverId: "j", key: "jellyfin:j:pm0", media: { resolution: "4K", hdr: "HDR10" } };
  return { ...plex, versions: [plex, jf] };
}

describe("version choice", () => {
  beforeEach(() => { try { window.localStorage.clear(); } catch { /* none */ } });

  it("remembers the picked server per title (not in the demo)", () => {
    const t = twoCopies();
    const k = versionTitleKey(t.versions!);
    expect(k).toBe("imdb:tt0113277");
    expect(pickFile(t.versions!, rememberedVersion(k, false))).toBe(1); // nothing remembered: the 4K copy
    rememberVersion(k, serverChoiceKey(t.versions![0]), false);
    expect(rememberedVersion(k, false)).toBe("PLEX:" + t.versions![0].serverId);
    expect(pickFile(t.versions!, rememberedVersion(k, false))).toBe(0);
    expect(rememberedVersion(k, true)).toBeNull();
  });

  it("Details opens on the best copy, not the card's", () => {
    const root = document.createElement("div");
    document.body.appendChild(root);
    const app = new App(root, "?demo");
    app.reset({ el: document.createElement("div"), action: () => false });
    app.push(detailsScreen(app, twoCopies()));
    const chips = root.querySelectorAll(".vchip");
    expect(chips).toHaveLength(2);
    expect(chips[1].classList.contains("selected")).toBe(true);
    app.pop();
  });
});
