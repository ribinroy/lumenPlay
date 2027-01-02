/**
 * Subtitle text helpers: SRT → WebVTT (LG's <video> takes VTT <track>s) and a small cue parser
 * for the players that can't load a sidecar file (Samsung AVPlay only accepts a local file path,
 * so the app draws the cues itself; the demo has no media at all). Pure: unit-tested.
 */
export interface Cue { startMs: number; endMs: number; text: string }

// Every pattern here takes time in proportion to the text: the files come from subtitle sites, and a
// few KB of "{" or blank lines must not hold up the player.
const TIME = /(?:(\d{1,9}):)?(\d{1,2}):(\d{2})[,.](\d{1,3})/;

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

/**
 * Cues of an ASS / SSA file: its `[Events]` Dialogue lines (the `Format:` line says where Start,
 * End and Text are; Text is the rest of the line, commas and all). `\N` / `\n` break lines,
 * `\h` is a space, override blocks `{...}` go (cleanCue). Drawing commands (`{\p1}`) are skipped.
 */
export function parseAss(text: string): Cue[] {
  const out: Cue[] = [];
  let fields = ["layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text"];
  for (const raw of text.replace(/^\uFEFF/, "").replace(/\r\n?/g, "\n").split("\n")) {
    const line = raw.trim();
    const f = /^format\s*:(.*)$/i.exec(line);
    if (f) { fields = f[1].split(",").map((x) => x.trim().toLowerCase()); continue; }
    const d = /^dialogue\s*:(.*)$/i.exec(line);
    if (!d) continue;
    const ti = fields.indexOf("text"), si = fields.indexOf("start"), ei = fields.indexOf("end");
    if (ti < 0 || si < 0 || ei < 0) continue;
    const parts = d[1].split(",");
    if (parts.length < fields.length) continue;
    const body = parts.slice(ti).join(",");
    if (/(?:^|\})[^{}]*\{[^}]*\\p[1-9]/.test(body)) continue; // a vector drawing, not text
    const s = assMs(parts[si]), e = assMs(parts[ei]);
    const t = strip(body, /\{[^}]*\}/g, "}").replace(/\\[Nn]/g, "\n").replace(/\\h/g, " ").trim();
    if (s === null || e === null || e <= s || !t) continue;
    out.push({ startMs: s, endMs: e, text: t });
  }
  return out.sort((x, y) => x.startMs - y.startMs);
}

/** "0:01:02.50" (ASS: centiseconds) → ms. */
function assMs(t: string): number | null {
  const m = /^\s*(\d+):(\d{1,2}):(\d{1,2})(?:[.,](\d{1,3}))?\s*$/.exec(t);
  if (!m) return null;
  const frac = m[4] ? Number((m[4] + "00").slice(0, 3)) : 0;
  return ((Number(m[1]) * 60 + Number(m[2])) * 60 + Number(m[3])) * 1000 + frac;
}

/** Cues of a subtitle file whatever its text format (ASS / SSA by its Dialogue lines, else SRT / WebVTT). */
export function parseSubtitleText(text: string): Cue[] {
  return /^[^\S\r\n\u2028\u2029]*dialogue\s*:/im.test(text) && /^[^\S\r\n\u2028\u2029]*\[(events|script info)\]/im.test(text) ? parseAss(text) : parseCues(text);
}

/** SRT (or VTT) text → a WebVTT file. Formatting tags `<i> <b> <u>` stay; `{\an8}` and font tags go. */
export function srtToVtt(text: string): string {
  const cues = parseCues(text);
  return "WEBVTT\n\n" + cues.map((c) => `${vttTime(c.startMs)} --> ${vttTime(c.endMs)}\n${cleanCue(c.text)}`).join("\n\n") + "\n";
}

/** [t] without what [re] matches, looking no further than the last [end], the character a match ends with: past it none can. */
function strip(t: string, re: RegExp, end: string): string {
  const n = t.lastIndexOf(end) + 1;
  return t.slice(0, n).replace(re, "") + t.slice(n);
}

/** Drop SSA overrides and tags VTT doesn't know (keeps i / b / u). */
export function cleanCue(t: string): string {
  return strip(strip(t, /\{\\[^}]*\}/g, "}"), /<\/?(?!(?:i|b|u)>)[a-z][^>]*>/gi, ">").replace(/-->/g, "→");
}

/** Plain text of a cue for the app's own renderer (all tags stripped). */
export function plainCue(t: string): string {
  return strip(cleanCue(t), /<[^>]+>/g, ">");
}

/** The cues showing at [posMs] (binary search on start, then the overlaps). */
export function cuesAt(cues: Cue[], posMs: number): Cue[] {
  let lo = 0, hi = cues.length;
  while (lo < hi) { const mid = (lo + hi) >> 1; if (cues[mid].startMs <= posMs) lo = mid + 1; else hi = mid; }
  const out: Cue[] = [];
  for (let i = lo - 1; i >= 0 && i >= lo - 8; i--) if (cues[i].endMs > posMs) out.unshift(cues[i]);
  return out;
}
