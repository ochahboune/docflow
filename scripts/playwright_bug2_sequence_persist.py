"""
Playwright regression for Bug 2 (duplicate invoice number after restart).

Drives the REAL UI to produce 3 renders separated by a real JVM restart of the
engine. Asserts that:
  - The three invoice numbers are 0001, 0002, 0003 (no gaps, no duplicates).
  - Three distinct output files exist on disk.
  - A deliberate 4th render with the same sequence would fail with 409.
"""

import io, os, signal, subprocess, sys, time, urllib.request, json
from pathlib import Path

from docx import Document
from playwright.sync_api import sync_playwright, expect

REPO = Path(__file__).resolve().parent.parent
BASE = "http://127.0.0.1:8080"
OUTPUT_DIR = REPO / "output" / "cra-facture"
DATA_DIR = REPO / "data"
MAPPINGS_DIR = REPO / "docflow-engine" / "mappings"
JAR = REPO / "docflow-engine" / "target" / "docflow-engine.jar"

def build_cra_a() -> bytes:
    d = Document()
    for line in ["CRA — Novembre 2026",
                 "Client : Atlas Conseil SARL",
                 "Mois : Novembre 2026",
                 "Nombre de jours : 19",
                 "Taux journalier : 3000"]:
        d.add_paragraph(line)
    buf = io.BytesIO(); d.save(buf); return buf.getvalue()

def stop_engine():
    # Kill any java process holding the engine jar.
    out = subprocess.check_output(["pgrep", "-af", "docflow-engine.*\\.jar"]).decode()
    pids = []
    for ln in out.splitlines():
        # skip bash wrappers
        if "/bin/bash" in ln: continue
        pids.append(int(ln.split()[0]))
    for pid in pids:
        try:
            os.kill(pid, signal.SIGTERM)
        except ProcessLookupError:
            pass
    # Wait for exit
    for _ in range(20):
        time.sleep(0.5)
        remaining = []
        try:
            out = subprocess.check_output(["pgrep", "-af", "docflow-engine.*\\.jar"]).decode()
            for ln in out.splitlines():
                if "/bin/bash" in ln: continue
                remaining.append(ln)
        except subprocess.CalledProcessError:
            return
        if not remaining: return
    # Force-kill any leftovers
    for pid in pids:
        try: os.kill(pid, signal.SIGKILL)
        except ProcessLookupError: pass

def start_engine():
    log = open("/tmp/docflow-server.log", "wb", buffering=0)
    env = os.environ.copy()
    p = subprocess.Popen(
        ["java", "-jar", str(JAR),
         "--spring.profiles.active=dev",
         f"--docflow.mappings-dir={MAPPINGS_DIR}",
         f"--docflow.data-dir={DATA_DIR}",
         f"--docflow.output-dir={REPO}/output"],
        stdout=log, stderr=log, env=env, start_new_session=True,
    )
    # Wait for health
    for i in range(30):
        time.sleep(1)
        try:
            urllib.request.urlopen(BASE + "/api/v1/health", timeout=1).read()
            print(f"    engine PID={p.pid} up after {i+1}s")
            return p
        except Exception:
            pass
    raise RuntimeError("engine didn't come up in 30s")

def ui_render(page, a_path: Path) -> dict:
    """Drop A, wait for preview, click Générer, return the /render JSON."""
    page.goto(f"{BASE}/mapping/cra-facture", wait_until="networkidle")
    page.set_input_files("input#f", str(a_path))
    expect(page.locator("#in-montant_ttc")).to_have_value("68 400,00", timeout=5000)
    with page.expect_response(lambda r: "/render" in r.url) as info:
        page.locator("#gen-btn").click()
    resp = info.value
    return {"status": resp.status, "body": resp.json()}

def main() -> int:
    # Fresh state (if the engine owns these files it'll recreate from scratch)
    print("[0] clean state")
    stop_engine()
    for f in OUTPUT_DIR.glob("FAC-*"): f.unlink()
    db = DATA_DIR / "sequences.mv.db"
    if db.exists(): db.unlink()

    a_bytes = build_cra_a()
    a_path = Path("/tmp/cra-seq.docx"); a_path.write_bytes(a_bytes)

    print("[1] start engine (first boot)")
    engine = start_engine()

    with sync_playwright() as p:
        browser = p.chromium.launch(headless=True)
        ctx = browser.new_context()
        page = ctx.new_page()

        print("[2] render #1 — expect FAC-2026-0001")
        r1 = ui_render(page, a_path)
        print(f"    status={r1['status']}  numero={r1['body'].get('numero')}")
        assert r1["status"] == 200 and r1["body"]["numero"] == "FAC-2026-0001", r1

        print("[3] render #2 — expect FAC-2026-0002")
        r2 = ui_render(page, a_path)
        print(f"    status={r2['status']}  numero={r2['body'].get('numero')}")
        assert r2["status"] == 200 and r2["body"]["numero"] == "FAC-2026-0002", r2
        browser.close()

    print("[4] restart engine (real JVM restart)")
    stop_engine()
    engine = start_engine()

    with sync_playwright() as p:
        browser = p.chromium.launch(headless=True)
        ctx = browser.new_context()
        page = ctx.new_page()

        print("[5] render #3 — expect FAC-2026-0003 (counter survived restart)")
        r3 = ui_render(page, a_path)
        print(f"    status={r3['status']}  numero={r3['body'].get('numero')}")
        assert r3["status"] == 200 and r3["body"]["numero"] == "FAC-2026-0003", r3

        browser.close()

    print("[6] verify 3 distinct files on disk")
    files = sorted(f.name for f in OUTPUT_DIR.glob("FAC-*.docx"))
    print(f"    files = {files}")
    assert files == ["FAC-2026-0001.docx", "FAC-2026-0002.docx", "FAC-2026-0003.docx"], files
    sizes = [(OUTPUT_DIR / f).stat().st_size for f in files]
    print(f"    sizes = {sizes}")
    # Each DOCX should be non-trivial
    assert all(s > 20_000 for s in sizes), f"some DOCX is too small — overwritten? {sizes}"

    print("[7] attempt to pre-create FAC-2026-0004 + render — must 409")
    # Pre-create the file so the no-overwrite guard trips.
    (OUTPUT_DIR / "FAC-2026-0004.docx").write_bytes(b"planted")
    with sync_playwright() as p:
        browser = p.chromium.launch(headless=True)
        ctx = browser.new_context()
        page = ctx.new_page()
        resp = ui_render(page, a_path)
        print(f"    status={resp['status']}  error={resp['body'].get('error')}")
        assert resp["status"] == 409, f"expected 409 Conflict, got {resp['status']}"
        assert "existe déjà" in (resp["body"].get("error") or "")
        browser.close()
    # clean up planted file
    (OUTPUT_DIR / "FAC-2026-0004.docx").unlink()

    print("\nBUG 2 PLAYWRIGHT: PASS")
    return 0

if __name__ == "__main__":
    sys.exit(main())
