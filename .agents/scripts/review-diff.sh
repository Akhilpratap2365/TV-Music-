#!/usr/bin/env bash
# Splits a git diff into one file per area, so a read-only reviewer that cannot run
# a shell (headless Gemini: read_file only) can read each area on its own.
#
# Usage: .agents/scripts/review-diff.sh [base] [out-dir]
#   base     branch/commit to compare against (default: develop).
#            Pass HEAD (or WORKTREE) for pre-commit reviews of uncommitted
#            working-tree edits plus untracked new files.
#   out-dir  where the files go (default: build/review-diff, which is git-ignored)
# Run from anywhere inside the repo (bash on macOS/Linux or Git Bash on Windows).
set -euo pipefail
shopt -s nullglob

root=$(git rev-parse --show-toplevel)
cd "$root"
base=${1:-develop}
out=${2:-build/review-diff}

worktree_mode=0
if [ "$base" = "HEAD" ] || [ "$base" = "WORKTREE" ]; then
  worktree_mode=1
  base="HEAD"
fi

git rev-parse --verify --quiet "$base" >/dev/null || { echo "unknown base: $base" >&2; exit 1; }
rm -rf "$out"; mkdir -p "$out"

# area|pathspec (first match wins; anything left goes to "other")
areas=(
  "playback|app/src/main/java/com/music/bitchord/playback app/src/test/java/com/music/bitchord/playback app/src/androidTest"
  "audio-native|app/src/main/cpp native"
  "download|app/src/main/java/com/music/bitchord/download"
  "scrobble-account-auth|app/src/main/java/com/music/bitchord/auth app/src/main/java/com/music/bitchord/data/scrobbling"
  "data-sources|app/src/main/java/com/music/bitchord/data/sources app/src/main/java/com/music/bitchord/data/lyrics"
  "data-other|app/src/main/java/com/music/bitchord/data shared"
  "ui|app/src/main/java/com/music/bitchord/ui sharedUi tv wearos"
  "tests-other|app/src/test"
  "backend|backend"
  "web|web"
  "resources|app/src/main/res"
  "build-ci-docs|.github build.gradle.kts app/build.gradle.kts docs AGENTS.md CLAUDE.md GEMINI.md CONTRIBUTING.md .gitignore .agents .claude"
)

append_untracked() {
  local target_file=$1
  shift
  local f
  while IFS= read -r -d '' f; do
    git diff --no-index -- /dev/null "$f" >> "$target_file" || true
  done < <(git ls-files --others --exclude-standard -z -- "$@")
}

claimed=()
for entry in "${areas[@]}"; do
  name=${entry%%|*}; specs=${entry#*|}
  if [ "$worktree_mode" -eq 1 ]; then
    # shellcheck disable=SC2086
    git diff HEAD -- $specs > "$out/$name.diff" || true
    # shellcheck disable=SC2086
    append_untracked "$out/$name.diff" $specs
  else
    # shellcheck disable=SC2086
    git diff "$base"...HEAD -- $specs > "$out/$name.diff" || true
  fi
  if [ -s "$out/$name.diff" ]; then
    # shellcheck disable=SC2086
    for s in $specs; do claimed+=(":(exclude)$s"); done
  else
    rm -f "$out/$name.diff"
  fi
done

if [ "$worktree_mode" -eq 1 ]; then
  git diff HEAD -- . ${claimed[@]+"${claimed[@]}"} > "$out/other.diff" || true
  append_untracked "$out/other.diff" . ${claimed[@]+"${claimed[@]}"}
  git diff --stat HEAD > "$out/_stat.txt"
  untracked_list=$(git ls-files --others --exclude-standard)
  if [ -n "$untracked_list" ]; then
    {
      echo
      echo "Untracked new files:"
      printf '%s\n' "$untracked_list"
    } >> "$out/_stat.txt"
  fi
else
  git diff "$base"...HEAD -- . ${claimed[@]+"${claimed[@]}"} > "$out/other.diff" || true
  git diff --stat "$base"...HEAD > "$out/_stat.txt"
fi
[ -s "$out/other.diff" ] || rm -f "$out/other.diff"

diff_files=("$out"/*.diff)
{
  if [ "$worktree_mode" -eq 1 ]; then
    echo "Mode: WORKTREE vs HEAD ($(git rev-parse --short HEAD))  Branch: $(git branch --show-current)"
  else
    echo "Base: $base  Head: $(git rev-parse --short HEAD)  Branch: $(git branch --show-current)"
  fi
  echo
  if [ "${#diff_files[@]}" -gt 0 ]; then
    wc -c "${diff_files[@]}" | sed "s|$out/||"
  else
    echo "(no diffs)"
  fi
} > "$out/_index.txt"

echo "Wrote ${#diff_files[@]} area diff(s) to $out"
cat "$out/_index.txt"
echo
echo "Give the reviewer the folder (absolute path): $root/$out"
echo "Prompt: Read-only review. Use ONLY read_file, never a shell. Read <area>.diff in $root/$out, then the changed files if you need context. Report real bugs only: file:line, a concrete failure scenario, severity. Max 10 bullets."
