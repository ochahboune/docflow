#!/usr/bin/env python3
"""
bench_real.py – real-model benchmark for B/G checks.

Temporarily sets OLLAMA_URL to http://localhost:11434 (real Ollama),
generates 30 invoices (15 digital + 15 scan, 3 suppliers),
processes each with process(), and reports a table.

Usage:
  python bench_real.py [--client <ICE>] [--4b]
  --client  known buyer ICE (enables rule 1 / swap detection)
  --4b      also run qwen3.5:4b comparison after the 2b run
"""
import argparse, json, os, sys, tempfile, time
from pathlib import Path

os.environ["OLLAMA_URL"]     = "http://localhost:11434"
os.environ["OLLAMA_TIMEOUT"] = "240"
os.environ["MODE"]           = "single"

sys.path.insert(0, str(Path(__file__).parent))
import gen_invoices
import docextract as de
import suppliers as sup


def _moroccan_tmpl(llm_model="qwen3.5:2b"):
    """Build a minimal template matching gen_invoices PDF schema."""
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
        # Explicit field descriptions sent in the prompt (rule 5)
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


def _run_bench(tmpl, all_recs, label=""):
    """Run benchmark; each record supplies its own gt client_ice per invoice."""
    rows = []
    for rec, pdf_path, gt in all_recs:
        gt_norm, _ = de.normalize_dates(gt, ["date"], "%d/%m/%Y")
        # Per-invoice client ICE from ground truth (rule 1 enforcement)
        inv_client_ice = gt.get("client_ice")
        t0 = time.monotonic()
        try:
            r = de.process(tmpl, pdf_path, mode="single", client_ice=inv_client_ice)
        except Exception as exc:
            rows.append({
                "file":    rec["file"],
                "scan":    "scan" in str(pdf_path),
                "status":  "ERROR",
                "path":    "?",
                "wrong":   [],
                "elapsed": round(time.monotonic() - t0, 1),
                "error":   str(exc),
                "compliance": "?",
            })
            continue
        elapsed = round(time.monotonic() - t0, 1)
        wrong   = de.diff(r["data"], gt_norm)
        rows.append({
            "file":        rec["file"],
            "scan":        "scan" in str(pdf_path),
            "status":      r["status"],
            "path":        r.get("timing", {}).get("text_src", "?"),
            "wrong":       wrong,
            "elapsed":     elapsed,
            "compliance":  r.get("compliance_status", "?"),
            "rule_errors": r.get("rule_errors", []),
        })

    hdr = f"\n{'File':<40} {'Src':<12} {'Status':<10} {'Wrong':<6} {'Compl':<14} {'Time':>6}"
    if label:
        print(f"\n{'='*70}")
        print(f"  {label}")
        print('='*70)
    print(hdr)
    print("-" * 100)

    accepted = accepted_ok = total_wrong_accepted = 0
    wrong_by_field:  dict[str, int] = {}
    wrong_by_sup:    dict[str, int] = {}
    wrong_by_path:   dict[str, int] = {}

    for row in rows:
        src_s   = row.get("path", "?")
        wrong_s = str(len(row.get("wrong", [])))
        comp_s  = row.get("compliance", "?")
        print(f"{row['file']:<40} {src_s:<12} {row['status']:<10} "
              f"{wrong_s:<6} {comp_s:<14} {row['elapsed']:>5.1f}s")
        if row.get("wrong"):
            print(f"  wrong fields: {row['wrong']}")
        if row.get("rule_errors"):
            print(f"  rule errors:  {row['rule_errors']}")
        if row["status"] == "ACCEPTED":
            accepted += 1
            w = row.get("wrong", [])
            if w:
                total_wrong_accepted += len(w)
                sup_key  = row["file"].split("_inv")[0]
                path_key = row.get("path", "?")
                wrong_by_sup[sup_key]   = wrong_by_sup.get(sup_key, 0)   + len(w)
                wrong_by_path[path_key] = wrong_by_path.get(path_key, 0) + len(w)
                for f in w:
                    base = f.split("[")[0].split(".")[0]
                    wrong_by_field[base] = wrong_by_field.get(base, 0) + 1
            else:
                accepted_ok += 1

    n = len(rows)
    digital_rows = [r for r in rows if not r["scan"]]
    scan_rows    = [r for r in rows if r["scan"]]
    d_ok  = sum(1 for r in digital_rows if r["status"] == "ACCEPTED" and not r.get("wrong"))
    s_ok  = sum(1 for r in scan_rows    if r["status"] == "ACCEPTED" and not r.get("wrong"))
    d_acc = sum(1 for r in digital_rows if r["status"] == "ACCEPTED")
    s_acc = sum(1 for r in scan_rows    if r["status"] == "ACCEPTED")

    # Average times by path
    d_times = [r["elapsed"] for r in digital_rows if r["status"] != "ERROR"]
    s_times = [r["elapsed"] for r in scan_rows    if r["status"] != "ERROR"]
    d_avg = sum(d_times) / len(d_times) if d_times else 0
    s_avg = sum(s_times) / len(s_times) if s_times else 0

    print("\n======== SUMMARY ========")
    print(f"Total invoices    : {n}")
    print(f"Auto-accepted     : {accepted}/{n} ({accepted/n:.0%})")
    if accepted:
        print(f"Correct (accepted): {accepted_ok}/{accepted} ({accepted_ok/accepted:.0%})")
        if total_wrong_accepted:
            print(f"Wrong in accepted : {total_wrong_accepted} fields  ← MUST BE 0 FOR PROD")
            print(f"  By field   : {dict(sorted(wrong_by_field.items(), key=lambda x:-x[1]))}")
            print(f"  By supplier: {dict(sorted(wrong_by_sup.items(), key=lambda x:-x[1]))}")
            print(f"  By path    : {dict(sorted(wrong_by_path.items(), key=lambda x:-x[1]))}")
        else:
            print(f"Wrong in accepted : 0  ✓")
    review = n - accepted
    print(f"Sent to review    : {review}/{n}")
    if len(digital_rows):
        print(f"Digital accuracy  : {d_ok}/{len(digital_rows)} accepted-correct  "
              f"(accepted: {d_acc}/{len(digital_rows)},  avg {d_avg:.1f}s)")
    if len(scan_rows):
        print(f"Scan accuracy     : {s_ok}/{len(scan_rows)} accepted-correct  "
              f"(accepted: {s_acc}/{len(scan_rows)},  avg {s_avg:.1f}s)")
    return rows


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--4b", dest="run4b", action="store_true",
                    help="Also run qwen3.5:4b comparison")
    args = ap.parse_args()

    with tempfile.TemporaryDirectory() as td:
        td = Path(td)
        print("Generating 15 digital invoices ...")
        digital_recs = gen_invoices.generate(3, 5, td / "digital", seed=42)
        print("Generating 15 scan invoices ...")
        scan_recs    = gen_invoices.generate(3, 5, td / "scan",    seed=43, scan=True)

        all_recs = [(r, td / "digital" / f"{r['file']}.pdf",
                     json.loads((td / "digital" / f"{r['file']}.json").read_text()))
                    for r in digital_recs]
        all_recs += [(r, td / "scan" / f"{r['file']}.pdf",
                      json.loads((td / "scan" / f"{r['file']}.json").read_text()))
                     for r in scan_recs]

        # client_ice is now read per-invoice from gt["client_ice"] inside _run_bench
        print("\nClient ICE: per-invoice from ground truth (rule 1 enforcement)")

        # --- 2b run ---
        tmpl_2b = _moroccan_tmpl("qwen3.5:2b")
        print(f"\nProcessing {len(all_recs)} invoices with real qwen3.5:2b ...\n")
        _run_bench(tmpl_2b, all_recs, label="qwen3.5:2b")

        # --- 4b run (optional) ---
        if args.run4b:
            tmpl_4b = _moroccan_tmpl("qwen3.5:4b")
            print(f"\nProcessing {len(all_recs)} invoices with real qwen3.5:4b ...\n")
            _run_bench(tmpl_4b, all_recs, label="qwen3.5:4b")


if __name__ == "__main__":
    main()
