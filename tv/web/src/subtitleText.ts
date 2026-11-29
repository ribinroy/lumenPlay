/**
 * Subtitle text helpers: SRT → WebVTT (LG's <video> takes VTT <track>s) and a small cue parser
 * for the players that can't load a sidecar file (Samsung AVPlay only accepts a local file path,
 * so the app draws the cues itself; the demo has no media at all). Pure: unit-tested.
 */
export interface Cue { startMs: number; endMs: number; text: string }

const TIME = /(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{1,3})/;

function ms(t: string): number | null {
  const m = TIME.exec(t);
  if (!m) return null;
  const frac = (m[4] + "00").slice(0, 3);
  return ((Number(m[1] || 0) * 60 + Number(m[2])) * 60 + Number(m[3])) * 1000 + Number(frac);
}

function vttTime(v: number): string {
  const p = (n: number, w = 2) => { let s = String(n); while (s.length < w) s = "0" + s; return s; };
  return `${p(Math.floor(v / 3600000))}:${p(Math.floor(v / 60000) % 60)}:${p(Math.floor(v / 1000) % 60)}.${p(v % 1000, 3)}`;
}

/** Cues of an SRT or VTT file (blank-line separated blocks with a `-->` line). */
export function parseCues(text: string): Cue[] {
  const out: Cue[] = [];
  const blocks = text.replace(/^﻿/, "").replace(/\r\n?/g, "\n").split(/\n{2,}/);
  for (const b of blocks) {
    const lines = b.split("\n");
    const i = lines.findIndex((l) => l.indexOf("-->") >= 0);
    if (i < 0) continue;
    const [a, z] = lines[i].split("-->");
    const s = ms(a), e = ms(z);
    if (s === null || e === null || e <= s) continue;
    const body = lines.slice(i + 1).join("\n").trim();
    if (body) out.push({ startMs: s, endMs: e, text: body });
  }
  return out.sort((x, y) => x.startMs - y.startMs);
}

/** SRT (or VTT) text → a WebVTT file. Formatting tags `<i> <b> <u>` stay; `{\an8}` and font tags go. */
export function srtToVtt(text: string): string {
  const cues = parseCues(text);
  return "WEBVTT\n\n" + cues.map((c) => `${vttTime(c.startMs)} --> ${vttTime(c.endMs)}\n${cleanCue(c.text)}`).join("\n\n") + "\n";
}

/** Drop SSA overrides and tags VTT doesn't know (keeps i / b / u). */
export function cleanCue(t: string): string {
  return t.replace(/\{\\[^}]*\}/g, "").replace(/<\/?(?!(?:i|b|u)>)[a-z][^>]*>/gi, "").replace(/-->/g, "→");
}

/** Plain text of a cue for the app's own renderer (all tags stripped). */
export function plainCue(t: string): string {
  return cleanCue(t).replace(/<[^>]+>/g, "");
}

/** The cues showing at [posMs] (binary search on start, then the overlaps). */
export function cuesAt(cues: Cue[], posMs: number): Cue[] {
  let lo = 0, hi = cues.length;
  while (lo < hi) { const mid = (lo + hi) >> 1; if (cues[mid].startMs <= posMs) lo = mid + 1; else hi = mid; }
  const out: Cue[] = [];
  for (let i = lo - 1; i >= 0 && i >= lo - 8; i--) if (cues[i].endMs > posMs) out.unshift(cues[i]);
  return out;
}
