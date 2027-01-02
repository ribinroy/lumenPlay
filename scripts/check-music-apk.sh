#!/usr/bin/env bash
# What makes LumenMusic (-PMUSIC_APP=true) a second app and not a second LumenPlay, read from the
# finished APK: its own package, name, permissions and providers, no TV entry, nothing of LumenPlay's links or
# of Cast. Used by ci.yml and release.yml.
#   scripts/check-music-apk.sh <app-release.apk>
set -euo pipefail
apk="$1"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?set ANDROID_HOME}}"
aapt2=$(find "$sdk/build-tools" -name aapt2 | sort -V | tail -1)
[ -n "$aapt2" ] || { echo "no aapt2 under $sdk/build-tools"; exit 1; }
badging=$("$aapt2" dump badging "$apk")
manifest=$("$aapt2" dump xmltree --file AndroidManifest.xml "$apk")
bad=0
has() { grep -qF -- "$2" <<< "$1" || { echo "MISSING: $2"; bad=1; }; }
# reads a value (Raw: "…"); class names keep the code's package and are fine
hasnt() { if grep -inE -- "$2" <<< "$1"; then echo "MUST NOT BE THERE: $2"; bad=1; fi; }

has "$badging" "package: name='com.ribin.lumenmusic'"
has "$badging" "application-label:'LumenMusic'"
has "$badging" "uses-feature: name='android.hardware.touchscreen'"
hasnt "$badging" "leanback"
hasnt "$manifest" "LEANBACK|android:banner|gms\.cast|serverlink|scheme.*\"lumenplay\"|DevLaunch.*enabled.*true"
# provider authorities are unique on a device: one of LumenPlay's here and the two can't be installed together
while read -r a; do
  for one in ${a//;/ }; do
    case "$one" in com.ribin.lumenmusic.*) ;; *) echo "AUTHORITY of another app: $one"; bad=1 ;; esac
  done
done < <(sed -nE 's/.*android:authorities\([^)]*\)="([^"]*)".*/\1/p' <<< "$manifest")
# The Cast SDK and what comes with it are compiled against but left out of the APK (app/build.gradle.kts). R8 takes
# them as present on the device and says nothing: code that still reaches them would crash there.
if unzip -p "$apk" 'classes*.dex' | LC_ALL=C grep -aoE 'L(com/google/(android/(gms|datatransport)|firebase)|androidx/mediarouter)/[A-Za-z0-9_/$]+;' | sort -u | grep .; then
  echo "THE CODE REACHES THESE, WHICH ARE NOT IN THE APK"; bad=1
fi
# It calls itself LumenMusic: no text in the code or the resources says LumenPlay, apart from names of things
# (classes, stores, request headers, the repository's address) and texts of parts that can't be reached here.
known='Lcom/ribin|ribinroy/lumenPlay|^.?.?lumenplay[-_.a-z0-9]*$|LumenPlayApp|LumenPlay-Updater|Theme.LumenPlay|^.?LUMENPLAY$'
known+='|LumenPlay (cross-server watched state|merged library|update card)$' # notes in SettingsCatalog, shown nowhere
known+="|LumenPlay uses this device's clock" # the time zone, not in its Settings
known+='|This address sends LumenPlay|an answer LumenPlay' # requests
if { unzip -p "$apk" 'classes*.dex' | LC_ALL=C grep -aoiE '[ -~]*lumen ?play[ -~]*'
     "$aapt2" dump strings "$apk" | grep -iE 'lumen ?play'
     unzip -p "$apk" 'assets/*.txt' | LC_ALL=C grep -aiE 'lumen ?play'; } | grep -vE "$known"; then
  echo "THESE SAY LumenPlay"; bad=1
fi
[ "$bad" = 0 ] && echo "OK: $(head -1 <<< "$badging"), $(wc -c < "$apk" | tr -d ' ') bytes"
exit "$bad"
