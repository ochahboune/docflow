"""
Playwright regression for the continuity bug: FAC-2026-0004 was consumed by
a failed render (the pre-planted-file CONFLICT), leaving a gap.

Steps:
  1. Fresh state (empty H2, empty output dir), start engine (JVM #1).
  2. Render → 0001, 0002, 0003.
  3. Plant a conflict file at FAC-2026-0004.docx to force the writer to fail.
  4. Render → MUST 409, number 0004 MUST NOT be consumed in H2.
  5. Un-plant the conflict.
  6. Render → MUST allocate 0004 (no gap).
  7. Restart the engine (REAL JVM restart).
  8. Render → MUST allocate 0005.
  9. Assert H2 has rows 1..5 contiguous, and 5 distinct DOCX files on disk.
 10. Plant a gap artificially, restart, grep the server log for the WARNING line.
"""

import io, os, signal, subprocess, sys, time, urllib.request
from pathlib import Path

from docx import Document
from playwright.sync_api import sync_playwright, expect

REPO = Path(__file__).resolve().parent.parent
BASE = "http://127.0.0.1:8080"
OUTPUT_DIR = REPO / "output" / "cra-facture"
DATA_DIR = REPO / "data"
MAPPINGS_DIR = REPO / "docflow-engine" / "mappings"
JAR = REPO / "docflow-engine" / "target" / "docflow-engine.jar"
LOG = "/tmp/docflow-server.log"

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
    try:
        out = subprocess.check_output(["pgrep", "-af", "docflow-engine.*\\.jar"]).decode()
    except subprocess.CalledProcessError:
        return
    pids = [int(l.split()[0]) for l in out.splitlines() if "/bin/bash" not in l]
    for pid in pids:
        try: os.kill(pid, signal.SIGTERM)
        except ProcessLookupError: pass
    for _ in range(20):
        time.sleep(0.5)
        try:
            out = subprocess.check_output(["pgrep", "-af", "docflow-engine.*\\.jar"]).decode()
            if not any("/bin/bash" not in l for l in out.splitlines()): return
        except subprocess.CalledProcessError:
            return
    for pid in pids:
        try: os.kill(pid, signal.SIGKILL)
        except ProcessLookupError: pass

def start_engine():
    log = open(LOG, "wb", buffering=0)
    p = subprocess.Popen(
        ["java", "-jar", str(JAR),
         "--spring.profiles.active=dev",
         f"--docflow.mappings-dir={MAPPINGS_DIR}",
         f"--docflow.data-dir={DATA_DIR}",
         f"--docflow.output-dir={REPO}/output"],
        stdout=log, stderr=log, start_new_session=True,
    )
    for i in range(30):
        time.sleep(1)
        try:
            urllib.request.urlopen(BASE + "/api/v1/health", timeout=1).read()
            print(f"    engine PID={p.pid} up after {i+1}s")
            return p
        except Exception:
            pass
    raise RuntimeError("engine didn't come up")

def h2_dump():
    h2 = next(Path(os.path.expanduser("~/.m2/repository")).rglob("h2-*.jar"))
    code = f'''
import java.sql.*;
public class _dump {{
  public static void main(String[] a) throws Exception {{
    Class.forName("org.h2.Driver");
    try (var c = DriverManager.getConnection("jdbc:h2:file:{DATA_DIR}/sequences;AUTO_SERVER=TRUE;IFEXISTS=TRUE", "sa", "");
         var s = c.createStatement();
         var rs = s.executeQuery("SELECT number FROM seq_allocated WHERE mapping_id='cra-facture' ORDER BY number")) {{
      StringBuilder sb = new StringBuilder();
      while (rs.next()) sb.append(rs.getInt(1)).append(",");
      System.out.println(sb);
    }}
  }}
}}
'''
    (Path("/tmp") / "_dump.java").write_text(code)
    subprocess.check_call(["javac", "_dump.java"], cwd="/tmp")
    out = subprocess.check_output(
        ["java", "-cp", f".:{h2}", "_dump"], cwd="/tmp"
    ).decode().strip()
    nums = [int(x) for x in out.split(",") if x]
    return nums

def ui_render(a_path: Path):
    with sync_playwright() as p:
        browser = p.chromium.launch(headless=True)
        page = browser.new_context().new_page()
        page.goto(f"{BASE}/mapping/cra-facture", wait_until="networkidle")
        page.set_input_files("input#f", str(a_path))
        expect(page.locator("#in-montant_ttc")).to_have_value("68 400,00", timeout=5000)
        with page.expect_response(lambda r: "/render" in r.url) as info:
            page.locator("#gen-btn").click()
        r = info.value
        d = {"status": r.status, "body": r.json()}
        browser.close()
        return d

def main() -> int:
    a_path = Path("/tmp/cra-continuity.docx")
    a_path.write_bytes(build_cra_a())

    # The engine is already running (started by the shell step before this script).
    # Verify starting counter state is clean.
    nums = h2_dump()
    print(f"[0] starting H2 numbers = {nums}  (expect empty)")
    assert nums == [], f"H2 not clean: {nums}"

    print("[1] render 0001, 0002, 0003")
    for expected in ["FAC-2026-0001", "FAC-2026-0002", "FAC-2026-0003"]:
        r = ui_render(a_path)
        print(f"    status={r['status']}  numero={r['body'].get('numero')}")
        assert r["status"] == 200 and r["body"]["numero"] == expected, r

    print("[2] plant a conflict at FAC-2026-0004.docx; render MUST 409 and NOT burn the number")
    planted = OUTPUT_DIR / "FAC-2026-0004.docx"
    planted.write_bytes(b"planted conflict")
    r = ui_render(a_path)
    print(f"    status={r['status']}  error={r['body'].get('error')}")
    assert r["status"] == 409 and "existe déjà" in (r["body"].get("error") or ""), r
    nums = h2_dump()
    print(f"    H2 numbers after failed render = {nums}")
    assert nums == [1, 2, 3], f"expected NO gap row for 4, got {nums}"
    print("    ✓ no number consumed (rolled back)")

    print("[3] un-plant conflict and render → MUST allocate 0004 with no gap")
    planted.unlink()
    r = ui_render(a_path)
    print(f"    status={r['status']}  numero={r['body'].get('numero')}")
    assert r["status"] == 200 and r["body"]["numero"] == "FAC-2026-0004", r

    print("[4] restart the engine (real JVM restart)")
    stop_engine()
    start_engine()

    print("[5] render → MUST allocate 0005")
    r = ui_render(a_path)
    print(f"    status={r['status']}  numero={r['body'].get('numero')}")
    assert r["status"] == 200 and r["body"]["numero"] == "FAC-2026-0005", r

    print("[6] continuity check: H2 1..5, 5 files on disk, all distinct")
    nums = h2_dump()
    print(f"    H2 numbers = {nums}")
    assert nums == [1, 2, 3, 4, 5], nums
    files = sorted(f.name for f in OUTPUT_DIR.glob("FAC-*.docx"))
    print(f"    files = {files}")
    assert files == [f"FAC-2026-{n:04d}.docx" for n in range(1, 6)], files
    sizes = [(OUTPUT_DIR / f).stat().st_size for f in files]
    assert len({s for s in sizes if s > 20_000}) >= 1 and all(s > 20_000 for s in sizes), \
        f"some DOCX is too small: {sizes}"

    print("[7] startup warning: plant a gap artificially, restart, grep log for WARNING")
    stop_engine()
    # Delete number 3 to leave a 1,2,_,4,5 gap. Use raw H2.
    h2 = next(Path(os.path.expanduser("~/.m2/repository")).rglob("h2-*.jar"))
    code = f'''
import java.sql.*;
public class _del {{
  public static void main(String[] a) throws Exception {{
    Class.forName("org.h2.Driver");
    try (var c = DriverManager.getConnection("jdbc:h2:file:{DATA_DIR}/sequences;AUTO_SERVER=TRUE;IFEXISTS=TRUE", "sa", "");
         var s = c.createStatement()) {{
      s.executeUpdate("DELETE FROM seq_allocated WHERE number = 3");
    }}
  }}
}}
'''
    (Path("/tmp") / "_del.java").write_text(code)
    subprocess.check_call(["javac", "_del.java"], cwd="/tmp")
    subprocess.check_call(["java", "-cp", f".:{h2}", "_del"], cwd="/tmp")

    start_engine()
    time.sleep(1)
    log_text = Path(LOG).read_text()
    warn_lines = [ln for ln in log_text.splitlines()
                  if "WARN" in ln and "Sequence continuity gap" in ln]
    print(f"    WARN lines found: {len(warn_lines)}")
    for ln in warn_lines:
        print(f"      {ln.strip()}")
    assert any("missing [3]" in ln for ln in warn_lines), \
        "startup check did not log the [3] gap"

    print("\nBUG CONTINUITY PLAYWRIGHT: PASS")
    return 0

if __name__ == "__main__":
    sys.exit(main())
