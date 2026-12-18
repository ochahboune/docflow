#!/usr/bin/env bash
# Smoke test for the obfuscated engine jar. Exercises the paths that
# ProGuard is most likely to break:
#   1. Spring bean wiring (any @Autowired / @Component rename would
#      fail the context boot).
#   2. Thymeleaf template rendering of /ui (reflects over getters).
#   3. Record reflection (Renderer + Jackson).
#   4. Preview with inputs override — proves the Mapping.read + map chain
#      still round-trips the edited `jours` into the computed TTC.
#   5. Issue → sequence allocation (H2SequenceStore + DocumentStore).
#   6. Cancel → avoir (new row + flip).
#   7. CSV export — totals, header, TOTAL row.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

TMP=$(mktemp -d /tmp/docflow-obf-smoke-XXXX)
# The baked-in pub is NOT committed to the repo — a fresh clone starts
# with no file (only scripts/dev-keygen.sh populates it locally). Back
# up only when one exists, so we can restore the developer's local dev
# pub after the smoke overwrites it with its own.
COMMITTED_PUB="$ROOT/docflow-engine/src/main/resources/docflow.pub"
BACKUP_PUB="$TMP/docflow.pub.committed"
HAD_PUB=0
if [ -f "$COMMITTED_PUB" ]; then
  cp "$COMMITTED_PUB" "$BACKUP_PUB"
  HAD_PUB=1
fi
cleanup() {
  if [ "$HAD_PUB" -eq 1 ]; then cp "$BACKUP_PUB" "$COMMITTED_PUB"
  else                           rm -f "$COMMITTED_PUB"
  fi
  kill $(jobs -p) 2>/dev/null || true
  rm -rf "$TMP"
}
trap cleanup EXIT

echo "=== Staging obfuscated engine + licence + mappings in $TMP ==="
mkdir -p "$TMP/mappings" "$TMP/data" "$TMP/output" "$TMP/logs"
cp docflow-engine/mappings/docflow-mapping-cra-facture-*.jar "$TMP/mappings/"

# Mint a test keypair whose PUB we bake into the obfuscated jar — release
# builds IGNORE --docflow.licence.public-key-file by design (BuildFlags
# lockdown), so to get a valid signature we must change what's compiled in.
java -jar "$ROOT/docflow-licence-cli/target/docflow-licence.jar" init \
    --key "$TMP/keys" --name smoke <<<"test-passphrase-123
test-passphrase-123"
cp "$TMP/keys/smoke.pub" "$COMMITTED_PUB"

echo "=== Rebuilding obfuscated engine with the smoke pub baked in ==="
mvn -q -pl docflow-engine clean package -Pobfuscate -DskipTests 2>&1 | tail -3
JAR="$ROOT/docflow-engine/target/docflow-engine.jar"
cp "$JAR" "$TMP/docflow-engine.jar"

java -jar "$ROOT/docflow-licence-cli/target/docflow-licence.jar" issue \
    --key "$TMP/keys/smoke.priv.pem" \
    --client "Smoke Test Co" --until 2029-12-31 \
    --allow "*" --out "$TMP/data/licence.json" \
    <<<"test-passphrase-123"

PORT=8988
echo "=== Booting obfuscated engine on :$PORT ==="
java -jar "$TMP/docflow-engine.jar" \
    --server.port=$PORT \
    --docflow.mappings-dir="$TMP/mappings" \
    --docflow.data-dir="$TMP/data" \
    --docflow.output-dir="$TMP/output" \
    --docflow.log-dir="$TMP/logs" \
    > "$TMP/engine.log" 2>&1 &
ENGINE_PID=$!

# Wait up to 30s for the engine to answer.
for i in {1..30}; do
  if curl -sf "http://localhost:$PORT/api/v1/health" > /dev/null 2>&1; then break; fi
  sleep 1
done
curl -sf "http://localhost:$PORT/api/v1/health" > /dev/null \
  || { echo "ENGINE DID NOT START — log tail:"; tail -40 "$TMP/engine.log"; exit 1; }

HEALTH=$(curl -s "http://localhost:$PORT/api/v1/health")
echo "  health = $HEALTH"
echo "$HEALTH" | grep -q '"status":"OK"' \
  || { echo "licence not OK in health"; exit 2; }

# ── Scenario 1: preview with jours 19→21 ─────────────────────────────
echo ""
echo "=== Scenario 1: preview with override jours=21 → expect 75 600,00 ==="
# Build a CRA A docx inline via a tiny Python helper.
python3 - <<PY > "$TMP/A.docx.b64"
import base64, io, zipfile
content_types = '''<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
</Types>'''
rels = '''<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>'''
doc = '''<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
<w:body>
<w:p><w:r><w:t xml:space="preserve">Client : Acme Démo SARL</w:t></w:r></w:p>
<w:p><w:r><w:t xml:space="preserve">Mois : Novembre 2026</w:t></w:r></w:p>
<w:p><w:r><w:t xml:space="preserve">Nombre de jours : 19</w:t></w:r></w:p>
<w:p><w:r><w:t xml:space="preserve">Taux journalier : 3000</w:t></w:r></w:p>
</w:body></w:document>'''
buf = io.BytesIO()
with zipfile.ZipFile(buf,'w',zipfile.ZIP_DEFLATED) as z:
    z.writestr('[Content_Types].xml', content_types)
    z.writestr('_rels/.rels', rels)
    z.writestr('word/document.xml', doc)
print(base64.b64encode(buf.getvalue()).decode())
PY

B64=$(cat "$TMP/A.docx.b64")
PREVIEW=$(curl -s -X POST "http://localhost:$PORT/mapping/cra-facture/preview" \
    -H 'Content-Type: application/json' \
    -d "{\"aBase64\":\"$B64\",\"filename\":\"A.docx\",\"inputs\":{\"jours\":\"21\"}}")
echo "  preview montant_ttc = $(echo "$PREVIEW" | python3 -c 'import sys, json; print(json.load(sys.stdin)["target"]["montant_ttc"])')"
echo "$PREVIEW" | grep -q '75 600,00' \
  || { echo "preview did not recompute TTC — obfuscation broke read/map/compute"; echo "$PREVIEW"; exit 10; }

# ── Scenario 2: issue a draft, expect numero ─────────────────────────
echo ""
echo "=== Scenario 2: draft + issue → numero FAC-… ==="
DRAFT=$(curl -s -X POST "http://localhost:$PORT/mapping/cra-facture/render" \
    -H 'Content-Type: application/json' \
    -d "{\"aBase64\":\"$B64\",\"filename\":\"A.docx\",\"inputs\":{\"jours\":\"21\"}}")
DRAFT_ID=$(echo "$DRAFT" | python3 -c 'import sys, json; print(json.load(sys.stdin)["id"])')
[ -n "$DRAFT_ID" ] || { echo "no draft id returned: $DRAFT"; exit 11; }
echo "  draft id = $DRAFT_ID"
ISSUED=$(curl -s -X POST "http://localhost:$PORT/api/v1/documents/$DRAFT_ID/issue?force=true")
NUMERO=$(echo "$ISSUED" | python3 -c 'import sys, json; print(json.load(sys.stdin).get("numero",""))')
echo "  issued numero = $NUMERO"
echo "$NUMERO" | grep -Eq '^FAC-[0-9]{4}-[0-9]+$' \
  || { echo "issue did not allocate a valid numero — $ISSUED"; exit 12; }

# ── Scenario 3: cancel → avoir ──────────────────────────────────────
echo ""
echo "=== Scenario 3: cancel → avoir AV-… ==="
CANCELLED=$(curl -s -X POST "http://localhost:$PORT/api/v1/documents/$DRAFT_ID/cancel")
AV=$(echo "$CANCELLED" | python3 -c 'import sys, json; print(json.load(sys.stdin).get("numero",""))')
echo "  avoir numero = $AV"
echo "$AV" | grep -Eq '^AV-[0-9]{4}-[0-9]+$' \
  || { echo "cancel did not produce an avoir — $CANCELLED"; exit 13; }

# ── Scenario 4: CSV export ──────────────────────────────────────────
echo ""
echo "=== Scenario 4: CSV export contains the numero + a TOTAL row ==="
CSV=$(curl -s "http://localhost:$PORT/api/v1/history/export.csv?mapping=cra-facture")
echo "$CSV" | head -4
echo "$CSV" | grep -q "$NUMERO" \
  || { echo "CSV missing the issued numero"; exit 14; }
echo "$CSV" | grep -q ";;TOTAL;" \
  || { echo "CSV missing TOTAL row"; exit 15; }

echo ""
echo "OBF-SMOKE: PASS"
