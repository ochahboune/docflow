"""
Playwright regression for Bug 1 (manual edit of @FromSource field).
Drives the REAL browser UI at http://127.0.0.1:8080/mapping/cra-facture.

Steps:
  1. Drop A (a CRA .docx) via the <input type=file>.
  2. Wait for the preview to populate jours=19, TTC=68 400,00.
  3. Change jours input to 21, dispatch an 'input' event and blur.
  4. Within 1s the readonly TTC input must read 75 600,00.
  5. Click Générer DOCX + PDF.
  6. Fetch the DOCX URL the UI shows, flatten its text.
  7. Assert text contains "21" and "75 600,00", not "68 400,00".
"""

import base64, io, json, re, sys, time, urllib.request, zipfile
from pathlib import Path

from docx import Document
from playwright.sync_api import sync_playwright, expect

BASE = "http://127.0.0.1:8080"
NBSP_RE = re.compile(r"[  \s]+")

def build_cra_a() -> bytes:
    d = Document()
    for line in ["CRA — Novembre 2026",
                 "Client : Atlas Conseil SARL",
                 "Mois : Novembre 2026",
                 "Nombre de jours : 19",
                 "Taux journalier : 3000"]:
        d.add_paragraph(line)
    buf = io.BytesIO(); d.save(buf); return buf.getvalue()

def flatten_docx(docx_bytes: bytes) -> str:
    d = Document(io.BytesIO(docx_bytes))
    parts = [p.text for p in d.paragraphs]
    for t in d.tables:
        for row in t.rows:
            parts.extend(c.text for c in row.cells)
    return "\n".join(parts)

def norm(s: str) -> str:
    return NBSP_RE.sub(" ", s).strip()

def main() -> int:
    a_bytes = build_cra_a()
    a_path = Path("/tmp/cra-playwright.docx")
    a_path.write_bytes(a_bytes)

    with sync_playwright() as p:
        browser = p.chromium.launch(headless=True)
        ctx = browser.new_context()
        page = ctx.new_page()
        page.on("console", lambda m: print(f"  [console.{m.type}] {m.text}"))

        print(f"[1] GET /mapping/cra-facture")
        page.goto(f"{BASE}/mapping/cra-facture", wait_until="networkidle")

        # Capture every POST to /preview and /render so we can assert what the UI actually sent.
        sent = {"preview": [], "render": []}
        page.on("request", lambda r: (
            sent["preview"].append(r.post_data_json)
                if r.method == "POST" and "/preview" in r.url else
            sent["render"].append(r.post_data_json)
                if r.method == "POST" and "/render" in r.url else None
        ))

        print(f"[2] drop CRA ({len(a_bytes)} bytes)")
        page.set_input_files("input#f", str(a_path))

        # Preview fires on drop. Wait for jours readonly computed ttc to fill with 68 400,00.
        expect(page.locator("#in-montant_ttc")).to_have_value(re.compile(r"68.?400,00"), timeout=5000)
        print(f"    jours={page.locator('#in-jours').input_value()!r}  "
              f"ttc={page.locator('#in-montant_ttc').input_value()!r}")

        print("[3] set jours = 21")
        page.locator("#in-jours").fill("21")
        page.locator("#in-jours").blur()

        print("[4] expect TTC to reflect 75 600,00 within 1 s")
        t0 = time.time()
        expect(page.locator("#in-montant_ttc")).to_have_value(
            re.compile(r"75.?600,00"), timeout=1200)
        ttc_elapsed = time.time() - t0
        print(f"    TTC updated in {ttc_elapsed*1000:.0f} ms → "
              f"{page.locator('#in-montant_ttc').input_value()!r}")
        assert ttc_elapsed < 1.5, "TTC took longer than 1s to reflect user edit"

        # Verify the "modifié" badge is visible next to jours
        badge = page.locator("#mod-jours")
        print(f"    mod-jours visible = {badge.is_visible()}")
        assert badge.is_visible(), "modifié badge should be visible after user edit"

        print("[5] click Générer")
        with page.expect_response(lambda r: "/render" in r.url) as info:
            page.locator("#gen-btn").click()
        render_resp = info.value.json()
        assert info.value.ok, f"/render returned {info.value.status}: {render_resp}"
        docx_url = render_resp["docxUrl"]
        numero   = render_resp["numero"]
        print(f"    /render → 200, numero={numero}, docxUrl={docx_url}")

        print("[6] fetch DOCX bytes")
        docx = urllib.request.urlopen(BASE + docx_url).read()
        text = norm(flatten_docx(docx))

        print("[7] assert DOCX text")
        for needle in ["21", "75 600,00", "Prestation de conseil"]:
            assert needle in text, f"DOCX does not contain {needle!r}. Flattened text:\n{text}"
            print(f"    ✓ contains {needle!r}")
        for banned in ["68 400,00"]:
            assert banned not in text, f"DOCX still contains {banned!r}. Flattened text:\n{text}"
            print(f"    ✓ does NOT contain {banned!r}")

        # Also assert the network payloads really carried the override
        print("[8] inspect /preview + /render payloads")
        last_prev = sent["preview"][-1]
        last_rend = sent["render"][-1]
        print(f"    preview.inputs = {last_prev.get('inputs')}")
        print(f"    render.inputs  = {last_rend.get('inputs')}")
        assert last_prev["inputs"]["jours"] == "21", "preview did not send jours=21"
        assert last_rend["inputs"]["jours"] == "21", "render did not send jours=21"

        browser.close()
    print("\nBUG 1 PLAYWRIGHT: PASS")
    return 0

if __name__ == "__main__":
    sys.exit(main())
