# Releasing LumenPlay

Same scheme as LumenTV. The code lives in the **private** repo `ribinroy/lumenPlay`; signed
APKs are published to the **public** repo `ribinroy/lumen-play-releases` (releases only, no
code). The in-app updater (Settings → About → Check for updates) reads
`https://api.github.com/repos/ribinroy/lumen-play-releases/releases/latest` unauthenticated —
no token ever lives on the device. The repo name is one constant: `UPDATE_REPO` in
[`app/build.gradle.kts`](app/build.gradle.kts).

## TL;DR

```bash
git push
git tag -a v0.2.0 -m "LumenPlay 0.2.0"
git push origin v0.2.0
```

CI ([`.github/workflows/release.yml`](.github/workflows/release.yml)) derives the version
from the tag (`vMAJOR.MINOR.PATCH` → code `MAJOR·10000 + MINOR·100 + PATCH`; minor/patch
≤ 99; malformed tags fail), runs the :core unit tests, builds the R8-minified release APK
signed with the release key and publishes `lumenplay-<version>.apk` to the releases repo.
Every push to `main` also builds a debug APK as a workflow artifact (no secrets needed).

Optionally keep [`version.properties`](version.properties) ≈ the latest tag so local builds
report it. Local builds (debug and release) are signed with the release key when
`app/keystore/signing.properties` exists, so `adb install -r` upgrades in place.

## Keystore

`app/keystore/lumenplay-release.jks` + the untracked `app/keystore/signing.properties`
(`LUMEN_KEYSTORE`, `LUMEN_KS_PASS`, `LUMEN_KEY_ALIAS`, `LUMEN_KEY_PASS`). Both are
git-ignored — never commit them or paste the passwords anywhere. Keep an offline backup:
losing the keystore means releases can no longer update existing installs (and LumenTV pins
this key's certificate for the server link).

## One-time GitHub setup

Repository secrets on `ribinroy/lumenPlay` (Settings → Secrets and variables → Actions):

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | `base64` of `app/keystore/lumenplay-release.jks` |
| `KEYSTORE_PASSWORD` | `LUMEN_KS_PASS` from signing.properties |
| `KEY_ALIAS` | `LUMEN_KEY_ALIAS` |
| `KEY_PASSWORD` | `LUMEN_KEY_PASS` |
| `RELEASES_TOKEN` | fine-grained PAT, repository access **only** `ribinroy/lumen-play-releases`, permission *Contents: Read and write* |

The workflow checks all five up front and fails with a clear message if one is missing.
The workflow itself runs with `permissions: contents: read`; only `RELEASES_TOKEN` can write,
and only to the releases repo.

## Updating on a device

The updater checks at most once a day when About is opened (or on demand), downloads the
APK over https, verifies package name, a higher versionCode and the same signing key as the
installed app, then installs through PackageInstaller. The first time, Android asks to allow
"Install unknown apps" for LumenPlay. A debug-key build can't be updated in place by a
release-signed APK (and vice versa).
