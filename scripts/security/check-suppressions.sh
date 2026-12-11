#!/usr/bin/env bash
# check-suppressions.sh — fail the build when any <suppress> entry in
# scripts/security/suppressions.xml has an expiresOn date in the past
# (or no expiresOn / reason at all).
#
# Format (copy-paste for new entries):
#
#   <suppress reason="Jackson advisory affects only DataFormat parsers we don't use."
#             expiresOn="2026-12-31">
#     <cve>CVE-2024-99999</cve>
#   </suppress>
#
# Policy: every suppression is reviewed and expires. Expiry ≤ 90 days from
# the day the entry is added; renewals are explicit.

set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
F="$ROOT/scripts/security/suppressions.xml"
TODAY="${FAKE_TODAY:-$(date +%Y-%m-%d)}"

if [ ! -f "$F" ]; then
  echo "No suppressions file ($F). Nothing to check."
  exit 0
fi

fail=0

python3 - "$F" "$TODAY" <<'PY'
import sys, xml.etree.ElementTree as ET
from datetime import date

f, today_s = sys.argv[1], sys.argv[2]
today = date.fromisoformat(today_s)
try:
    tree = ET.parse(f)
except ET.ParseError as e:
    print(f"✗ {f} is not valid XML: {e}")
    sys.exit(3)
root = tree.getroot()
errs = 0
checked = 0
for s in root.iter('suppress'):
    checked += 1
    reason = s.attrib.get('reason', '').strip()
    expires = s.attrib.get('expiresOn', '').strip()
    cves = [c.text.strip() for c in s.iter('cve') if c.text]
    if not reason:
        print(f"✗ {cves or '(no CVE)'} — missing required attribute 'reason'")
        errs += 1
    if not expires:
        print(f"✗ {cves or '(no CVE)'} — missing required attribute 'expiresOn' (YYYY-MM-DD)")
        errs += 1
        continue
    try:
        exp = date.fromisoformat(expires)
    except Exception:
        print(f"✗ {cves} — invalid expiresOn={expires!r} (want YYYY-MM-DD)")
        errs += 1
        continue
    if exp < today:
        print(f"✗ {cves} — EXPIRED on {exp} (today is {today}). Review + renew or remove.")
        errs += 1
if checked == 0:
    print("✓ no suppressions declared")
elif errs == 0:
    print(f"✓ {checked} suppression(s), all valid")
else:
    print(f"\n{errs} invalid suppression(s)")
sys.exit(1 if errs > 0 else 0)
PY
