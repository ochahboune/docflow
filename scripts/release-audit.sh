#!/usr/bin/env bash
# release-audit.sh — assembles a Linux-friendly approximation of the Windows
# portable release (without jpackage / LibreOffice bundle) and asserts that
# NOTHING shippable leaks the following:
#   - private keys (*.priv.pem, BEGIN PRIVATE KEY)
#   - the licence-issuing CLI
#   - the codegen plugin (dev-only authoring tool)
#   - test fixtures or sources
#   - the mapping-starter + two-source-test modules
# Fails with exit code ≥ 1 on any violation. Run from the repo root.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

# If AUDIT_STAGE is set (CI), audit THAT folder — the real staged AppImage
# the Windows job hands to both the installer and the zip. Else stage a
# minimal Linux-only shape from the Maven output.
if [ -n "${AUDIT_STAGE:-}" ]; then
  DIST="$(mktemp -d)/audit"
  mkdir -p "$DIST"
  cp -r "$ROOT/$AUDIT_STAGE" "$DIST/Docflow"
else
  DIST="$ROOT/dist/audit"
  rm -rf "$DIST"
  mkdir -p "$DIST/Docflow/mappings" "$DIST/Docflow/data" "$DIST/Docflow/output" "$DIST/Docflow/logs"
  cp docflow-engine/target/docflow-engine.jar "$DIST/Docflow/docflow-engine.jar"
  cp docflow-mapping-cra-facture/target/docflow-mapping-cra-facture-1.0.0.jar \
     "$DIST/Docflow/mappings/"
  cp docflow-mapping-welink-cra-facture/target/docflow-mapping-welink-cra-facture-1.0.0.jar \
     "$DIST/Docflow/mappings/"
  cp docflow-mapping-invoice-chain/target/docflow-mapping-invoice-chain-1.0.0.jar \
     "$DIST/Docflow/mappings/"
  cp docflow-engine/src/main/resources/LICENCE.txt "$DIST/Docflow/LICENCE.txt"
fi

(cd "$DIST" && zip -rq "Docflow-audit.zip" Docflow)

echo "=== Release zip contents ==="
unzip -l "$DIST/Docflow-audit.zip"
echo ""

CONTENTS=$(unzip -l "$DIST/Docflow-audit.zip" | tr '\\' '/')

fail=0
check_absent() {
  local pattern="$1" label="$2"
  if echo "$CONTENTS" | grep -iE "$pattern" > /dev/null; then
    echo "✗ FORBIDDEN: $label found ($pattern)"
    echo "$CONTENTS" | grep -iE "$pattern" | sed 's/^/    /'
    fail=1
  else
    echo "✓ absent: $label"
  fi
}

check_absent "licence-cli|docflow-licence\\."     "licence-issuing CLI jar"
check_absent "docflow-cli\\.(bat|sh|exe)$"       "engine CLI entry point (dev-only)"
check_absent "\\.priv(\\.|$)|BEGIN.PRIVATE"  "private key material"
check_absent "docflow-codegen"               "codegen plugin (dev-only)"
check_absent "mapping-starter"               "mapping-starter (dev template)"
check_absent "two-source-test"               "two-source-test (test fixture)"
check_absent "/src/|-sources\\.jar"          "source trees"
check_absent "/test(s)?/|-tests?\\.jar"      "test fixtures"
check_absent "\\.pro(guard)?-rules"          "proguard rules"

# Explicit presence: LICENCE.txt + engine jar + 3 mappings.
check_present() {
  local pattern="$1" label="$2"
  if echo "$CONTENTS" | grep -iE "$pattern" > /dev/null; then
    echo "✓ present: $label"
  else
    echo "✗ MISSING : $label"
    fail=1
  fi
}
check_present "LICENCE\\.txt"                                "LICENCE.txt"
check_present "docflow-engine\\.jar"                         "docflow-engine.jar"
check_present "docflow-mapping-cra-facture-1\\.0\\.0\\.jar"  "mapping cra-facture"
check_present "docflow-mapping-welink-cra-facture-1\\.0\\.0\\.jar" "mapping welink"
check_present "docflow-mapping-invoice-chain-1\\.0\\.0\\.jar"      "mapping invoice-chain"

# Inno Setup script sanity: the [Files] section must not pull in anything
# forbidden, even if the staged folder is clean. The .iss ships `AppImageDir\*`,
# so this catches any future hand-added `Source: …` line that leaks the
# licence-issuing CLI.
ISS="$ROOT/installer/docflow.iss"
if [ -f "$ISS" ]; then
  if grep -iE "(docflow-licence|licence-cli)" "$ISS" > /dev/null; then
    echo "✗ FORBIDDEN: installer .iss references a licence-issuing tool"
    grep -nE "(docflow-licence|licence-cli)" "$ISS" | sed 's/^/    /'
    fail=1
  else
    echo "✓ absent: licence-issuing tool references in installer .iss"
  fi
fi

if [ "$fail" -ne 0 ]; then
  echo ""
  echo "RELEASE-AUDIT: FAIL"
  exit 1
fi
echo ""
echo "RELEASE-AUDIT: PASS"
