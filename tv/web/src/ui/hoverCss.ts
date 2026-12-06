/**
 * Browser build (vite.config.ts): every `.focused` style also applies to `.hover`, so a mouse
 * hover (ui/pointer.ts web rules: hover highlights, never focuses) looks exactly like the
 * remote's focus did — without a second set of hand-kept hover styles. The TV builds don't run
 * this (their CSS stays byte-for-byte as before). Pure: unit-tested.
 */

const FOCUSED = /\.focused(?![\w-])/;

/** Split a selector list on its top-level commas (not those inside `:not(…)` and the like). */
function splitSelectors(list: string): string[] {
  const out: string[] = [];
  let depth = 0;
  let start = 0;
  for (let i = 0; i < list.length; i++) {
    const c = list[i];
    if (c === "(" || c === "[") depth++;
    else if (c === ")" || c === "]") depth--;
    else if (c === "," && depth === 0) { out.push(list.slice(start, i)); start = i + 1; }
  }
  out.push(list.slice(start));
  return out;
}

/** [css] with a `.hover` copy of each selector that styles `.focused` (never one under `:not(…)`). */
export function mirrorFocused(css: string): string {
  const plain = css.replace(/\/\*[\s\S]*?\*\//g, "");
  if (!FOCUSED.test(plain)) return css;
  return plain.replace(/(?<=^|[{};])([^{};]+)\{/g, (whole, prelude: string) => {
    const p = prelude.trim();
    if (!p || p[0] === "@" || !FOCUSED.test(p)) return whole;
    const sels = splitSelectors(p);
    const extra = sels.filter((s) => FOCUSED.test(s) && !/:not\([^)]*\.focused/.test(s))
      .map((s) => s.replace(/\.focused(?![\w-])/g, ".hover").trim());
    return extra.length ? `${prelude.slice(0, prelude.indexOf(p))}${p}, ${extra.join(", ")} {` : whole;
  });
}
