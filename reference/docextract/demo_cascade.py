#!/usr/bin/env python3
"""
Cascade demo: 3 suppliers × 5 invoices.
  Invoice 1: LLM → draft generated
  Invoice 2: LLM+template compare → ready_for_validation
  (manual validate)
  Invoices 3-5: template bypass, no LLM, ~1s each, ACCEPTED
"""
import json, sys, time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import docextract as de
from suppliers import SupplierDB, diagnose_template

TEMPLATE   = "moroccan.json"
MOROCCAN   = Path("moroccan")
WORK_DIR   = Path("cascade_work")
SUPPLIER_DIR = str(WORK_DIR)

SUPPLIERS = [
    {"ice": "123456789000001", "name": "ACME MAROC SARL",     "layout": "classic"},
    {"ice": "987654321000002", "name": "MAGHREB TECH SARL",   "layout": "modern"},
    {"ice": "112233445000003", "name": "ATLAS SERVICES SARL", "layout": "bilingual"},
]
SUP_PREFIX = ["sup01", "sup02", "sup03"]

WORK_DIR.mkdir(exist_ok=True)
t_base    = json.loads(Path(TEMPLATE).read_text(encoding="utf-8"))
cache_dir = str(Path(TEMPLATE).with_suffix(".ocr_cache"))
db        = SupplierDB(SUPPLIER_DIR)

print("=" * 70)
print("CASCADE DEMO  —  3 suppliers × 5 invoices")
print("=" * 70)

results = []

for si, (sup, prefix) in enumerate(zip(SUPPLIERS, SUP_PREFIX)):
    print(f"\n{'─'*70}")
    print(f"Supplier {si+1}: {sup['name']}  ICE={sup['ice']}")
    print(f"{'─'*70}")

    for inv_idx in range(1, 6):
        layout  = sup["layout"]
        fname   = f"{prefix}_inv0{inv_idx}_{layout}"
        pdf     = MOROCCAN / f"{fname}.pdf"
        gt_path = MOROCCAN / f"{fname}.json"

        if not pdf.exists():
            print(f"  inv{inv_idx}: SKIP (file not found: {pdf})")
            continue

        t0 = time.monotonic()
        r  = de.process(t_base, pdf, mode="single",
                        cache_dir=cache_dir, supplier_db=db)
        elapsed = time.monotonic() - t0

        path_used = r.get("timing", {}).get("path", "LLM")
        status    = r["status"]
        notes     = r.get("supplier_notes", [])

        # Count wrong fields against ground truth
        gt = json.loads(gt_path.read_text(encoding="utf-8"))
        exp_norm, _ = de.normalize_dates(
            gt, t_base.get("date_fields", []), t_base.get("date_format", de.DATE_FMT_OUT))
        all_wrong = de.diff(r["data"], exp_norm)
        # Template path doesn't extract line items; exclude 'lines' from wrong count
        wrong = [w for w in all_wrong if not w.startswith("lines")]

        print(f"  inv{inv_idx}: path={path_used:<8}  status={status:<8}"
              f"  time={elapsed:.1f}s  wrong={len(wrong)}")
        for n in notes:
            print(f"         {n}")
        if wrong:
            print(f"         wrong fields: {wrong}")

        results.append({
            "supplier": sup["name"],
            "invoice":  inv_idx,
            "path":     path_used,
            "status":   status,
            "time_s":   round(elapsed, 2),
            "wrong":    len(wrong),
        })

        # After invoice 2: validate the supplier template
        if inv_idx == 2:
            # Check state after processing invoice 2
            state = db._index.get(sup["ice"], {}).get("state", "unknown")
            print(f"\n  → State after inv2: {state}")
            if state == "ready_for_validation":
                db.set_state(sup["ice"], "validated")
                print(f"  → Validated supplier {sup['ice']}")
            else:
                print(f"  → NOTE: expected ready_for_validation but got {state!r}")
            print()

print(f"\n{'='*70}")
print("SUMMARY")
print(f"{'='*70}")
print(f"{'Supplier':<26} {'Inv':>4} {'Path':<10} {'Status':<8} {'Time':>7} {'Wrong':>6}")
print(f"{'-'*70}")
for r in results:
    print(f"{r['supplier']:<26} {r['invoice']:>4} {r['path']:<10} {r['status']:<8} "
          f"{r['time_s']:>6.1f}s {r['wrong']:>6}")

template_hits = [r for r in results if r["path"] == "template"]
llm_hits      = [r for r in results if r["path"] != "template"]
accepted      = [r for r in results if r["status"] == "ACCEPTED"]
wrong_accepted = [r for r in accepted if r["wrong"] > 0]

print(f"\nLLM calls   : {len(llm_hits)}")
print(f"Template hits: {len(template_hits)}")
print(f"ACCEPTED    : {len(accepted)}/{len(results)}")
if template_hits:
    avg_tmpl_time = sum(r["time_s"] for r in template_hits) / len(template_hits)
    print(f"Avg template time: {avg_tmpl_time:.2f}s")
if wrong_accepted:
    print(f"Wrong-among-ACCEPTED: {wrong_accepted}")
else:
    print("Wrong-among-ACCEPTED: 0")

Path("cascade_work/cascade_results.json").write_text(
    json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
print("\nResults → cascade_work/cascade_results.json")
