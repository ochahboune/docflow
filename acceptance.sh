#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

echo "=== Running acceptance tests ==="
cd docflow-app
mvn -q verify -Pacceptance 2>&1 | tee /tmp/docflow-acceptance.log | tail -40

echo ""
echo "=== Assertion summary ==="
grep -E "(Tests run|FAILED|ERROR|AcceptanceIT|GenBrowserIT|Phase1Live|StaleExpected)" /tmp/docflow-acceptance.log | head -30 || true

echo ""
echo "=== Live-server smoke (atelier upload → test → export → import → PDF) ==="
cd ..
# Rebuild + boot the server fresh, hit the 4 UI endpoints the user walks through,
# then tear down. Any 400 "Paquet modifié ou corrompu" fails acceptance here.
bash scripts/live-smoke.sh

echo ""
echo "=== Client JAR: legacy + atelier classes excluded ==="
mvn -q clean package -Pclient -pl docflow-app -am -DskipTests 2>&1 | tail -5
CLIENT_JAR="docflow-app/target/docflow-app-1.0.0-SNAPSHOT-exec.jar"
if [ ! -f "$CLIENT_JAR" ]; then
  echo "FAIL: client JAR not found at $CLIENT_JAR"
  exit 1
fi
# unzip -Z1 exits 11 when no matching files; count lines safely
LEGACY_HITS=0
while IFS= read -r line; do [ -n "$line" ] && LEGACY_HITS=$((LEGACY_HITS + 1)); done \
  < <(unzip -Z1 "$CLIENT_JAR" 'BOOT-INF/classes/io/docflow/app/legacy/*' 2>/dev/null || true)
ATELIER_HITS=0
while IFS= read -r line; do [ -n "$line" ] && ATELIER_HITS=$((ATELIER_HITS + 1)); done \
  < <(unzip -Z1 "$CLIENT_JAR" 'BOOT-INF/classes/io/docflow/app/gen/atelier/*' 2>/dev/null || true)
if [ "$LEGACY_HITS" -gt 0 ] || [ "$ATELIER_HITS" -gt 0 ]; then
  echo "FAIL: client JAR still contains excluded classes (legacy=$LEGACY_HITS atelier=$ATELIER_HITS)"
  exit 1
fi
echo "PASS: no legacy or atelier classes in client JAR"

echo ""
echo "ACCEPTANCE: PASS"
