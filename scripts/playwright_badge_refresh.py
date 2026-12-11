"""
Regression: after a successful /render the provisional-number badge must
update to the NEXT number, without re-dropping A.
"""
import io, sys, time
from pathlib import Path
from docx import Document
from playwright.sync_api import sync_playwright, expect

BASE = "http://127.0.0.1:8080"

def build_cra_a() -> bytes:
    d = Document()
    for line in ["CRA — Novembre 2026",
                 "Client : Atlas Conseil SARL",
                 "Mois : Novembre 2026",
                 "Nombre de jours : 19",
                 "Taux journalier : 3000"]:
        d.add_paragraph(line)
    buf = io.BytesIO(); d.save(buf); return buf.getvalue()

def main() -> int:
    a_path = Path("/tmp/cra-badge.docx")
    a_path.write_bytes(build_cra_a())

    with sync_playwright() as p:
        browser = p.chromium.launch(headless=True)
        page = browser.new_context().new_page()

        print("[1] open page, drop A")
        page.goto(f"{BASE}/mapping/cra-facture", wait_until="networkidle")
        page.set_input_files("input#f", str(a_path))
        expect(page.locator("#in-montant_ttc")).to_have_value("68 400,00", timeout=5000)
        before = page.locator("#prov").inner_text()
        print(f"    badge before render = {before!r}")
        assert "FAC-2026-0001" in before, before

        print("[2] click Générer → expect badge to advance to 0002, no new drop")
        with page.expect_response(lambda r: "/render" in r.url) as info:
            page.locator("#gen-btn").click()
        resp = info.value
        assert resp.status == 200 and resp.json()["numero"] == "FAC-2026-0001"

        # The post-render runPreview should hit /preview; wait for it.
        # Badge advances automatically — the client fires /preview after render success.
        expect(page.locator("#prov")).to_have_text(
            "N° provisoire : FAC-2026-0002", timeout=3000)
        after = page.locator("#prov").inner_text()
        print(f"    badge after render  = {after!r}  ✓")

        print("[3] click Générer again → badge must advance to 0003")
        with page.expect_response(lambda r: "/render" in r.url) as info2:
            page.locator("#gen-btn").click()
        assert info2.value.status == 200 and info2.value.json()["numero"] == "FAC-2026-0002"
        expect(page.locator("#prov")).to_have_text(
            "N° provisoire : FAC-2026-0003", timeout=3000)
        after2 = page.locator("#prov").inner_text()
        print(f"    badge after 2nd render = {after2!r}  ✓")

        browser.close()
    print("\nBADGE REFRESH PLAYWRIGHT: PASS")
    return 0

if __name__ == "__main__":
    sys.exit(main())
