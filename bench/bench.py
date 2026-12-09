#!/usr/bin/env python3
"""
bench/bench.py – run the full docflow benchmark using the live HTTP API.

Requirements:
  - Server running at BASE_URL (default http://localhost:8080)
  - ANTHROPIC_API_KEY set in environment
  - bench/data/ already populated (run gen_data.py first)

Usage:
  ANTHROPIC_API_KEY=sk-ant-... python bench/bench.py
  BENCH_BUDGET_USD=5 BASE_URL=http://localhost:8080 python bench/bench.py

Outputs:
  bench/results.jsonl  – one JSON line per document (resumable)
  bench/state.json     – project/transformation IDs for resumability
"""

import json, os, sys, time
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parent.parent
DATA_DIR  = ROOT / "bench" / "data"
RESULTS   = ROOT / "bench" / "results.jsonl"
STATE_FILE = ROOT / "bench" / "state.json"

BASE_URL       = os.environ.get("BASE_URL", "http://localhost:8080")
API_USER       = os.environ.get("DOCFLOW_USER", "admin")
API_PASS       = os.environ.get("DOCFLOW_PASS", "changeme")
BENCH_BUDGET_USD = float(os.environ.get("BENCH_BUDGET_USD", "10.0"))

try:
    import pypdfium2 as pdfium
    HAS_PDFIUM = True
except ImportError:
    HAS_PDFIUM = False

try:
    import requests
except ImportError:
    sys.exit("pip install requests")


# ------------------------------------------------------------------ session
def make_session() -> requests.Session:
    s = requests.Session()
    s.auth = (API_USER, API_PASS)
    return s


SESSION: requests.Session = None  # type: ignore


def api(method: str, path: str, **kwargs) -> requests.Response:
    url = BASE_URL + path
    resp = SESSION.request(method, url, timeout=120, **kwargs)
    return resp


def check_server() -> None:
    try:
        r = api("GET", "/api/v1/health")
        r.raise_for_status()
    except Exception as e:
        sys.exit(f"Server not reachable at {BASE_URL}: {e}\n"
                 f"Start it with:\n"
                 f"  java -jar docflow-app/target/docflow-app-1.0.0-SNAPSHOT-exec.jar")


# ------------------------------------------------------------------ cost guard
def get_total_cost() -> float:
    try:
        r = api("GET", "/api/v1/api-cost")
        return float(r.json().get("totalCostUsd", 0))
    except Exception:
        return 0.0


_cost_at_start: float = 0.0


def check_budget(label: str = "") -> None:
    total = get_total_cost() - _cost_at_start
    if total >= BENCH_BUDGET_USD:
        sys.exit(f"\nBudget exceeded: ${total:.4f} >= ${BENCH_BUDGET_USD:.2f}"
                 + (f" (after {label})" if label else "")
                 + "\nResults so far saved to bench/results.jsonl")


# ------------------------------------------------------------------ resumability
def load_state() -> dict:
    if STATE_FILE.exists():
        return json.loads(STATE_FILE.read_text())
    return {}


def save_state(state: dict) -> None:
    STATE_FILE.write_text(json.dumps(state, indent=2))


def load_done_docs() -> set[str]:
    if not RESULTS.exists():
        return set()
    done = set()
    for line in RESULTS.read_text().splitlines():
        try:
            rec = json.loads(line)
            done.add(rec["doc_path"])
        except Exception:
            pass
    return done


def append_result(rec: dict) -> None:
    with RESULTS.open("a", encoding="utf-8") as f:
        f.write(json.dumps(rec, ensure_ascii=False) + "\n")


# ------------------------------------------------------------------ PDF helpers
def extract_text_from_pdf(pdf_path: Path) -> str | None:
    """Extract text layer from a digital PDF. Returns None for scan-only PDFs."""
    if not HAS_PDFIUM:
        return None
    try:
        doc = pdfium.PdfDocument(str(pdf_path))
        parts = []
        for page in doc:
            tp = page.get_textpage()
            text = tp.get_text_range()
            if text:
                parts.append(text)
        full = "\n".join(parts).strip()
        return full if full else None
    except Exception:
        return None


# ------------------------------------------------------------------ server helpers
def create_project(name: str) -> int:
    r = api("POST", "/api/v1/projects",
            json={"name": name, "cloudPolicy": "local"})
    r.raise_for_status()
    return r.json()["id"]


def create_transformation(project_id: int, name: str, definition: str) -> int:
    r = api("POST", f"/api/v1/projects/{project_id}/transformations",
            json={"name": name, "definition": definition})
    r.raise_for_status()
    return r.json()["id"]


def generate_mapping(transformation_id: int,
                     examples: list[dict],
                     field_descriptions: dict) -> dict | None:
    r = api("POST", f"/api/v1/transformations/{transformation_id}/generate-mapping",
            json={"examples": examples, "fieldDescriptions": field_descriptions})
    if r.status_code == 503:
        print("    [WARN] generate-mapping: ANTHROPIC_API_KEY not configured on server side")
        return None
    if r.status_code == 502:
        print(f"    [WARN] generate-mapping: AI error: {r.json().get('error')}")
        return None
    r.raise_for_status()
    return r.json()


def submit_mapping(mapping_id: int) -> bool:
    r = api("POST", f"/api/v1/mappings/{mapping_id}/submit")
    return r.status_code == 200


def validate_mapping(mapping_id: int) -> bool:
    r = api("POST", f"/api/v1/mappings/{mapping_id}/validate")
    return r.status_code == 200


def upload_document_as_text(project_id: int, text: str, filename: str) -> int | None:
    files = {"file": (filename, text.encode("utf-8"), "text/plain")}
    r = api("POST", f"/api/v1/projects/{project_id}/documents", files=files)
    if r.status_code != 201:
        return None
    return r.json()["id"]


def upload_document_as_pdf(project_id: int, pdf_bytes: bytes, filename: str) -> int | None:
    files = {"file": (filename, pdf_bytes, "application/pdf")}
    r = api("POST", f"/api/v1/projects/{project_id}/documents", files=files)
    if r.status_code != 201:
        return None
    return r.json()["id"]


def process_document(doc_id: int, transformation_id: int) -> dict:
    r = api("POST", f"/api/v1/documents/{doc_id}/process",
            params={"transformationId": transformation_id})
    if r.status_code == 200:
        return r.json()
    return {"status": "ERROR", "error": r.text[:200]}


# ------------------------------------------------------------------ comparison
def compare_extracted(extracted_json: str | None, ground_truth: dict,
                      numeric_fields: list[str]) -> dict:
    if not extracted_json:
        return {"correct": False, "field_matches": {}}
    try:
        extracted = json.loads(extracted_json)
    except Exception:
        return {"correct": False, "field_matches": {}}

    matches = {}
    for field, expected in ground_truth.items():
        if field == "lines":
            continue
        got = extracted.get(field)
        if got is None:
            matches[field] = False
            continue
        if field in numeric_fields:
            try:
                matches[field] = abs(float(str(got)) - float(str(expected))) < 0.015
            except Exception:
                matches[field] = False
        else:
            matches[field] = str(got).strip().lower() == str(expected).strip().lower()

    all_correct = all(matches.values()) if matches else False
    return {"correct": all_correct, "field_matches": matches}


# ------------------------------------------------------------------ invoice pipeline
INVOICE_DEFINITION = """
name: invoice_extraction
description: Extract fields from Moroccan invoices
schema:
  properties:
    vendor:
      type: string
    vendor_ice:
      type: string
    invoice_number:
      type: string
    date:
      type: string
    bill_to:
      type: string
    client_ice:
      type: string
    subtotal:
      type: number
    tax:
      type: number
    total:
      type: number
fieldDescriptions:
  vendor: "Company name of the invoice issuer (Fournisseur / Raison sociale / Dénomination)"
  vendor_ice: "Tax identifier of the vendor (ICE number, 15 digits)"
  invoice_number: "Invoice reference number (N° Facture / Numéro facture / Réf. facture)"
  date: "Invoice date in original format"
  bill_to: "Client / buyer company name (Client / Destinataire / Acheteur)"
  client_ice: "Tax identifier of the client (ICE, 15 digits) — may be missing"
  subtotal: "Amount before tax (HT — hors taxes / Montant HT)"
  tax: "Tax amount (TVA / Total TVA / Montant TVA)"
  total: "Total amount including tax (TTC — Total TTC / Net à payer / Total toutes taxes)"
checks:
  - type: sum
    id: total_check
    addends: [subtotal, tax]
    result: total
""".strip()

INVOICE_NUMERIC_FIELDS = ["subtotal", "tax", "total"]

INVOICE_FIELD_DESCRIPTIONS = {
    "vendor":         "Company name of the invoice issuer",
    "vendor_ice":     "ICE number (15 digits) of the vendor",
    "invoice_number": "Invoice reference number",
    "date":           "Invoice date",
    "bill_to":        "Client/buyer company name",
    "client_ice":     "ICE number (15 digits) of the client",
    "subtotal":       "Amount before tax (HT)",
    "tax":            "Tax amount (TVA)",
    "total":          "Total amount including tax (TTC)",
}


def run_invoice_demo(state: dict, done_docs: set[str]) -> None:
    print("\n========== INVOICES ===========")
    inv_meta_path = DATA_DIR / "invoices" / "_meta.json"
    if not inv_meta_path.exists():
        print("[SKIP] No invoice data found. Run: python bench/gen_data.py --invoices-only")
        return

    all_recs: list[dict] = json.loads(inv_meta_path.read_text())
    digital_recs = [r for r in all_recs if not r.get("scan")]
    scan_recs    = [r for r in all_recs if r.get("scan")]

    # Group digital by layout
    layouts: dict[str, list[dict]] = {}
    for r in digital_recs:
        layouts.setdefault(r["layout"], []).append(r)

    # Create project once
    proj_key = "invoice_project_id"
    if proj_key not in state:
        pid = create_project("bench_invoices")
        state[proj_key] = pid
        save_state(state)
        print(f"  Created project id={pid}")
    project_id = state[proj_key]

    # Create one transformation per layout
    t_start = time.monotonic()
    for layout_name, recs in sorted(layouts.items()):
        t_key = f"invoice_t_{layout_name}"
        m_key = f"invoice_m_{layout_name}"

        if t_key not in state:
            tid = create_transformation(project_id,
                                        f"invoice_{layout_name}",
                                        INVOICE_DEFINITION)
            state[t_key] = tid
            save_state(state)
            print(f"  [{layout_name}] Created transformation id={tid}")
        tid = state[t_key]

        # Generate mapping from first 2 digital examples if not done
        if m_key not in state:
            examples = recs[:2]
            ex_list: list[dict[str, Any]] = []
            for rec in examples:
                pdf_path = DATA_DIR / "invoices" / "digital" / f"{rec['file']}.pdf"
                gt_path  = DATA_DIR / "invoices" / "digital" / f"{rec['file']}.json"
                if not pdf_path.exists():
                    continue
                text = extract_text_from_pdf(pdf_path)
                if not text:
                    print(f"    [{layout_name}] Warning: could not extract text from {pdf_path.name}")
                    continue
                gt = json.loads(gt_path.read_text()) if gt_path.exists() else {}
                ex_list.append({"text": text, "expected": gt})

            if ex_list:
                cost_before = get_total_cost()
                print(f"  [{layout_name}] Generating mapping from {len(ex_list)} examples…")
                mapping = generate_mapping(tid, ex_list, INVOICE_FIELD_DESCRIPTIONS)
                cost_after = get_total_cost()
                print(f"    cost delta: ${cost_after - cost_before:.4f}")
                check_budget(f"invoice mapping {layout_name}")

                if mapping:
                    mid = mapping["id"]
                    state[m_key] = mid
                    save_state(state)

                    # Submit + validate (simulating human review)
                    if submit_mapping(mid) and validate_mapping(mid):
                        print(f"    [{layout_name}] Mapping id={mid} validated")
                    else:
                        print(f"    [{layout_name}] Warning: mapping submission/validation failed")
                else:
                    print(f"    [{layout_name}] Mapping generation failed — skipping this layout")
            else:
                print(f"    [{layout_name}] No usable examples — skipping mapping generation")

        # Process digital docs
        for rec in recs:
            doc_path = str(DATA_DIR / "invoices" / "digital" / f"{rec['file']}.pdf")
            if doc_path in done_docs:
                continue

            pdf_path = Path(doc_path)
            gt_path  = DATA_DIR / "invoices" / "digital" / f"{rec['file']}.json"
            gt = json.loads(gt_path.read_text()) if gt_path.exists() else {}

            text = extract_text_from_pdf(pdf_path)
            if not text:
                append_result({
                    "demo": "invoices", "layout": layout_name, "doc_path": doc_path,
                    "doc_id": None, "status": "NO_TEXT", "scan": False,
                    "defects": rec.get("defects", []), "ground_truth": gt,
                    "extracted": None, "correct": None,
                })
                done_docs.add(doc_path)
                continue

            doc_id = upload_document_as_text(project_id, text, rec["file"] + ".txt")
            if doc_id is None:
                append_result({
                    "demo": "invoices", "layout": layout_name, "doc_path": doc_path,
                    "doc_id": None, "status": "UPLOAD_FAILED", "scan": False,
                    "defects": rec.get("defects", []), "ground_truth": gt,
                    "extracted": None, "correct": None,
                })
                done_docs.add(doc_path)
                continue

            result = process_document(doc_id, tid)
            status = result.get("status", "ERROR")
            comp = compare_extracted(result.get("dataJson"), gt, INVOICE_NUMERIC_FIELDS)

            print(f"    {rec['file']:40s}  {status:12s}  correct={comp['correct']}"
                  + (f"  DEFECTS={rec['defects']}" if rec.get("defects") else ""))

            append_result({
                "demo": "invoices", "layout": layout_name, "doc_path": doc_path,
                "doc_id": doc_id, "status": status, "scan": False,
                "defects": rec.get("defects", []), "ground_truth": gt,
                "extracted": result.get("dataJson"), "correct": comp["correct"],
                "field_matches": comp["field_matches"],
                "processing_path": result.get("path"),
                "record_id": result.get("recordId"),
            })
            done_docs.add(doc_path)

    # Scan docs: upload PDF, expect processing to fail (no text layer)
    print(f"\n  Processing {len(scan_recs)} scan invoices…")
    for rec in scan_recs:
        doc_path = str(DATA_DIR / "invoices" / "scan" / f"{rec['file']}.pdf")
        if doc_path in done_docs:
            continue
        pdf_path = Path(doc_path)
        gt_path  = DATA_DIR / "invoices" / "scan" / f"{rec['file']}.json"
        gt = json.loads(gt_path.read_text()) if gt_path.exists() else {}

        # Upload PDF to the project (any transformation will do)
        first_tid = next(
            (state[f"invoice_t_{lay}"] for lay in layouts if f"invoice_t_{lay}" in state),
            None
        )
        if first_tid is None:
            done_docs.add(doc_path)
            continue

        doc_id = upload_document_as_pdf(project_id, pdf_path.read_bytes(), rec["file"] + ".pdf")
        if doc_id is None:
            append_result({
                "demo": "invoices", "layout": rec["layout"], "doc_path": doc_path,
                "doc_id": None, "status": "UPLOAD_FAILED", "scan": True,
                "defects": rec.get("defects", []), "ground_truth": gt,
                "extracted": None, "correct": None,
            })
            done_docs.add(doc_path)
            continue

        result = process_document(doc_id, first_tid)
        status = "SCAN_NO_OCR" if result.get("status") == "ERROR" else result.get("status", "ERROR")

        append_result({
            "demo": "invoices", "layout": rec["layout"], "doc_path": doc_path,
            "doc_id": doc_id, "status": status, "scan": True,
            "defects": rec.get("defects", []), "ground_truth": gt,
            "extracted": None, "correct": None,
        })
        done_docs.add(doc_path)

    elapsed = time.monotonic() - t_start
    print(f"\n  Invoice demo done in {elapsed:.1f}s")


# ------------------------------------------------------------------ CV pipeline
CV_DEFINITION = """
name: cv_extraction
description: Extract key fields from CVs and resumes
schema:
  properties:
    full_name:
      type: string
    email:
      type: string
    phone:
      type: string
    location:
      type: string
    job_title:
      type: string
    skills:
      type: string
fieldDescriptions:
  full_name: "Candidate's full name (Nom et prénom)"
  email: "Email address"
  phone: "Phone number in any format"
  location: "City or region of residence (Ville / Localisation)"
  job_title: "Desired position or professional title (Poste / Position)"
  skills: "Key technical and soft skills, comma-separated (Compétences / Skills)"
checks:
  - type: pattern
    id: email_format
    field: email
    pattern: "^[^@]+@[^@]+\\\\.[^@]+$"
""".strip()

CV_NUMERIC_FIELDS: list[str] = []

CV_FIELD_DESCRIPTIONS = {
    "full_name": "Candidate's full name",
    "email":     "Email address",
    "phone":     "Phone number",
    "location":  "City of residence",
    "job_title": "Desired or current professional title",
    "skills":    "Comma-separated list of skills",
}


def run_cv_demo(state: dict, done_docs: set[str]) -> None:
    print("\n========== CVs ===========")
    cv_meta_path = DATA_DIR / "cvs" / "_meta.json"
    if not cv_meta_path.exists():
        print("[SKIP] No CV data found. Run: python bench/gen_data.py --cvs-only")
        return

    all_recs: list[dict] = json.loads(cv_meta_path.read_text())
    digital_recs = [r for r in all_recs if not r.get("scan")]
    scan_recs    = [r for r in all_recs if r.get("scan")]

    layouts: dict[str, list[dict]] = {}
    for r in digital_recs:
        layouts.setdefault(r["layout"], []).append(r)

    proj_key = "cv_project_id"
    if proj_key not in state:
        pid = create_project("bench_cvs")
        state[proj_key] = pid
        save_state(state)
        print(f"  Created project id={pid}")
    project_id = state[proj_key]

    t_start = time.monotonic()
    for layout_name, recs in sorted(layouts.items()):
        t_key = f"cv_t_{layout_name}"
        m_key = f"cv_m_{layout_name}"

        if t_key not in state:
            tid = create_transformation(project_id,
                                        f"cv_{layout_name}",
                                        CV_DEFINITION)
            state[t_key] = tid
            save_state(state)
            print(f"  [{layout_name}] Created transformation id={tid}")
        tid = state[t_key]

        if m_key not in state:
            examples = recs[:2]
            ex_list: list[dict[str, Any]] = []
            for rec in examples:
                pdf_path = DATA_DIR / "cvs" / f"{rec['file']}.pdf"
                gt_path  = DATA_DIR / "cvs" / f"{rec['file']}.json"
                if not pdf_path.exists():
                    continue
                text = extract_text_from_pdf(pdf_path)
                if not text:
                    continue
                gt = json.loads(gt_path.read_text()) if gt_path.exists() else {}
                ex_list.append({"text": text, "expected": gt})

            if ex_list:
                cost_before = get_total_cost()
                print(f"  [{layout_name}] Generating mapping from {len(ex_list)} examples…")
                mapping = generate_mapping(tid, ex_list, CV_FIELD_DESCRIPTIONS)
                cost_after = get_total_cost()
                print(f"    cost delta: ${cost_after - cost_before:.4f}")
                check_budget(f"cv mapping {layout_name}")

                if mapping:
                    mid = mapping["id"]
                    state[m_key] = mid
                    save_state(state)
                    if submit_mapping(mid) and validate_mapping(mid):
                        print(f"    [{layout_name}] Mapping id={mid} validated")
                    else:
                        print(f"    [{layout_name}] Warning: validation failed")
                else:
                    print(f"    [{layout_name}] Mapping generation failed")

        for rec in recs:
            doc_path = str(DATA_DIR / "cvs" / f"{rec['file']}.pdf")
            if doc_path in done_docs:
                continue

            pdf_path = Path(doc_path)
            gt_path  = DATA_DIR / "cvs" / f"{rec['file']}.json"
            gt = json.loads(gt_path.read_text()) if gt_path.exists() else {}

            text = extract_text_from_pdf(pdf_path)
            if not text:
                append_result({
                    "demo": "cvs", "layout": layout_name, "doc_path": doc_path,
                    "doc_id": None, "status": "NO_TEXT", "scan": False,
                    "defects": rec.get("defects", []), "ground_truth": gt,
                    "extracted": None, "correct": None,
                })
                done_docs.add(doc_path)
                continue

            doc_id = upload_document_as_text(project_id, text, rec["file"] + ".txt")
            if doc_id is None:
                append_result({
                    "demo": "cvs", "layout": layout_name, "doc_path": doc_path,
                    "doc_id": None, "status": "UPLOAD_FAILED", "scan": False,
                    "defects": rec.get("defects", []), "ground_truth": gt,
                    "extracted": None, "correct": None,
                })
                done_docs.add(doc_path)
                continue

            result = process_document(doc_id, tid)
            status = result.get("status", "ERROR")
            comp = compare_extracted(result.get("dataJson"), gt, CV_NUMERIC_FIELDS)

            print(f"    {rec['file']:50s}  {status:12s}  correct={comp['correct']}"
                  + (f"  DEFECTS={rec['defects']}" if rec.get("defects") else ""))

            append_result({
                "demo": "cvs", "layout": layout_name, "doc_path": doc_path,
                "doc_id": doc_id, "status": status, "scan": False,
                "defects": rec.get("defects", []), "ground_truth": gt,
                "extracted": result.get("dataJson"), "correct": comp["correct"],
                "field_matches": comp.get("field_matches"),
                "processing_path": result.get("path"),
                "record_id": result.get("recordId"),
            })
            done_docs.add(doc_path)

    # Scan CVs
    print(f"\n  Processing {len(scan_recs)} scan CVs…")
    for rec in scan_recs:
        doc_path = str(DATA_DIR / "cvs" / f"{rec['file']}.pdf")
        if doc_path in done_docs:
            continue
        pdf_path = Path(doc_path)
        gt_path  = DATA_DIR / "cvs" / f"{rec['file']}.json"
        gt = json.loads(gt_path.read_text()) if gt_path.exists() else {}

        first_tid = next(
            (state[f"cv_t_{lay}"] for lay in layouts if f"cv_t_{lay}" in state),
            None
        )
        if first_tid is None:
            done_docs.add(doc_path)
            continue

        doc_id = upload_document_as_pdf(project_id, pdf_path.read_bytes(), rec["file"] + ".pdf")
        if doc_id is None:
            append_result({
                "demo": "cvs", "layout": rec["layout"], "doc_path": doc_path,
                "doc_id": None, "status": "UPLOAD_FAILED", "scan": True,
                "defects": rec.get("defects", []), "ground_truth": gt,
                "extracted": None, "correct": None,
            })
            done_docs.add(doc_path)
            continue

        result = process_document(doc_id, first_tid)
        status = "SCAN_NO_OCR" if result.get("status") == "ERROR" else result.get("status", "ERROR")

        append_result({
            "demo": "cvs", "layout": rec["layout"], "doc_path": doc_path,
            "doc_id": doc_id, "status": status, "scan": True,
            "defects": rec.get("defects", []), "ground_truth": gt,
            "extracted": None, "correct": None,
        })
        done_docs.add(doc_path)

    elapsed = time.monotonic() - t_start
    print(f"\n  CV demo done in {elapsed:.1f}s")


# ------------------------------------------------------------------ main
def main() -> None:
    global SESSION, _cost_at_start

    api_key = os.environ.get("ANTHROPIC_API_KEY", "")
    if not api_key:
        sys.exit("ANTHROPIC_API_KEY not set in environment")

    SESSION = make_session()
    check_server()

    _cost_at_start = get_total_cost()
    print(f"Budget: ${BENCH_BUDGET_USD:.2f}  |  API cost at start: ${_cost_at_start:.4f}")

    state    = load_state()
    done_docs = load_done_docs()
    print(f"Resuming: {len(done_docs)} docs already processed")

    t_total = time.monotonic()
    run_invoice_demo(state, done_docs)
    check_budget("invoice demo complete")

    run_cv_demo(state, done_docs)
    check_budget("CV demo complete")

    total_elapsed = time.monotonic() - t_total
    final_cost = get_total_cost() - _cost_at_start
    print(f"\nAll done in {total_elapsed:.1f}s  |  API cost this run: ${final_cost:.4f}")
    print(f"Results: {RESULTS}")
    print("Generate report: python bench/report.py")


if __name__ == "__main__":
    main()
