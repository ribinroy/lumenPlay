#!/usr/bin/env bash
# Refreshes gradle/verification-metadata.xml on a dependency-update branch (e.g. a Dependabot PR)
# and cross-checks every new checksum against the repositories before anything is committed.
#
#   scripts/refresh-verification.sh <pr-number|branch> [--commit [--push]]
#
#   1. fetches the branch (a PR number is looked up with `gh`) and checks it out
#      (needs a clean working tree);
#   2. runs the CI + release task list with --refresh-dependencies --write-verification-metadata
#      sha256 (Gradle only ADDS entries; the existing ones, incl. the hand-added linux / windows
#      aapt2 jars, stay);
#   3. scripts/verification-check.py: for a new AGP version adds the linux / windows aapt2 jars
#      from Google Maven (sha1 cross-check), then downloads every NEW entry's artifact straight
#      from Google Maven / Maven Central / the Plugin Portal and compares its sha256 with the
#      entry and its sha1 with the published .sha1; prints a table and stops on any mismatch.
#
# Nothing is committed unless --commit, nothing pushed unless --push (requires --commit).
# Why not a CI job that does this: it would run the new, unverified dependencies with write
# access to the repo, the very thing dependency verification is there to prevent. Run it
# locally and read the table before you push.
#
# JAVA_HOME / ANDROID_HOME come from the environment (defaults: Homebrew openjdk@17,
# ~/Library/Android/sdk). Downloads go to build/refresh-verification/ (git-ignored).
set -euo pipefail

usage() { sed -n '2,6p' "$0" | sed 's/^# \{0,1\}//'; exit 2; }
die() { echo "refresh-verification: $*" >&2; exit 1; }
run() { echo "+ $*"; "$@"; }

TARGET="" COMMIT=0 PUSH=0
for a in "$@"; do
  case "$a" in
    --commit) COMMIT=1 ;;
    --push) PUSH=1 ;;
    -h|--help) usage ;;
    -*) die "unknown option $a" ;;
    *) [ -z "$TARGET" ] || die "one branch or PR number only"; TARGET="$a" ;;
  esac
done
[ -n "$TARGET" ] || usage
[ "$PUSH" = 0 ] || [ "$COMMIT" = 1 ] || die "--push requires --commit"

cd "$(git rev-parse --show-toplevel)"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
META=gradle/verification-metadata.xml
TASKS=(help testDebugUnitTest :data:lintDebug :ui:lintDebug :music:lintDebug :titles:lintDebug :settings:lintDebug :video:lintDebug :phone:lintDebug :app:lintDebug :app:assembleDebug :app:assembleRelease)

git diff --quiet && git diff --cached --quiet || die "the working tree has changes; commit or set them aside first"

if [[ "$TARGET" =~ ^[0-9]+$ ]]; then
  command -v gh >/dev/null || die "a PR number needs the GitHub CLI (gh); pass the branch name instead"
  read -r BRANCH CROSS < <(gh pr view "$TARGET" --json headRefName,isCrossRepository -q '.headRefName + " " + (.isCrossRepository|tostring)')
  [ "$CROSS" = false ] || die "PR #$TARGET comes from a fork; this script only handles branches of this repo"
  echo "PR #$TARGET -> branch $BRANCH"
else
  BRANCH="$TARGET"
fi

REMOTE=0
if run git fetch origin "+refs/heads/$BRANCH:refs/remotes/origin/$BRANCH" 2>/dev/null; then
  REMOTE=1
  if git show-ref --verify --quiet "refs/heads/$BRANCH" &&
     [ "$(git rev-parse "refs/heads/$BRANCH")" != "$(git rev-parse "origin/$BRANCH")" ]; then
    die "local branch $BRANCH differs from origin/$BRANCH; delete or reset it first"
  fi
  run git checkout -q -B "$BRANCH" "origin/$BRANCH"
  run git branch -q --set-upstream-to="origin/$BRANCH" "$BRANCH"
elif git show-ref --verify --quiet "refs/heads/$BRANCH"; then
  echo "(not on origin: using the local branch $BRANCH; --push is not available)"
  run git checkout -q "$BRANCH"
else
  die "no branch $BRANCH on origin or locally"
fi
echo "On $(git log -1 --format='%h %s')"

WORK=build/refresh-verification
rm -rf "$WORK"; mkdir -p "$WORK/downloads"
cp "$META" "$WORK/before.xml"

run ./gradlew --refresh-dependencies --write-verification-metadata sha256 "${TASKS[@]}"

echo
echo "== Cross-checking new entries against the repositories"
if ! python3 -I scripts/verification-check.py "$WORK/before.xml" "$META" "$WORK/downloads"; then
  die "stopped; $META is left modified on $BRANCH for inspection (git checkout -- $META to drop it)"
fi

if git diff --quiet -- "$META"; then
  echo "$META is already up to date."
  exit 0
fi
git --no-pager diff --stat -- "$META"

if [ "$COMMIT" = 1 ]; then
  run git add "$META"
  run git commit -q -m "Build: refresh dependency checksums for $BRANCH" \
    -m "scripts/refresh-verification.sh: --write-verification-metadata sha256 over the CI + release tasks; every new entry's sha256 matches the artifact downloaded from its repository, and its sha1 the published .sha1."
  git log -1 --oneline
else
  echo "Not committed (pass --commit). Review: git diff -- $META"
fi

if [ "$PUSH" = 1 ]; then
  [ "$REMOTE" = 1 ] || die "$BRANCH is not on origin; not pushing"
  run git push origin "HEAD:refs/heads/$BRANCH"
fi
