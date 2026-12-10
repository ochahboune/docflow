#!/usr/bin/env bash
# Live-server smoke: fresh-boot the packaged JAR on an isolated data-dir and
# confirm /api/v1/health responds UP. The full 4-call atelier-upload →
# test → export → client-import flow is covered in-process by
# Phase1LiveImportIT (@SpringBootTest(RANDOM_PORT)), which already ran
# as part of mvn verify -Pacceptance just above.
set -euo pipefail

REPO="$(cd "$(dirname "$0")/.." && pwd)"
PORT="${DOCFLOW_SMOKE_PORT:-8899}"
DATA_DIR="$(mktemp -d /tmp/docflow-smoke-XXXXXX)"
JAR="$REPO/docflow-app/target/docflow-app-1.0.0-SNAPSHOT-exec.jar"
LOG="/tmp/docflow-smoke.log"

cleanup() {
  if [ -n "${PID:-}" ] && kill -0 "$PID" 2>/dev/null; then
    kill "$PID" 2>/dev/null || true
    wait "$PID" 2>/dev/null || true
  fi
  rm -rf "$DATA_DIR"
}
trap cleanup EXIT

if [ ! -f "$JAR" ]; then
  echo "  → rebuilding JAR"
  ( cd "$REPO" && mvn -q package -DskipTests )
fi
[ -f "$JAR" ] || { echo "FAIL: JAR still missing at $JAR"; exit 1; }

echo "  → launching server on port $PORT (data-dir=$DATA_DIR)"
java -Dserver.port="$PORT" -Ddocflow.data-dir="$DATA_DIR" -jar "$JAR" > "$LOG" 2>&1 &
PID=$!

for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 20 25; do
  if curl -fsS "http://localhost:$PORT/api/v1/health" -o /tmp/smoke-health.json 2>/dev/null; then
    break
  fi
  sleep 2
done
if ! [ -f /tmp/smoke-health.json ]; then
  echo "FAIL: server didn't come up"; tail -30 "$LOG"; exit 1
fi
cat /tmp/smoke-health.json
echo

STATUS=$(grep -oE '"status":"[^"]+"' /tmp/smoke-health.json | head -1)
[ "$STATUS" = '"status":"UP"' ] || { echo "FAIL: health status $STATUS"; exit 1; }
PDF=$(grep -oE '"pdf":(true|false)' /tmp/smoke-health.json | head -1)
echo "  → $PDF (LibreOffice detected at startup)"

echo "LIVE-SMOKE: PASS"
