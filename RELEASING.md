# Releasing LumenPlay

Code and releases live in one **public** repo, `ribinroy/lumenPlay`: CI publishes each
signed APK as a GitHub Release of this repo. The in-app updater (Settings → About → Check for
updates) reads `https://api.github.com/repos/ribinroy/lumenPlay/releases/latest`
unauthenticated — no token ever lives on the device. The repo name is one constant:
`UPDATE_REPO` in [`app/build.gradle.kts`](app/build.gradle.kts).

## TL;DR

```bash
git push
git tag -a v0.3.0 -m "LumenPlay 0.3.0"
git push origin v0.3.0
```

CI ([`.github/workflows/release.yml`](.github/workflows/release.yml)) derives the version
from the tag (`vMAJOR.MINOR.PATCH` → code `MAJOR·10000 + MINOR·100 + PATCH`; minor/patch
≤ 99; malformed tags fail), runs the :core unit tests, builds the R8-minified release APK
signed with the release key and publishes `lumenplay-<version>.apk` as this repo's GitHub
Release (with the workflow's own `GITHUB_TOKEN`; only that job can write).
The keystore is decoded only for the Gradle step and deleted as soon as it exits.
When the tagged commit contains the TV web app (`tv/web`), a separate job (`webos-ipk`, on a
fresh runner that never sees the keystore) then runs its tests, builds the LG webOS package
and attaches `lumenplay-<version>-lg-webos.ipk` to that release
(install with Developer Mode: `ares-install -d <tv> lumenplay-<version>-lg-webos.ipk`).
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

Repository secrets on `ribinroy/lumenPlay` (Settings → Secrets and variables → Actions), or
`gh secret set NAME -R ribinroy/lumenPlay`:

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | `base64` of `app/keystore/lumenplay-release.jks` |
| `KEYSTORE_PASSWORD` | `LUMEN_KS_PASS` from signing.properties |
| `KEY_ALIAS` | `LUMEN_KEY_ALIAS` |
| `KEY_PASSWORD` | `LUMEN_KEY_PASS` |
| `OPENSUBTITLES_API_KEY` | the app's OpenSubtitles consumer key (`local.properties`); optional — without it the build warns and users enter a key in Settings |

The workflow checks the four signing secrets up front and fails with a clear message if one
is missing. Secrets are never available to pull requests from forks.

**The repo is public:** never commit `local.properties`, `dev.properties`, `app/keystore/`
or tokens (all git-ignored). Note that the built-in OpenSubtitles key ships inside the APK
(as in every app that bundles one); if it is abused, issue a new key and update the secret.

## Updating on a device

The updater checks at most once a day when About is opened (or on demand), downloads the
APK over https, verifies package name, a higher versionCode and the same signing key as the
installed app, then installs through PackageInstaller. The first time, Android asks to allow
"Install unknown apps" for LumenPlay. A debug-key build can't be updated in place by a
release-signed APK (and vice versa).

## Browser version (GitHub Pages)

The TV web app (`tv/web`) is also published as a public web page:
**https://ribinroy.github.io/lumenPlay/**. Visitors connect their own Plex / Jellyfin / Emby
server; their sign-ins stay in their browser's localStorage. There is no backend.

[`.github/workflows/pages.yml`](.github/workflows/pages.yml) runs on every push to `main`
that touches `tv/web/**` (or on demand: Actions → Pages → Run workflow): `npm ci`, `npm test`,
then the browser build (`VITE_TARGET=browser npm run build`, no secrets) and deploys
`tv/web/dist` with the official `configure-pages` / `upload-pages-artifact` / `deploy-pages`
actions. Only the deploy job has `pages: write` + `id-token: write`; it is not tied to tags.

**One-time setup (owner):** Settings → Pages → Build and deployment → Source:
**GitHub Actions**. Until that is set, the deploy job fails.

The browser build never contains an OpenSubtitles key: the workflow passes none, and
`vite.config.ts` drops `OPENSUBTITLES_API_KEY` from the environment for `VITE_TARGET=browser`
and fails the build if the key (from the environment or `local.properties`) appears in the
output. Users enter their own free key from opensubtitles.com in Settings → Subtitles. Do not
add the secret to this workflow.

Local check of exactly what CI deploys:

```bash
cd tv/web
npm ci && npm test
VITE_TARGET=browser npm run build   # dist/: index.html, app.js, hls-*.js, style.css, fonts, favicon
```

Serve `dist` under a sub-path (e.g. `/lumenPlay/`) to mimic Pages; all paths are relative.
