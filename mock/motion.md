# LumenPlay — Motion spec

The animation language for the real app. Same family as LumenTV (same springs where a
LumenTV equivalent exists), tuned to stay at 60 fps on the waipu stick (Android 11, 2 GB).
Live reference: `motion-demo.html` (open in Chrome, it loops on its own).

## Ground rules (2 GB stick)
- Animate **only `graphicsLayer` properties** — `scaleX/Y`, `translationX/Y`, `alpha`. Never
  animate layout size, padding, corner radius, or text size of anything inside a lazy list.
- **No runtime blur.** Ambient glow = pre-blurred radial gradients (`Brush.radialGradient`), the
  details backdrop = a downscaled image. No `RenderEffect` blur on scroll or focus paths.
- No external glow / shadow on focused cards (it gets clipped and costs overdraw). Focus = zoom +
  rim + ambient tint, nothing else.
- Springs for anything the user drives (focus, press, scroll); tweens for things that just
  happen (fades, cross-fades, reveals).
- Interruptible everywhere: every animation is a target-based `animate*AsState` /
  `Animatable.animateTo`, so a fast D-pad press retargets instead of queuing.
- Respect `animator_duration_scale` (Compose does). If it is 0, the app is still usable — every
  state has a correct resting frame.
- Canvas is the fixed **960 × 540 dp** design, scaled to the screen; all values below are dp.

## Tokens
| Token | Value | Used for |
|---|---|---|
| `springFocus` | `spring(dampingRatio = 0.7f, stiffness = 1100f)` | card zoom (≈ LumenTV `PosterCard`) |
| `springPress` | `spring(dampingRatio = 0.6f, stiffness = 1100f)` | buttons / pills focus pop |
| `springRow` | `spring(dampingRatio = 0.9f, stiffness = 700f)` | horizontal + vertical row scroll |
| `springLift` | `spring(dampingRatio = 0.75f, stiffness = 900f)` | settings rows, reorder lift |
| `springSize` | `spring(dampingRatio = 0.85f, stiffness = 500f)` | card width settling to art aspect |
| `easeOut` | `CubicBezierEasing(0.22f, 1f, 0.36f, 1f)` (power3-out) | entrances, reveals |
| `easeIn` | `CubicBezierEasing(0.4f, 0f, 1f, 1f)` | exits |
| `t-fast` | 120 ms | rim fade, badge fade |
| `t-ui` | 180–230 ms | details swap, OSD, page transitions |
| `t-reveal` | 450 ms | poster fade + zoom |
| `t-ambient` | 420 ms (colour) + 17–29 s drift loops | ambient glow |

## 1. Focus on a card
- **Zoom** 1.0 → **1.1×** with `springFocus`. Pivot = centre (row padding already leaves room).
- **Rim**: 1.5 dp white @ 95 % alpha, `alpha` tween **120 ms** linear in, 120 ms out.
  No frosted/whitish overlay, no glow.
- **Source badge** (13 dp, top-right) fades out with the rim (`alpha = 1 − rimAlpha`), so it is
  hidden on the focused card and fades back on blur.
- **Unfocus** uses the same spring, so a quick left/right reads as one fluid hand-off: the old
  card shrinks while the new one grows (both ~140 ms to settle visually).
- **Chime**: LumenTV's nav sound plays **only for user D-pad moves** (last user key ≤ 400 ms ago),
  fired **before** the scroll animation starts; never on launch, data load, resume or
  programmatic focus restore. SoundPool, 4 streams.

## 2. Row scrolling (horizontal) — left-anchored
- The focused card is **pinned to the left anchor** (x = 48 dp, unscaled edge):
  `LaunchedEffect(focusedIndex) { listState.animateScrollToItem(focusedIndex) }` with
  `springRow`. Never compute "columns"/pages from a card width — widths vary with art aspect.
- Cards left of the anchor slide under a **left-edge fade**: drawn as an alpha mask on the row
  (`drawWithContent` + `BlendMode.DstIn`, gradient 0→1 over x 14–36 dp) so it works over the
  ambient glow. The zoomed focused card's edge (≈ 38 dp) is always clear of it.
- At the end of a row the anchor releases and the highlight drifts right (no empty space).
- Holding the D-pad (key repeat): the scroll target retargets every repeat; the spring never
  completes until release — continuous glide, no stepping. Chime throttled to ≥ 90 ms apart.

## 3. Row-to-row (vertical)
- Home is a column of independent carousels. **Up/Down moves focus between rows; the focused
  row slides to one consistent anchor line** (row heading at y = 192 dp, directly under the
  details block). `springRow` on the column's scroll — `animateScrollToItem(rowIndex)` with a
  fixed offset.
- Each row **remembers its own focused index**; coming back to a row restores that card (no
  jump to item 0).
- Rows above the anchor slide up under the details block and fade (alpha 1 → 0 over the
  last 24 dp, a mask, not per-item alpha).
- Focused row's heading: alpha 0.5 → 1.0, 180 ms. Other rows' cards rest at alpha 0.72
  (180 ms tween) — dimmed, not blurred.
- Next row peeks ~24 dp at the bottom with a 40 dp gradient, hinting there is more.

## 4. Details block (top of Home)
- Swaps when focus lands on a new card — **cross-fade + 12 dp slide in the direction of travel**
  (moving right → new text enters from the right, old exits left; up/down rows → vertical).
  In: `slideIn(230 ms) + fadeIn(190 ms)`; out: `slideOut(170 ms) + fadeOut(130 ms)`
  (identical to LumenTV `Feature`). `AnimatedContent` keyed on item id.
- **Debounce 90 ms** during key-repeat: while the user is gliding, only the card zoom runs; the
  details settle when the glide stops (saves recomposition on the stick).
- Title is `maxLines = 1` with ellipsis — the block height never changes, nothing below moves.
- Progress bar animates its fill 0 → value with `easeOut` 300 ms on first appearance only.

## 5. Ambient colour
- Background tint = the focused card's dominant colour (Palette on a 48 × 48 sample, off the
  main thread). Colour cross-fade **420 ms** linear (LumenTV value).
- Three pre-blurred blobs drift on independent loops (≈ 17 s / 23 s / 29 s, reverse repeat,
  translate ≤ 11 % + scale 0.92–1.14). Purely transform-based; one `graphicsLayer` each.
- When the user glides fast, ambient retargets at most every 250 ms (no strobing).

## 6. Poster reveal
- Shimmer placeholder (1100 ms sweep loop) until the bitmap is decoded.
- Then **fade 0 → 1 + zoom 1.08 → 1.0, 450 ms** (`easeOut`). Never a hard pop.
- Card width settles to the real art aspect with `springSize` if it differs from the hint.
- Rows entering for the first time stagger their cards 30 ms apart (max 6 cards; the rest
  appear together) — translateY 8 dp → 0 + alpha.

## 7. Page transitions
| From → To | Motion |
|---|---|
| Home → Details | Backdrop fades in 230 ms while scaling 1.04 → 1.0; text column enters with 16 dp slide-up + fade, 40 ms after the backdrop; Home fades out 150 ms. Primary button gets focus immediately (no wait for the animation). |
| Details → Player | Everything fades to black 180 ms (`easeIn`); player surface fades up when the first frame renders. No zoom — the video is the hero. |
| Back (any) | Reverse of the forward motion at 0.8× duration. Focus is restored to the card that opened the page, with its zoom already at 1.1 (no re-pop). |
| Home ↔ Settings | Cross-fade 200 ms + 24 dp horizontal slide (Settings enters from the right). |
| Top nav tab | Content cross-fade 180 ms; the active-dot indicator slides between tabs with `springPress`. |

## 8. Buttons, pills, chips
- Focus: scale 1.0 → **1.06** (`springPress`), fill animates to white / text to near-black
  over 110 ms. Version chips & settings rows use **1.012×** + 2 dp accent border (LumenTV
  SettingsActivity values).
- **Press (OK down)**: scale to 0.96 in 70 ms, release springs back to the focused 1.06 with
  `springPress`. The action fires on key-up.
- Long-press (≥ 450 ms, timed manually — `combinedClickable` is hijacked on the stick):
  at 300 ms a subtle scale 1.06 → 1.03 "charge" cue; at 450 ms the menu/move mode opens.

## 9. Player OSD
- **Show** (any key while playing): bottom gradient + controls fade in 180 ms and rise 12 dp;
  top title fades in 180 ms. **Hide**: after 4 s idle, fade out 300 ms (`easeIn`), no slide.
- Scrubber focused: track height 4 → 6 dp, knob 0 → 16 dp (`springPress`); trick-play
  thumbnail fades in 120 ms and **follows the knob with `springRow`** (never clamped jumps).
- Seek with Left/Right: one step per press; rapid taps (≤ 600 ms apart, same direction) double
  the step every 4 presses (10 s ×4, 20 s ×4, 40 s ×4, … up to 5 min; core `TapSeek`); a held key repeats the step 4×/s, and only after **3 s of holding** accelerates
  (30 s doubling every 1.25 s; core `SeekRamp` / `SeekHold`). Release or the other direction
  resets it. The knob moves with `springRow`; the video seeks only on release / 400 ms idle.
- Play/Pause: icon morphs via cross-fade + rotate 90° over 160 ms. A centred translucent
  glyph pulses once (scale 0.9 → 1.15, alpha 0.8 → 0, 450 ms) when toggled with OSD hidden.
- Track picker sheet (audio / subtitles): slides up 24 dp + fades in 200 ms over a 60 %
  black scrim; selection check animates scale 0 → 1 with `springPress`.

## 10. Settings
- Left-nav selection: the 3 dp accent bar slides between items with `springLift`; the
  content pane cross-fades 180 ms with a 12 dp vertical slide in the direction of travel.
- Rows: focus = `springLift` to 1.012× + accent border fade 120 ms.
- **Toggle**: thumb slides with `springPress`; track colour cross-fades 160 ms (grey → green);
  the row gives a 1.012 → 1.0 tick.
- **Reorder (Home screen rows)**: hold OK → the row **lifts** (scale 1.03, translateX +6 dp,
  shadow alpha 0 → 0.5, `springLift`). ▲/▼ swaps with the neighbour: both rows animate their
  `translationY` to the new slot with `springRow` (`Modifier.animateItem()` in the LazyColumn),
  index numbers cross-fade. OK drops: scale back to 1.0 with `springLift`; Back cancels and the
  row springs to its original slot. The mini Home preview updates live with the same spring.
- Add row sheet: slides in from the right 230 ms; new row inserts with `animateItem` +
  fade 200 ms.

## 11. Quick connect (onboarding + Settings → Servers)
- Code appears with each character dropping in (translateY −10 dp → 0 + fade), **35 ms
  stagger**, 220 ms each (`easeOut`). A new code (expiry / "Get new codes") flips the old
  characters out (fade + 6 dp up, 120 ms) before the new ones drop in.
- Waiting spinner: 900 ms linear rotation (a single arc — cheap). Expiry countdown ticks
  without animation.
- **Success**: code tiles fade + scale to 0.9 (150 ms) → green ring draws (stroke dash, 260 ms
  `easeOut`) → check mark draws (200 ms) → "Signed in as <name>" + avatar fade/slide up
  8 dp (200 ms, 60 ms after the check). Pane tint cross-fades to green 400 ms. One soft
  success chime (separate from the nav sound, respects the sound setting).
- After both servers (or the user presses Continue) the screen cross-fades to Home; the
  first rows use the staggered reveal from §6 — the library "arrives".

## 12. Don'ts
- No parallax on scroll, no 3D tilts, no bounce overshoot > 5 %, no blur, no animated
  gradients on large surfaces, no simultaneous ambient + backdrop cross-fade during key repeat.
