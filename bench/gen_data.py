#!/usr/bin/env python3
"""
bench/gen_data.py – generate benchmark data: invoices and CVs.

Usage:
  python bench/gen_data.py                    # both
  python bench/gen_data.py --invoices-only
  python bench/gen_data.py --cvs-only
  python bench/gen_data.py --out bench/data --seed 42

Outputs:
  bench/data/invoices/   – 48 invoice PDFs (4 digital + 4 scan per supplier)
  bench/data/cvs/        – 40 CV PDFs (half digital, half scan)
  each directory also has a _meta.json with file/layout/defects metadata.
"""
import argparse, io, json, os, random, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "reference" / "docextract"))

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


# ------------------------------------------------------------------ invoice data
def gen_invoices(out_dir: Path, seed: int = 42) -> list[dict]:
    """6 suppliers × 8 invoices, first 4 digital, last 4 scan, 10% defects."""
    import gen_invoices as gi
    # Digital: 6 suppliers × 4 invoices, defect_rate=0.125 → 1 defect per 8 total
    print("Generating invoices (digital)…")
    digital_dir = out_dir / "invoices" / "digital"
    digital_recs = gi.generate(
        n_suppliers=6, per_supplier=4,
        out_dir=digital_dir,
        defect_rate=0.25,  # 1 out of 4 digital invoices per supplier
        scan=False, seed=seed,
    )
    for r in digital_recs:
        r["scan"] = False

    print("Generating invoices (scan)…")
    scan_dir = out_dir / "invoices" / "scan"
    scan_recs = gi.generate(
        n_suppliers=6, per_supplier=4,
        out_dir=scan_dir,
        defect_rate=0.0,
        scan=True, seed=seed + 1,
    )
    for r in scan_recs:
        r["scan"] = True

    all_recs = digital_recs + scan_recs
    (out_dir / "invoices" / "_meta.json").write_text(
        json.dumps(all_recs, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    print(f"  {len(all_recs)} invoice records written to {out_dir}/invoices/")
    return all_recs


# ------------------------------------------------------------------ CV data
_CV_CANDIDATES = [
    ("Karim Benali",    "karim.benali@gmail.com",   "+212 661 123 456", "Casablanca",
     "Développeur Full-Stack",  ["Python", "Django", "React", "PostgreSQL", "Git"]),
    ("Fatima Zahra Alami", "fz.alami@outlook.com",   "+212 650 234 567", "Rabat",
     "Data Scientist",          ["Python", "Machine Learning", "Pandas", "TensorFlow", "SQL"]),
    ("Youssef Cherkaoui", "y.cherkaoui@proton.me",  "+212 677 345 678", "Casablanca",
     "DevOps Engineer",         ["Docker", "Kubernetes", "CI/CD", "Linux", "Ansible"]),
    ("Nadia Mansouri",   "nadia.mansouri@gmail.com", "+212 644 456 789", "Marrakech",
     "Project Manager",         ["Agile", "Scrum", "Risk Management", "JIRA", "MS Project"]),
    ("Omar El Fassi",    "omar.elfassi@live.fr",     "+212 655 567 890", "Fès",
     "Network Engineer",        ["Cisco", "CCNA", "Firewalls", "VPN", "Monitoring"]),
]

_CV_EMPLOYERS = [
    ("Accenture Maroc",   "Casablanca"),
    ("Orange Digital Center", "Rabat"),
    ("EY Advisory",       "Casablanca"),
    ("Capgemini",         "Casablanca"),
    ("Bank Al-Maghrib",   "Rabat"),
]

CV_LAYOUTS = [
    {"name": "en_chronological",  "lang": "en"},
    {"name": "fr_chronological",  "lang": "fr"},
    {"name": "en_functional",     "lang": "en",  "skills_first": True},
    {"name": "fr_functional",     "lang": "fr",  "skills_first": True},
    {"name": "en_academic",       "lang": "en",  "edu_first": True},
    {"name": "en_executive",      "lang": "en",  "summary_first": True},
    {"name": "fr_compact",        "lang": "fr",  "compact": True},
    {"name": "en_tabular",        "lang": "en",  "tabular": True},
]

_SECTION_LABELS = {
    "en": {
        "contact":    "CONTACT INFORMATION",
        "objective":  "PROFESSIONAL OBJECTIVE",
        "summary":    "EXECUTIVE SUMMARY",
        "experience": "PROFESSIONAL EXPERIENCE",
        "education":  "EDUCATION",
        "skills":     "KEY SKILLS",
    },
    "fr": {
        "contact":    "COORDONNÉES",
        "objective":  "OBJECTIF PROFESSIONNEL",
        "summary":    "RÉSUMÉ EXÉCUTIF",
        "experience": "EXPÉRIENCES PROFESSIONNELLES",
        "education":  "FORMATION",
        "skills":     "COMPÉTENCES CLÉS",
    },
}

_FIELD_LABELS = {
    "en": {
        "name":      "Name",
        "email":     "Email",
        "phone":     "Phone",
        "location":  "Location",
        "position":  "Position",
    },
    "fr": {
        "name":      "Nom",
        "email":     "E-mail",
        "phone":     "Téléphone",
        "location":  "Ville",
        "position":  "Poste",
    },
}


def _cv_header(pdf: FPDF, candidate: tuple, lbl: dict) -> None:
    name, email, phone, location, job_title, _ = candidate
    pdf.set_font("Helvetica", style="B", size=16)
    pdf.cell(0, 10, name, new_x=XPos.LMARGIN, new_y=YPos.NEXT, align="C")
    pdf.set_font("Helvetica", size=9)
    pdf.cell(0, 5, f"{lbl['email']}: {email}  |  {lbl['phone']}: {phone}  |  {lbl['location']}: {location}",
             new_x=XPos.LMARGIN, new_y=YPos.NEXT, align="C")
    pdf.ln(2)


def _cv_section(pdf: FPDF, title: str) -> None:
    pdf.set_font("Helvetica", style="B", size=11)
    pdf.set_fill_color(220, 220, 220)
    pdf.cell(0, 6, title, new_x=XPos.LMARGIN, new_y=YPos.NEXT, fill=True)
    pdf.set_font("Helvetica", size=9)
    pdf.ln(1)


def _cv_experience_block(pdf: FPDF, employer: str, role: str,
                          start: str, end: str, desc: str) -> None:
    pdf.set_font("Helvetica", style="B", size=9)
    pdf.cell(0, 5, f"{role} - {employer}", new_x=XPos.LMARGIN, new_y=YPos.NEXT)
    pdf.set_font("Helvetica", style="I", size=8)
    pdf.cell(0, 4, f"{start} - {end}", new_x=XPos.LMARGIN, new_y=YPos.NEXT)
    pdf.set_font("Helvetica", size=8)
    pdf.multi_cell(0, 4, desc, new_x=XPos.LMARGIN, new_y=YPos.NEXT)
    pdf.ln(1)


def _cv_skills_block(pdf: FPDF, skills: list[str], leak_email: str | None = None) -> None:
    text = ", ".join(skills)
    if leak_email:
        text += f", {leak_email}"
    pdf.set_font("Helvetica", size=9)
    pdf.multi_cell(0, 5, text, new_x=XPos.LMARGIN, new_y=YPos.NEXT)


def render_cv(candidate: tuple, layout: dict, rng: random.Random,
              defects: list[str]) -> bytes:
    name, email, phone, location, job_title, skills = candidate
    lang = layout.get("lang", "en")
    sec  = _SECTION_LABELS[lang]
    lbl  = _FIELD_LABELS[lang]

    pdf = FPDF(orientation="P", unit="mm", format="A4")
    pdf.set_margins(20, 20, 20)
    pdf.add_page()

    leak_email = email if "contact_detail_leak" in defects else None

    exp_start = "03/2021"
    exp_end   = "08/2023"
    if "end_before_start" in defects:
        exp_start = "03/2023"
        exp_end   = "01/2022"  # end before start

    emp_idx   = rng.randint(0, len(_CV_EMPLOYERS) - 1)
    employer_pdf, emp_city = _CV_EMPLOYERS[emp_idx]
    if "company_not_in_source" in defects:
        # ground truth will record full name but PDF uses abbreviation
        employer_pdf = _CV_EMPLOYERS[emp_idx][0][:5].upper() + " SA"

    exp_desc = ("Développement et maintenance d'applications web."
                if lang == "fr"
                else "Development and maintenance of web applications.")

    if layout.get("compact"):
        # Compact layout: inline header then bullet-point sections
        pdf.set_font("Helvetica", style="B", size=14)
        pdf.cell(0, 8, name, new_x=XPos.LMARGIN, new_y=YPos.NEXT, align="L")
        pdf.set_font("Helvetica", size=8)
        pdf.cell(0, 4, f"{lbl['email']}: {email}", new_x=XPos.LMARGIN, new_y=YPos.NEXT)
        pdf.cell(0, 4, f"{lbl['phone']}: {phone}", new_x=XPos.LMARGIN, new_y=YPos.NEXT)
        pdf.cell(0, 4, f"{lbl['location']}: {location}", new_x=XPos.LMARGIN, new_y=YPos.NEXT)
        pdf.cell(0, 4, f"{lbl['position']}: {job_title}", new_x=XPos.LMARGIN, new_y=YPos.NEXT)
        pdf.ln(2)
        _cv_section(pdf, sec["skills"])
        _cv_skills_block(pdf, skills, leak_email)
        _cv_section(pdf, sec["experience"])
        _cv_experience_block(pdf, employer_pdf, job_title, exp_start, exp_end, exp_desc)
    elif layout.get("tabular"):
        # Tabular layout: table for contact block
        pdf.set_font("Helvetica", style="B", size=14)
        pdf.cell(0, 8, name, new_x=XPos.LMARGIN, new_y=YPos.NEXT, align="C")
        pdf.set_font("Helvetica", size=8)
        for key, val in [(lbl["email"], email), (lbl["phone"], phone),
                         (lbl["location"], location), (lbl["position"], job_title)]:
            pdf.set_font("Helvetica", style="B", size=8)
            pdf.cell(50, 5, f"{key}:", new_x=XPos.RIGHT, new_y=YPos.TOP)
            pdf.set_font("Helvetica", size=8)
            pdf.cell(0, 5, val, new_x=XPos.LMARGIN, new_y=YPos.NEXT)
        pdf.ln(3)
        _cv_section(pdf, sec["experience"])
        _cv_experience_block(pdf, employer_pdf, job_title, exp_start, exp_end, exp_desc)
        _cv_section(pdf, sec["skills"])
        _cv_skills_block(pdf, skills, leak_email)
    elif layout.get("skills_first"):
        _cv_header(pdf, candidate, lbl)
        _cv_section(pdf, sec["skills"])
        _cv_skills_block(pdf, skills, leak_email)
        _cv_section(pdf, sec["experience"])
        _cv_experience_block(pdf, employer_pdf, job_title, exp_start, exp_end, exp_desc)
        _cv_section(pdf, sec["education"])
        pdf.set_font("Helvetica", size=9)
        pdf.cell(0, 5, "Master Informatique - Universite Mohammed V, Rabat (2018)",
                 new_x=XPos.LMARGIN, new_y=YPos.NEXT)
    elif layout.get("edu_first"):
        _cv_header(pdf, candidate, lbl)
        _cv_section(pdf, sec["education"])
        pdf.set_font("Helvetica", size=9)
        pdf.cell(0, 5, "Master Informatique - Universite Hassan II, Casablanca (2019)",
                 new_x=XPos.LMARGIN, new_y=YPos.NEXT)
        _cv_section(pdf, sec["experience"])
        _cv_experience_block(pdf, employer_pdf, job_title, exp_start, exp_end, exp_desc)
        _cv_section(pdf, sec["skills"])
        _cv_skills_block(pdf, skills, leak_email)
    elif layout.get("summary_first"):
        _cv_header(pdf, candidate, lbl)
        _cv_section(pdf, sec["summary"])
        pdf.set_font("Helvetica", size=9)
        summary = (f"Professionnel expérimenté spécialisé en {job_title} avec 5+ ans d'expérience."
                   if lang == "fr"
                   else f"Experienced professional specialising in {job_title} with 5+ years of experience.")
        pdf.multi_cell(0, 5, summary, new_x=XPos.LMARGIN, new_y=YPos.NEXT)
        _cv_section(pdf, sec["experience"])
        _cv_experience_block(pdf, employer_pdf, job_title, exp_start, exp_end, exp_desc)
        _cv_section(pdf, sec["skills"])
        _cv_skills_block(pdf, skills, leak_email)
    else:
        # Standard chronological
        _cv_header(pdf, candidate, lbl)
        _cv_section(pdf, sec["objective"])
        pdf.set_font("Helvetica", size=9)
        obj = (f"Poste de {job_title} dans une entreprise innovante."
               if lang == "fr"
               else f"Position as {job_title} in an innovative company.")
        pdf.cell(0, 5, obj, new_x=XPos.LMARGIN, new_y=YPos.NEXT)
        _cv_section(pdf, sec["experience"])
        _cv_experience_block(pdf, employer_pdf, job_title, exp_start, exp_end, exp_desc)
        _cv_section(pdf, sec["education"])
        pdf.set_font("Helvetica", size=9)
        pdf.cell(0, 5, "Licence Informatique - ENSA Casablanca (2020)",
                 new_x=XPos.LMARGIN, new_y=YPos.NEXT)
        _cv_section(pdf, sec["skills"])
        _cv_skills_block(pdf, skills, leak_email)

    return bytes(pdf.output())


def _cv_ground_truth(candidate: tuple, defects: list[str]) -> dict:
    name, email, phone, location, job_title, skills = candidate
    return {
        "full_name":  name,
        "email":      email,
        "phone":      phone,
        "location":   location,
        "job_title":  job_title,
        "skills":     ", ".join(skills),
    }


def _scan_pdf(pdf_bytes: bytes, rng: random.Random) -> bytes:
    if not (HAS_PDFIUM and HAS_PIL):
        return pdf_bytes  # fallback
    doc = pdfium.PdfDocument(pdf_bytes)
    new_pdf = FPDF(orientation="P", unit="pt", format="A4")
    new_pdf.set_margins(0, 0, 0)
    new_pdf.set_auto_page_break(False)
    for page in doc:
        bitmap = page.render(scale=2.0)
        pil_img = bitmap.to_pil().convert("RGB")
        angle = rng.uniform(-1.5, 1.5)
        pil_img = pil_img.rotate(angle, expand=False, fillcolor=(255, 255, 255))
        pil_img = pil_img.filter(ImageFilter.GaussianBlur(radius=0.5))
        buf = io.BytesIO()
        pil_img.save(buf, format="JPEG", quality=85)
        buf.seek(0)
        new_pdf.add_page()
        new_pdf.image(buf, x=0, y=0, w=new_pdf.w, h=new_pdf.h)
    return bytes(new_pdf.output())


def gen_cvs(out_dir: Path, seed: int = 42) -> list[dict]:
    """8 layouts × 5 CVs = 40, 3 digital + 2 scan per layout, 10% defects."""
    rng = random.Random(seed)
    out = out_dir / "cvs"
    out.mkdir(parents=True, exist_ok=True)
    records = []
    n_per_layout = 5
    n_digital = 3
    n_defective_per_layout = 1  # 10% of 5 = 0.5 → 1 per 2 layouts (every other)
    defect_types = ["end_before_start", "contact_detail_leak", "company_not_in_source"]

    print("Generating CVs…")
    for layout_idx, layout in enumerate(CV_LAYOUTS):
        for cv_idx in range(n_per_layout):
            cand_idx = (layout_idx * n_per_layout + cv_idx) % len(_CV_CANDIDATES)
            candidate = _CV_CANDIDATES[cand_idx]

            is_scan = cv_idx >= n_digital
            defects = []
            # Inject one defect per 2 layouts, into the first CV of each qualifying layout
            if cv_idx == 0 and layout_idx % 2 == 1:
                defects = [defect_types[layout_idx % len(defect_types)]]

            pdf_bytes = render_cv(candidate, layout, rng, defects)
            if is_scan:
                pdf_bytes = _scan_pdf(pdf_bytes, rng)

            fname = f"layout{layout_idx+1:02d}_{layout['name']}_cv{cv_idx+1:02d}"
            if defects:
                fname += f"_{'_'.join(defects)}"
            (out / f"{fname}.pdf").write_bytes(pdf_bytes)

            gt = _cv_ground_truth(candidate, defects)
            (out / f"{fname}.json").write_text(
                json.dumps(gt, ensure_ascii=False, indent=2), encoding="utf-8"
            )

            records.append({
                "file":        fname,
                "layout":      layout["name"],
                "layout_idx":  layout_idx,
                "scan":        is_scan,
                "defects":     defects,
                "candidate":   candidate[0],
            })
            tag = "[SCAN]" if is_scan else "[digital]"
            print(f"  {fname}.pdf  {tag}" + (f"  DEFECTS={defects}" if defects else ""))

    (out / "_meta.json").write_text(
        json.dumps(records, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    print(f"  {len(records)} CV records written to {out}/")
    return records


# ------------------------------------------------------------------ main
def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__,
                                  formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out",          default="bench/data", help="Output directory")
    ap.add_argument("--seed",         type=int, default=42)
    ap.add_argument("--invoices-only", action="store_true")
    ap.add_argument("--cvs-only",      action="store_true")
    a = ap.parse_args()

    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)

    if not a.cvs_only:
        gen_invoices(out, seed=a.seed)
    if not a.invoices_only:
        gen_cvs(out, seed=a.seed + 100)


if __name__ == "__main__":
    main()
