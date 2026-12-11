---
description: Open a change request for a module — new A/B example, test, template, map(), version bump, signed .dfmod.
allowed-tools:
  - Bash(ls:*)
  - Bash(cat:*)
  - Bash(mkdir:*)
  - Bash(cp:*)
  - Bash(mv:*)
  - Bash(grep:*)
  - Bash(find:*)
  - Bash(date:*)
  - Bash(mvn:*)
  - Bash(python3:*)
  - Bash(scripts/bin/docflow-template:*)
  - Bash(./scripts/bin/docflow-template:*)
  - Bash(scripts/change-requests/validate.sh:*)
  - Read
  - Write
  - Edit
---

# /change-request `<module-id> <A_file> <new_B_file> [<client-slug>] [<description...>]`

Open a change request for an **existing** module. The command extends the
module with the new A/B example, runs the full regression, bumps the version,
writes the French changelog, pauses for operator approval with a visible
diff + page-1 image comparison, then builds the signed `.dfmod`.

Major-version bumps additionally mark the module **"à valider"** inside the
engine — docs issued against the new version stay as drafts until the
operator clicks *Valider ce modèle* in the À propos page.

## Inputs

- `$1` = `<module-id>` — must match an existing `docflow-mapping-<id>/`.
  Refuse to run if the module directory doesn't exist.
- `$2` = path to the **new A** file (what the operator will drop into the UI).
- `$3` = path to the **new B** file (the exact output the client expects).
- `$4` (optional) = `<client-slug>` for the paperwork CR. Defaults to a
  generic `internal` slug if omitted.
- `$5…` (optional) = short description used in the CR title + changelog.

## Workflow

### 1. Preconditions

```bash
MOD_DIR="docflow-mapping-$1"
[ -d "$MOD_DIR" ] || { echo "No such module: $MOD_DIR"; exit 2; }
# Snapshot current version from the module pom.
CUR=$(grep -oPm1 '(?<=<version>)[^<]+' "$MOD_DIR/pom.xml")
```

### 2. Add the new example alongside the existing one

```bash
STAMP="$(date +%Y%m%d)"
cp "$2" "$MOD_DIR/in/A_${STAMP}.$(echo "$2" | sed 's/.*\.//')"
cp "$3" "$MOD_DIR/out/B_${STAMP}.docx"
```

Add a new FixtureBuilder method + a `@Test` method to `MappingTest.java`
that drives the new A through `map()` and compares against the new B.
**Keep the existing test methods** — the regression gate is that *both*
examples pass.

### 3. Detect the version-bump axis

Compare the schema of the new B vs the existing template / DTO.

- New tagged value in B that didn't exist before → **minor** bump.
- An existing tagged value removed, renamed, or its semantics changed → **major** bump.
- Same shape, different values → **patch** bump.

Edge cases: a new mandatory field even *without* a corresponding template
change = major (the DTO's canonical constructor adds a parameter).

### 4. Update the template + map()

If the new B introduces or renames tags, re-run `docflow-template`:

```bash
./scripts/bin/docflow-template \
  "$MOD_DIR/out/B_${STAMP}.docx" \
  "$MOD_DIR/src/main/resources/templates/$1.docx" \
  "value_1=tag_1" …
```

Edit `map()` to fill the new tags. Never hand-edit the generated
`<Id>Target.java` — fix the compile error by writing to map().

### 5. Run ALL the module's reference examples

```bash
mvn -pl "$MOD_DIR" test
```

If an old example fails, do NOT silence it. Report explicitly:

```
Regression: old example "A_previous.docx" now fails because <reason>.
  The client must choose:
    1. Treat as a breaking change (version bump → major) and acknowledge in the CR.
    2. Fix the new example so the old one still passes.
```

### 6. Bump the version

Edit `$MOD_DIR/pom.xml`:
- patch: `1.0.0` → `1.0.1`
- minor: `1.0.1` → `1.1.0`
- major: `1.1.0` → `2.0.0`

### 7. French changelog

Append to `$MOD_DIR/CHANGELOG-fr.md` (create if missing):

```md
## <new-version> — <today ISO>

- Nouvel exemple de référence : `A_<STAMP>.*` / `B_<STAMP>.docx`
  (demande : $5…).
- <ligne par champ/règle ajouté ou modifié>.
- Compatibilité : <patch|minor|MAJOR>.

Tests : <N>/<N> verts (anciens + nouveau).
```

### 8. Paperwork — write a CR markdown

Scaffold (same shape as `/change-request` for operator paperwork):

- id: next `CR-YYYY-NNNN`
- client: `$4` (or `internal`)
- title: `$5…` or `Mise à jour du modèle <id>`
- status: `DRAFT`
- `## Description`: new A/B examples + what the change affects.
- `## Impact`: version bump + any breaking notes.
- `## Effort`: hours spent.

```bash
scripts/change-requests/validate.sh
```

### 9. Diff summary + page-1 images

Print to the chat:

- Version: `$CUR → <new-version>` (bump type).
- `git diff --stat $MOD_DIR` (one-line per changed file).
- Rendered page-1 PNG of both the OLD B and NEW B, side by side.
- Any `blockingReason` detected (e.g. "module.properties missing").

**Stop here.** Wait for the operator to type `ok` before step 10.

### 10. After `ok` — build the signed `.dfmod`

```bash
mvn -pl "$MOD_DIR" package
docflow-module pack \
  --key "$HOME/.docflow-licence/prod-module.priv.pem" \
  --jar "$MOD_DIR/target/docflow-mapping-$1-<new-version>.jar" \
  --out "dist/$1-<new-version>.dfmod" \
  --id "$1" --version "<new-version>" \
  --notes-file "$MOD_DIR/CHANGELOG-fr.md" \
  --min-engine-version "1.0.0"
```

### 11. "À valider" for major bumps

Nothing to do CLI-side — the engine's `ModuleInstallService.install()`
detects the major-version bump when the operator applies the `.dfmod` and
marks the module as *en attente de validation*. Documents produced with
the new version stay drafts until the operator clicks *Valider ce modèle*
in the UI.

The CR in step 8 is the paperwork trail for that validation; close it
`DELIVERED` with the release tag once the client has confirmed in writing
and clicked the button.

### 12. Final report

```
MODULE       : $1
VERSION      : <CUR> → <new-version> (<bump type>)
A FILE       : $2
B FILE       : $3
TESTS        : <N>/<N> verts (old + new)
PAGE-1 DIFF  : <fraction>
CR           : change-requests/<client>/<yyyy-mm-dd>-<slug>.md (DRAFT)
.dfmod       : dist/$1-<new-version>.dfmod
EN ATTENTE DE VALIDATION (majeur uniquement) : oui/non
```

Never commit on the operator's behalf. Never run `docflow-module init`
here — the prod module key is created once by the operator (see
`docs/licence-keys.md`).
