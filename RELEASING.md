# Releasing LumenPlay

Code and releases live in one **public** repo, `ribinroy/lumenPlay`: CI publishes each
signed APK as a GitHub Release of this repo. The in-app updater (Settings → About → Check for
updates) reads `https://api.github.com/repos/ribinroy/lumenPlay/releases/latest`
unauthenticated — no token ever lives on the device. The address it asks is one constant:
`UPDATE_FEED` in [`data/build.gradle.kts`](data/build.gradle.kts).

## TL;DR

```bash
git push
git tag -a v0.3.0 -m "LumenPlay 0.3.0"
git push origin v0.3.0
```

CI ([`.github/workflows/release.yml`](.github/workflows/release.yml)) first builds and checks everything
side by side, then publishes. It derives the version from the tag (`vMAJOR.MINOR.PATCH` → code
`MAJOR·10000 + MINOR·100 + PATCH`; minor/patch ≤ 99; malformed tags fail) and refuses a tag whose commit is
not on `main`.

**Gates.** Nothing at all is published unless all of these passed: the same unit tests + lint as CI
(every module's `testDebugUnitTest`; `lintDebug` of `:app` and its parts), the web app's tests, LumenPlay's R8-minified release APK signed with the
release key, and the LG webOS package (`tv/scripts/ipk.mjs`: our own packager, Node's standard library only).

**LumenPlay's release** (`publish`) is then this repo's GitHub Release, with all its files at once:
- `lumenplay-<version>.apk`, and the same file under the fixed name `lumenplay.apk`, so
  `https://github.com/ribinroy/lumenPlay/releases/latest/download/lumenplay.apk` always serves the newest build (the
  README's install link and the Downloader short code point there). The in-app updater prefers the versioned one.
- `lumenplay-<version>-lg-webos.ipk` (install with Developer Mode:
  `ares-install -d <tv> lumenplay-<version>-lg-webos.ipk`).

**LumenMusic** (`music-apk`, same version and key, built with `-PMUSIC_APP=true`) follows as
`lumenmusic-<version>.apk` in a **release of its own** (`publish-music`), tagged `lumenmusic-v<version>` by the
workflow and never marked as the latest. Trouble with it never holds LumenPlay back. **Never attach an .apk to
LumenPlay's release, and never mark a `lumenmusic-v` release as the latest:** LumenPlay up to 0.6.2 takes the first
`.apk` of the latest release that isn't called `lumenplay.apk`, so with a second one there its update may fetch the wrong
file and fail (`ReleaseAssetsTest` keeps release.yml to this).

**The Docker image** is built alongside (`image`, pushed nowhere) and goes to ghcr.io (`publish-image`), `:latest`
last, only after LumenPlay's release is out.

**Who may do what.** The keystore is only in the two APK jobs, decoded for the Gradle step and deleted as soon as it
exits; they run no npm packages. Only the publishing jobs have write tokens, and they run no code of this repo:
they download the built files, compare their SHA-256 with what the build jobs reported, and upload. `provenance`
(the only one with `id-token: write` + `attestations: write`) downloads both releases' APKs and the `.ipk` and
attests them with `actions/attest-build-provenance` (signed SLSA build provenance; see
[Verifying a download](#verifying-a-download)).

### If the release run fails

Open the run (Actions → Release) and see whether `publish` is green.
- **`publish` did not run or failed:** nothing is out. For a hiccup (network, runner, a flaky test) press *Re-run
  failed jobs*: what passed is kept (the built files for 7 days; after that *Re-run all jobs*). For a real
  fault, fix it on `main` and push the next version's tag; leave the failed tag as it is. If `publish` itself failed,
  first look under Releases for a draft it left: a re-run reuses it.
- **`publish` is green, another job is red:** LumenPlay is out and fine. *Re-run failed jobs* brings the rest:
  LumenMusic, the image, the attestations or the website. Never upload an APK by hand.

To try a change of release.yml without a tag: Actions → Release → *Run workflow* on the branch. That dry run
builds and checks everything, with the debug key instead of the release key, and can't publish.
What is published when a job fails is tested by `.github/scripts/test-release.mjs` on every change under `.github/`.

Every push to `main` that changes the Android app also keeps CI's debug APK as the
`lumenplay-debug-apk` artifact of that CI run (a test copy, no secrets, kept 90 days).

The version is the tag, everywhere, and nobody bumps a file by hand:
- **APK:** `-PVERSION_NAME` / `VERSION_CODE` from the tag in CI.
- **Local Gradle builds:** read the latest `vX.Y.Z` tag themselves.
- **Web app (LG, Samsung, browser):** `vite.config.ts` reads the same tag; the packaging script copies it into `appinfo.json` / `config.xml`.
- **GitHub Pages:** the release workflow redeploys the browser version after each tag.
- **Docker image:** gets the tag as a build arg.

`version.properties` and `tv/web/package.json` are only fallbacks for a build without git history.

### Debug builds are signed with the release key (on purpose)

When `app/keystore/signing.properties` (or the `LUMEN_*` signing variables) points at the
keystore, **local debug builds are signed with the release key too**, not the debug key
(`app/build.gradle.kts`, debug build type). Why: the test device runs the release build, and
Android only installs an update signed by the same key, so a debug-key APK would force an
uninstall, wiping the server sign-ins and settings. With the same key, `adb install -r` of a
dev build upgrades in place, and back again.

What that means:
- A debug APK built on a machine with the keystore is a fully trusted LumenPlay as far as
  Android, the in-app updater and LumenTV's server link (which pins this key) are concerned,
  though it carries debug-only extras (dev logs, demo mode, the dev seed reader).
  **Never share debug APKs (signed with the release key)**: don't hand one out, upload or
  attach it anywhere; only CI's tagged release APK is published.
- No server token is compiled into any APK: a test Plex server from the untracked
  `dev.properties` (`PLEX_URL`, `PLEX_TOKEN`) reaches a debug install only through
  `scripts/push-dev-seed.sh` (adb push into the app's own external files dir; the debug-only
  `DevSeed` reads the file once and deletes it).
- The test extras (`demo`, `dev_onboarding`, `dev_profiles_demo`, `form`) count only in debug /
  `-PDEV_LOGS=true` builds and only through the `.DevLaunch` alias, which needs the DUMP
  permission (adb shell has it, other apps don't):
  `adb shell am start -n com.ribin.lumenplay/.DevLaunch --ez demo true`.
  `demo` itself is in debug builds only (`src/debug` of `:data`, `:video`, `:phone`): a release APK has no demo title, art or
  word, and release.yml stops before publishing if `scripts/check-demo.mjs` finds one.
- CI's debug builds (PRs, the `main` artifact) never have the keystore and use the debug key.
- Without the keystore, debug builds use the debug key and can't replace a release install.

## Verifying a download

Every released APK and `.ipk` carries a signed build-provenance attestation: proof that the file
was built by this repo's release workflow from the tagged commit (not uploaded by hand). Check a
download with the GitHub CLI (logged in with `gh auth login`, any account):

```bash
gh attestation verify lumenplay-0.5.4.apk -R ribinroy/lumenPlay
gh attestation verify lumenmusic-0.7.0.apk -R ribinroy/lumenPlay
gh attestation verify lumenplay-0.5.4-lg-webos.ipk -R ribinroy/lumenPlay
```

It prints the workflow (`.github/workflows/release.yml`) and the tag it ran on; any other file
fails. The attestations are also listed under the repo's **Actions → Attestations**.

## Dependency checksums (Gradle)

Gradle verifies every dependency's sha256 against
[`gradle/verification-metadata.xml`](gradle/verification-metadata.xml), so a changed or new
dependency fails the build until its checksums are added. Dependabot doesn't update that file:
a Gradle Dependabot PR fails CI until someone refreshes it on the PR branch, locally:

```bash
scripts/refresh-verification.sh <pr-number|branch>            # refresh + cross-check, no commit
scripts/refresh-verification.sh <pr-number|branch> --commit --push
```

It checks out the branch, runs `./gradlew --refresh-dependencies --write-verification-metadata
sha256 help testDebugUnitTest :app:lintDebug (and that of every part of :app) :app:assembleDebug
:app:assembleRelease` (the tasks CI and the release run; existing entries stay), adds the linux /
windows aapt2 jars for a new AGP version (Gradle only fetches the one for the OS it runs on;
sha1 cross-checked with Google Maven), then downloads every **new** entry's artifact straight from
Google Maven / Maven Central / the Plugin Portal and prints a table: its sha256 against the entry,
its sha1 against the repository's published `.sha1`. Any mismatch stops it. `--commit` commits the
file, `--push` (needs `--commit`) pushes the branch. There is deliberately no CI job doing this:
it would run new, unverified dependencies with write access to the repo.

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

The APK jobs fail with a clear message if one of the four signing secrets is missing, and then nothing is
published. Secrets are never available to pull requests from forks.

**The repo is public:** never commit `local.properties`, `dev.properties`, `app/keystore/`
or tokens (all git-ignored). No build embeds an API key: subtitle search goes through the
user's own Plex / Jellyfin / Emby server. The `OPENSUBTITLES_API_KEY` repository secret earlier
versions used was deleted on 2026-12-13. Revoke that OpenSubtitles consumer key on
opensubtitles.com too: it shipped inside older APKs and LG packages.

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

The browser build needs no secrets (subtitle search goes through the user's servers);
`test/builds.test.ts` checks that no build contains a key or the OpenSubtitles API host.

Local check of exactly what CI deploys:

```bash
cd tv/web
npm ci && npm test
VITE_TARGET=browser npm run build   # dist/: index.html, app.js, hls-*.js, licenceTexts-*.js, style.css, fonts (+ OFL.txt), favicon
```

Serve `dist` under a sub-path (e.g. `/lumenPlay/`) to mimic Pages; all paths are relative.
