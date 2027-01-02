#!/bin/bash
# passed-tree.sh <tree id>: did a pull request's CI run already pass with exactly these files?
# Prints that run's id and returns 0, or says why not (stderr) and returns 1. Any doubt is a no: then
# CI runs in full.
#
# A tree id is git's hash of every file and its content. Every pull request run leaves an (almost empty)
# artifact named after the tree it checked out, which is the PR merged into main, not its head alone
# (ci.yml, `changes`). That run must be one of ci.yml, for a branch of this repo, and have succeeded
# as a whole, with both required checks: "Web tests" may be skipped (the change didn't concern it;
# a skip by trouble makes the run fail), "Android tests" never is.
# Needs: GH_TOKEN, GITHUB_REPOSITORY.
set -euo pipefail
tree=${1:-}
[[ "$tree" =~ ^[0-9a-f]{40}$ ]] || { echo "not a tree id: '$tree'" >&2; exit 1; }
api="repos/$GITHUB_REPOSITORY/actions"

runs=$(gh api "$api/artifacts?name=tested-tree-$tree&per_page=100" --jq '.artifacts[].workflow_run.id') \
  || { echo "the artifacts could not be read" >&2; exit 1; }
[ -n "$runs" ] || { echo "no pull request run tested tree $tree" >&2; exit 1; }

for id in $runs; do
  run=$(gh api "$api/runs/$id" --jq '[.event, .path, .head_repository.full_name, .status, .conclusion] | join(" ")') || continue
  if [ "$run" != "pull_request .github/workflows/ci.yml $GITHUB_REPOSITORY completed success" ]; then
    echo "run $id tested tree $tree, but is: $run" >&2; continue
  fi
  checks=$(gh api "$api/runs/$id/jobs?per_page=100" \
    --jq '[.jobs[] | select(.name == "Android tests" or .name == "Web tests") | "\(.name)=\(.conclusion)"] | sort | join(",")') || continue
  case "$checks" in
    "Android tests=success,Web tests=success" | "Android tests=success,Web tests=skipped") echo "$id"; exit 0 ;;
  esac
  echo "run $id tested tree $tree, but its checks are: $checks" >&2
done
exit 1
