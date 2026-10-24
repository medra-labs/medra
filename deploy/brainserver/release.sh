#!/usr/bin/env bash
# One release of Jose's Medra: checks, deploy.sh, and a draft "qué trae" page.
#   deploy/brainserver/release.sh [--full] [--dry-run] [--push] [--shot picture.png]...
# It refuses when the tree has changes, when a commit not yet pushed names an AI as author or co-author, or when the
# tests fail (a fast set by default, every server test with --full). Then deploy.sh builds the app, starts the server,
# waits for /health (going back to the previous image if it does not answer) and checks the other Tailscale ports.
# Last, it writes docs/local/novedades/<version code>.html from the release notes and the screenshots given.
# --dry-run runs the local checks, prints the rest and writes the page, touching neither Gradle nor the server.
# --push pushes the branch after a good release. The settings below can be changed with the same names in the env.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
HERE="$ROOT/deploy/brainserver"
TESTS_FAST="${MEDRA_TESTS_FAST:-cd services && uv run pytest -q -x tests/test_release.py tests/test_pairing.py tests/test_features.py tests/test_schedule.py tests/test_deploy_script.py}"
TESTS_FULL="${MEDRA_TESTS_FULL:-cd services && uv run pytest -q -x}"
# Words that must not appear in the author, committer or message of a commit about to be pushed.
ATTRIBUTION="${MEDRA_ATTRIBUTION_PATTERN:-claude|anthropic|co-authored}"
REPORT_DIR="${MEDRA_REPORT_DIR:-$ROOT/docs/local/novedades}"

full=0 dry=0 push=0 shots=()
while [ $# -gt 0 ]; do
  case "$1" in
    --full) full=1 ;;
    --dry-run) dry=1 ;;
    --push) push=1 ;;
    --shot) shift; shots+=("$(cd "$(dirname "$1")" && pwd)/$(basename "$1")") ;;
    *) echo "Unknown option: $1" >&2; exit 64 ;;
  esac
  shift
done

if [ -n "$(git -C "$ROOT" status --porcelain)" ]; then
  echo "The tree has changes. Commit or put them aside first; a release is made from commits only." >&2
  git -C "$ROOT" status --short >&2
  exit 10
fi

# The commits a push would send: those after the branch's upstream, or after origin/main when it has none.
base="$(git -C "$ROOT" rev-parse --abbrev-ref --symbolic-full-name '@{upstream}' 2>/dev/null || echo origin/main)"
found="$(git -C "$ROOT" log --format='%h %an <%ae> %cn <%ce>%n%B' "$base..HEAD" | grep -inE "$ATTRIBUTION" || true)"
if [ -n "$found" ]; then
  echo "Commits after $base name an AI ($ATTRIBUTION). Rewrite them before releasing:" >&2
  echo "$found" >&2
  exit 11
fi

tests="$TESTS_FAST"
[ "$full" = "1" ] && tests="$TESTS_FULL"
if [ "$dry" = "1" ]; then
  echo "+ $tests" >&2
else
  echo "Tests: $tests" >&2
  (cd "$ROOT" && bash -c "$tests") || { echo "The tests failed. Nothing was deployed." >&2; exit 12; }
fi

info="$(mktemp)"
trap 'rm -f "$info"' EXIT
MEDRA_DRY_RUN="$dry" MEDRA_RELEASE_INFO="$info" "$HERE/deploy.sh"

if [ -s "$info" ]; then
  page="$(python3 "$HERE/report.py" "$info" "$ROOT/deploy/notes/images" "$REPORT_DIR" ${shots[@]+"${shots[@]}"})"
  echo "Draft of what this version brings: $page"
else
  echo "No app was handed out (MEDRA_APK_BUILD=skip), so there is no page." >&2
fi

if [ "$push" = "1" ]; then
  if [ "$dry" = "1" ]; then echo "+ git push" >&2; else git -C "$ROOT" push; fi
fi
