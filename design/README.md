# Design tokens

`design/tokens.json` is the **one source of design values** for every LumenPlay surface:

| Surface | Generated file | Units |
|---|---|---|
| Android TV + phone/tablet (Compose) | `app/src/main/java/com/ribin/lumenplay/ui/theme/LumenTokens.kt` | dp / sp as written |
| Web TV (`tv/web`, 1920×1080 stage) | `tv/web/src/styles/tokens.css` `:root` | **dp × 2** px |
| Web mobile (`tv/web`, `html.m`) | `tv/web/src/styles/tokens.css` `html.m*` | **dp × 1** px |

## The rule

1. **Android is the reference.** When the two apps disagree, the web follows Android.
2. Never hard-code a colour, duration, easing, radius or card size that exists as a token —
   use `LumenColors` / `LumenType` / `Motion` / `Grid` / `LumenTokens` in Kotlin and
   `var(--c-…)`, `var(--d-…)`, `var(--ease-out)`, `var(--r-…)`, `var(--card-…)` in CSS.
   A new shared value goes into `tokens.json` first.
3. To change a value: edit `tokens.json`, run `node design/generate.mjs`, commit all three files.
   Never edit the generated files by hand.
4. `tv/web/test/designTokens.test.ts` re-generates into a temp dir and fails if the committed
   files are stale (CI's web test job runs it). `node design/generate.mjs --check` does the same.

## Naming

- Colours `--c-<name>` (+ `--c-<name>-rgb` triplet for opaque colours: `rgba(var(--c-accent-rgb), .6)`).
- Type `--t-<style>-size|weight|color|ls`, radii `--r-*`, spacing `--s-*`, durations `--d-*`,
  easings `--ease-out` / `--ease-in`, spring approximations `--spring-<name>-d|e`, cards `--card-*`.
- Touch layouts: `--tok-m-*`, mapped onto the mobile CSS's own `--m-*` variables in
  `tv/web/src/styles/mobile/base.css`.
- Text-shadow offsets/blur are pixels on Android (Compose `Shadow`), so they are **not** ×2.
- Springs exist only on Android; the web uses each spring's `css` duration + cubic-bezier.
