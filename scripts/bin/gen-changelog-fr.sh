#!/usr/bin/env bash
# gen-changelog-fr.sh <path-under-repo>
#
# Extract French release notes from commit trailers for the files in
# <path-under-repo>. Writes <path>/CHANGELOG-fr.md. Called per module and
# once for the engine by the release workflow + by /new-module when a
# module is first authored.
#
# A "Note-Client:" trailer in a commit message means "surface this line
# in the French changelog". Example:
#
#   fix(example): correct TVA rounding on .50 cents
#
#   Note-Client: Corrige l'arrondi de la TVA sur les 0,50 centime.
#
# Commits without a Note-Client trailer are ignored. Groups by the
# module's current pom version (one section per version tag found in the
# git log), falling back to "À paraître" for commits since the last tag.

set -euo pipefail

TARGET="${1:-.}"
cd "$(git rev-parse --show-toplevel)"

if [ ! -d "$TARGET" ]; then
  echo "target path not found: $TARGET" >&2
  exit 1
fi

OUT="$TARGET/CHANGELOG-fr.md"
TMP=$(mktemp)

{
  echo "# Journal des modifications — $TARGET"
  echo ""

  # One section per version tag that touched TARGET.
  # Tags match either 'v<x>' (engine) or '<module-id>-v<x>' (modules).
  TAGS=$(git tag --sort=-creatordate | head -20)
  PREV="HEAD"
  for TAG in $TAGS; do
    NOTES=$(git log "$TAG..$PREV" -- "$TARGET" --format='%B' \
              | awk '/^Note-Client:/ { sub(/^Note-Client:[[:space:]]*/, ""); print }' \
              | awk 'NF' | awk '!seen[$0]++')
    if [ -n "$NOTES" ]; then
      echo "## $(echo "$PREV" | sed 's/^v//' || echo 'À paraître')"
      echo ""
      echo "$NOTES" | sed 's/^/- /'
      echo ""
    fi
    PREV="$TAG"
  done

  # Finally the committed-but-untagged section.
  UNTAGGED_NOTES=$(git log "$PREV" -- "$TARGET" --format='%B' \
      | awk '/^Note-Client:/ { sub(/^Note-Client:[[:space:]]*/, ""); print }' \
      | awk 'NF' | awk '!seen[$0]++')
  if [ -n "$UNTAGGED_NOTES" ]; then
    echo "## $(echo "$PREV" | sed 's/^v//' || echo 'À paraître')"
    echo ""
    echo "$UNTAGGED_NOTES" | sed 's/^/- /'
  fi
} > "$TMP"

# Only touch the file if the content changed — avoids spurious diffs in CI.
if [ ! -f "$OUT" ] || ! cmp -s "$TMP" "$OUT"; then
  mv "$TMP" "$OUT"
  echo "wrote $OUT"
else
  rm -f "$TMP"
  echo "$OUT unchanged"
fi
