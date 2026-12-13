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

# If AUDIT_STAGE is set (CI), audit THAT folder — the real staged
# AppImage (or installer-extract) the Windows job hands us. We scan
# it IN-PLACE to avoid a 700 MB copy on the installer-extract branch
# (jpackage AppImage + bundled JRE + LibreOffice is heavy). AUDIT_STAGE
# may be either an absolute path or a path relative to the repo root.
if [ -n "${AUDIT_STAGE:-}" ]; then
  if [ -d "$AUDIT_STAGE" ]; then
    STAGE_DIR="$(cd "$AUDIT_STAGE" && pwd)"
  elif [ -d "$ROOT/$AUDIT_STAGE" ]; then
    STAGE_DIR="$(cd "$ROOT/$AUDIT_STAGE" && pwd)"
  else
    echo "FAIL: AUDIT_STAGE=$AUDIT_STAGE not found as a directory."; exit 1
  fi
else
  # Dev mode: stage a minimal Linux shape from the Maven output.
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
  STAGE_DIR="$DIST/Docflow"
fi

echo "=== Release staging contents ($STAGE_DIR) ==="
(cd "$(dirname "$STAGE_DIR")" && find "$(basename "$STAGE_DIR")" -print | sort | sed 's/^/  /')
echo ""

# Normalize path separators so the grep patterns match on Windows paths
# too (Git Bash find output may contain `\\` after a native tool emits).
CONTENTS=$(cd "$(dirname "$STAGE_DIR")" && find "$(basename "$STAGE_DIR")" -print | tr '\\' '/')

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
check_absent "docflow-module(-cli)?\\.(jar|bat|sh|exe)$" "module-signing CLI jar"
check_absent "docflow-cli\\.(bat|sh|exe)$"       "engine CLI entry point (dev-only)"
check_absent "\\.priv(\\.|$)|BEGIN.PRIVATE"  "private key material"
check_absent "\\.p12(\\.|$)|\\.pfx(\\.|$)"   "PKCS#12/PFX key material"
check_absent "docflow-codegen"               "codegen plugin (dev-only)"
check_absent "mapping-starter"               "mapping-starter (dev template)"
check_absent "two-source-test"               "two-source-test (test fixture)"
check_absent "/src/|-sources\\.jar"          "source trees"
check_absent "/test(s)?/|-tests?\\.jar"      "test fixtures"
check_absent "/test-classes/"                "test-classes tree (jpackage copy leak)"
check_absent "DevKeyOverrides"               "DevKeyOverrides anywhere in the staged tree"
check_absent "\\.pro(guard)?-rules"          "proguard rules"

# ── Build-flag + embedded-key assertions (CI-side only — needs an
#    engine jar). Dev-mode staging puts it at
#    $STAGE_DIR/docflow-engine.jar; the jpackage AppImage (both the
#    zip and the Inno Setup installer) puts it under app/ next to the
#    launcher. Try both so the audit covers either shape. ──────────────
ENGINE_JAR="$STAGE_DIR/docflow-engine.jar"
if [ ! -f "$ENGINE_JAR" ] && [ -f "$STAGE_DIR/app/docflow-engine.jar" ]; then
  ENGINE_JAR="$STAGE_DIR/app/docflow-engine.jar"
fi
if [ -f "$ENGINE_JAR" ]; then
  # Release-build proof is now by behaviour: the dev-only
  # DevKeyOverrides class must be physically absent from the release
  # jar. In dev builds it lives at
  # BOOT-INF/classes/io/docflow/engine/licence/DevKeyOverrides.class ;
  # in release builds the src/dev/java source root is not on the
  # compile path, so the class is never produced. A properties-file
  # marker (what this check used to read) is a weak signal — a client
  # can rewrite a .properties file inside a jar; they cannot
  # fabricate the class if it is simply not there.
  if unzip -l "$ENGINE_JAR" 2>/dev/null | grep -q "DevKeyOverrides"; then
    echo "✗ FORBIDDEN: DevKeyOverrides is present in the release jar"
    echo "             (dev-only override impl — must be excluded by -Pobfuscate)"
    fail=1
  else
    echo "✓ release build proof: DevKeyOverrides absent from engine jar"
  fi

  # Embedded licence pub != test key fingerprint (when the audit is told
  # what the test key is via AUDIT_TEST_PUB_B64 — base64 of the pub DER,
  # colon-free, lowercase hex of SHA-256 is compared).
  if [ -n "${AUDIT_TEST_PUB_B64:-}" ]; then
    EMBEDDED_PUB_PEM=$(unzip -p "$ENGINE_JAR" docflow.pub 2>/dev/null \
                     || unzip -p "$ENGINE_JAR" BOOT-INF/classes/docflow.pub 2>/dev/null \
                     || true)
    if [ -z "$EMBEDDED_PUB_PEM" ]; then
      echo "✗ MISSING : /docflow.pub inside the engine jar"
      fail=1
    else
      EMBEDDED_B64=$(echo "$EMBEDDED_PUB_PEM" \
        | grep -v -- '-----' | tr -d '\r\n ' )
      EMBEDDED_FP=$(echo -n "$EMBEDDED_B64" | base64 -d | sha256sum | awk '{print $1}')
      TEST_FP=$(echo -n "$AUDIT_TEST_PUB_B64" | base64 -d 2>/dev/null \
        | sha256sum | awk '{print $1}')
      if [ "$EMBEDDED_FP" = "$TEST_FP" ]; then
        echo "✗ FORBIDDEN: embedded /docflow.pub equals the CI TEST key"
        echo "    embedded fingerprint = $EMBEDDED_FP"
        fail=1
      else
        echo "✓ embedded /docflow.pub ≠ CI TEST key"
      fi
    fi
  fi
fi

# ── Signature assertion (optional — enforced when AUDIT_SIGNING_PROVIDER
#    is set to something other than 'none' or empty). The Linux audit
#    can only check the installer's signatures via osslsigncode if it's
#    installed; we warn-only here and rely on the Windows-side
#    `signtool verify /pa /v` as the authoritative check. ────────────
if [ -n "${AUDIT_SIGNING_PROVIDER:-}" ] && [ "${AUDIT_SIGNING_PROVIDER}" != "none" ]; then
  SETUP_EXE=$(find "$DIST" -maxdepth 4 -name 'Docflow-Setup-*.exe' -not -name '*-UNSIGNED.exe' | head -1)
  if [ -z "$SETUP_EXE" ]; then
    # Only installer is signed; if we only have the staged AppImage,
    # nothing to assert on the Linux side.
    :
  elif command -v osslsigncode >/dev/null 2>&1; then
    if osslsigncode verify -in "$SETUP_EXE" > /tmp/ossl.out 2>&1; then
      echo "✓ signed: $SETUP_EXE (osslsigncode verify)"
    else
      echo "✗ UNSIGNED or UNTRUSTED (AUDIT_SIGNING_PROVIDER=$AUDIT_SIGNING_PROVIDER): $SETUP_EXE"
      sed 's/^/    /' /tmp/ossl.out
      fail=1
    fi
  else
    echo "— skip signature check: osslsigncode not installed (Windows job runs signtool verify)"
  fi
fi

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
