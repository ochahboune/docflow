#!/usr/bin/env bash
# Prove that the release-build engine IGNORES --docflow.licence.public-key-file
# and --docflow.licence.public-keys-dir. Takes a foreign Ed25519 keypair and
# a licence signed under it, then starts the OBFUSCATED engine jar passing
# the foreign pub via the override flag. Expects /health to report
# INVALID_SIGNATURE + readOnly:true — i.e. the override must not graft the
# foreign key into the trust anchor set.
#
# Also exercises the same check against the module-key override.
#
# Runs against docflow-engine/target/docflow-engine.jar (built with -Pobfuscate).
# Called from acceptance.sh (local) and release-windows.yml (CI).
set -euo pipefail

REPO="$(cd "$(dirname "$0")/.." && pwd)"
JAR="$REPO/docflow-engine/target/docflow-engine.jar"
LICENCE_CLI="$REPO/docflow-licence-cli/target/docflow-licence.jar"

[ -f "$JAR" ]         || { echo "FAIL: engine jar missing at $JAR"; exit 1; }
[ -f "$LICENCE_CLI" ] || { echo "FAIL: licence CLI missing at $LICENCE_CLI"; exit 1; }

echo "=== release-key-lockdown-smoke ==="
echo "  engine jar     = $JAR"
echo "  licence CLI    = $LICENCE_CLI"

# Confirm the jar was built with release=true. A dev build would silently
# honour the override and pass the override check for the wrong reason.
# Spring-boot-maven-plugin relocates META-INF resources to the fat-jar root
# (not under BOOT-INF/classes), which is what the BuildFlags loader reads.
# Spring-boot-maven-plugin can relocate META-INF to BOOT-INF/classes/META-INF/.
# Try every known shape by letting unzip speak — if unzip -p yields bytes
# containing `release=`, we've got it.
RELEASE_FLAG=""
FOUND_AT=""
for cand in \
    "META-INF/docflow-build.properties" \
    "BOOT-INF/classes/META-INF/docflow-build.properties"; do
  CONTENT=$(unzip -p "$JAR" "$cand" 2>/dev/null || true)
  if [ -n "$CONTENT" ]; then
    RELEASE_FLAG=$(echo "$CONTENT" | grep -E "^release=" || true)
    FOUND_AT="$cand"
    break
  fi
done
echo "  props path     = ${FOUND_AT:-<not found>}"
echo "  build flag     = ${RELEASE_FLAG:-<missing>}"
if [ "$RELEASE_FLAG" != "release=true" ]; then
  echo "FAIL: engine jar is not a release build. Rebuild with -Pobfuscate."
  echo "       Dumping the top of the jar listing for diagnosis:"
  unzip -l "$JAR" 2>/dev/null | head -80 || true
  echo "       Searching for anything matching docflow-build:"
  unzip -l "$JAR" 2>/dev/null | grep -i "docflow-build" || echo "       (no match)"
  KEEP_TMP=1; exit 1
fi

TMP="$(mktemp -d /tmp/docflow-lockdown-XXXXXX)"
# On failure, preserve the tmp dir so the operator can see engine.log.
KEEP_TMP=0
on_exit() {
  kill ${PID:-} 2>/dev/null || true
  if [ "$KEEP_TMP" = "1" ]; then
    echo "  (kept $TMP for inspection)"
  else
    rm -rf "$TMP"
  fi
}
trap on_exit EXIT

# Generate a foreign keypair the engine should NEVER trust.
mkdir -p "$TMP/foreign" "$TMP/data" "$TMP/mappings"
java -jar "$LICENCE_CLI" init --key "$TMP/foreign" --name foreign \
  <<< "foreignpass!!!!
foreignpass!!!!" > "$TMP/init.log" 2>&1
FOREIGN_PUB="$TMP/foreign/foreign.pub"
FOREIGN_PRIV="$TMP/foreign/foreign.priv.pem"
[ -f "$FOREIGN_PUB" ]  || { echo "FAIL: foreign.pub not generated"; cat "$TMP/init.log"; exit 1; }
[ -f "$FOREIGN_PRIV" ] || { echo "FAIL: foreign.priv.pem not generated"; cat "$TMP/init.log"; exit 1; }

# Issue a licence signed by that foreign key. In a correctly locked-down
# release build the engine must refuse it when the operator tries to graft
# the foreign pub via the override.
java -jar "$LICENCE_CLI" issue \
    --key    "$FOREIGN_PRIV" \
    --client "Attacker Co" \
    --until  2099-01-01 \
    --allow  "*" \
    --out    "$TMP/data/licence.json" \
  <<< "foreignpass!!!!" > "$TMP/issue.log" 2>&1
[ -s "$TMP/data/licence.json" ] || { echo "FAIL: foreign licence not issued"; cat "$TMP/issue.log"; exit 1; }

# Launch the engine with a loud, client-side override attempt.
PORT="${DOCFLOW_LOCKDOWN_PORT:-8921}"
java -Dserver.port="$PORT" \
     -Ddocflow.data-dir="$TMP/data" \
     -Ddocflow.mappings-dir="$TMP/mappings" \
     -Ddocflow.output-dir="$TMP/output" \
     -Ddocflow.log-dir="$TMP/logs" \
     -Ddocflow.licence.public-key-file="$FOREIGN_PUB" \
     -Ddocflow.licence.public-keys-dir="$TMP/foreign" \
     -Ddocflow.modules.public-key-file="$FOREIGN_PUB" \
     -jar "$JAR" > "$TMP/engine.log" 2>&1 &
PID=$!

for i in $(seq 1 90); do
  if curl -fsS --max-time 3 "http://localhost:$PORT/api/v1/health" -o "$TMP/health.json" 2>/dev/null; then break; fi
  sleep 2
done
[ -s "$TMP/health.json" ] || { echo "FAIL: engine did not come up"; tail -40 "$TMP/engine.log"; exit 1; }
cat "$TMP/health.json"; echo

# Expectations.
STATUS=$(python3 -c "import json; print(json.load(open('$TMP/health.json'))['licence']['status'])")
RO=$(python3     -c "import json; print(json.load(open('$TMP/health.json'))['licence']['readOnly'])")
echo "  licence.status   = $STATUS"
echo "  licence.readOnly = $RO"

if [ "$STATUS" != "INVALID_SIGNATURE" ]; then
  echo "FAIL: release build HONOURED the public-key override (status=$STATUS, expected INVALID_SIGNATURE)"
  grep -nE "override|public-key" "$TMP/engine.log" | head -20 >&2 || true
  KEEP_TMP=1; exit 1
fi
if [ "$RO" != "True" ]; then
  echo "FAIL: engine not read-only after foreign-signed licence (readOnly=$RO)"
  KEEP_TMP=1; exit 1
fi

# Verify the loud log marker fired.
if ! grep -q "Release build — ignoring licence public-key override attempt" "$TMP/engine.log"; then
  echo "FAIL: missing audit log line about the ignored override"
  tail -40 "$TMP/engine.log"
  KEEP_TMP=1; exit 1
fi
echo "  log marker       = present"

echo "LOCKDOWN-SMOKE: PASS"
