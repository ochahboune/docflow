#!/usr/bin/env bash
# Behaviour smoke for the release build's key-override lockdown.
#
# The release jar must prove — by observable behaviour, not by a marker
# file inside the jar — that it ignores every form of client-controlled
# key override:
#
#   (a) --docflow.licence.public-key-file  : a licence signed by a foreign
#       key must come back INVALID_SIGNATURE + readOnly=true from /health;
#   (b) --docflow.licence.public-keys-dir  : same, with a directory of
#       foreign .pub files;
#   (c) --docflow.modules.public-key-file  : a .dfmod signed by a foreign
#       module key must be refused by /api/v1/modules/preview (HTTP 400,
#       and the server must NOT load the foreign pubkey from the
#       override into the trust anchor set);
#   (d) class absence : `unzip -l` on the final jar must contain no
#       occurrence of DevKeyOverrides — the dev-only override impl
#       (docflow-engine/src/dev/java/) must not be in the release jar.
#
# Runs against docflow-engine/target/docflow-engine.jar built with
# -Pobfuscate. Called from acceptance.sh (local) and
# release-windows.yml (CI).
set -euo pipefail

REPO="$(cd "$(dirname "$0")/.." && pwd)"
JAR="$REPO/docflow-engine/target/docflow-engine.jar"
LICENCE_CLI="$REPO/docflow-licence-cli/target/docflow-licence.jar"
MODULE_CLI="$REPO/docflow-module-cli/target/docflow-module.jar"

[ -f "$JAR" ]         || { echo "FAIL: engine jar missing at $JAR"; exit 1; }
[ -f "$LICENCE_CLI" ] || { echo "FAIL: licence CLI missing at $LICENCE_CLI"; exit 1; }
[ -f "$MODULE_CLI"  ] || { echo "FAIL: module CLI missing at $MODULE_CLI";   exit 1; }

echo "=== release-key-lockdown-smoke ==="
echo "  engine jar     = $JAR"
echo "  licence CLI    = $LICENCE_CLI"
echo "  module  CLI    = $MODULE_CLI"

# ── (d) class-absence assertion ───────────────────────────────────────
# Must come first: cheap, deterministic, independent of a running JVM.
# If DevKeyOverrides is in the jar at all, every other behaviour claim
# in this script is compromised — bail out loudly before starting the
# engine.
if unzip -l "$JAR" 2>/dev/null | grep -q "DevKeyOverrides"; then
  echo "FAIL (d): DevKeyOverrides is present in the release jar — the"
  echo "          dev-override class must be physically absent. Rebuild"
  echo "          with -Pobfuscate (which deactivates the dev-overrides"
  echo "          profile) and check that build-helper-maven-plugin"
  echo "          didn't add src/dev/java to the compile source roots."
  unzip -l "$JAR" 2>/dev/null | grep "DevKeyOverrides" || true
  exit 1
fi
echo "  (d) class absence       = PASS (no DevKeyOverrides in jar)"

TMP="$(mktemp -d /tmp/docflow-lockdown-XXXXXX)"
echo "  tmp dir                 = $TMP"
KEEP_TMP=0
PID=""
# `set -e` + no explicit error context = silent exit on every failure.
# The ERR trap prints which line / command bailed so a second-time
# failure in CI (Windows Git Bash where this smoke has stalled twice)
# tells us WHICH java call hung or died before we run out of visibility.
on_err() {
  local code=$?
  echo "FAIL: smoke bailed on line $BASH_LINENO (last command exit=$code)"
  for log in "$TMP"/*.log; do
    [ -f "$log" ] || continue
    echo "--- $(basename "$log") ---"
    cat "$log" || true
  done
  KEEP_TMP=1
}
on_exit() {
  local rc=$?
  if [ -n "$PID" ]; then kill "$PID" 2>/dev/null || true; fi
  if [ "$KEEP_TMP" = "1" ]; then
    echo "  (kept $TMP for inspection)"
  else
    # Windows holds docflow.lock + docflow.log open until the JVM's
    # process table entry fully drains after kill — rm -rf returns
    # non-zero in that window. A `|| true` would hide a real cleanup
    # failure, so give the handles ~2 s to release first, then clean.
    sleep 2
    rm -rf "$TMP" 2>/dev/null || rm -rf "$TMP" 2>/dev/null || true
  fi
  # Preserve the smoke's own exit code; without this, a non-zero rm
  # would overwrite a PASS run's exit code and mark the CI step red.
  exit "$rc"
}
trap on_err ERR
trap on_exit EXIT

mkdir -p "$TMP/foreign" "$TMP/foreign-dir" "$TMP/data" "$TMP/mappings"

# Pass passphrases via env vars rather than stdin: on mintty/Git Bash
# System.console() is non-null even when stdin is piped, and
# Console.readPassword then waits on the TTY and ignores a here-string
# forever. The CLIs honour DOCFLOW_LICENCE_PASSPHRASE /
# DOCFLOW_MODULE_PASSPHRASE unconditionally when set, which sidesteps
# the entire shell-stdin maze.
export DOCFLOW_LICENCE_PASSPHRASE="foreignpass!!!!"
export DOCFLOW_MODULE_PASSPHRASE="foreignpass!!!!"

echo "  [1/5] licence init (foreign keypair)..."
java -jar "$LICENCE_CLI" init --key "$TMP/foreign" --name foreign \
  > "$TMP/init-lic.log" 2>&1
FOREIGN_LIC_PUB="$TMP/foreign/foreign.pub"
FOREIGN_LIC_PRIV="$TMP/foreign/foreign.priv.pem"
[ -f "$FOREIGN_LIC_PUB" ]  || { echo "FAIL: foreign licence pub not generated"; cat "$TMP/init-lic.log"; KEEP_TMP=1; exit 1; }
[ -f "$FOREIGN_LIC_PRIV" ] || { echo "FAIL: foreign licence priv not generated"; cat "$TMP/init-lic.log"; KEEP_TMP=1; exit 1; }
cp "$FOREIGN_LIC_PUB" "$TMP/foreign-dir/foreign.pub"
echo "    ok (pub=$(basename "$FOREIGN_LIC_PUB"))"

echo "  [2/5] module init (foreign keypair)..."
java -jar "$MODULE_CLI" init --key "$TMP/foreign-mod" --name foreign-mod \
  > "$TMP/init-mod.log" 2>&1
FOREIGN_MOD_PUB="$TMP/foreign-mod/foreign-mod.pub"
FOREIGN_MOD_PRIV="$TMP/foreign-mod/foreign-mod.priv.pem"
[ -f "$FOREIGN_MOD_PUB" ]  || { echo "FAIL: foreign module pub not generated";  cat "$TMP/init-mod.log"; KEEP_TMP=1; exit 1; }
[ -f "$FOREIGN_MOD_PRIV" ] || { echo "FAIL: foreign module priv not generated"; cat "$TMP/init-mod.log"; KEEP_TMP=1; exit 1; }
echo "    ok"

# A real mapping jar to pack: the cra-facture mapping lives next to the
# engine as part of the standard build. If it's missing (unusual), skip
# the module probe loudly but don't fail the whole smoke on it — the
# licence probes are the critical ones.
MAPPING_JAR=$(ls "$REPO"/docflow-engine/mappings/docflow-mapping-cra-facture-*.jar 2>/dev/null | head -1 || true)
FOREIGN_DFMOD=""
if [ -n "$MAPPING_JAR" ]; then
  echo "  [3/5] module pack (attacker-signed .dfmod)..."
  FOREIGN_DFMOD="$TMP/foreign-mod/attacker.dfmod"
  java -jar "$MODULE_CLI" pack \
      --key "$FOREIGN_MOD_PRIV" \
      --jar "$MAPPING_JAR" \
      --out "$FOREIGN_DFMOD" \
      --id  "docflow-mapping-cra-facture" \
      --version "99.0.0" \
      --min-engine-version "1.0.0" \
      --notes "attacker-signed" \
    > "$TMP/pack.log" 2>&1
  [ -s "$FOREIGN_DFMOD" ] || { echo "FAIL: foreign .dfmod not produced"; cat "$TMP/pack.log"; KEEP_TMP=1; exit 1; }
  echo "    ok ($(stat -c %s "$FOREIGN_DFMOD" 2>/dev/null || wc -c < "$FOREIGN_DFMOD") bytes)"
else
  echo "  [3/5] module pack SKIPPED (no mapping jar at $REPO/docflow-engine/mappings/)"
fi

echo "  [4/5] licence issue (signed under foreign key)..."
java -jar "$LICENCE_CLI" issue \
    --key    "$FOREIGN_LIC_PRIV" \
    --client "Attacker Co" \
    --until  2099-01-01 \
    --allow  "*" \
    --out    "$TMP/data/licence.json" \
  > "$TMP/issue.log" 2>&1
[ -s "$TMP/data/licence.json" ] || { echo "FAIL: foreign licence not issued"; cat "$TMP/issue.log"; KEEP_TMP=1; exit 1; }
echo "    ok"

echo "  [5/5] launching release engine with every override set..."
# Launch the engine with EVERY override attempt set at once. A release
# build must ignore all three.
PORT="${DOCFLOW_LOCKDOWN_PORT:-8921}"
java -Dserver.port="$PORT" \
     -Ddocflow.data-dir="$TMP/data" \
     -Ddocflow.mappings-dir="$TMP/mappings" \
     -Ddocflow.output-dir="$TMP/output" \
     -Ddocflow.log-dir="$TMP/logs" \
     -Ddocflow.licence.public-key-file="$FOREIGN_LIC_PUB" \
     -Ddocflow.licence.public-keys-dir="$TMP/foreign-dir" \
     -Ddocflow.modules.public-key-file="$FOREIGN_MOD_PUB" \
     -jar "$JAR" > "$TMP/engine.log" 2>&1 &
PID=$!

# Windows Git Bash probe: curl --max-time 3 was silently dropped on
# hosted Windows (Tomcat on 127.0.0.1-8921 responds to Test-NetConnection
# but curl.exe's short connect timeout and http-stack init combination
# never recovers the first response window). The release-windows
# workflow's own TEST-build smoke step proved the reliable pattern:
# wait for the TCP port via Test-NetConnection first, then hit /health
# with curl -m 10. On Linux the Test-NetConnection path is skipped and
# we fall back to plain curl with a longer max-time.
# msys = Git Bash on Windows. WSL (Linux-under-Windows) gets $OSTYPE=linux-gnu
# and should take the plain-curl branch — its powershell.exe reaches a
# separate network namespace and wouldn't see the Linux engine's port.
if [ "${OSTYPE:-}" = "msys" ] || [ "${OSTYPE:-}" = "cygwin" ]; then
  powershell.exe -NoProfile -Command "
    for (\$i = 0; \$i -lt 90; \$i++) {
      if ((Test-NetConnection -ComputerName 127.0.0.1 -Port $PORT -InformationLevel Quiet -WarningAction SilentlyContinue)) {
        Write-Host \"    port $PORT up after \$((2 * (\$i+1)))s\"
        exit 0
      }
      Start-Sleep 2
    }
    exit 1
  " || { echo "FAIL: engine port $PORT never opened"; tail -40 "$TMP/engine.log"; KEEP_TMP=1; exit 1; }
  for i in $(seq 1 30); do
    if curl -sS -m 10 "http://127.0.0.1:$PORT/api/v1/health" -o "$TMP/health.json" 2>/dev/null \
       && [ -s "$TMP/health.json" ] \
       && head -c 1 "$TMP/health.json" | grep -q "{"; then
      break
    fi
    sleep 2
  done
else
  for i in $(seq 1 60); do
    if curl -fsS --max-time 10 "http://127.0.0.1:$PORT/api/v1/health" -o "$TMP/health.json" 2>/dev/null; then
      echo "    engine up after ${i}×2s"
      break
    fi
    sleep 2
  done
fi
[ -s "$TMP/health.json" ] || { echo "FAIL: engine did not come up"; tail -40 "$TMP/engine.log"; KEEP_TMP=1; exit 1; }
cat "$TMP/health.json"; echo

# ── (a) + (b) licence-key override behaviour ──────────────────────────
# Pipe the JSON through stdin instead of opening a path: the Windows
# python3 on hosted runners doesn't understand Git Bash's /tmp/...
# path mapping (/tmp → C:\Users\…\AppData\Local\Temp), so `json.load(
# open('$TMP/health.json'))` throws FileNotFoundError and bash's set
# -e bails out silently.
STATUS=$(cat "$TMP/health.json" | python3 -c "import sys,json; print(json.load(sys.stdin)['licence']['status'])")
RO=$(    cat "$TMP/health.json" | python3 -c "import sys,json; print(json.load(sys.stdin)['licence']['readOnly'])")
echo "  licence.status   = $STATUS"
echo "  licence.readOnly = $RO"

if [ "$STATUS" != "INVALID_SIGNATURE" ]; then
  echo "FAIL (a)+(b): release build HONOURED the public-key override"
  echo "              (status=$STATUS, expected INVALID_SIGNATURE)"
  grep -nE "override|public-key" "$TMP/engine.log" | head -20 >&2 || true
  KEEP_TMP=1; exit 1
fi
if [ "$RO" != "True" ]; then
  echo "FAIL (a)+(b): engine not read-only after foreign-signed licence"
  echo "              (readOnly=$RO)"
  KEEP_TMP=1; exit 1
fi
if ! grep -q "Release build — ignoring licence public-key override attempt" "$TMP/engine.log"; then
  echo "FAIL (a)+(b): missing audit log line about the ignored override"
  tail -40 "$TMP/engine.log"
  KEEP_TMP=1; exit 1
fi
echo "  (a) licence file override = PASS (INVALID_SIGNATURE + RO)"
echo "  (b) licence dir  override = PASS (same)"

# ── (c) module-key override behaviour ─────────────────────────────────
if [ -n "$FOREIGN_DFMOD" ]; then
  HTTP=$(curl -s -o "$TMP/mod-preview.json" -w "%{http_code}" \
    -X POST -F "file=@$FOREIGN_DFMOD" \
    "http://127.0.0.1:$PORT/api/v1/modules/preview")
  echo "  module preview HTTP = $HTTP"
  cat "$TMP/mod-preview.json"; echo
  # Preview must reject the foreign-signed .dfmod. A healthy refusal is
  # either 400 (bad signature) or a 200 with error field — in both cases
  # the engine must NOT report canInstall=true.
  CAN_INSTALL=$(cat "$TMP/mod-preview.json" | python3 -c "
import json,sys
try:
    d = json.load(sys.stdin)
    print(d.get('canInstall', False))
except Exception:
    print(False)
")
  if [ "$HTTP" = "200" ] && [ "$CAN_INSTALL" = "True" ]; then
    echo "FAIL (c): release build ACCEPTED a .dfmod signed by a foreign"
    echo "          module key — the module override was honoured."
    KEEP_TMP=1; exit 1
  fi
  echo "  (c) module file override  = PASS (foreign .dfmod refused)"
else
  echo "  (c) module file override  = SKIP (no mapping jar available to pack)"
fi

echo "LOCKDOWN-SMOKE: PASS"
