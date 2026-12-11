#!/usr/bin/env bash
# Validate every change-request file under change-requests/<client>/*.md
# against the Phase-4 schema. Prints one line per offender and exits non-zero
# if anything is wrong, so the CI job and /change-request slash command can
# both gate on it without duplicating logic.
#
# Usage:
#   scripts/change-requests/validate.sh [--root <dir>]
#   scripts/change-requests/validate.sh --self-test    # fixture-driven RED→GREEN
set -euo pipefail

ROOT="change-requests"
SELF_TEST=0
while [ $# -gt 0 ]; do
  case "$1" in
    --root) ROOT="$2"; shift 2;;
    --self-test) SELF_TEST=1; shift;;
    -h|--help) grep '^#' "$0" | sed 's/^# \?//'; exit 0;;
    *) echo "Unknown flag: $1" >&2; exit 2;;
  esac
done

run_validator() {
  local target="$1"
  python3 - <<'PY' "$target"
import os, re, sys, pathlib

root = pathlib.Path(sys.argv[1])
if not root.is_dir():
    # No change-requests directory yet — that's OK, not an error.
    print(f"OK: no {root}/ yet.")
    sys.exit(0)

STATUSES = {"DRAFT", "PROPOSED", "VALIDATED", "DELIVERED", "REJECTED"}
REQUIRED_SECTIONS = ("## Description", "## Impact", "## Effort")
ID_RE = re.compile(r"^CR-\d{4}-\d{4}$")

errors = []
ids_seen = {}
files = sorted(
    p for p in root.rglob("*.md")
    if p.name != "README.md" and not p.name.startswith("_")
)

def err(path, msg):
    errors.append(f"{path}: {msg}")

def parse_frontmatter(text):
    if not text.startswith("---\n"):
        return None, text
    end = text.find("\n---\n", 4)
    if end < 0: return None, text
    block = text[4:end]
    data = {}
    for line in block.splitlines():
        if not line.strip() or line.strip().startswith("#"): continue
        if ":" not in line: continue
        k, v = line.split(":", 1)
        data[k.strip()] = v.strip().strip('"').strip("'")
    return data, text[end+5:]

for path in files:
    rel = path.relative_to(root)
    client_folder = rel.parts[0] if len(rel.parts) > 1 else None
    if client_folder is None:
        err(rel, "must live under change-requests/<client-slug>/")
        continue
    text = path.read_text(encoding="utf-8")
    fm, body = parse_frontmatter(text)
    if fm is None:
        err(rel, "missing YAML frontmatter (expected --- … ---)")
        continue

    # Required fields.
    for k in ("id", "client", "title", "requester", "createdAt", "status"):
        if not fm.get(k):
            err(rel, f"missing frontmatter field: {k}")

    cid = fm.get("id", "")
    if cid and not ID_RE.match(cid):
        err(rel, f"id '{cid}' must match CR-YYYY-NNNN")
    if cid:
        if cid in ids_seen:
            err(rel, f"duplicate id {cid} (first seen in {ids_seen[cid]})")
        else:
            ids_seen[cid] = rel

    if fm.get("client") and fm["client"] != client_folder:
        err(rel, f"client '{fm['client']}' does not match folder '{client_folder}'")

    created = fm.get("createdAt", "")
    if created and not re.match(r"^\d{4}-\d{2}-\d{2}$", created):
        err(rel, f"createdAt '{created}' must be YYYY-MM-DD")

    status = fm.get("status", "")
    if status and status not in STATUSES:
        err(rel, f"status '{status}' not in {sorted(STATUSES)}")

    if status in ("VALIDATED", "DELIVERED"):
        for k in ("validatedBy", "validatedOn"):
            if not fm.get(k):
                err(rel, f"status={status} but missing {k}")
        if fm.get("validatedOn") and not re.match(r"^\d{4}-\d{2}-\d{2}$", fm["validatedOn"]):
            err(rel, f"validatedOn '{fm['validatedOn']}' must be YYYY-MM-DD")

    if status == "DELIVERED":
        for k in ("deliveredIn", "deliveredOn"):
            if not fm.get(k):
                err(rel, f"status=DELIVERED but missing {k}")

    if status == "REJECTED":
        for k in ("rejectedOn", "rejectedReason"):
            if not fm.get(k):
                err(rel, f"status=REJECTED but missing {k}")

    for section in REQUIRED_SECTIONS:
        if section not in body:
            err(rel, f"missing section: {section}")

if errors:
    print("Change-request validation failed:")
    for e in errors: print("  - " + e)
    sys.exit(1)
print(f"OK: {len(files)} change-request(s) validated under {root}/")
PY
}

if [ "$SELF_TEST" -eq 1 ]; then
  echo "=== self-test (RED → GREEN) ==="
  TMP="$(mktemp -d)"
  trap 'rm -rf "$TMP"' EXIT

  # ── RED: seed every distinct failure mode in one directory, prove the
  # validator catches each of them. ──
  mkdir -p "$TMP/change-requests/atlas"
  # Missing frontmatter.
  cat > "$TMP/change-requests/atlas/2026-12-11-no-frontmatter.md" <<'MD'
# Some change
No frontmatter here.
MD
  # Bad id, status, missing createdAt, client mismatch, missing sections,
  # VALIDATED without validatedBy/validatedOn.
  cat > "$TMP/change-requests/atlas/2026-12-11-bad.md" <<'MD'
---
id: NOPE
client: not-atlas
title: Bad everything
requester: Operator
status: HALF_DONE
---
Nothing.
MD
  # Duplicate id with first file (after we fix it). Add a third file to prove
  # the RED path catches duplicates too.
  cat > "$TMP/change-requests/atlas/2026-12-11-dup.md" <<'MD'
---
id: CR-2026-0001
client: atlas
title: Dup id
requester: Op
createdAt: 2026-12-11
status: DRAFT
---
## Description
## Impact
## Effort
MD
  cat > "$TMP/change-requests/atlas/2026-12-11-dup2.md" <<'MD'
---
id: CR-2026-0001
client: atlas
title: Dup id 2
requester: Op
createdAt: 2026-12-11
status: DRAFT
---
## Description
## Impact
## Effort
MD
  if run_validator "$TMP/change-requests" > "$TMP/red.log" 2>&1; then
    echo "RED self-test did NOT fail — validator is broken." >&2
    cat "$TMP/red.log" >&2
    exit 1
  fi
  grep -q "missing YAML frontmatter"       "$TMP/red.log" || { echo "RED: missing FM detector"; exit 1; }
  grep -q "id 'NOPE' must match"           "$TMP/red.log" || { echo "RED: id regex detector"; exit 1; }
  grep -q "client 'not-atlas' does not match" "$TMP/red.log" || { echo "RED: client-folder detector"; exit 1; }
  grep -q "status 'HALF_DONE' not in"      "$TMP/red.log" || { echo "RED: status enum detector"; exit 1; }
  grep -q "duplicate id CR-2026-0001"      "$TMP/red.log" || { echo "RED: dup id detector"; exit 1; }
  echo "RED OK — every failure mode is caught:"
  sed 's/^/  /' "$TMP/red.log"

  # ── GREEN: replace with a single well-formed CR, validator exits 0. ──
  rm "$TMP/change-requests/atlas"/*.md
  cat > "$TMP/change-requests/atlas/2026-12-11-happy.md" <<'MD'
---
id: CR-2026-0001
client: atlas
title: Happy path CR
requester: Operator
createdAt: 2026-12-11
status: DELIVERED
validatedBy: Client contact
validatedOn: 2026-12-10
deliveredIn: v1.0.1
deliveredOn: 2026-12-11
---
## Description
Short description.

## Impact
No prod risk.

## Effort
~1 h.
MD
  run_validator "$TMP/change-requests"
  echo "GREEN OK."
  exit 0
fi

run_validator "$ROOT"
