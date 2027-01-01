/**
 * `?demo` songs: every track is a little piece made here, from nothing but sine waves — a four-chord
 * pattern, a plucked line over it and a soft bass, in a key and a tempo of its own. So playing,
 * seeking, the next song and the volume can be heard without a server.
 */
import { khash, KRandom } from "../demoArt";

const RATE = 16_000;
const CHORDS = [[0, 5, 3, 4], [0, 3, 4, 3], [5, 3, 0, 4], [0, 2, 3, 4], [5, 4, 3, 4]];
const SCALES = [[0, 2, 4, 5, 7, 9, 11], [0, 2, 3, 5, 7, 8, 10], [0, 2, 3, 5, 7, 9, 10]];

interface Song { beat: number; rounds: number; root: number; scale: number[]; chords: number[]; rnd: KRandom }
function song(slug: string): Song {
  const rnd = new KRandom(khash(slug));
  const bpm = 76 + rnd.nextIntUntil(48);
  const beat = Math.round((RATE * 60) / bpm);
  const round = (beat * 16) / RATE;
  return { beat, rounds: Math.max(5, Math.round((75 + rnd.nextIntUntil(75)) / round)), root: 45 + rnd.nextIntUntil(8), scale: SCALES[rnd.nextIntUntil(3)], chords: CHORDS[rnd.nextIntUntil(CHORDS.length)], rnd };
}
/** How long the song of [slug] really is. */
export function demoLength(slug: string): number { const s = song(slug); return Math.round((s.beat * 16 * s.rounds * 1000) / RATE); }

/** The song of [slug] as a WAV file (16 kHz, mono). */
export function demoWav(slug: string): ArrayBuffer {
  const s = song(slug), n = s.beat * 16;
  const hz = (degree: number, octave: number): number => 440 * Math.pow(2, (s.root + 12 * octave + 12 * Math.floor(degree / 7) + s.scale[((degree % 7) + 7) % 7] - 69) / 12);
  const note = (out: Float32Array, at: number, len: number, f: number, vol: number, attack: number, decay: number, over: number): void => {
    const w = (2 * Math.PI * f) / RATE;
    for (let i = 0; i < len; i++) {
      const env = Math.min(1, i / attack) * Math.exp(-i / decay) * Math.min(1, (len - i) / 400);
      out[(at + i) % out.length] += vol * env * (Math.sin(w * i) + over * Math.sin(2 * w * i) + over * 0.4 * Math.sin(3 * w * i));
    }
  };
  const bed = new Float32Array(n), line = new Float32Array(n);
  s.chords.forEach((ch, bar) => {
    const at = bar * 4 * s.beat;
    [0, 2, 4].forEach((d) => note(bed, at, 4 * s.beat + 800, hz(ch + d, 1), 0.085, 3000, RATE * 3, 0.25));
    note(bed, at, 2 * s.beat, hz(ch, 0), 0.24, 200, RATE * 0.7, 0.3);
    note(bed, at + Math.round(2.5 * s.beat), Math.round(1.5 * s.beat), hz(ch, 0), 0.18, 200, RATE * 0.5, 0.3);
    for (let e = 0; e < 8; e++) if (s.rnd.nextFloat() < 0.72) note(line, at + Math.round((e * s.beat) / 2), s.beat * 2, hz(ch + [0, 2, 4, 7, 9][s.rnd.nextIntUntil(5)], 2), 0.15, 60, RATE * 0.28, 0.35);
  });
  const total = n * s.rounds, buf = new ArrayBuffer(44 + total * 2), v = new DataView(buf);
  const text = (at: number, t: string): void => { for (let i = 0; i < t.length; i++) v.setUint8(at + i, t.charCodeAt(i)); };
  text(0, "RIFF"); v.setUint32(4, 36 + total * 2, true); text(8, "WAVEfmt "); v.setUint32(16, 16, true); v.setUint16(20, 1, true); v.setUint16(22, 1, true);
  v.setUint32(24, RATE, true); v.setUint32(28, RATE * 2, true); v.setUint16(32, 2, true); v.setUint16(34, 16, true); text(36, "data"); v.setUint32(40, total * 2, true);
  const pcm = new Int16Array(buf, 44), fade = RATE * 3;
  for (let i = 0; i < total; i++) {
    const round = Math.floor(i / n), k = i % n;
    // the plucked line comes in after the first round and rests near the end
    const lead = round === 0 || round === s.rounds - 1 ? 0 : 1;
    const x = (bed[k] + lead * line[k]) * Math.min(1, i / 1200) * Math.min(1, (total - i) / fade);
    pcm[i] = Math.max(-1, Math.min(1, x)) * 32_000;
  }
  return buf;
}
