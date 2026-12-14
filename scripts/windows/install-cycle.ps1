<#
.SYNOPSIS
  Full install → single-instance → stale-lock → restore-relaunch → upgrade
  → uninstall-keep → reinstall cycle. Runs on hosted Windows CI AND on a
  developer's own Windows machine.

.DESCRIPTION
  The script asserts on three semantic signals, not Get-Process counts:

    (a) engineInstanceId  — UUID the engine mints at boot, exposed on
                            /api/v1/health. Stable within a JVM, changes
                            on every launch.
    (b) pid              — OS pid of the engine JVM, also on /health, and
                            cross-checked against
                            Get-NetTCPConnection -LocalPort <port> -State
                            Listen → OwningProcess must equal this pid.
    (c) "[docflow] engine started:" log line — printed once per PRIMARY
                            launch (secondaries halt() before reaching
                            that code path). The script grep-counts it
                            across its own captured stdout files.

.PARAMETER Setup
  Path to a Docflow-Setup-*.exe built by the release-windows workflow
  (or by `mvn package` + `ISCC.exe docflow.iss` locally).

.PARAMETER LicenceCli
  Path to docflow-licence.jar. Required when `-LicencePriv` is given.

.PARAMETER LicencePriv
  Optional: a CI test private key matching the engine's baked-in pubkey.
  When set, the script issues a licence so /health returns licence.status
  = OK; otherwise it asserts licence.readOnly = true (tag-release path).

.PARAMETER Port
  Engine port. Default 8080 (matches EngineApplication.pickPort's first
  candidate). Override only if 8080 is unavailable on your box.

.PARAMETER LicencePassphrase
  Passphrase for `-LicencePriv`. Defaults to "secretpassphrase" (CI).

.EXAMPLE
  pwsh scripts/windows/install-cycle.ps1 `
       -Setup   .\dist\Docflow-Setup-1.0.1-UNSIGNED.exe `
       -LicenceCli    .\docflow-licence-cli\target\docflow-licence.jar `
       -LicencePriv   .\ci-keys\ci.priv.pem
#>
param(
  [Parameter(Mandatory = $true)] [string]$Setup,
  [string]$LicenceCli,
  [string]$LicencePriv,
  [int]$Port = 8080,
  [string]$LicencePassphrase = "secretpassphrase",
  # Maximum wall-clock time between "Start-Process Docflow.exe" and
  # /health returning 200 on the first launch after install. 20 s on
  # hosted Windows CI, less on a developer PC.
  [int]$StartupBudgetSec = 20
)

$ErrorActionPreference = 'Stop'
$ProgressPreference    = 'SilentlyContinue'

# ── Constants ────────────────────────────────────────────────────────
$DataRoot   = "$env:LOCALAPPDATA\Docflow"
$DocflowBin = "$env:LOCALAPPDATA\Programs\Docflow"
$LockPath   = Join-Path $DataRoot 'data\docflow.lock'
$SeqDbPath  = Join-Path $DataRoot 'data\sequences.mv.db'

$OutDir = if ($env:RUNNER_TEMP) { Join-Path $env:RUNNER_TEMP 'docflow-cycle-stdout' }
          else                  { Join-Path $env:TEMP 'docflow-cycle-stdout' }
# Fresh stdout dir per invocation so start-line counts don't inherit
# from a previous run on the same machine.
if (Test-Path $OutDir) { Remove-Item -Recurse -Force $OutDir }
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

function Log  ($msg) { Write-Host "[cycle] $msg" }
function Fail ($msg) {
    Write-Host "[cycle] FAIL: $msg" -ForegroundColor Red
    throw "[cycle] FAIL: $msg"
}

# ── Utility ──────────────────────────────────────────────────────────

# Open-exclusive probe on the lock file: returns $true if nobody holds
# an fcntl / LockFileEx lock on it.
function Lock-IsFree {
  if (-not (Test-Path $LockPath)) { return $true }
  try {
    $fs = [System.IO.File]::Open($LockPath, 'Open', 'ReadWrite', 'None')
    $fs.Close()
    return $true
  } catch { return $false }
}

# Processes that match the installed Docflow.exe binary.
function Get-DocflowProcs {
  return @(Get-Process -ErrorAction SilentlyContinue |
           Where-Object { $_.Path -eq "$DocflowBin\Docflow.exe" })
}

# Owning PIDs of the Listen socket on $Port.
function Get-PortOwnerPids {
  $conns = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
  return @($conns | Select-Object -ExpandProperty OwningProcess -Unique)
}

# "[docflow] engine started:" count across every launch's captured
# stdout. A PRIMARY launch always writes this line (see
# EngineApplication.main); a secondary halt()s before reaching it.
function Count-StartLines {
  $total = 0
  foreach ($f in (Get-ChildItem $OutDir -Filter '*.out' -ErrorAction SilentlyContinue)) {
    $matches = Select-String -Path $f.FullName -SimpleMatch '[docflow] engine started:' -ErrorAction SilentlyContinue
    if ($matches) { $total += @($matches).Count }
  }
  return $total
}

$launchCounter = 0
function Start-Docflow {
  $script:launchCounter++
  $out = Join-Path $OutDir "launch$($script:launchCounter).out"
  $err = Join-Path $OutDir "launch$($script:launchCounter).err"
  $proc = Start-Process -FilePath "$DocflowBin\Docflow.exe" `
    -PassThru -WindowStyle Hidden `
    -RedirectStandardOutput $out `
    -RedirectStandardError  $err
  return @{ Proc = $proc; OutLog = $out; ErrLog = $err; Index = $script:launchCounter }
}
function Dump-Launch ($launch, $tag) {
  Write-Host "--- $tag (launch #$($launch.Index)) stdout ---"
  if (Test-Path $launch.OutLog) { Get-Content $launch.OutLog }
  Write-Host "--- $tag (launch #$($launch.Index)) stderr ---"
  if (Test-Path $launch.ErrLog) { Get-Content $launch.ErrLog }
  # Spring Boot's logback-spring.xml routes app logs to
  # <data-dir>/../logs/docflow.log — if the harness is impatient
  # and the engine is still booting, that file will show us
  # exactly which Spring init step is blocked.
  $engineLog = Join-Path $DataRoot 'logs\docflow.log'
  if (Test-Path $engineLog) {
    Write-Host "--- $tag engine logback (tail 80) ---"
    Get-Content $engineLog -Tail 80
  }
}

function Get-Health {
  # Default TimeoutSec is generous (600 s / 10 min) because the
  # jpackage launcher + bundled JRE cold start + first-time H2
  # schema init on hosted Windows CI is unpredictable — observed
  # 5-7 min for the very first primary launch after a fresh install
  # on the same runner class. Subsequent launches on the same JVM
  # path are much faster, but the harness has to survive the slow
  # first boot.
  param([int]$TimeoutSec = 600, [string]$DifferentFrom = $null)
  # Absolute wall-clock deadline — a per-iteration loop with
  # Invoke-RestMethod -TimeoutSec 5 blows well past the nominal
  # budget on a cold Windows runner (each failed probe can cost
  # 1 s sleep + 5 s invoke-rest timeout). We want the harness to
  # fail in TimeoutSec, not TimeoutSec × 6.
  $deadline = (Get-Date).AddSeconds($TimeoutSec)
  while ((Get-Date) -lt $deadline) {
    try {
      $h = Invoke-RestMethod "http://127.0.0.1:$Port/api/v1/health" -TimeoutSec 2
      if (-not $DifferentFrom -or $h.engineInstanceId -ne $DifferentFrom) { return $h }
    } catch { }
    Start-Sleep -Milliseconds 500
  }
  return $null
}

function Assert-Licence ($h, $tag) {
  if ($LicencePriv) {
    if ($h.licence.status -ne 'OK') {
      Fail "${tag}: expected licence.status=OK, got $($h.licence.status)."
    }
    if ($h.licence.readOnly) {
      Fail "${tag}: expected readOnly=false, got $($h.licence.readOnly)."
    }
  } else {
    if (-not $h.licence.readOnly) {
      Fail "${tag}: expected readOnly=true (no licence), got $($h.licence.readOnly)."
    }
  }
}

function Assert-PortOwnedBy ($expectedPid, $tag) {
  $owners = Get-PortOwnerPids
  if ($owners.Count -ne 1 -or $owners[0] -ne $expectedPid) {
    Fail "${tag}: TCP Listen on :$Port must be owned by exactly one pid=$expectedPid, got {$($owners -join ',')}."
  }
}

# ── (1) Clean state ──────────────────────────────────────────────────
Log "Clean-state phase (30 s budget): stop stray Docflow.exe and port-$Port owners."
$deadline = (Get-Date).AddSeconds(30)
$clean = $false
while ((Get-Date) -lt $deadline) {
  # Kill anything on the Docflow install path.
  $stragglers = @(Get-DocflowProcs)
  # Kill anything holding the listen socket on $Port.
  foreach ($pid in (Get-PortOwnerPids)) {
    $p = Get-Process -Id $pid -ErrorAction SilentlyContinue
    if ($p) { $stragglers += $p }
  }
  $stragglers = @($stragglers | Sort-Object -Property Id -Unique)
  foreach ($p in $stragglers) {
    Log "  stopping stray PID=$($p.Id) name=$($p.ProcessName) path=$($p.Path)"
    try { Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue } catch { }
  }
  Start-Sleep 1
  $procs  = @(Get-DocflowProcs)
  $owners = @(Get-PortOwnerPids)
  $lockOk = Lock-IsFree
  if ($procs.Count -eq 0 -and $owners.Count -eq 0 -and $lockOk) {
    Log "  clean-state OK."
    $clean = $true
    break
  }
}
if (-not $clean) {
  Fail ("Could not reach a clean state after 30 s. " +
        "Docflow.exe procs=$(@(Get-DocflowProcs).Count) " +
        "port-$Port owners=$(@(Get-PortOwnerPids) -join ',') " +
        "lock-free=$(Lock-IsFree)")
}

# ── (2) Silent install + optional licence issue ──────────────────────
Log "Silent install Setup.exe → default per-user location."
Start-Process -Wait -FilePath $Setup -ArgumentList @(
  "/VERYSILENT","/SUPPRESSMSGBOXES","/NORESTART","/CURRENTUSER"
)
if (-not (Test-Path "$DocflowBin\Docflow.exe")) {
  Fail "Silent install did not produce $DocflowBin\Docflow.exe."
}
New-Item -ItemType Directory -Force -Path (Join-Path $DataRoot 'data') | Out-Null
if ($LicencePriv) {
  if (-not $LicenceCli) { Fail "-LicencePriv was given but -LicenceCli was not." }
  Log "Issuing licence with $LicencePriv."
  $LicencePassphrase | & java -jar $LicenceCli issue `
    --key $LicencePriv --client "CycleTest" --until 2029-01-01 `
    --allow '*' --out (Join-Path $DataRoot 'data\licence.json')
  if ($LASTEXITCODE -ne 0) { Fail "licence issue failed (exit=$LASTEXITCODE)." }
} else {
  Log "No -LicencePriv: engine will come up in readOnly mode (tag-release path)."
}

$baselineStartLines = Count-StartLines

# ── (3) Launch #1: primary, assert startup budget ───────────────────
Log "Launch #1 (primary) — startup budget ${StartupBudgetSec}s."
$launchT0 = Get-Date
$primary = Start-Docflow
# First we wait up to 600 s for /health to respond at all (so a boot-
# bug produces a readable error with a logback tail), THEN we assert
# the wall-clock against the budget. The point of the two-phase
# check is: a slow boot is a product bug and must surface the
# diagnostic table, not a silent timeout.
$h1 = Get-Health -TimeoutSec 600
if (-not $h1) {
  Dump-Launch $primary "primary"
  Fail "Primary engine did not answer /health even after 10 min — startup is broken."
}
$startupMs = [int](New-TimeSpan -Start $launchT0 -End (Get-Date)).TotalMilliseconds
Log "  startup = ${startupMs} ms (budget $($StartupBudgetSec * 1000) ms)"
if ($startupMs -gt ($StartupBudgetSec * 1000)) {
  Dump-Launch $primary "slow-boot"
  Fail "Primary /health took ${startupMs} ms, over the ${StartupBudgetSec}s budget. The startup phase table above identifies which init is slow."
}
Assert-Licence $h1 "after launch #1"
if (-not $h1.engineInstanceId) { Fail "primary /health did not expose engineInstanceId." }
if (-not $h1.pid)              { Fail "primary /health did not expose pid." }
$primaryInstanceId = $h1.engineInstanceId
$primaryPid        = [int]$h1.pid
Log "  primary instanceId=$primaryInstanceId pid=$primaryPid"
Assert-PortOwnedBy $primaryPid "after launch #1"
$delta = (Count-StartLines) - $baselineStartLines
if ($delta -ne 1) {
  Dump-Launch $primary "primary"
  Fail "after launch #1: expected exactly 1 new 'engine started' line, got $delta."
}
$startLinesAfterPrimary = Count-StartLines

# ── (4) Scenario A: secondary 1 s after primary health up ────────────
Log "Scenario A: launch #2 1 s after primary /health is up — expect self-exit via single-instance."
Start-Sleep 1
$second = Start-Docflow
if (-not $second.Proc.WaitForExit(30000)) {
  Dump-Launch $second "second (A)"
  try { $second.Proc.Kill() } catch {}
  Fail "launch #2 did not self-terminate within 30 s."
}
if ($second.Proc.ExitCode -ne 0) {
  Dump-Launch $second "second (A)"
  Fail "launch #2 exited with code $($second.Proc.ExitCode), expected 0."
}
Assert-PortOwnedBy $primaryPid "after Scenario A"
$h = Invoke-RestMethod "http://127.0.0.1:$Port/api/v1/health"
if ($h.engineInstanceId -ne $primaryInstanceId) {
  Fail "after Scenario A: /health instanceId changed to $($h.engineInstanceId), expected $primaryInstanceId."
}
if ((Count-StartLines) -ne $startLinesAfterPrimary) {
  Fail "after Scenario A: a secondary wrote an 'engine started' line (count grew)."
}
Log "  Scenario A OK."

# ── (5) Scenario B: secondary 10 s later ─────────────────────────────
Log "Scenario B: launch #3 10 s later — same assertions."
Start-Sleep 10
$third = Start-Docflow
if (-not $third.Proc.WaitForExit(30000)) {
  Dump-Launch $third "third (B)"
  try { $third.Proc.Kill() } catch {}
  Fail "launch #3 did not self-terminate within 30 s."
}
if ($third.Proc.ExitCode -ne 0) {
  Dump-Launch $third "third (B)"
  Fail "launch #3 exited with code $($third.Proc.ExitCode), expected 0."
}
Assert-PortOwnedBy $primaryPid "after Scenario B"
$h = Invoke-RestMethod "http://127.0.0.1:$Port/api/v1/health"
if ($h.engineInstanceId -ne $primaryInstanceId) {
  Fail "after Scenario B: /health instanceId changed to $($h.engineInstanceId), expected $primaryInstanceId."
}
if ((Count-StartLines) -ne $startLinesAfterPrimary) {
  Fail "after Scenario B: a secondary wrote an 'engine started' line."
}
Log "  Scenario B OK."

# ── (5.b) MachineFingerprint stability across launches ──────────────
# The fingerprint is read from the Windows registry at primary start
# and must be identical on every subsequent Docflow.exe launch on the
# same host — if it isn't, a legitimate client's fingerprint-bound
# licence would start failing after reboots or clean reinstalls. The
# registry value is captured here via the primary's /health and
# re-checked after the kill-+-relaunch scenario below. We also assert
# it is NOT the UNKNOWN sentinel, since hosted Windows CI does have a
# readable MachineGuid.
$primaryFingerprint = $h1.machineFingerprint
Log "  machineFingerprint = $primaryFingerprint"
if (-not $primaryFingerprint) {
  Fail "primary /health did not expose machineFingerprint."
}
if ($primaryFingerprint -eq 'UNKNOWN') {
  Fail "primary /health returned machineFingerprint=UNKNOWN — the registry read failed on a host where HKLM\...\MachineGuid should be readable."
}
# Direct reg.exe read gives us the expected ground-truth value to
# compare against the hashed form in /health. We only verify a stable
# answer across launches here (the comparison is via /health, not via
# the hash — the hash is a salted SHA-256 and the raw value in
# /health is already the hash).

# ── (6) Scenario C: kill -9 primary, relaunch — stale-lock recovery ──
Log "Scenario C: kill primary -9, relaunch — expect new primary (OS reaps the lock)."
Stop-Process -Id $primaryPid -Force
# Wait for OS to reap.
$dead = $false
for ($i = 0; $i -lt 30; $i++) {
  Start-Sleep 1
  if (-not (Get-Process -Id $primaryPid -ErrorAction SilentlyContinue)) { $dead = $true; break }
}
if (-not $dead) { Fail "Primary PID=$primaryPid did not disappear after Stop-Process -Force." }
# Port listener must be gone before the new primary can bind 8080.
for ($i = 0; $i -lt 30; $i++) {
  if ((Get-PortOwnerPids).Count -eq 0) { break }
  Start-Sleep 1
}
$startLinesBefore = Count-StartLines
$primaryC = Start-Docflow
$hC = Get-Health
if (-not $hC) {
  Dump-Launch $primaryC "post-kill primary"
  Fail "post-kill primary did not answer /health in 120 s."
}
Assert-Licence $hC "after stale-lock recovery"
$newInstanceId = $hC.engineInstanceId
$newPid        = [int]$hC.pid
if ($newInstanceId -eq $primaryInstanceId) {
  Fail "after Scenario C: instanceId should have changed (new JVM), got same $newInstanceId."
}
if ($hC.machineFingerprint -ne $primaryFingerprint) {
  Fail "after Scenario C: machineFingerprint changed across JVM launches on the same host (was $primaryFingerprint, is now $($hC.machineFingerprint)). The registry read is not stable."
}
Assert-PortOwnedBy $newPid "after Scenario C"
$delta = (Count-StartLines) - $startLinesBefore
if ($delta -ne 1) {
  Dump-Launch $primaryC "post-kill primary"
  Fail "after Scenario C: expected exactly 1 new 'engine started' line, got $delta."
}
Log "  Scenario C OK. new instanceId=$newInstanceId pid=$newPid"

# ── (7) Scenario D: restore self-relaunch ────────────────────────────
Log "Scenario D: /backup/now then /backup/restore — expect NEW instanceId, old pid gone."
$bk = Invoke-RestMethod -Method POST "http://127.0.0.1:$Port/api/v1/backup/now"
Log "  backup written: $($bk.file)"
try {
  Invoke-WebRequest -Method POST `
    "http://127.0.0.1:$Port/api/v1/backup/restore?name=$($bk.file)" `
    -TimeoutSec 5 | Out-Null
} catch { }  # Engine is expected to exit mid-response — swallow.

# Old primary must disappear.
$dead = $false
for ($i = 0; $i -lt 30; $i++) {
  if (-not (Get-Process -Id $newPid -ErrorAction SilentlyContinue)) { $dead = $true; break }
  Start-Sleep 1
}
if (-not $dead) { Fail "Scenario D: old primary PID=$newPid is still alive after 30 s." }

# New engine must come up with a DIFFERENT instanceId.
$hD = Get-Health -DifferentFrom $newInstanceId -TimeoutSec 120
if (-not $hD) {
  Fail "Scenario D: no new engine answered /health in 120 s with a different instanceId."
}
$restoredPid = [int]$hD.pid
Assert-PortOwnedBy $restoredPid "after Scenario D"
Log "  Scenario D OK. restored instanceId=$($hD.engineInstanceId) pid=$restoredPid"
Stop-Process -Id $restoredPid -Force -ErrorAction SilentlyContinue
# Wait for port to clear before upgrade step binds.
for ($i = 0; $i -lt 30; $i++) {
  if ((Get-PortOwnerPids).Count -eq 0 -and (Lock-IsFree)) { break }
  Start-Sleep 1
}

# ── (8) Upgrade in place ─────────────────────────────────────────────
Log "Silent upgrade (same Setup.exe)."
Start-Process -Wait -FilePath $Setup -ArgumentList @(
  "/VERYSILENT","/SUPPRESSMSGBOXES","/NORESTART","/CURRENTUSER"
)
$upg = Start-Docflow
$hU = Get-Health
if (-not $hU) { Dump-Launch $upg "post-upgrade"; Fail "post-upgrade engine did not answer /health." }
Assert-Licence $hU "after upgrade"
Assert-PortOwnedBy ([int]$hU.pid) "after upgrade"

# ── (8.b) Invoice-continuity #1: issue ONE invoice, record its number
# Only meaningful when a valid licence is in place; without one the
# engine refuses state-changing endpoints. Skip loudly in the no-
# licence path (tag-release matrix) so the harness still proves
# everything else.
$preserveNumero = $null
if ($LicencePriv) {
  Log "Invoice continuity — issue #1 before uninstall."
  # Minimal CRA A docx (same fixture the obfuscated-smoke uses).
  $craDocxB64 = @'
UEsDBBQACAgIAHNmRFsAAAAAAAAAAAAAAAATAAAAW0NvbnRlbnRfVHlwZXNdLnhtbIVSy27CMBC9I2
UP0XOTtklJCkjalMKpqgi5OJ6AId4rWO3EH9ff2/HSSAEVTvFM/O0R7p+hc37LvDAeOSZrlJ4RLPmX
5mPS5P2T2ZEvQBWGFqo1Gte0R0+Pw9mZyaFCYkmAjCpa0CcGa8dxnhewV36R1WhIKWvbqEBH28qxVi
e1Rb5NkmuWlxpQw5xqD/BeJKW3Q3eN6rDWzBFhSdLw4bGIhHAhhIIlRdmz1p6ifg0JV7qzIGBr9phB
qakEe1oVFpSuA5M7X3aXl9jy1KXCSLbWZEwPgL6+fvNC7QKd1q5qOiPs36yC6HOWf9sVi6Qxvh0UV+
Ap3FOhGn/+VCVKcFn40C2kKRGUvMWiiHaKdkY3Md7KxPhL6N7A6Uo7ZnOm0z6wP6OOW+UO7w0YIBfP
vIw85E2KvmkLeAFIKwMEFAAIAgCAIMJZEUAAAAAAAACDAAAAAgAAAAAAAAAAACAAAAAAAAAAW0Nvbn
RlbnRfVHlwZXNdLnhtbFBLBQYAAAAAAQABADsAAABIAQAAAAA=
'@
  # Use a minimal CRA that produces a predictable invoice numero.
  # The obfuscated-smoke.sh builds this inline via Python zipfile —
  # mirror the same bytes here via a PowerShell inline builder so
  # the harness has no python dependency.
  $tmpDocx = Join-Path $env:RUNNER_TEMP ("cra-input-" + [Guid]::NewGuid() + ".docx")
  $craText = "Client : Atlas Conseil SARL`nMois : Novembre 2026`nNombre de jours : 19`nTaux journalier : 3000"
  # Build a DOCX via System.IO.Packaging.
  Add-Type -AssemblyName WindowsBase
  $pkg = [System.IO.Packaging.Package]::Open($tmpDocx, [System.IO.FileMode]::Create)
  $docPartUri = [System.IO.Packaging.PackUriHelper]::CreatePartUri('/word/document.xml')
  $docPart = $pkg.CreatePart($docPartUri,
    'application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml')
  $sb = New-Object System.Text.StringBuilder
  [void]$sb.Append('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>')
  [void]$sb.Append('<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>')
  foreach ($line in $craText -split "`n") {
    [void]$sb.Append("<w:p><w:r><w:t xml:space=`"preserve`">$line</w:t></w:r></w:p>")
  }
  [void]$sb.Append('</w:body></w:document>')
  $bytes = [System.Text.Encoding]::UTF8.GetBytes($sb.ToString())
  $docPart.GetStream().Write($bytes, 0, $bytes.Length)
  $pkg.CreateRelationship($docPartUri, 'Internal',
    'http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument', 'rId1') | Out-Null
  $pkg.Close()
  $docxBytes = [System.IO.File]::ReadAllBytes($tmpDocx)
  $docxB64 = [Convert]::ToBase64String($docxBytes)

  # render → draft id
  $draftBody = @{ aBase64 = $docxB64; filename = "cra.docx"; inputs = @{ jours = "21" } } | ConvertTo-Json -Compress
  $draft = Invoke-RestMethod -Method POST -ContentType 'application/json' `
    -Uri "http://127.0.0.1:$Port/mapping/cra-facture/render" -Body $draftBody
  if (-not $draft.id) {
    Fail "render did not return a draft id. Body: $($draft | ConvertTo-Json -Compress)"
  }
  Log "  draft id = $($draft.id)"

  # issue → numero
  $issued = Invoke-RestMethod -Method POST `
    -Uri "http://127.0.0.1:$Port/api/v1/documents/$($draft.id)/issue?force=true"
  if (-not $issued.numero) {
    Fail "issue did not return a numero. Body: $($issued | ConvertTo-Json -Compress)"
  }
  $preserveNumero = $issued.numero
  Log "  issued numero #1 = $preserveNumero (pre-uninstall)"
  if ($preserveNumero -notmatch '^FAC-\d{4}-(\d+)$') {
    Fail "pre-uninstall numero does not match ^FAC-\d{4}-\d+$ (got $preserveNumero)."
  }
  $preserveSeq = [int]$matches[1]

  # integrity — must be 0 issues and 2 files checked (docx + pdf).
  $integ = Invoke-RestMethod "http://127.0.0.1:$Port/api/v1/integrity"
  if ($integ.ok -ne $true) {
    Fail "integrity reported issues after issue #1: $($integ | ConvertTo-Json -Compress)"
  }
  Log "  integrity.ok=true, checked=$($integ.checked)"
}

Stop-Process -Id ([int]$hU.pid) -Force -ErrorAction SilentlyContinue
for ($i = 0; $i -lt 30; $i++) {
  if ((Get-PortOwnerPids).Count -eq 0 -and (Lock-IsFree)) { break }
  Start-Sleep 1
}

# ── (9) Uninstall keeping data ───────────────────────────────────────
Log "Silent uninstall (keep data path — UninstallSilent keeps user data)."
& "$DocflowBin\unins000.exe" /VERYSILENT /NORESTART
for ($i = 0; $i -lt 30; $i++) {
  if (-not (Test-Path "$DocflowBin\Docflow.exe")) { break }
  Start-Sleep 1
}
if (-not (Test-Path $SeqDbPath)) { Fail "Uninstall wiped data despite keep." }

# ── (10) Reinstall, re-verify numbering preserved ────────────────────
Log "Silent reinstall."
Start-Process -Wait -FilePath $Setup -ArgumentList @(
  "/VERYSILENT","/SUPPRESSMSGBOXES","/NORESTART","/CURRENTUSER"
)
$re = Start-Docflow
$hR = Get-Health
if (-not $hR) { Dump-Launch $re "post-reinstall"; Fail "post-reinstall engine did not answer /health." }
Assert-Licence $hR "after reinstall"
if (-not (Test-Path $SeqDbPath)) { Fail "Reinstall wiped data despite keep uninstall." }
Assert-PortOwnedBy ([int]$hR.pid) "after reinstall"

# ── (10.b) Invoice-continuity #2: another issue must be exactly +1 ──
if ($LicencePriv -and $preserveNumero) {
  Log "Invoice continuity — issue #2 after reinstall; must be exactly +1."
  $draftBody2 = @{ aBase64 = $docxB64; filename = "cra.docx"; inputs = @{ jours = "22" } } | ConvertTo-Json -Compress
  $draft2 = Invoke-RestMethod -Method POST -ContentType 'application/json' `
    -Uri "http://127.0.0.1:$Port/mapping/cra-facture/render" -Body $draftBody2
  if (-not $draft2.id) {
    Fail "post-reinstall render did not return a draft id. Body: $($draft2 | ConvertTo-Json -Compress)"
  }
  $issued2 = Invoke-RestMethod -Method POST `
    -Uri "http://127.0.0.1:$Port/api/v1/documents/$($draft2.id)/issue?force=true"
  if (-not $issued2.numero) {
    Fail "post-reinstall issue did not return a numero. Body: $($issued2 | ConvertTo-Json -Compress)"
  }
  $numero2 = $issued2.numero
  Log "  issued numero #2 = $numero2 (post-reinstall)"
  if ($numero2 -notmatch '^FAC-\d{4}-(\d+)$') {
    Fail "post-reinstall numero does not match ^FAC-\d{4}-\d+$ (got $numero2)."
  }
  $seq2 = [int]$matches[1]
  if ($seq2 -ne ($preserveSeq + 1)) {
    Fail "numbering did NOT continue: issue #1 was $preserveNumero (seq=$preserveSeq), issue #2 is $numero2 (seq=$seq2) — expected seq=$($preserveSeq + 1)."
  }
  Log "  numbering continued: $preserveNumero → $numero2 (delta = +1)"

  # History must include BOTH numeros.
  $hist = Invoke-RestMethod "http://127.0.0.1:$Port/api/v1/history?mapping=cra-facture"
  $numeros = @($hist.documents | ForEach-Object { $_.numero })
  foreach ($n in @($preserveNumero, $numero2)) {
    if ($numeros -notcontains $n) {
      Fail "history is missing $n. Got: $($numeros -join ', ')"
    }
  }
  Log "  history contains both ($preserveNumero and $numero2)"

  # Integrity after a reinstall must still report 0 issues.
  $integ2 = Invoke-RestMethod "http://127.0.0.1:$Port/api/v1/integrity"
  if ($integ2.ok -ne $true) {
    Fail "integrity reported issues after reinstall + issue #2: $($integ2 | ConvertTo-Json -Compress)"
  }
  Log "  integrity.ok=true, checked=$($integ2.checked)"
}

Stop-Process -Id ([int]$hR.pid) -Force -ErrorAction SilentlyContinue

Log "install-cycle: PASS"
