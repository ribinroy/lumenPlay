/** Lyrics as the servers hand them out (LRC or plain text files, Jellyfin's and Plex's own lists), and which line is on. Pure. */
export interface LyricLine { /** When it starts, ms; 0 in plain lyrics. */ at: number; text: string }
export interface Lyrics { timed: boolean; lines: LyricLine[] }

type O = Record<string, unknown>;
const MAX_LINES = 1000;
const list = (v: unknown): O[] => (Array.isArray(v) ? (v as O[]).filter((x) => !!x && typeof x === "object") : v && typeof v === "object" ? [v as O] : []);
const num = (v: unknown): number | null => { const n = typeof v === "number" ? v : typeof v === "string" && v.trim() ? Number(v) : NaN; return isFinite(n) ? n : null; };

/** What lyrics sites put between the lines: a web address, or one of their set phrases. */
const ADDRESS = /https?:\/\/|\bwww\.|[a-z0-9-]{2,}\.(?:com|net|org|info|biz|ru|de|io|tv)(?![a-z0-9])/i;
const ADVERT = /rentanadviser|megalobiz|opensubtitles|musixmatch|advertise your (?:product|brand)|not for commercial use|^\W*(?:synced|synchroni[sz]ed|subtitles?|subtitled|lyrics (?:provided|powered|licensed)) (?:& corrected )?by\b/i;

/** Null when no line has a word in it. Blank lines: one in a row, none at the ends; an advert is one. */
function made(timed: boolean, raw: LyricLine[]): Lyrics | null {
  const lines = raw.map((l) => ({ at: Math.max(0, Math.round(l.at)), text: ADDRESS.test(l.text) || ADVERT.test(l.text) ? "" : l.text.trim() }));
  if (timed) lines.sort((a, b) => a.at - b.at);
  const out = lines.filter((l, i) => l.text || (i > 0 && lines[i - 1].text)).slice(0, MAX_LINES);
  while (out.length && !out[out.length - 1].text) out.pop();
  return out.some((l) => l.text) ? { timed, lines: out } : null;
}

const STAMP = /^\s*\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]/;
/** An .lrc file, or any other text: that is plain lyrics, line by line. */
export function fromText(text: string): Lyrics | null {
  const timed: LyricLine[] = [], plain: LyricLine[] = [];
  let offset = 0;
  for (const row of text.replace(/^\ufeff/, "").split(/\r\n|\r|\n/)) {
    const tag = /^\s*\[([a-z#]+):([^\]]*)\]\s*$/i.exec(row);
    if (tag) { if (tag[1].toLowerCase() === "offset") offset = num(tag[2]) || 0; continue; }
    const at: number[] = [];
    let rest = row, m = STAMP.exec(rest);
    for (; m; m = STAMP.exec(rest)) { at.push((Number(m[1]) * 60 + Number(m[2])) * 1000 + (m[3] ? Number(`0.${m[3]}`) * 1000 : 0)); rest = rest.slice(m[0].length); }
    const words = rest.replace(/<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>/g, "").replace(/\s+/g, " ");
    for (const t of at) timed.push({ at: t, text: words });
    plain.push({ at: 0, text: words });
  }
  // a positive offset brings the lines forward
  return timed.length ? made(true, timed.map((l) => ({ at: l.at - offset, text: l.text }))) : made(false, plain);
}

const TICKS = 10_000;
/** Jellyfin's LyricDto: Start in ticks, none in plain lyrics. */
export function fromJellyfin(o: unknown): Lyrics | null {
  const d = (o || {}) as O, rows = list(d.Lyrics);
  const offset = (num(((d.Metadata || {}) as O).Offset) || 0) / TICKS;
  const text = (x: O): string => (typeof x.Text === "string" ? x.Text : "");
  const timed = rows.filter((x) => num(x.Start) !== null);
  // all at 0 is no timing
  if (timed.some((x) => (num(x.Start) as number) > 0)) return made(true, timed.map((x) => ({ at: (num(x.Start) as number) / TICKS - offset, text: text(x) })));
  return made(false, rows.map((x) => ({ at: 0, text: text(x) })));
}

/** What a Plex lyric stream answers: the file itself, or Plex's list of lines made of spans. Tolerant: only tried on fakes. */
export function fromPlex(body: string): Lyrics | null {
  if (!/^\s*\{/.test(body)) {
    if (!/^\s*</.test(body)) return fromText(body);
    const doc = new DOMParser().parseFromString(body, "text/xml"), rows = doc.querySelectorAll("Line"), out: O[] = [];
    for (let i = 0; i < rows.length; i++) {
      const spans = rows[i].querySelectorAll("Span"), s: O[] = [];
      for (let k = 0; k < spans.length; k++) s.push({ text: spans[k].getAttribute("text"), startOffset: spans[k].getAttribute("startOffset") });
      out.push({ Span: s, startOffset: rows[i].getAttribute("startOffset") });
    }
    return fromLines(out);
  }
  try {
    const o = JSON.parse(body) as O, c = (o.MediaContainer || o) as O;
    return fromLines(([] as O[]).concat(...list(c.Lyrics).map((l) => list(l.Line))));
  } catch { return null; }
}
function fromLines(rows: O[]): Lyrics | null {
  const lines = rows.map((r) => {
    const spans = list(r.Span);
    const text = spans.length ? spans.map((s) => (typeof s.text === "string" ? s.text : "")).join("") : typeof r.text === "string" ? r.text : "";
    return { at: num(r.startOffset) ?? (spans[0] ? num(spans[0].startOffset) : null), text };
  });
  const timed = lines.filter((l) => l.at !== null && l.at > 0).length > 0;
  return made(timed, lines.filter((l) => !timed || l.at !== null).map((l) => ({ at: timed ? (l.at as number) : 0, text: l.text })));
}

/** The line being sung at [ms]; -1 before the first. */
export function lineAt(l: Lyrics, ms: number): number {
  if (!l.timed) return -1;
  let a = 0, b = l.lines.length;
  while (a < b) { const m = (a + b) >> 1; if (l.lines[m].at <= ms) a = m + 1; else b = m; }
  return a - 1;
}
/** How long from [ms] until the line changes; null = never again. */
export function untilNext(l: Lyrics, ms: number): number | null {
  const next = l.timed ? l.lines[lineAt(l, ms) + 1] : undefined;
  return next ? Math.max(0, next.at - ms) : null;
}
