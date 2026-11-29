import { describe, expect, it } from "vitest";
import { applyFieldHints, fieldHints, moveButtons, settingsBack, settingsLayout, touchMove } from "../src/mobile/settingsNav";

const cls = (...c: string[]) => ({ contains: (x: string) => c.indexOf(x) >= 0 });
const rows = (...keys: string[]) => keys.map((key) => ({ key, enabled: true }));

describe("Settings in mobile mode: list → detail", () => {
  it("phones stack list and section, tablets split them, desktops / TVs keep the TV layout", () => {
    expect(settingsLayout(cls())).toBe("tv");
    expect(settingsLayout(cls("m", "m-phone", "m-portrait"))).toBe("stack");
    expect(settingsLayout(cls("m", "m-phone", "m-landscape"))).toBe("stack");
    expect(settingsLayout(cls("m", "m-tablet", "m-portrait"))).toBe("split");
  });

  it("Back: section page → list → leave Settings (phones); pane → nav → leave (elsewhere)", () => {
    expect(settingsBack("stack", "detail", false)).toBe("list");
    expect(settingsBack("stack", "detail", true)).toBe("list");
    expect(settingsBack("stack", "list", true)).toBe("leave");
    expect(settingsBack("split", "detail", false)).toBe("nav");
    expect(settingsBack("split", "list", true)).toBe("leave");
    expect(settingsBack("tv", "list", false)).toBe("nav");
    expect(settingsBack("tv", "list", true)).toBe("leave");
  });
});

describe("Home rows editor: ▲ / ▼ by touch", () => {
  const r = rows("continue", "upnext", "recent");

  it("no ▲ on the first row, no ▼ on the last", () => {
    expect(moveButtons(r, "continue")).toEqual({ up: false, down: true });
    expect(moveButtons(r, "upnext")).toEqual({ up: true, down: true });
    expect(moveButtons(r, "recent")).toEqual({ up: true, down: false });
    expect(moveButtons(r, "missing")).toEqual({ up: false, down: false });
    expect(moveButtons(rows("only"), "only")).toEqual({ up: false, down: false });
  });

  it("a tap moves the row one place; at an end nothing changes", () => {
    expect(touchMove(r, "continue", 1)!.map((x) => x.key)).toEqual(["upnext", "continue", "recent"]);
    expect(touchMove(r, "recent", -1)!.map((x) => x.key)).toEqual(["continue", "recent", "upnext"]);
    expect(touchMove(r, "continue", -1)).toBeNull();
    expect(touchMove(r, "recent", 1)).toBeNull();
    expect(touchMove(r, "missing", 1)).toBeNull();
    expect(r.map((x) => x.key)).toEqual(["continue", "upnext", "recent"]); // never mutated
  });
});

describe("sign-in fields on a phone keyboard", () => {
  it("addresses get the URL keyboard, users / passwords autofill hints, keys no autofill", () => {
    expect(fieldHints("Server address", "192.168.0.20:8096", false, false)).toEqual({ type: "url", inputmode: "url", autocomplete: "url", enterkeyhint: "next" });
    expect(fieldHints("", "192.168.0.20:8096", false, true).inputmode).toBe("url");
    expect(fieldHints("User name", "user", false, false, "connect-emby")).toEqual({ type: "text", inputmode: "text", autocomplete: "section-connect-emby username", enterkeyhint: "next" });
    expect(fieldHints("Password", "password", true, true, "connect-emby")).toEqual({ type: "password", inputmode: "text", autocomplete: "section-connect-emby current-password", enterkeyhint: "go" });
    expect(fieldHints("API key", "32 characters", false, true)).toEqual({ type: "text", inputmode: "text", autocomplete: "off", enterkeyhint: "go" });
  });

  it("puts them on the input", () => {
    const input = document.createElement("input");
    applyFieldHints(input, fieldHints("Server address", "", false, true));
    expect(input.type).toBe("url");
    expect(input.getAttribute("inputmode")).toBe("url");
    expect(input.getAttribute("autocomplete")).toBe("url");
    expect(input.getAttribute("enterkeyhint")).toBe("go");
    expect(input.getAttribute("autocorrect")).toBe("off");
  });
});
