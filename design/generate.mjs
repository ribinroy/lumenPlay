#!/usr/bin/env node
// LumenPlay design tokens → platform files. Plain Node (>= 18), no dependencies.
//
//   node design/generate.mjs              write the generated files into the repo
//   node design/generate.mjs --out <dir>  write them under <dir> instead (same relative paths)
//   node design/generate.mjs --check      exit 1 if the committed files are stale
//
// Outputs (committed, never edited by hand):
//   app/src/main/java/com/ribin/lumenplay/ui/theme/LumenTokens.kt   (dp / sp as in tokens.json)
//   tv/web/src/styles/tokens.css                                     (TV ×2 px, mobile ×1 px)
import { mkdirSync, readFileSync, writeFileSync, existsSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "..");
export const OUTPUTS = {
  kotlin: "app/src/main/java/com/ribin/lumenplay/ui/theme/LumenTokens.kt",
  css: "tv/web/src/styles/tokens.css",
};
/** Web TV stage = the 960×540 Android canvas at 1920×1080. */
const TV_SCALE = 2;
const HEADER = "GENERATED — edit design/tokens.json, then run `node design/generate.mjs`. Do not edit by hand.";

// ── helpers ──
const pascal = (k) => k[0].toUpperCase() + k.slice(1);
const kebab = (k) => k.replace(/[A-Z]/g, (c) => "-" + c.toLowerCase());
const entries = (o) => Object.entries(o).filter(([k]) => !k.startsWith("_"));

function rgba(hex) {
  const m = /^#([0-9a-fA-F]{6})([0-9a-fA-F]{2})?$/.exec(hex);
  if (!m) throw new Error(`bad colour ${hex} (use #RRGGBB or #RRGGBBAA)`);
  const n = parseInt(m[1], 16);
  return { r: n >> 16, g: (n >> 8) & 255, b: n & 255, a: m[2] ? parseInt(m[2], 16) : 255, rgb: m[1].toUpperCase(), alpha: (m[2] ?? "FF").toUpperCase() };
}
/** CSS number: no trailing zeros, no leading zero (".72"), like the hand-written styles. */
function num(v) {
  const s = String(Math.round(v * 1000) / 1000);
  return s.replace(/^(-?)0\./, "$1.");
}
function cssColor(hex) {
  const c = rgba(hex);
  if (c.a === 255) return "#" + c.rgb.toLowerCase();
  return `rgba(${c.r}, ${c.g}, ${c.b}, ${num(Math.round((c.a / 255) * 100) / 100)})`;
}
const ktColor = (hex) => { const c = rgba(hex); return `Color(0x${c.alpha}${c.rgb})`; };
const ktFloat = (v) => `${v}f`;
function ktDp(v) { return v < 0 ? `(${v}).dp` : `${v}.dp`; }
const bezierCss = (p) => `cubic-bezier(${p.map(num).join(", ")})`;
const bezierKt = (p) => `CubicBezierEasing(${p.map(ktFloat).join(", ")})`;
function resolveColor(t, ref) { return ref.startsWith("#") ? ref : (t.color[ref] ?? (() => { throw new Error(`unknown colour ${ref}`); })()); }

/** Card keys that are plain numbers (scales / alphas), not dp. */
const UNITLESS = new Set(["focusScale", "pressScale", "rowDim", "maxShortSide"]);

// ── Kotlin ──
export function renderKotlin(t) {
  const L = [];
  L.push(`// ${HEADER}`);
  L.push("package com.ribin.lumenplay.ui.theme");
  L.push("");
  L.push("import androidx.compose.animation.core.CubicBezierEasing");
  L.push("import androidx.compose.runtime.Immutable");
  L.push("import androidx.compose.ui.graphics.Color");
  L.push("import androidx.compose.ui.unit.Dp");
  L.push("import androidx.compose.ui.unit.dp");
  L.push("");
  L.push("/** Raw design tokens (design/tokens.json). Use them through Theme.kt (LumenColors, LumenType, Motion, Grid). */");
  L.push("object LumenTokens {");
  L.push("    @Immutable class ShadowToken(val color: Color, val y: Float, val blur: Float)");
  L.push("    /** [size] / [letterSpacing] in sp, [weight] 100…900. */");
  L.push("    @Immutable class TypeToken(val size: Float, val weight: Int, val color: Color, val letterSpacing: Float?, val shadow: ShadowToken?)");
  L.push("    @Immutable class SpringToken(val dampingRatio: Float, val stiffness: Float)");
  L.push("    @Immutable class TouchDims(val gutter: Dp, val cardGap: Dp, val posterW: Dp, val posterH: Dp, val landW: Dp, val landH: Dp, val backdropH: Dp)");
  L.push("");
  L.push("    object Colors {");
  for (const [k, v] of entries(t.color)) L.push(`        val ${pascal(k)} = ${ktColor(v)}`);
  L.push("    }");
  L.push("");
  L.push("    object Shadows {");
  for (const [k, s] of entries(t.shadow)) L.push(`        val ${pascal(k)} = ShadowToken(${ktColor(s.color)}, ${ktFloat(s.y)}, ${ktFloat(s.blur)})`);
  L.push("    }");
  L.push("");
  L.push("    object Type {");
  for (const [k, s] of entries(t.type)) {
    const col = s.color.startsWith("#") ? ktColor(s.color) : `Colors.${pascal(s.color)}`;
    const ls = s.letterSpacing == null ? "null" : ktFloat(s.letterSpacing);
    const sh = s.shadow ? `Shadows.${pascal(s.shadow)}` : "null";
    L.push(`        val ${pascal(k)} = TypeToken(${ktFloat(s.size)}, ${s.weight}, ${col}, ${ls}, ${sh})`);
  }
  L.push("    }");
  L.push("");
  L.push("    object Radius {");
  for (const [k, v] of entries(t.radius)) L.push(`        val ${pascal(k)} = ${ktDp(v)}`);
  L.push("    }");
  L.push("");
  L.push("    object Spacing {");
  for (const [k, v] of entries(t.spacing)) L.push(`        val ${pascal(k)} = ${ktDp(v)}`);
  L.push("    }");
  L.push("");
  L.push("    /** Durations in ms. */");
  L.push("    object Duration {");
  for (const [k, v] of entries(t.motion.duration)) L.push(`        const val ${pascal(k)} = ${v}`);
  L.push("    }");
  L.push("");
  L.push("    object Easing {");
  for (const [k, v] of entries(t.motion.easing)) L.push(`        val ${pascal(k)} = ${bezierKt(v)}`);
  L.push("    }");
  L.push("");
  L.push("    object Spring {");
  for (const [k, s] of entries(t.motion.spring)) L.push(`        val ${pascal(k)} = SpringToken(${ktFloat(s.dampingRatio)}, ${ktFloat(s.stiffness)})`);
  L.push("    }");
  L.push("");
  L.push("    object Card {");
  for (const [k, v] of entries(t.card)) L.push(UNITLESS.has(k) ? `        const val ${pascal(k)} = ${ktFloat(v)}` : `        val ${pascal(k)} = ${ktDp(v)}`);
  L.push("    }");
  L.push("");
  L.push("    object Phone {");
  for (const [k, v] of entries(t.phone)) {
    if (typeof v === "number") L.push(UNITLESS.has(k) ? `        const val ${pascal(k)} = ${v}` : `        val ${pascal(k)} = ${ktDp(v)}`);
    else L.push(`        val ${pascal(k)} = TouchDims(${["gutter", "cardGap", "posterW", "posterH", "landW", "landH", "backdropH"].map((f) => `${f} = ${ktDp(v[f])}`).join(", ")})`);
  }
  L.push("    }");
  L.push("}");
  return L.join("\n") + "\n";
}

// ── CSS ──
export function renderCss(t) {
  const px = (v) => `${num(v * TV_SCALE)}px`;
  const L = [];
  L.push(`/* ${HEADER}`);
  L.push("   TV (:root): Android dp × 2 on the 1920×1080 stage. Mobile (html.m): real px = Android dp × 1. */");
  L.push(":root {");
  L.push("  /* colours (--c-*-rgb: for rgba(var(--c-accent-rgb), .5)) */");
  for (const [k, v] of entries(t.color)) {
    const c = rgba(v);
    L.push(`  --c-${kebab(k)}: ${cssColor(v)};` + (c.a === 255 ? ` --c-${kebab(k)}-rgb: ${c.r}, ${c.g}, ${c.b};` : ""));
  }
  L.push("  /* text shadows (px on both: Compose Shadow offsets / blur are pixels, not dp) */");
  for (const [k, s] of entries(t.shadow)) L.push(`  --shadow-${kebab(k)}: 0 ${num(s.y)}px ${num(s.blur)}px ${cssColor(s.color)};`);
  L.push("  /* type scale */");
  for (const [k, s] of entries(t.type)) {
    const n = kebab(k);
    let line = `  --t-${n}-size: ${px(s.size)}; --t-${n}-weight: ${s.weight}; --t-${n}-color: ${cssColor(resolveColor(t, s.color))};`;
    if (s.letterSpacing != null) line += ` --t-${n}-ls: ${px(s.letterSpacing)};`;
    L.push(line);
  }
  L.push("  /* radii */");
  L.push("  " + entries(t.radius).map(([k, v]) => `--r-${kebab(k)}: ${px(v)};`).join(" "));
  L.push("  /* spacing */");
  L.push("  " + entries(t.spacing).map(([k, v]) => `--s-${kebab(k)}: ${px(v)};`).join(" "));
  L.push("  /* motion */");
  L.push("  " + entries(t.motion.duration).map(([k, v]) => `--d-${kebab(k)}: ${num(v / 1000)}s;`).join(" "));
  for (const [k, v] of entries(t.motion.easing)) L.push(`  --${kebab(k)}: ${bezierCss(v)};`);
  for (const [k, s] of entries(t.motion.spring)) L.push(`  --spring-${kebab(k)}-d: ${num(s.css.duration / 1000)}s; --spring-${kebab(k)}-e: ${bezierCss(s.css.easing)};`);
  L.push("  /* cards */");
  L.push("  " + entries(t.card).map(([k, v]) => `--card-${kebab(k)}: ${UNITLESS.has(k) ? num(v) : px(v)};`).join(" "));
  L.push("}");
  // touch layouts: real px. Classes from src/mobile/mode.ts.
  const touch = (sel, d) => `${sel} { --tok-m-gutter: ${d.gutter}px; --tok-m-card-gap: ${d.cardGap}px; --tok-m-pw: ${d.posterW}px; --tok-m-ph: ${d.posterH}px; --tok-m-lw: ${d.landW}px; --tok-m-lh: ${d.landH}px; --tok-m-backdrop-h: ${d.backdropH}px; }`;
  L.push("");
  L.push("/* touch layouts (Android ui/phone Dims) — base.css maps them onto --m-* */");
  L.push(`html.m { --tok-m-tabbar: ${t.phone.tabBarH}px; }`);
  L.push(touch("html.m", t.phone.portrait));
  L.push(touch("html.m-phone.m-landscape", t.phone.landscape));
  L.push(touch("html.m-tablet", t.phone.tablet));
  L.push(touch("html.m-tablet.m-landscape", t.phone.tabletLandscape));
  return L.join("\n") + "\n";
}

export function render(tokens) {
  return { [OUTPUTS.kotlin]: renderKotlin(tokens), [OUTPUTS.css]: renderCss(tokens) };
}

function main(argv) {
  const tokens = JSON.parse(readFileSync(join(ROOT, "design/tokens.json"), "utf8"));
  const files = render(tokens);
  if (argv.includes("--check")) {
    const stale = Object.entries(files).filter(([p, s]) => !existsSync(join(ROOT, p)) || readFileSync(join(ROOT, p), "utf8") !== s).map(([p]) => p);
    if (stale.length) { console.error(`stale generated files (run node design/generate.mjs):\n  ${stale.join("\n  ")}`); process.exit(1); }
    console.log("generated files are up to date");
    return;
  }
  const i = argv.indexOf("--out");
  const out = i >= 0 ? resolve(argv[i + 1]) : ROOT;
  for (const [p, s] of Object.entries(files)) {
    mkdirSync(dirname(join(out, p)), { recursive: true });
    writeFileSync(join(out, p), s);
    console.log("wrote " + join(out, p));
  }
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) main(process.argv.slice(2));
