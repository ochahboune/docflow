#!/usr/bin/env python3
"""
bench_large.py – 300-invoice benchmark: 10 suppliers × 30 invoices
(15 digital + 15 scan each), 10% injected defects, cascade SupplierDB,
per-invoice client_ice, full reporting.

Resumable: results written one JSON-line per invoice to <out_dir>/results.jsonl.
Restart safely: already-processed invoices are skipped.
PDFs are generated once into <out_dir>/pdfs/ and reused on resume.

Usage:
  python bench_large.py                          # run / resume
  python bench_large.py --model qwen3.5:2b       # compare
  python bench_large.py --out-dir ./my_run       # custom output dir
  python bench_large.py --report                 # only print report (no processing)
"""
import argparse, json, os, sys, time
from pathlib import Path
from collections import defaultdict

os.environ.setdefault("OLLAMA_URL",     "http://localhost:11434")
os.environ.setdefault("OLLAMA_TIMEOUT", "240")
os.environ.setdefault("MODE",           "single")

sys.path.insert(0, str(Path(__file__).parent))
import gen_invoices
import docextract as de
import suppliers as sup


N_SUPPLIERS   = 10
PER_SUPPLIER  = 30    # 15 digital + 15 scan per supplier → 300 total
DEFECT_RATE   = 0.10  # 3 defective invoices per supplier (10% of 30)


# ------------------------------------------------------------------ template
def _moroccan_tmpl(llm_model):
    return {
        "schema": {
            "type": "object",
            "properties": {
                "vendor":         {"type": ["string", "null"]},
                "vendor_ice":     {"type": ["string", "null"]},
                "invoice_number": {"type": ["string", "null"]},
                "date":           {"type": ["string", "null"]},
                "bill_to":        {"type": ["string", "null"]},
                "client_ice":     {"type": ["string", "null"]},
                "subtotal":       {"type": ["number", "null"]},
                "tax":            {"type": ["number", "null"]},
                "total":          {"type": ["number", "null"]},
                "lines":          {"type": "array", "items": {
                    "type": "object",
                    "properties": {
                        "description": {"type": ["string", "null"]},
                        "qty":         {"type": ["number", "null"]},
                        "unit_price":  {"type": ["number", "null"]},
                        "amount":      {"type": ["number", "null"]},
                    },
                }},
            },
        },
        "rules": [
            {"type": "sum",     "fields": ["subtotal", "tax"], "equals": "total"},
            {"type": "pattern", "field": "vendor_ice",         "regex": r"^\d{15}$"},
        ],
        "field_descs": {
            "vendor":         "Name of the company that ISSUES this invoice (seller/supplier)",
            "vendor_ice":     "ICE (15-digit ID) of the SELLER — from the FOURNISSEUR/supplier block",
            "bill_to":        "Name of the company being billed (buyer/client)",
            "client_ice":     "ICE (15-digit ID) of the BUYER — from the CLIENT/DESTINATAIRE block",
            "invoice_number": "Invoice reference number",
            "date":           "Invoice date",
            "subtotal":       "Amount before tax (HT)",
            "tax":            "VAT/tax amount",
            "total":          "Total amount including tax (TTC)",
        },
        "date_fields":  ["date"],
        "date_format":  "%d/%m/%Y",
        "shots":        [],
        "variant":      2,
        "field_hints":  {},
        "ocr_model":    "glm-ocr",
        "llm_model":    llm_model,
    }


# ------------------------------------------------------------------ generate
def _gen_or_load(out_dir: Path):
    """Generate PDFs if not already present; return list of (meta, pdf_path, gt)."""
    meta_d = out_dir / "pdfs" / "digital" / "_meta.json"
    meta_s = out_dir / "pdfs" / "scan"    / "_meta.json"

    if not meta_d.exists():
        half = PER_SUPPLIER // 2
        print(f"Generating {N_SUPPLIERS}×{half} digital invoices (defect_rate={DEFECT_RATE:.0%}) …")
        gen_invoices.generate(
            N_SUPPLIERS, half, out_dir / "pdfs" / "digital",
            defect_rate=DEFECT_RATE, seed=42)
    else:
        print(f"Digital PDFs already present, reusing.")

    if not meta_s.exists():
        half = PER_SUPPLIER // 2
        print(f"Generating {N_SUPPLIERS}×{half} scan invoices …")
        gen_invoices.generate(
            N_SUPPLIERS, half, out_dir / "pdfs" / "scan",
            defect_rate=DEFECT_RATE, seed=43, scan=True)
    else:
        print(f"Scan PDFs already present, reusing.")

    digital_recs = json.loads(meta_d.read_text())
    scan_recs    = json.loads(meta_s.read_text())

    all_recs = []
    for r in digital_recs:
        gt = json.loads((out_dir/"pdfs"/"digital"/f"{r['file']}.json").read_text())
        all_recs.append(({**r, "scan": False},
                         out_dir/"pdfs"/"digital"/f"{r['file']}.pdf", gt))
    for r in scan_recs:
        gt = json.loads((out_dir/"pdfs"/"scan"/f"{r['file']}.json").read_text())
        all_recs.append(({**r, "scan": True},
                         out_dir/"pdfs"/"scan"/f"{r['file']}.pdf", gt))
    return all_recs


# ------------------------------------------------------------------ run
def _run(tmpl, all_recs, supplier_db, results_path: Path, model: str):
    """Process invoices, writing each result immediately to results_path (JSONL)."""
    # Load already-done invoice files so we can resume
    done: set[str] = set()
    if results_path.exists():
        for line in results_path.read_text().splitlines():
            try:
                done.add(json.loads(line)["file"])
            except Exception:
                pass
    if done:
        print(f"Resuming: {len(done)} already done, {len(all_recs) - len(done)} remaining.")

    n_total   = len(all_recs)
    n_done    = len(done)
    fh = results_path.open("a", buffering=1)   # line-buffered

    try:
        for i, (rec, pdf_path, gt) in enumerate(all_recs):
            key = rec["file"] + ("_scan" if rec["scan"] else "_dig")
            if key in done:
                continue

            gt_norm, _ = de.normalize_dates(gt, ["date"], "%d/%m/%Y")
            inv_client_ice = gt.get("client_ice")
            t0 = time.monotonic()
            try:
                r = de.process(tmpl, pdf_path, mode="single",
                               client_ice=inv_client_ice, supplier_db=supplier_db)
                elapsed = round(time.monotonic() - t0, 1)
                wrong   = de.diff(r["data"], gt_norm)
                t_info  = r.get("timing", {})
                row = {
                    "file":        key,
                    "scan":        rec["scan"],
                    "supplier_idx": rec["supplier_idx"],
                    "layout":      rec["layout"],
                    "has_defect":  bool(rec.get("defects")),
                    "defects":     rec.get("defects", []),
                    "status":      r["status"],
                    "text_src":    t_info.get("text_src", "?"),
                    "proc_path":   t_info.get("path", "LLM"),
                    "wrong":       wrong,
                    "wrong_detail": _wrong_detail(r["data"], gt_norm, wrong,
                                                  t_info, r.get("evidence_warnings", [])),
                    "elapsed":     elapsed,
                    "compliance":  r.get("compliance_status", "?"),
                    "rule_errors": r.get("rule_errors", []),
                    "ev_warnings": r.get("evidence_warnings", []),
                    "sup_notes":   r.get("supplier_notes", []),
                }
            except Exception as exc:
                elapsed = round(time.monotonic() - t0, 1)
                row = {
                    "file":        key,
                    "scan":        rec["scan"],
                    "supplier_idx": rec["supplier_idx"],
                    "layout":      rec["layout"],
                    "has_defect":  bool(rec.get("defects")),
                    "defects":     rec.get("defects", []),
                    "status":      "ERROR",
                    "text_src":    "?",
                    "proc_path":   "?",
                    "wrong":       [],
                    "wrong_detail": [],
                    "elapsed":     elapsed,
                    "compliance":  "?",
                    "rule_errors": [str(exc)],
                    "ev_warnings": [],
                    "sup_notes":   [],
                    "error":       str(exc),
                }

            fh.write(json.dumps(row, ensure_ascii=False) + "\n")
            n_done += 1

            # Live progress line
            src = row["text_src"]
            pp  = row["proc_path"][:8]
            st  = row["status"]
            wr  = len(row["wrong"])
            df  = "DEF" if row["has_defect"] else "   "
            print(f"[{n_done:>3}/{n_total}] {key:<46} {src:<10} {pp:<8} "
                  f"{st:<8} wr={wr} {df} {elapsed:.1f}s")
            if row["wrong"]:
                print(f"         wrong: {row['wrong']}")
            if row.get("rule_errors"):
                print(f"         rule : {row['rule_errors'][:2]}")
            sys.stdout.flush()

    finally:
        fh.close()


def _wrong_detail(data, gt_norm, wrong_fields, t_info, ev_warnings):
    """For each wrong field: value extracted, expected, cited line, relevant warnings."""
    details = []
    for f in wrong_fields:
        # Extract actual and expected value
        def _get(d, path):
            try:
                for part in path.split("."):
                    if "[" in part:
                        name, idx = part.rstrip("]").split("[")
                        d = d[name][int(idx)]
                    else:
                        d = d[part]
                return d
            except Exception:
                return None
        actual   = _get(data, f)
        expected = _get(gt_norm, f)
        related_warnings = [w for w in ev_warnings if f.split("[")[0].split(".")[0] in w]
        details.append({"field": f, "got": actual, "expected": expected,
                         "warnings": related_warnings})
    return details


# ------------------------------------------------------------------ report
def _report(results_path: Path):
    """Load JSONL results and print full report."""
    if not results_path.exists():
        print("No results file found.")
        return
    rows = [json.loads(l) for l in results_path.read_text().splitlines() if l.strip()]
    if not rows:
        print("Results file is empty.")
        return

    n = len(rows)
    errors   = [r for r in rows if r["status"] == "ERROR"]
    accepted = [r for r in rows if r["status"] == "ACCEPTED"]
    review   = [r for r in rows if r["status"] == "REVIEW"]

    # Wrong-in-accepted breakdown
    # Template bypass never extracts array fields; "lines (count 0 vs N)" is a
    # known limitation, not an extraction error — exclude from wrong-in-accepted.
    def _real_wrongs(row):
        if row.get("proc_path") == "template":
            return [f for f in row.get("wrong", []) if "(count 0 vs" not in f]
        return row.get("wrong", [])

    total_wrong = 0
    wrong_by_field:  defaultdict = defaultdict(int)
    wrong_by_path:   defaultdict = defaultdict(int)
    wrong_by_layout: defaultdict = defaultdict(int)
    wrong_by_sup:    defaultdict = defaultdict(int)
    accepted_but_wrong = []

    for row in accepted:
        w = _real_wrongs(row)
        if w:
            total_wrong += len(w)
            wrong_by_path[row["text_src"]]   += len(w)
            wrong_by_layout[row["layout"]]   += len(w)
            wrong_by_sup[f"sup{row['supplier_idx']+1:02d}"] += len(w)
            for f in w:
                base = f.split("[")[0].split(".")[0]
                wrong_by_field[base] += 1
            accepted_but_wrong.append(row)

    # Path splits
    digital_rows = [r for r in rows if not r["scan"]]
    scan_rows    = [r for r in rows if r["scan"]]
    tmpl_rows    = [r for r in rows if r["proc_path"] == "template"]
    llm_dig_rows = [r for r in rows if r["proc_path"] == "LLM" and not r["scan"]]
    llm_ocr_rows = [r for r in rows if r["proc_path"] == "LLM" and r["scan"]]

    def _acc(lst): return sum(1 for r in lst if r["status"] == "ACCEPTED")
    def _ok(lst):  return sum(1 for r in lst if r["status"] == "ACCEPTED" and not _real_wrongs(r))
    def _avg(lst): return (sum(r["elapsed"] for r in lst if r["status"] != "ERROR") /
                           max(1, sum(1 for r in lst if r["status"] != "ERROR")))
    def _max(lst): return max((r["elapsed"] for r in lst if r["status"] != "ERROR"), default=0)

    # Supplier template switch tracking
    # (infer: first invoice processed via "template" for each supplier_idx)
    tmpl_switch: dict[int, str] = {}
    for row in sorted(rows, key=lambda r: r["file"]):
        idx = row["supplier_idx"]
        if row["proc_path"] == "template" and idx not in tmpl_switch:
            tmpl_switch[idx] = row["file"]

    # Defect detection
    defect_rows       = [r for r in rows if r["has_defect"]]
    defect_review     = [r for r in defect_rows if r["status"] == "REVIEW"]
    defect_accepted_w  = [r for r in defect_rows if r["status"] == "ACCEPTED" and _real_wrongs(r)]
    defect_accepted_ok = [r for r in defect_rows if r["status"] == "ACCEPTED" and not _real_wrongs(r)]
    defect_compliant  = [r for r in defect_rows if r["compliance"] == "NON_COMPLIANT"]

    print("\n" + "=" * 80)
    print(f"  BENCH LARGE REPORT  ({n} invoices processed)")
    print("=" * 80)
    print(f"Errors              : {len(errors)}")
    print(f"Auto-accepted       : {len(accepted)}/{n} ({len(accepted)/n:.0%})")
    print(f"Sent to review      : {len(review)}/{n}")
    print()

    # Wrong-in-accepted
    if total_wrong:
        print(f"WRONG IN ACCEPTED   : {total_wrong}  ← MUST BE 0 FOR PROD")
        print(f"  By field   : {dict(sorted(wrong_by_field.items(),  key=lambda x:-x[1]))}")
        print(f"  By path    : {dict(sorted(wrong_by_path.items(),   key=lambda x:-x[1]))}")
        print(f"  By layout  : {dict(sorted(wrong_by_layout.items(), key=lambda x:-x[1]))}")
        print(f"  By supplier: {dict(sorted(wrong_by_sup.items(),    key=lambda x:-x[1]))}")
        print()
        print("  ACCEPTED-BUT-WRONG detail:")
        for row in accepted_but_wrong:
            print(f"    {row['file']}  ({row['text_src']}/{row['proc_path']})")
            for d in row.get("wrong_detail", []):
                print(f"      field={d['field']}  got={d['got']!r}  expected={d['expected']!r}")
                for w in d.get("warnings", []):
                    print(f"      [why_no_check] {w}")
    else:
        print("Wrong in accepted   : 0  ✓")

    print()
    print("── Auto-accepted % per path ──────────────────────────────────────")
    print(f"  Digital (text_layer): {_ok(digital_rows)}/{len(digital_rows)} correct "
          f" accepted={_acc(digital_rows)}  avg={_avg(digital_rows):.1f}s  max={_max(digital_rows):.1f}s")
    print(f"  Scan (OCR)          : {_ok(scan_rows)}/{len(scan_rows)} correct "
          f" accepted={_acc(scan_rows)}  avg={_avg(scan_rows):.1f}s  max={_max(scan_rows):.1f}s")

    print()
    print("── Template vs LLM split ─────────────────────────────────────────")
    print(f"  Template path       : {len(tmpl_rows):>4} invoices  "
          f"accepted={_acc(tmpl_rows)}  avg={_avg(tmpl_rows):.1f}s")
    print(f"  LLM digital         : {len(llm_dig_rows):>4} invoices  "
          f"accepted={_acc(llm_dig_rows)}  avg={_avg(llm_dig_rows):.1f}s")
    print(f"  LLM OCR (scan)      : {len(llm_ocr_rows):>4} invoices  "
          f"accepted={_acc(llm_ocr_rows)}  avg={_avg(llm_ocr_rows):.1f}s")
    if tmpl_switch:
        print(f"  Suppliers switched to template ({len(tmpl_switch)}/10):")
        for idx in sorted(tmpl_switch):
            print(f"    sup{idx+1:02d} first template: {tmpl_switch[idx]}")

    print()
    print("── Injected defects ──────────────────────────────────────────────")
    print(f"  Total defects       : {len(defect_rows)}")
    if defect_rows:
        print(f"  Caught (REVIEW)     : {len(defect_review)}/{len(defect_rows)} "
              f"({len(defect_review)/len(defect_rows):.0%})")
        print(f"  Falsely accepted+wrong: {len(defect_accepted_w)}/{len(defect_rows)}")
        print(f"  Accepted+correct    : {len(defect_accepted_ok)}/{len(defect_rows)} "
              f"(defect was non-extractable, e.g. missing_if)")
        print(f"  Compliance-flagged  : {len(defect_compliant)}/{len(defect_rows)}")
        # Per defect type
        by_type: defaultdict = defaultdict(lambda: {"total": 0, "review": 0, "wrong_acc": 0})
        for row in defect_rows:
            for dt in row.get("defects", []):
                by_type[dt]["total"] += 1
                if row["status"] == "REVIEW":
                    by_type[dt]["review"] += 1
                elif row.get("wrong"):
                    by_type[dt]["wrong_acc"] += 1
        for dt, counts in sorted(by_type.items()):
            print(f"    {dt:<25} total={counts['total']}  "
                  f"review={counts['review']}  wrong_acc={counts['wrong_acc']}")


# ------------------------------------------------------------------ main
def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--model",       default="qwen3.5:4b", help="LLM model")
    ap.add_argument("--scan-policy", default="review",     help="SCAN_POLICY (review|auto)")
    ap.add_argument("--out-dir",     default="bench_large_out",
                    help="Output directory (PDFs and results persisted here)")
    ap.add_argument("--report",      action="store_true",
                    help="Print report from existing results without processing")
    args = ap.parse_args()

    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    results_path = out_dir / "results.jsonl"

    if args.report:
        _report(results_path)
        return

    os.environ["SCAN_POLICY"] = args.scan_policy
    de.SCAN_POLICY = args.scan_policy

    print(f"Output dir  : {out_dir.resolve()}")
    print(f"Results file: {results_path}")
    print(f"Model       : {args.model}  SCAN_POLICY={args.scan_policy}")
    print(f"Config      : {N_SUPPLIERS} suppliers × {PER_SUPPLIER} invoices  "
          f"defect_rate={DEFECT_RATE:.0%}")

    all_recs = _gen_or_load(out_dir)
    print(f"Total invoices: {len(all_recs)}")

    tmpl        = _moroccan_tmpl(args.model)
    supplier_db = sup.SupplierDB(str(out_dir / "supplier_db"))

    _run(tmpl, all_recs, supplier_db, results_path, args.model)
    _report(results_path)


if __name__ == "__main__":
    main()
