#!/usr/bin/env bash
# Live-smoke the NEW docflow-engine jar on an isolated data-dir with both
# reference mapping modules loaded. Confirms /api/v1/health reports both
# mappings, pdf: true (when LibreOffice is present), and the CLI `list`
# command prints them.
set -euo pipefail

REPO="$(cd "$(dirname "$0")/.." && pwd)"
PORT="${DOCFLOW_SMOKE_PORT:-8899}"
WORKDIR="$(mktemp -d /tmp/docflow-smoke-XXXXXX)"
JAR="$REPO/docflow-engine/target/docflow-engine.jar"
LOG="/tmp/docflow-smoke.log"

cleanup() {
  [ -n "${PID:-}" ] && kill "$PID" 2>/dev/null || true
  rm -rf "$WORKDIR"
}
trap cleanup EXIT

if [ ! -f "$JAR" ]; then
  echo "  → rebuilding engine jar"
  ( cd "$REPO" && mvn -q install -DskipTests )
fi
[ -f "$JAR" ] || { echo "FAIL: JAR still missing at $JAR"; exit 1; }

# Stage mapping jars
mkdir -p "$WORKDIR/mappings" "$WORKDIR/data" "$WORKDIR/output" "$WORKDIR/logs"
cp "$REPO/docflow-mapping-cra-facture/target/docflow-mapping-cra-facture-1.0.0.jar" "$WORKDIR/mappings/"
cp "$REPO/docflow-mapping-invoice-chain/target/docflow-mapping-invoice-chain-1.0.0.jar" "$WORKDIR/mappings/"

echo "  → CLI: docflow list"
( cd "$WORKDIR" && java -jar "$JAR" list 2>&1 ) | tee /tmp/smoke-cli-list.log \
  | grep -E "cra-facture|invoice-chain" > /tmp/smoke-cli-mappings.txt || true
cnt=$(wc -l < /tmp/smoke-cli-mappings.txt)
[ "$cnt" -ge 2 ] || { echo "FAIL: CLI list did not report both mappings (saw $cnt)"; cat /tmp/smoke-cli-list.log; exit 1; }
echo "  → CLI list reported $cnt mappings OK"

echo "  → launching engine on port $PORT, data-dir=$WORKDIR"
BUDGET_SEC="${DOCFLOW_STARTUP_BUDGET_SEC:-10}"
LAUNCH_T0_MS=$(date +%s%3N)
( cd "$WORKDIR" && java -Dserver.port="$PORT" \
   -Ddocflow.mappings-dir="$WORKDIR/mappings" \
   -Ddocflow.data-dir="$WORKDIR/data" \
   -Ddocflow.output-dir="$WORKDIR/output" \
   -Ddocflow.log-dir="$WORKDIR/logs" \
   -jar "$JAR" ) > "$LOG" 2>&1 &
PID=$!

# Poll every 200 ms up to a generous 60 s so a product-level boot
# bug produces a readable diagnostic table (still inside acceptance
# time). The budget assertion below fails the build when the actual
# elapsed startup breaches BUDGET_SEC (10 s by default on a dev PC).
for i in $(seq 1 300); do
  if curl -fsS "http://localhost:$PORT/api/v1/health" -o /tmp/smoke-health.json 2>/dev/null; then
    break
  fi
  sleep 0.2
done
if ! [ -s /tmp/smoke-health.json ]; then
  echo "FAIL: engine didn't come up"; tail -80 "$LOG"; exit 1
fi
STARTUP_MS=$(( $(date +%s%3N) - LAUNCH_T0_MS ))
echo "  → startup = ${STARTUP_MS} ms (budget $((BUDGET_SEC * 1000)) ms)"
if [ "$STARTUP_MS" -gt "$((BUDGET_SEC * 1000))" ]; then
  echo "FAIL: startup took ${STARTUP_MS} ms, over ${BUDGET_SEC}s budget."
  echo "  → engine.log tail (look for the 'Docflow startup phases' summary):"
  tail -80 "$LOG"
  exit 1
fi
cat /tmp/smoke-health.json; echo

grep -q '"status":"UP"' /tmp/smoke-health.json || { echo "FAIL: not UP"; exit 1; }
PDF=$(grep -oE '"pdf":(true|false)' /tmp/smoke-health.json | head -1)
echo "  → $PDF"
# Confirm both mappings are listed in /health
grep -q "cra-facture"   /tmp/smoke-health.json || { echo "FAIL: cra-facture not reported"; exit 1; }
grep -q "invoice-chain" /tmp/smoke-health.json || { echo "FAIL: invoice-chain not reported"; exit 1; }
echo "  → both mapping modules loaded via ServiceLoader"

echo "LIVE-SMOKE: PASS"
