#!/usr/bin/env bash
# Fails if app code uses android.util.Log or System.out/err outside the NLog wrapper.
# Usage: tools/check-logging.sh   (run from repo root)
set -uo pipefail
SRC="app/src/main/java"
[ -d "$SRC" ] || { echo "Missing $SRC. Run from repo root." >&2; exit 2; }

HITS=$(grep -rnE "android\.util\.Log|[^A-Za-z]Log\.(v|d|i|w|e|wtf)\(|System\.(out|err)\.print|printStackTrace\(" "$SRC" \
  --include=*.java | grep -v "/util/NLog.java" || true)

if [ -n "$HITS" ]; then
  echo "FAIL: use NLog instead of direct logging:" >&2
  echo "$HITS" >&2
  exit 1
fi
echo "PASS: no direct logging outside NLog."
