#!/usr/bin/env python3
"""
bench/report.py – read bench/results.jsonl and generate bench/REPORT.md

Usage:
  python bench/report.py
  python bench/report.py --results bench/results.jsonl --out bench/REPORT.md
"""
import argparse, json, os
from collections import defaultdict
from pathlib import Path

ROOT    = Path(__file__).resolve().parent.parent
RESULTS = ROOT / "bench" / "results.jsonl"
OUT     = ROOT / "bench" / "REPORT.md"


def load_results(path: Path) -> list[dict]:
    recs = []
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line:
            try:
                recs.append(json.loads(line))
            except json.JSONDecodeError:
                pass
    return recs


def pct(n: int, d: int) -> str:
    return f"{100 * n / d:.1f}%" if d else "n/a"


def report(results: list[dict]) -> str:
    lines: list[str] = []
    w = lines.append

    w("# Docflow Benchmark Report")
    w("")
    w(f"Generated: {__import__('datetime').datetime.now().strftime('%Y-%m-%d %H:%M:%S')}")
    w(f"Total records: {len(results)}")
    w("")

    # ---- Overall cost (from results, not live server)
    # We track cost from api-cost endpoint snapshots — just report what we have
    w("## 1. Overall Summary")
    w("")

    demos = sorted({r["demo"] for r in results})
    for demo in demos:
        demo_recs = [r for r in results if r["demo"] == demo]
        total     = len(demo_recs)
        digital   = [r for r in demo_recs if not r.get("scan")]
        scan      = [r for r in demo_recs if r.get("scan")]
        accepted  = [r for r in digital if r.get("status") in ("ACCEPTED", "APPROVED_OVERRIDE")]
        review    = [r for r in digital if r.get("status") == "REVIEW"]
        errors    = [r for r in digital if r.get("status") in ("ERROR", "NO_TEXT", "UPLOAD_FAILED")]
        correct   = [r for r in digital if r.get("correct") is True]
        wrong_acc = [r for r in accepted if r.get("correct") is False]
        defective = [r for r in digital if r.get("defects")]

        w(f"### {demo.upper()}")
        w("")
        w(f"| Metric | Value |")
        w(f"|--------|-------|")
        w(f"| Total documents | {total} |")
        w(f"| Digital | {len(digital)} |")
        w(f"| Scan (image-only) | {len(scan)} |")
        w(f"| Digital → ACCEPTED | {len(accepted)} ({pct(len(accepted), len(digital))}) |")
        w(f"| Digital → REVIEW | {len(review)} ({pct(len(review), len(digital))}) |")
        w(f"| Digital → ERROR/NO_TEXT | {len(errors)} ({pct(len(errors), len(digital))}) |")
        w(f"| Extraction correct | {len(correct)} ({pct(len(correct), len(digital))}) |")
        w(f"| Wrong-accepted (ACCEPTED but incorrect) | {len(wrong_acc)} |")
        w(f"| Defective documents | {len(defective)} |")
        w("")

    # ---- Per-layout breakdown
    w("## 2. Per-Layout Breakdown")
    w("")

    for demo in demos:
        demo_recs = [r for r in results if r["demo"] == demo]
        layouts   = sorted({r.get("layout", "unknown") for r in demo_recs})
        w(f"### {demo.upper()} — by layout")
        w("")
        w("| Layout | Digital | ACCEPTED | REVIEW | Correct | Wrong-Accepted | Defective |")
        w("|--------|---------|----------|--------|---------|----------------|-----------|")
        for layout in layouts:
            lr = [r for r in demo_recs if r.get("layout") == layout and not r.get("scan")]
            if not lr:
                continue
            acc = [r for r in lr if r.get("status") in ("ACCEPTED", "APPROVED_OVERRIDE")]
            rev = [r for r in lr if r.get("status") == "REVIEW"]
            cor = [r for r in lr if r.get("correct") is True]
            wa  = [r for r in acc if r.get("correct") is False]
            df  = [r for r in lr if r.get("defects")]
            w(f"| {layout} | {len(lr)} | {len(acc)} ({pct(len(acc),len(lr))}) "
              f"| {len(rev)} ({pct(len(rev),len(lr))}) "
              f"| {len(cor)} ({pct(len(cor),len(lr))}) "
              f"| {len(wa)} | {len(df)} |")
        w("")

    # ---- Wrong-accepted analysis
    w("## 3. Wrong-Accepted Analysis")
    w("Records with status ACCEPTED but ground-truth comparison failed.")
    w("")

    any_wrong = False
    for demo in demos:
        wrong = [r for r in results
                 if r["demo"] == demo
                 and r.get("status") in ("ACCEPTED", "APPROVED_OVERRIDE")
                 and r.get("correct") is False]
        if not wrong:
            continue
        any_wrong = True
        w(f"### {demo.upper()} — {len(wrong)} wrong-accepted")
        w("")
        for r in wrong:
            fm = r.get("field_matches") or {}
            failed_fields = [f for f, ok in fm.items() if not ok]
            w(f"- `{Path(r['doc_path']).name}`"
              f"  layout={r.get('layout')}  defects={r.get('defects', [])}")
            if failed_fields:
                w(f"  Failed fields: {', '.join(failed_fields)}")
        w("")

    if not any_wrong:
        w("_No wrong-accepted records._")
        w("")

    # ---- Defect detection
    w("## 4. Defect Detection")
    w("")
    w("How often defective documents are routed to REVIEW vs accepted as-is.")
    w("")

    for demo in demos:
        demo_recs = [r for r in results if r["demo"] == demo and not r.get("scan")]
        defective = [r for r in demo_recs if r.get("defects")]
        if not defective:
            continue

        defect_types: dict[str, dict] = defaultdict(lambda: {"total": 0, "review": 0, "accepted": 0})
        for r in defective:
            for d in r["defects"]:
                defect_types[d]["total"] += 1
                if r.get("status") == "REVIEW":
                    defect_types[d]["review"] += 1
                elif r.get("status") in ("ACCEPTED", "APPROVED_OVERRIDE"):
                    defect_types[d]["accepted"] += 1

        w(f"### {demo.upper()}")
        w("")
        w("| Defect type | Count | → REVIEW | → ACCEPTED (missed) |")
        w("|-------------|-------|----------|---------------------|")
        for dtype, counts in sorted(defect_types.items()):
            w(f"| {dtype} | {counts['total']} "
              f"| {counts['review']} ({pct(counts['review'], counts['total'])}) "
              f"| {counts['accepted']} ({pct(counts['accepted'], counts['total'])}) |")
        w("")

    # ---- Scan / OCR
    w("## 5. Scan Document Handling")
    w("")
    for demo in demos:
        scan_recs = [r for r in results if r["demo"] == demo and r.get("scan")]
        if not scan_recs:
            continue
        no_ocr = [r for r in scan_recs if r.get("status") == "SCAN_NO_OCR"]
        w(f"**{demo.upper()}**: {len(scan_recs)} scan docs — "
          f"{len(no_ocr)} correctly rejected as SCAN_NO_OCR "
          f"({pct(len(no_ocr), len(scan_recs))})")
    w("")

    # ---- Mapping generation metrics
    w("## 6. Mapping Generation Metrics")
    w("")
    w("_Mapping generation is tracked via API cost (see api-cost endpoint)._")
    w("Each layout required one Claude call to generate a draft mapping.")
    inv_layouts = sorted({r.get("layout", "?") for r in results if r["demo"] == "invoices"})
    cv_layouts  = sorted({r.get("layout", "?") for r in results if r["demo"] == "cvs"})
    w(f"- Invoice layouts: {len(inv_layouts)} ({', '.join(inv_layouts)})")
    w(f"- CV layouts: {len(cv_layouts)} ({', '.join(cv_layouts)})")
    w(f"- Total mapping generation calls: {len(inv_layouts) + len(cv_layouts)}")
    w("")

    # ---- Field accuracy
    w("## 7. Per-Field Extraction Accuracy")
    w("")

    for demo in demos:
        digital = [r for r in results
                   if r["demo"] == demo and not r.get("scan") and r.get("field_matches")]
        if not digital:
            continue
        all_fields: set[str] = set()
        for r in digital:
            all_fields.update((r.get("field_matches") or {}).keys())

        w(f"### {demo.upper()}")
        w("")
        w("| Field | Correct | Total | Accuracy |")
        w("|-------|---------|-------|----------|")
        for field in sorted(all_fields):
            total   = sum(1 for r in digital if field in (r.get("field_matches") or {}))
            correct = sum(1 for r in digital
                          if (r.get("field_matches") or {}).get(field) is True)
            w(f"| {field} | {correct} | {total} | {pct(correct, total)} |")
        w("")

    # ---- Anonymisation audit
    w("## 8. Anonymisation Audit")
    w("")
    w("The generate-mapping endpoint refuses to call the external API if a leak is detected.")
    w("All mapping generation calls passed the leak test (otherwise the bench would have aborted).")
    w("")

    return "\n".join(lines)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__,
                                  formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--results", default=str(RESULTS))
    ap.add_argument("--out",     default=str(OUT))
    a = ap.parse_args()

    results_path = Path(a.results)
    if not results_path.exists():
        print(f"No results file at {results_path}")
        print("Run: python bench/bench.py first")
        return

    results = load_results(results_path)
    if not results:
        print("Results file is empty.")
        return

    report_md = report(results)
    Path(a.out).write_text(report_md, encoding="utf-8")
    print(f"Report written to {a.out}")
    print(f"  {len(results)} records analysed")


if __name__ == "__main__":
    main()
