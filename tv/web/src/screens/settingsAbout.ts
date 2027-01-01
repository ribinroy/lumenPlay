/**
 * Settings → About's fixed parts (Android SettingsSections.aboutRows, UpdateRow.kt,
 * AboutCredits.kt): its rows, the update file type, the maker's QR code and the Diagnostics lines.
 */
import { VERSION } from "../app";
import { KIND_LABEL, type ServerKind } from "../model";
import { platform } from "../platform";
import { labelOf, P } from "../prefs";
import type { Health } from "../serverHealth";
import type { ServerConfig, Settings } from "../store";
import { h } from "../ui/dom";
import { svg } from "./settingsIcons";

/** The package a TV update comes as (GitHub release asset). */
export const UPDATE_EXT = platform === "tizen" ? "wgt" : "ipk";
/** When About last checked for an update (one quiet check a day). */
export const KEY_UPDATE_CHECK = "lumenplay.updateCheck";

export function tvName(): string { return platform === "webos" ? "LG webOS" : platform === "tizen" ? "Samsung Tizen" : "Browser"; }

/** Settings → About's rows after "Check for updates", in Android's order (aboutRows(), SettingsSections.kt). */
export const ABOUT_ROWS = ["version", "device", "licences", "trademarks", "privacy", "diagnostics"] as const;
export type AboutRow = typeof ABOUT_ROWS[number];
export const ABOUT_LICENCES_TITLE = "Open-source licences";

/** QR code of https://ribinroy.com (ECC M, 25×25), encoded offline: TVs rarely have a browser. */
const SITE_QR = [
  "1111111010101111101111111", "1000001001001100001000001", "1011101011101101001011101", "1011101010001110101011101",
  "1011101010100000001011101", "1000001010110110001000001", "1111111010101010101111111", "0000000001011010000000000",
  "0011111101000000010111101", "0101110011101010101010101", "1111011001001110000010001", "1001010000101000001110000",
  "1111011010110101101001011", "0101110011000111000001110", "0011011110110010100101101", "0100010100100010100011010",
  "1010011011110100111111110", "0000000000011000100011001", "1111111010011010101011001", "1000001011001111100010011",
  "1011101010101011111111011", "1011101010100110010101111", "1011101010001000101011101", "1000001001101110001011001",
  "1111111000111011001111111",
];

/** QR code of https://github.com/ribinroy/lumenPlay/releases/latest (ECC M, 33×33), encoded offline. */
const RELEASE_QR = [
  "111111100110001010111101001111111", "100000100010100100001110001000001", "101110101001001110100110001011101",
  "101110101000100000111010101011101", "101110101011001110111111001011101", "100000101100101001101000001000001",
  "111111101010101010101010101111111", "000000001010001010110101100000000", "101111100100111001000000001111100",
  "001001001001110011111101001101110", "011100100110111111000000100010110", "000111011110010011110110101011101",
  "111111100110001010001001010011011", "100111000100110101111001001000111", "101011111010111110101010011010110",
  "001110001011010100001100111011100", "100000100101011101001010110110001", "111111000000000000111001001101101",
  "110111110011110110101010110110110", "100101010000100100011110010111110", "100011110010110000110010110111010",
  "101100010100000111011101001101001", "101101110110011001000000010000110", "101110000000011010101110011111110",
  "100000101110010011000010111110010", "000000001000110011010001100010101", "111111100010110111001111101010110",
  "100000101101010011101101100011110", "101110101110001010011010111111011", "101110101101101100111001110010111",
  "101110101010011111101010001101100", "100000100110111100100110011011100", "111111101100011101000011100101010",
];

/** The maker credit's QR code (ribinroy.com). */
export const qr = (): HTMLElement => qrBox(SITE_QR);
/** The newest release's page: where a TV's package is. */
export const releaseQr = (): HTMLElement => qrBox(RELEASE_QR);

function qrBox(code: readonly string[]): HTMLElement {
  const n = code.length;
  let rects = "";
  for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) if (code[y].charAt(x) === "1") rects += `M${x} ${y}h1.02v1.02h-1.02z`;
  const box = h("div", { class: "qr" });
  box.appendChild(svg(`0 0 ${n} ${n}`, "qr-svg", `<path d="${rects}" fill="#0b0f18"/>`));
  return box;
}

/** Diagnostics: this TV, its video formats, the servers ([health]: their last check). */
export function diagnosticsLines(servers: readonly ServerConfig[], health: Partial<Record<ServerKind, Health>>, settings: Settings): Array<[string, string]> {
  const out: Array<[string, string]> = [];
  const chrome = /Chrome\/([\d.]+)/.exec(navigator.userAgent);
  out.push(["App", `LumenPlay ${VERSION} (TV web app)`], ["TV", tvName()], ["Browser engine", chrome ? `Chrome ${chrome[1]}` : navigator.userAgent.slice(0, 80)]);
  out.push(["Screen", `${screen.width}×${screen.height}${window.devicePixelRatio && window.devicePixelRatio !== 1 ? ` @ ${window.devicePixelRatio}×` : ""} · app canvas 1920×1080`]);
  const v = document.createElement("video");
  const can = (type: string) => {
    try {
      const ms = (window as unknown as { MediaSource?: { isTypeSupported(t: string): boolean } }).MediaSource;
      return (ms && ms.isTypeSupported(type)) || v.canPlayType(type) !== "";
    } catch { return false; }
  };
  const video = ([["H.264", 'video/mp4; codecs="avc1.640028"'], ["HEVC", 'video/mp4; codecs="hev1.1.6.L150.B0"'], ["VP9", 'video/webm; codecs="vp9"'], ["AV1", 'video/mp4; codecs="av01.0.08M.08"'], ["Dolby Vision", 'video/mp4; codecs="dvh1.05.06"']] as Array<[string, string]>)
    .filter((x) => can(x[1])).map((x) => x[0]);
  const audio = ([["AAC", 'audio/mp4; codecs="mp4a.40.2"'], ["AC3", 'audio/mp4; codecs="ac-3"'], ["E-AC3", 'audio/mp4; codecs="ec-3"'], ["Opus", 'audio/webm; codecs="opus"']] as Array<[string, string]>)
    .filter((x) => can(x[1])).map((x) => x[0]);
  out.push(["Video formats", video.join(", ") || "—"], ["Audio formats", audio.join(", ") || "—"]);
  out.push(["Player", platform === "tizen" ? "Samsung AVPlay" : "HTML5 <video> (the TV's pipeline)"]);
  const hidden = settings.hidden ?? [];
  for (const c of servers) {
    const hl = health[c.kind];
    const state = !hl || hl.checking ? "checking…" : hl.reachable ? `reachable${hl.libraries != null ? ` · ${hl.libraries} libraries` : ""}` : "not reachable";
    out.push([KIND_LABEL[c.kind], `${c.serverName} · ${c.baseUrl} · ${state}${hidden.indexOf(c.kind) >= 0 ? " · hidden" : ""}`]);
  }
  if (!servers.length) out.push(["Servers", "None connected"]);
  out.push(["Screensaver", labelOf(settings, P.SCREENSAVER)]);
  return out;
}
