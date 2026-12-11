#!/usr/bin/env bash
# Start the Docflow engine with the right profile + absolute paths so WSL
# clients (Windows browser) can reach it on http://localhost:8080/ui
# and the H2 sequence store writes to the canonical ./data/sequences.mv.db.
set -euo pipefail

cd "$(dirname "$0")"

pkill -f docflow-engine.jar 2>/dev/null || true
sleep 1

exec java -jar "$(pwd)/docflow-engine/target/docflow-engine.jar" \
  --spring.profiles.active=dev \
  --docflow.mappings-dir="$(pwd)/docflow-engine/mappings" \
  --docflow.data-dir="$(pwd)/data" \
  --docflow.output-dir="$(pwd)/output"
