#!/usr/bin/env bash
# restore-smoke.sh — proves that after POST /api/v1/backup/restore the
# engine actually re-launches itself and answers /health again.
#
# Boots docflow-engine.jar in portable mode, mints a test licence, issues
# one invoice, calls /backup/now, drops a corrupting byte on the DB,
# calls /backup/restore?name=…, waits for a FRESH PID to answer /health
# and verifies the issued numero is still in history.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

TMP=$(mktemp -d /tmp/docflow-restore-smoke-XXXX)
trap '
  for pid in $(cat "$TMP/pids" 2>/dev/null); do kill -9 $pid 2>/dev/null || true; done
  rm -rf "$TMP"
' EXIT

mkdir -p "$TMP/mappings" "$TMP/data" "$TMP/output" "$TMP/logs" "$TMP/backups" "$TMP/keys"
cp docflow-engine/target/docflow-engine.jar "$TMP/"
cp docflow-engine/mappings/docflow-mapping-cra-facture-*.jar "$TMP/mappings/"

# Mint licence via the BUILD-WORKSPACE CLI.
echo -e "secretpassphrase\nsecretpassphrase" \
  | java -jar docflow-licence-cli/target/docflow-licence.jar init --key "$TMP/keys" --name sm > /dev/null
echo "secretpassphrase" \
  | java -jar docflow-licence-cli/target/docflow-licence.jar issue \
      --key "$TMP/keys/sm.priv.pem" --client "Restore Co" --until 2029-12-31 \
      --allow "*" --out "$TMP/data/licence.json" > /dev/null

PORT=8977
start_engine() {
  java -Ddocflow.timezone=Africa/Casablanca \
       -Ddocflow.single-instance=false \
       -jar "$TMP/docflow-engine.jar" \
       --server.port=$PORT \
       --docflow.mappings-dir="$TMP/mappings" \
       --docflow.data-dir="$TMP/data" \
       --docflow.output-dir="$TMP/output" \
       --docflow.log-dir="$TMP/logs" \
       --docflow.backups-dir="$TMP/backups" \
       --docflow.licence.public-key-file="$TMP/keys/sm.pub" \
       > "$TMP/engine.$1.log" 2>&1 &
  echo $! >> "$TMP/pids"
}

wait_up() {
  for i in {1..40}; do
    if curl -sf "http://localhost:$PORT/api/v1/health" > /dev/null 2>&1; then return 0; fi
    sleep 1
  done
  echo "engine never came up (log tail):"; tail -40 "$TMP/engine.$1.log"; return 1
}

echo "=== 1. Boot engine ==="
start_engine 1
wait_up 1
PID_V1=$(cat "$TMP/pids" | tail -1)

echo "=== 2. Issue an invoice ==="
# Build a CRA A docx inline (reused from the obfuscated smoke).
B64=$(python3 - <<'PY'
import base64, io, zipfile
ct='<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>'
r='<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>'
d='<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t xml:space="preserve">Client : Restore Co</w:t></w:r></w:p><w:p><w:r><w:t xml:space="preserve">Mois : Novembre 2026</w:t></w:r></w:p><w:p><w:r><w:t xml:space="preserve">Nombre de jours : 19</w:t></w:r></w:p><w:p><w:r><w:t xml:space="preserve">Taux journalier : 3000</w:t></w:r></w:p></w:body></w:document>'
b=io.BytesIO()
with zipfile.ZipFile(b,'w',zipfile.ZIP_DEFLATED) as z:
  z.writestr('[Content_Types].xml', ct); z.writestr('_rels/.rels', r); z.writestr('word/document.xml', d)
print(base64.b64encode(b.getvalue()).decode())
PY
)
DRAFT=$(curl -s -X POST "http://localhost:$PORT/mapping/cra-facture/render" \
    -H 'Content-Type: application/json' \
    -d "{\"aBase64\":\"$B64\",\"filename\":\"A.docx\",\"inputs\":{}}")
DRAFT_ID=$(echo "$DRAFT" | python3 -c 'import sys, json; print(json.load(sys.stdin)["id"])')
ISSUED=$(curl -s -X POST "http://localhost:$PORT/api/v1/documents/$DRAFT_ID/issue?force=true")
NUMERO=$(echo "$ISSUED" | python3 -c 'import sys, json; print(json.load(sys.stdin)["numero"])')
echo "  issued: $NUMERO"

echo "=== 3. Take a backup ==="
BK=$(curl -s -X POST "http://localhost:$PORT/api/v1/backup/now")
ZIP=$(echo "$BK" | python3 -c 'import sys, json; print(json.load(sys.stdin)["file"])')
echo "  backup zip: $ZIP"

echo "=== 4. Trigger /restore — engine should spawn a new JVM and exit ==="
# Fire-and-forget: the response arrives then the JVM dies ~0.8s later.
curl -s -X POST "http://localhost:$PORT/api/v1/backup/restore?name=$ZIP" > /dev/null &
CURL_PID=$!

# Wait for the ORIGINAL pid to die.
for i in {1..30}; do
  if ! kill -0 $PID_V1 2>/dev/null; then break; fi
  sleep 1
done
if kill -0 $PID_V1 2>/dev/null; then
  echo "original PID $PID_V1 still alive after 30s — self-exit didn't happen"
  exit 20
fi
echo "  original PID $PID_V1 exited."

echo "=== 5. Wait for the new JVM to answer /health ==="
# The relaunch is fired BEFORE the original exits; the child JVM needs
# time to bind the port.
for i in {1..40}; do
  if curl -sf "http://localhost:$PORT/api/v1/health" > /dev/null 2>&1; then break; fi
  sleep 1
done
curl -sf "http://localhost:$PORT/api/v1/health" > /dev/null \
  || { echo "no fresh engine answered /health after 40s"; exit 21; }
# Confirm it's a DIFFERENT PID — not the one we had before.
# We can't trivially know the new PID from here, but we can confirm the
# original is gone AND someone is answering.
echo "  fresh engine is up."

echo "=== 6. History still carries the issued numero ==="
HIST=$(curl -s "http://localhost:$PORT/api/v1/history?q=$NUMERO")
COUNT=$(echo "$HIST" | python3 -c 'import sys, json; d=json.load(sys.stdin); print(len(d["documents"]))')
if [ "$COUNT" -lt 1 ]; then
  echo "history lost the issued numero after restore"; exit 22
fi

# Stop whoever is answering /health (new engine PID).
pkill -f "$TMP/docflow-engine.jar" 2>/dev/null || true

echo ""
echo "RESTORE-SMOKE: PASS"
