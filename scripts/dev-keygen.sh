#!/usr/bin/env bash
# dev-keygen.sh — populate the engine's BAKED-IN public keys for local dev.
#
# The two pub files
#   docflow-engine/src/main/resources/docflow.pub
#   docflow-engine/src/main/resources/docflow-module.pub
# are deliberately NOT committed — the single source of truth for the
# release build is the GitHub Actions secrets DOCFLOW_LICENCE_PUBKEY
# and DOCFLOW_MODULE_PUBKEY. This script materialises throwaway dev
# keys so local `mvn test` + `mvn package -Pobfuscate` still work on a
# fresh clone.
#
# The private halves are written next to the pubs with a known
# passphrase ("devpassphrase") so local smokes can sign licences +
# .dfmods they test against. These are DEV keys only — never ship the
# engine built on a dev clone to a customer.
#
# Idempotent: skips files that already exist. Run with --force to
# regenerate.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
FORCE=0
[ "${1:-}" = "--force" ] && FORCE=1

ENGINE_RES="$ROOT/docflow-engine/src/main/resources"
LICENCE_CLI="$ROOT/docflow-licence-cli/target/docflow-licence.jar"
MODULE_CLI="$ROOT/docflow-module-cli/target/docflow-module.jar"

for cli in "$LICENCE_CLI" "$MODULE_CLI"; do
  [ -f "$cli" ] || { echo "Missing $cli — run 'mvn install -DskipTests' first."; exit 1; }
done

gen() {
  local jar="$1" out_pub="$2" out_priv="$3" tmpdir name
  if [ "$FORCE" -eq 0 ] && [ -f "$out_pub" ]; then
    echo "  (keep) $out_pub"
    return 0
  fi
  tmpdir="$(mktemp -d)"
  name=dev
  # The CLIs take their passphrase from env vars when set (see
  # docflow-licence-cli / docflow-module-cli readPassphrase). That
  # avoids stdin / console weirdness during `init`.
  DOCFLOW_LICENCE_PASSPHRASE=devpassphrase \
    DOCFLOW_MODULE_PASSPHRASE=devpassphrase \
    java -jar "$jar" init --key "$tmpdir" --name "$name" >/dev/null
  install -m 0644 "$tmpdir/$name.pub"       "$out_pub"
  install -m 0600 "$tmpdir/$name.priv.pem"  "$out_priv"
  rm -rf "$tmpdir"
  echo "  (new ) $out_pub"
}

mkdir -p "$ENGINE_RES"
echo "Generating dev keys for local build (pass=devpassphrase):"
gen "$LICENCE_CLI" "$ENGINE_RES/docflow.pub"         "$ENGINE_RES/docflow.priv.pem.dev"
gen "$MODULE_CLI"  "$ENGINE_RES/docflow-module.pub"  "$ENGINE_RES/docflow-module.priv.pem.dev"

echo ""
echo "DEV KEY FINGERPRINTS (sha256 of raw DER):"
for pub in "$ENGINE_RES/docflow.pub" "$ENGINE_RES/docflow-module.pub"; do
  fp=$(grep -v -- '-----' "$pub" | tr -d '\r\n ' | base64 -d | sha256sum | awk '{print $1}')
  printf "  %-50s %s\n" "$(basename "$pub")" "$fp"
done
echo ""
echo "These keys ARE NOT ever shipped. The release build in GitHub Actions"
echo "materialises production pubs from secrets DOCFLOW_LICENCE_PUBKEY /"
echo "DOCFLOW_MODULE_PUBKEY — see .github/workflows/release-windows.yml."
