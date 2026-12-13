#!/bin/bash
# Drives LumenPlay's main user journeys so ART records which code runs, then dumps that
# runtime profile. Used to refresh app/src/main/baseline-prof.txt (see the procedure in
# CLAUDE.md, "Refreshing the baseline profile"). EMULATOR ONLY — never the waipu stick: the
# journeys open titles and the first step wipes the app's data (sign-ins).
#
#   scripts/baseline-profile-journeys.sh <adb-serial> <out-dump.txt>
#
# Expects a *debug* build (unminified names, has demo mode) installed WITHOUT its bundled
# baseline profile (strip assets/dexopt/ and re-sign), so the dump holds only what the
# journeys ran. Demo items can't actually stream, so the player journey covers the player
# screen, ExoPlayer setup and the "Can't play this" path, not decoding.
set -euo pipefail
SERIAL="${1:?adb serial, e.g. emulator-5580}"
OUT="${2:?output dump file}"
PKG=com.ribin.lumenplay
ACT=$PKG/.MainActivity
DEV_ACT=$PKG/.DevLaunch  # test extras (demo) only count through this shell-only alias
adb_() { "${ADB:-adb}" -s "$SERIAL" "$@"; }
key() { adb_ shell input keyevent "$@"; sleep "${PAUSE:-0.5}"; }
keys() { local n=$1; shift; for _ in $(seq "$n"); do key "$@"; done; }
UP=19 DOWN=20 LEFT=21 RIGHT=22 OK=23 BACK=4

case "$SERIAL" in *:5555|192.168.*) echo "refusing a network device ($SERIAL): emulator only" >&2; exit 1;; esac

demo() { adb_ shell am start -W -S -n $DEV_ACT --ez demo true >/dev/null; sleep 5; }
top() { keys 6 $UP; }                       # focus the top nav (Home tab)

# 1. First run, nothing configured: onboarding (Plex / Jellyfin connect screens).
adb_ shell pm clear $PKG >/dev/null
adb_ shell am start -W -n $ACT >/dev/null; sleep 5
keys 3 $RIGHT; keys 2 $DOWN; key $OK; sleep 3; key $BACK; key $LEFT; key $OK; sleep 3; key $BACK

# 2. Home (demo servers): row focus, scrolling down/up through the carousels.
for _ in 1 2; do
  demo
  keys 6 $RIGHT; keys 5 $DOWN; keys 3 $LEFT; keys 2 $DOWN; keys 7 $UP
done
# Home card -> Details -> cast row -> back.
keys 2 $DOWN; key $OK; sleep 2; keys 2 $DOWN; keys 3 $RIGHT; key $BACK; sleep 1

# 3. Movies grid -> Details -> Play (player screen) -> back.
demo; top; key $RIGHT; key $OK; sleep 2
key $DOWN; keys 4 $RIGHT; keys 3 $DOWN; keys 2 $LEFT; key $OK; sleep 2
key $OK; sleep 5; key $OK; sleep 1; key $BACK; sleep 1; key $BACK; sleep 1

# 4. Shows grid -> show Details (seasons / episodes).
demo; top; keys 2 $RIGHT; key $OK; sleep 2
key $DOWN; keys 2 $RIGHT; key $OK; sleep 3
keys 3 $DOWN; keys 4 $RIGHT; key $UP; keys 2 $RIGHT; key $BACK; sleep 1

# 5. Search: type, move into results, open one.
demo; top; keys 3 $RIGHT; key $OK; sleep 2
adb_ shell input text glass; sleep 2
keys 3 $RIGHT; keys 2 $DOWN; keys 2 $LEFT; keys 6 $RIGHT; key $OK; sleep 2; key $BACK; sleep 1

# 6. Settings: walk the list, open a few pages.
demo; top; keys 4 $RIGHT; key $OK; sleep 2
for _ in 1 2 3 4; do key $DOWN; key $OK; sleep 1.5; keys 3 $DOWN; key $BACK; sleep 1; done
keys 8 $DOWN; keys 8 $UP

# 7. Back / restore: background and bring back (Home resume path).
adb_ shell input keyevent KEYCODE_HOME; sleep 2
adb_ shell am start -W -n $ACT >/dev/null; sleep 3; keys 4 $RIGHT; keys 2 $DOWN

# Flush the runtime profile to disk and dump it (names as in the APK's dex).
adb_ shell am broadcast -a androidx.profileinstaller.action.SAVE_PROFILE $PKG/androidx.profileinstaller.ProfileInstallReceiver >/dev/null
sleep 3
adb_ shell cmd package dump-profiles $PKG
adb_ pull /data/misc/profman/$PKG-primary.prof.txt "$OUT" >/dev/null
echo "profile dump: $OUT"
