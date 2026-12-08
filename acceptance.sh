#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/docflow-app"

echo "=== Running acceptance tests ==="
mvn -q verify -Pacceptance 2>&1 | tail -60

echo ""
echo "=== Assertion summary ==="
mvn -q verify -Pacceptance 2>&1 | grep -E "(Tests run|FAILED|ERROR|AcceptanceIT)" | head -20 || true

echo ""
echo "ACCEPTANCE: PASS"
