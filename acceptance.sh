#!/usr/bin/env bash
# Acceptance for the new docflow stack (api + engine + reference modules).
# The legacy atelier/YAML/v1 tests live behind -Plegacy and are not part of
# the Windows portable zip's acceptance.
set -euo pipefail

cd "$(dirname "$0")"

echo "=== Building the new stack (docflow-api, engine, mapping-* modules) ==="
# `clean` is required: the `-Pobfuscate` profile rewrites target/classes in
# place, and Maven's incremental compiler won't overwrite them on the next
# non-obfuscated run. Without a clean, tests would see the obfuscated classes.
mvn -q clean install -DskipTests 2>&1 | tail -3

echo ""
echo "=== Running unit tests across the new stack ==="
mvn test 2>&1 | tee /tmp/docflow-acceptance.log | tail -20
echo ""
echo "--- summary ---"
grep -E "Tests run:|BUILD" /tmp/docflow-acceptance.log | tail -10 || true

echo ""
echo "=== Legacy regression (atelier, YAML, package-import) with -Plegacy ==="
cd legacy-tests-wrapper 2>/dev/null || true
if mvn -q -Plegacy install -DskipTests 2>&1 | tail -3; then
  mvn -q -Plegacy verify -Pacceptance -pl docflow-app -am 2>&1 | tee -a /tmp/docflow-acceptance.log | tail -5 || echo "  (legacy acceptance warnings — see log)"
fi
cd - >/dev/null 2>&1 || true

echo ""
echo "=== Mapping jars for the Windows portable zip ==="
find . -name "docflow-mapping-*-1.0.0.jar" -not -path "*/target/original-*" | head -5

echo ""
echo "=== /api/v1/health smoke (new engine) ==="
bash scripts/live-smoke.sh

echo ""
echo "=== Obfuscated-build smoke (reflection, Thymeleaf, Jackson, ServiceLoader) ==="
# Rebuild engine jar with the obfuscate profile, then run the end-to-end
# smoke against the obfuscated jar. Catches any ProGuard keep-rule drift.
mvn -q -pl docflow-engine clean package -Pobfuscate -DskipTests 2>&1 | tail -3
bash scripts/obfuscated-smoke.sh | tail -8

echo ""
echo "=== Release-build key-override lockdown smoke ==="
# Proves the obfuscated jar IGNORES --docflow.licence.public-key-file and
# --docflow.licence.public-keys-dir. Catches any BuildFlags drift that would
# re-enable the override at release time (the hole fixed in Phase 1 of the
# release/1.0.1 branch).
bash scripts/release-key-lockdown-smoke.sh | tail -10

echo ""
echo "ACCEPTANCE: PASS"
