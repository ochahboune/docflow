#!/usr/bin/env python3
"""
gen_invoices.py – generates synthetic Moroccan-style invoice PDFs + ground-truth JSON.

Requires: fpdf2 (pip install fpdf2), pypdfium2 (already installed), Pillow

Usage:
  python gen_invoices.py --suppliers 3 --per-supplier 5 --out moroccan/
  python gen_invoices.py --suppliers 1 --per-supplier 2 --out moroccan/examples/
  python gen_invoices.py --suppliers 3 --per-supplier 5 --scan --out moroccan_scan/
  python gen_invoices.py --suppliers 2 --per-supplier 3 --defects --out moroccan_defects/
"""
import argparse, io, json, math, os, random, re, sys, time
from dataclasses import dataclass, field
from pathlib import Path
from typing import Optional

try:
    from fpdf import FPDF, XPos, YPos
except ImportError:
    sys.exit("pip install fpdf2")

try:
    import pypdfium2 as pdfium
    HAS_PDFIUM = True
except ImportError:
    HAS_PDFIUM = False

try:
    from PIL import Image, ImageFilter
    HAS_PIL = True
except ImportError:
    HAS_PIL = False


# ------------------------------------------------------------------ data model
_FRENCH_MONTHS = ["janvier","février","mars","avril","mai","juin",
                   "juillet","août","septembre","octobre","novembre","décembre"]

def _fmt_date(dt, fmt):
    d, m, y = dt
    if fmt == "dmy_slash":   return f"{d:02d}/{m:02d}/{y}"
    if fmt == "dmy_dash":    return f"{d:02d}-{m:02d}-{y}"
    if fmt == "dmy_dot":     return f"{d:02d}.{m:02d}.{y}"
    if fmt == "french":      return f"{d} {_FRENCH_MONTHS[m-1]} {y}"
    if fmt == "iso":         return f"{y}-{m:02d}-{d:02d}"
    return f"{d:02d}/{m:02d}/{y}"

def _rand_date(rng):
    y = 2024
    m = rng.randint(1, 12)
    d = rng.randint(1, 28)
    return (d, m, y)

def _amount_str(v):
    return f"{v:.2f}"


# ------------------------------------------------------------------ layout profiles
# Each layout has distinct French wording for the same semantic fields.
# Key: semantic field → label used in the PDF.
LAYOUTS = [
    {
        "name": "classic",
        "date_fmt": "dmy_slash",
        "labels": {
            "vendor":           "Raison sociale",
            "vendor_ice":       "ICE",
            "vendor_if":        "IF",
            "vendor_rc":        "RC",
            "vendor_tp":        "TP",
            "invoice_number":   "N° Facture",
            "date":             "Date",
            "bill_to":          "Client",
            "client_ice":       "ICE client",
            "subtotal":         "Total HT",
            "tax":              "Total TVA",
            "total":            "Total TTC",
        },
    },
    {
        "name": "modern",
        "date_fmt": "french",
        "labels": {
            "vendor":           "Fournisseur",
            "vendor_ice":       "ICE",
            "vendor_if":        "Identifiant fiscal",
            "vendor_rc":        "Registre commerce",
            "vendor_tp":        "Taxe professionnelle",
            "invoice_number":   "Numéro facture",
            "date":             "Date de facturation",
            "bill_to":          "Destinataire",
            "client_ice":       "ICE destinataire",
            "subtotal":         "Montant HT",
            "tax":              "Montant TVA",
            "total":            "Net à payer",
        },
    },
    {
        "name": "bilingual",
        "date_fmt": "dmy_dash",
        "labels": {
            "vendor":           "Raison sociale / Sharika",
            "vendor_ice":       "ICE",
            "vendor_if":        "IF",
            "vendor_rc":        "R.C",
            "vendor_tp":        "T.P",
            "invoice_number":   "Réf. facture",
            "date":             "Date facture",
            "bill_to":          "Acheteur",
            "client_ice":       "ICE acheteur",
            "subtotal":         "Sous-total HT",
            "tax":              "TVA",
            "total":            "Total TTC",
        },
    },
    {
        "name": "formal",
        "date_fmt": "dmy_dot",
        "labels": {
            "vendor":           "Dénomination",
            "vendor_ice":       "I.C.E",
            "vendor_if":        "I.F",
            "vendor_rc":        "R.C",
            "vendor_tp":        "T.P",
            "invoice_number":   "Facture N°",
            "date":             "Le",
            "bill_to":          "Nom client",
            "client_ice":       "ICE client",
            "subtotal":         "TOTAL HT",
            "tax":              "T.V.A",
            "total":            "TOTAL TTC",
        },
    },
    {
        "name": "tabular",
        "date_fmt": "iso",
        "labels": {
            "vendor":           "Dénomination sociale",
            "vendor_ice":       "ICE",
            "vendor_if":        "Identifiant fiscal",
            "vendor_rc":        "Registre de commerce",
            "vendor_tp":        "TP",
            "invoice_number":   "N° de facture",
            "date":             "En date du",
            "bill_to":          "Société client",
            "client_ice":       "ICE société client",
            "subtotal":         "Total hors taxes",
            "tax":              "Total taxes",
            "total":            "Total toutes taxes",
        },
    },
]

# Supplier definitions (name, ICE, IF, RC, TP, address, city)
_SUPPLIERS_POOL = [
    ("ACME MAROC SARL",          "123456789000001", "12345001", "RC 123001", "TP 123001",
     "123 Rue Mohammed V",         "Casablanca"),
    ("ATLAS INDUSTRIES SA",       "987654321000002", "98765002", "RC 987002", "TP 987002",
     "45 Avenue Hassan II",        "Rabat"),
    ("MAGHREB TECH SARL",         "112233445000003", "11223003", "RC 112003", "TP 112003",
     "78 Bd Zerktouni",            "Casablanca"),
    ("NORD AFRIQUE SERVICES",     "556677889000004", "55667004", "RC 556004", "TP 556004",
     "12 Rue de Fès",              "Tanger"),
    ("MERIDIEN DISTRIBUTION SA",  "223344556000005", "22334005", "RC 223005", "TP 223005",
     "9 Avenue Mohammed VI",       "Marrakech"),
    # Suppliers 6–10 (indices 5–9): layouts cycle classic→modern→bilingual→formal→tabular
    ("CASABLANCA SUPPLY CO",      "334455667000006", "33445006", "RC 334006", "TP 334006",
     "14 Rue Allal Ben Abdallah",  "Casablanca"),
    ("RIAD IMPORT EXPORT SARL",   "445566778000007", "44556007", "RC 445007", "TP 445007",
     "7 Bd de la Résistance",      "Marrakech"),
    ("FARO SERVICES SARL",        "556677889000008", "55667008", "RC 556008", "TP 556008",
     "88 Rue du Roi Fahd",         "Rabat"),
    ("GRAND ATLAS COMMERCE SA",   "667788990000009", "66778009", "RC 667009", "TP 667009",
     "21 Avenue Hassan I",         "Fès"),
    ("SAHARA DISTRIBUTION SARL",  "778899001000010", "77889010", "RC 778010", "TP 778010",
     "5 Rue du Marché",            "Agadir"),
]

_CLIENTS_POOL = [
    ("SOCIÉTÉ IMPORT EXPORT SARL", "111222333000011", "88 Rue du Port, Casablanca"),
    ("NORD IMPORT SARL",           "444555666000022", "23 Avenue Allal Ben Abdallah, Rabat"),
    ("ATLANTIQUE COMMERCE SA",     "777888999000033", "5 Bd Youssef Ibn Tachfine, Casablanca"),
    ("MEDINA TRADING SARL",        "333444555000044", "17 Rue Ibn Battouta, Fès"),
    ("GRAND SUD DISTRIBUTION",     "666777888000055", "88 Avenue Mohammed V, Agadir"),
]

_PRODUCTS_POOL = [
    ("Matériaux de construction",  150.0, 350.0, 20),
    ("Équipement informatique",    500.0, 2000.0, 20),
    ("Fournitures de bureau",       50.0,  200.0, 20),
    ("Pièces détachées auto",      200.0,  800.0, 20),
    ("Produits alimentaires",       30.0,  150.0, 14),
    ("Produits pharmaceutiques",   100.0,  500.0,  7),
    ("Travaux d'installation",     250.0,  750.0, 20),
    ("Services informatiques",     300.0, 1200.0, 20),
    ("Transport et logistique",    150.0,  500.0, 14),
    ("Matériel électrique",         80.0,  300.0, 20),
]

_INV_NUM_FMTS = [
    lambda s, n: f"FC-{s['year']}-{n:04d}",
    lambda s, n: f"FACT/{s['year']}/{n:04d}",
    lambda s, n: f"INV-{s['year']}-{n:03d}",
    lambda s, n: f"F{s['year']}{n:04d}",
    lambda s, n: f"FAC/{n:05d}",
]


# ------------------------------------------------------------------ invoice generation
@dataclass
class _Invoice:
    supplier_idx: int
    supplier_name: str
    supplier_ice: str
    supplier_if: str
    supplier_rc: str
    supplier_tp: str
    supplier_address: str
    supplier_city: str
    client_name: str
    client_ice: Optional[str]
    client_address: str
    invoice_number: str
    date_tuple: tuple  # (d, m, y)
    lines: list        # [{description, qty, unit_price, amount_ht, tva_rate}]
    total_ht: float
    total_tva: float
    total_ttc: float
    layout_idx: int
    defects: list


def _make_invoice(supplier_idx, seq, rng, with_defects=False):
    s_pool = _SUPPLIERS_POOL[supplier_idx % len(_SUPPLIERS_POOL)]
    c_pool = _CLIENTS_POOL[rng.randint(0, len(_CLIENTS_POOL) - 1)]
    layout_idx = supplier_idx % len(LAYOUTS)
    dt = _rand_date(rng)
    year = dt[2]

    # Line items (2-4 items)
    n_lines = rng.randint(2, 4)
    chosen_prods = rng.sample(_PRODUCTS_POOL, n_lines)
    lines = []
    for desc, min_p, max_p, tva_rate in chosen_prods:
        qty       = rng.randint(1, 20)
        unit_price= round(rng.uniform(min_p, max_p), 2)
        amount_ht = round(qty * unit_price, 2)
        lines.append({"description": desc, "qty": qty,
                      "unit_price": unit_price, "amount_ht": amount_ht,
                      "tva_rate": tva_rate})

    total_ht  = round(sum(l["amount_ht"] for l in lines), 2)
    total_tva = round(sum(l["amount_ht"] * l["tva_rate"] / 100 for l in lines), 2)
    total_ttc = round(total_ht + total_tva, 2)

    defects = []
    if with_defects:
        choice = rng.choice(["missing_client_ice", "wrong_total", "missing_if"])
        defects.append(choice)

    client_ice = c_pool[1]
    if "missing_client_ice" in defects:
        client_ice = None

    inv_fmt = _INV_NUM_FMTS[layout_idx]
    inv_num = inv_fmt({"year": year}, seq)

    return _Invoice(
        supplier_idx    = supplier_idx,
        supplier_name   = s_pool[0],
        supplier_ice    = s_pool[1],
        supplier_if     = s_pool[2],
        supplier_rc     = s_pool[3],
        supplier_tp     = s_pool[4],
        supplier_address= s_pool[5],
        supplier_city   = s_pool[6],
        client_name     = c_pool[0],
        client_ice      = client_ice,
        client_address  = c_pool[2],
        invoice_number  = inv_num,
        date_tuple      = dt,
        lines           = lines,
        total_ht        = total_ht,
        total_tva       = total_tva,
        total_ttc       = total_ttc if "wrong_total" not in defects
                          else round(total_ttc * 1.1, 2),  # deliberate error
        layout_idx      = layout_idx,
        defects         = defects,
    )


# ------------------------------------------------------------------ PDF rendering
def _lv(pdf, label, value, lw=70):
    """Write a 'Label: value' pair on one line."""
    pdf.set_font("Helvetica", style="B", size=9)
    pdf.cell(lw, 5, f"{label}:", new_x=XPos.RIGHT, new_y=YPos.TOP)
    pdf.set_font("Helvetica", size=9)
    pdf.cell(0, 5, str(value), new_x=XPos.LMARGIN, new_y=YPos.NEXT)

def _hr(pdf, h=0.3):
    pdf.set_line_width(h)
    pdf.line(pdf.l_margin, pdf.get_y(), pdf.w - pdf.r_margin, pdf.get_y())
    pdf.ln(1)

def _table_header(pdf, cols):
    """cols: list of (label, width) tuples."""
    pdf.set_font("Helvetica", style="B", size=8)
    pdf.set_fill_color(220, 220, 220)
    for lbl, w in cols:
        pdf.cell(w, 6, lbl, border=1, fill=True, new_x=XPos.RIGHT, new_y=YPos.TOP)
    pdf.ln()

def _table_row(pdf, vals_widths):
    pdf.set_font("Helvetica", size=8)
    for val, w in vals_widths:
        pdf.cell(w, 5, str(val), border=1, new_x=XPos.RIGHT, new_y=YPos.TOP)
    pdf.ln()

def _totals_block(pdf, layout, inv):
    lbl = layout["labels"]
    pdf.ln(2)
    _hr(pdf)
    _lv(pdf, lbl["subtotal"], _amount_str(inv.total_ht))
    _lv(pdf, lbl["tax"],      _amount_str(inv.total_tva))
    pdf.set_font("Helvetica", style="B", size=10)
    _lv(pdf, lbl["total"],    _amount_str(inv.total_ttc))
    pdf.set_font("Helvetica", size=9)


def render_invoice(inv: _Invoice) -> bytes:
    layout = LAYOUTS[inv.layout_idx]
    lbl    = layout["labels"]
    date_s = _fmt_date(inv.date_tuple, layout["date_fmt"])
    pdf    = FPDF(orientation="P", unit="mm", format="A4")
    pdf.set_margins(15, 15, 15)
    pdf.add_page()

    # ---- title -----------------------------------------------------------
    pdf.set_font("Helvetica", style="B", size=16)
    if layout["name"] == "bilingual":
        # Arabic would need a Unicode font; use transliteration
        pdf.cell(0, 10, "FACTURE COMMERCIALE  (Fatura Tijariya)",
                 new_x=XPos.LMARGIN, new_y=YPos.NEXT, align="C")
    elif layout["name"] == "formal":
        pdf.cell(0, 10, "FACTURE",
                 new_x=XPos.LMARGIN, new_y=YPos.NEXT, align="C")
    elif layout["name"] == "modern":
        pdf.set_font("Helvetica", style="B", size=18)
        pdf.cell(0, 12, inv.supplier_name,
                 new_x=XPos.LMARGIN, new_y=YPos.NEXT, align="L")
        pdf.set_font("Helvetica", size=8)
        pdf.cell(0, 5, f"{inv.supplier_address}, {inv.supplier_city}",
                 new_x=XPos.LMARGIN, new_y=YPos.NEXT)
        pdf.set_font("Helvetica", style="B", size=14)
        pdf.cell(0, 10, "FACTURE",
                 new_x=XPos.LMARGIN, new_y=YPos.NEXT, align="R")
    else:
        pdf.cell(0, 10, "FACTURE",
                 new_x=XPos.LMARGIN, new_y=YPos.NEXT, align="C")
    _hr(pdf, 0.5)

    # ---- supplier section ------------------------------------------------
    pdf.ln(2)
    pdf.set_font("Helvetica", style="B", size=9)
    if layout["name"] in ("classic", "bilingual", "tabular"):
        pdf.cell(0, 5, "FOURNISSEUR", new_x=XPos.LMARGIN, new_y=YPos.NEXT)
    elif layout["name"] == "formal":
        pdf.cell(0, 5, "IDENTIFICATION FOURNISSEUR", new_x=XPos.LMARGIN, new_y=YPos.NEXT)
    # modern already printed supplier name as title

    if layout["name"] != "modern":
        _lv(pdf, lbl["vendor"], inv.supplier_name)
        _lv(pdf, lbl["vendor_ice"], inv.supplier_ice)
        _lv(pdf, lbl["vendor_if"], inv.supplier_if)
        _lv(pdf, lbl["vendor_rc"], inv.supplier_rc)
        _lv(pdf, lbl["vendor_tp"], inv.supplier_tp)
        pdf.set_font("Helvetica", size=9)
        pdf.cell(0, 5, f"{inv.supplier_address}, {inv.supplier_city}",
                 new_x=XPos.LMARGIN, new_y=YPos.NEXT)
    else:
        # modern: compact inline identifiers
        pdf.set_font("Helvetica", size=9)
        pdf.cell(0, 5, (f"{lbl['vendor_ice']}: {inv.supplier_ice}  "
                        f"{lbl['vendor_if']}: {inv.supplier_if}  "
                        f"{lbl['vendor_rc']}: {inv.supplier_rc}  "
                        f"{lbl['vendor_tp']}: {inv.supplier_tp}"),
                 new_x=XPos.LMARGIN, new_y=YPos.NEXT)

    # ---- invoice ref + date ---------------------------------------------
    _hr(pdf)
    _lv(pdf, lbl["invoice_number"], inv.invoice_number)
    _lv(pdf, lbl["date"], date_s)

    # ---- client section --------------------------------------------------
    _hr(pdf)
    pdf.set_font("Helvetica", style="B", size=9)
    if layout["name"] in ("classic", "bilingual"):
        pdf.cell(0, 5, "CLIENT", new_x=XPos.LMARGIN, new_y=YPos.NEXT)
    elif layout["name"] == "modern":
        pdf.cell(0, 5, "DESTINATAIRE", new_x=XPos.LMARGIN, new_y=YPos.NEXT)
    elif layout["name"] == "formal":
        pdf.cell(0, 5, "IDENTIFICATION CLIENT", new_x=XPos.LMARGIN, new_y=YPos.NEXT)
    elif layout["name"] == "tabular":
        pdf.cell(0, 5, "ACHETEUR", new_x=XPos.LMARGIN, new_y=YPos.NEXT)

    _lv(pdf, lbl["bill_to"], inv.client_name)
    if inv.client_ice:
        _lv(pdf, lbl["client_ice"], inv.client_ice)
    pdf.set_font("Helvetica", size=9)
    pdf.cell(0, 5, inv.client_address, new_x=XPos.LMARGIN, new_y=YPos.NEXT)

    # ---- line items table ------------------------------------------------
    _hr(pdf)
    pdf.ln(2)
    # Column widths (must sum to usable width ≈ 180mm)
    cols = [("Désignation", 80), ("Qté", 15), ("P.U. HT", 30), ("Montant HT", 30), ("TVA%", 15)]
    _table_header(pdf, cols)
    for line in inv.lines:
        _table_row(pdf, [
            (line["description"], 80),
            (str(line["qty"]),    15),
            (_amount_str(line["unit_price"]), 30),
            (_amount_str(line["amount_ht"]),  30),
            (f"{line['tva_rate']}%", 15),
        ])

    # ---- totals ----------------------------------------------------------
    _totals_block(pdf, layout, inv)

    if inv.defects:
        pdf.ln(5)
        pdf.set_font("Helvetica", size=7)
        pdf.cell(0, 4, f"[gen: {','.join(inv.defects)}]",
                 new_x=XPos.LMARGIN, new_y=YPos.NEXT)

    return bytes(pdf.output())


# ------------------------------------------------------------------ ground truth
def _ground_truth(inv: _Invoice) -> dict:
    correct_ttc = round(inv.total_ht + inv.total_tva, 2)
    return {
        "vendor":         inv.supplier_name,
        "vendor_ice":     inv.supplier_ice,
        "invoice_number": inv.invoice_number,
        "date":           _fmt_date(inv.date_tuple, "dmy_slash"),
        "bill_to":        inv.client_name,
        "client_ice":     inv.client_ice,
        "subtotal":       inv.total_ht,
        "tax":            inv.total_tva,
        "total":          correct_ttc,  # ground truth always has CORRECT total
        "lines": [
            {
                "description": l["description"],
                "qty":         l["qty"],
                "unit_price":  l["unit_price"],
                "amount":      l["amount_ht"],
            }
            for l in inv.lines
        ],
    }


# ------------------------------------------------------------------ scan mode
def _scan_pdf(pdf_bytes: bytes, rng) -> bytes:
    """Render PDF pages to images, apply distortions, return image-only PDF."""
    if not HAS_PDFIUM:
        return pdf_bytes  # fall back to digital
    if not HAS_PIL:
        return pdf_bytes

    doc  = pdfium.PdfDocument(pdf_bytes)
    new_pdf = FPDF(orientation="P", unit="pt", format="A4")
    new_pdf.set_margins(0, 0, 0)
    new_pdf.set_auto_page_break(False)

    for page in doc:
        bitmap = page.render(scale=2.0)
        pil_img = bitmap.to_pil().convert("RGB")

        # Random slight rotation
        angle = rng.uniform(-2.0, 2.0)
        pil_img = pil_img.rotate(angle, expand=False, fillcolor=(255, 255, 255))

        # Slight Gaussian blur
        pil_img = pil_img.filter(ImageFilter.GaussianBlur(radius=0.5))

        # Salt-and-pepper noise
        import random as _r
        pixels = pil_img.load()
        w, h = pil_img.size
        for _ in range(w * h // 400):
            x, y = _r.randint(0, w-1), _r.randint(0, h-1)
            v = _r.choice([0, 255])
            pixels[x, y] = (v, v, v)

        buf = io.BytesIO()
        pil_img.save(buf, format="JPEG", quality=85)
        buf.seek(0)

        new_pdf.add_page()
        new_pdf.image(buf, x=0, y=0, w=new_pdf.w, h=new_pdf.h)

    return bytes(new_pdf.output())


# ------------------------------------------------------------------ main
def generate(n_suppliers: int, per_supplier: int, out_dir: Path,
             defects: bool = False, defect_rate: float = 0.0,
             scan: bool = False, seed: int = 42) -> list[dict]:
    """Generate n_suppliers × per_supplier invoices. Return list of metadata.

    defect_rate (0.0–1.0): fraction of invoices per supplier that get injected defects.
    defects=True (legacy) is equivalent to defect_rate=1/per_supplier.
    """
    out_dir.mkdir(parents=True, exist_ok=True)
    rng = random.Random(seed)
    records = []
    # Effective defect rate: explicit rate overrides legacy boolean flag
    eff_rate = defect_rate if defect_rate > 0.0 else (1 / per_supplier if defects else 0.0)
    # Number of defective invoices per supplier (at least 1 when rate > 0)
    n_defective = max(1, round(per_supplier * eff_rate)) if eff_rate > 0.0 else 0

    for sup_idx in range(n_suppliers):
        for inv_idx in range(per_supplier):
            seq = inv_idx + 1
            # First n_defective invoices per supplier get injected defects
            with_def = inv_idx < n_defective
            inv = _make_invoice(sup_idx, seq, rng, with_defects=with_def)

            pdf_bytes = render_invoice(inv)
            if scan:
                pdf_bytes = _scan_pdf(pdf_bytes, rng)

            layout = LAYOUTS[inv.layout_idx]["name"]
            fname  = f"sup{sup_idx+1:02d}_inv{seq:02d}_{layout}"
            (out_dir / f"{fname}.pdf").write_bytes(pdf_bytes)
            gt = _ground_truth(inv)
            (out_dir / f"{fname}.json").write_text(
                json.dumps(gt, ensure_ascii=False, indent=2), encoding="utf-8")

            records.append({
                "file":          fname,
                "supplier_idx":  sup_idx,
                "supplier_name": inv.supplier_name,
                "supplier_ice":  inv.supplier_ice,
                "layout":        layout,
                "defects":       inv.defects,
            })
            print(f"  {fname}.pdf  ({layout}, ICE={inv.supplier_ice[-6:]}"
                  + (f", DEFECTS={inv.defects}" if inv.defects else "") + ")")

    meta_path = out_dir / "_meta.json"
    meta_path.write_text(json.dumps(records, ensure_ascii=False, indent=2), encoding="utf-8")
    return records


def main():
    ap = argparse.ArgumentParser(description=__doc__,
                                  formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--suppliers",    type=int, default=3,
                    help="Number of suppliers (each gets a distinct layout)")
    ap.add_argument("--per-supplier", type=int, default=5,
                    help="Invoices per supplier")
    ap.add_argument("--out",          default="moroccan/",
                    help="Output directory")
    ap.add_argument("--defects",      action="store_true",
                    help="Include one invoice with defects per supplier")
    ap.add_argument("--scan",         action="store_true",
                    help="Render PDFs to scanned-looking images (tests OCR path)")
    ap.add_argument("--seed",         type=int, default=42,
                    help="Random seed for reproducibility")
    a = ap.parse_args()

    out = Path(a.out)
    print(f"Generating {a.suppliers} supplier(s) × {a.per_supplier} invoice(s)"
          + (" [defects]" if a.defects else "")
          + (" [scan]"    if a.scan    else "")
          + f" → {out}/")
    recs = generate(a.suppliers, a.per_supplier, out,
                    defects=a.defects, scan=a.scan, seed=a.seed)
    print(f"\nDone. {len(recs)} PDFs + JSON pairs in {out}/")
    print(f"Meta: {out}/_meta.json")


if __name__ == "__main__":
    main()
