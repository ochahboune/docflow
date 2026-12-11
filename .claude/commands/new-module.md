---
description: Bootstrap a new docflow mapping module from an A doc + 1-2 B examples.
allowed-tools:
  - Bash(mvn:*)
  - Bash(docflow-template:*)
  - Bash(./scripts/bin/docflow-template:*)
  - Bash(ls:*)
  - Bash(cp:*)
  - Bash(cat:*)
  - Bash(mkdir:*)
  - Bash(diff:*)
  - Bash(find:*)
  - Bash(grep:*)
  - Bash(curl:*)
  - Bash(python3:*)
  - Bash(zip:*)
  - Bash(unzip:*)
  - Read
  - Write
  - Edit
---

# /new-module `<id> <A_file> <B_file> [<B_file_2>] [--source role=path …] [--local|--zip|--release]`

Produce a new, working docflow mapping module **from the docs alone**. Never
hand-edit the template, B, the generated DTO, or the test.

## Inputs
- `$1` = module id, kebab-case (e.g. `cra-facture`, `devis-honoraires`).
- `$2` = path to A example (what the operator will drop into the UI).
  Becomes the **primary source slot** (role = `source`).
- `$3` = path to B example (the filled output the client expects).
- `$4` (optional) = second B example — if present, variable values are the ones
  that **differ** between the two Bs; identical text is fixed.
- `--source role=path` (optional, repeatable) = additional source slots when
  the mapping consumes more than one input (e.g. `--source pv=/tmp/pv.pdf
  --source contrat=/tmp/contract.docx`). Each flag adds one required role;
  the generated `Mapping` declares them via `sources()` and reads them via
  `read(Sources)`.
- Last positional (optional) = delivery target: `--local` | `--zip` | `--release`.
  Default: stop at the report; do not package.

## Workflow

### 1. Scaffold the module
```bash
MOD_DIR="docflow-mapping-$1"
test -d "$MOD_DIR" && echo "exists — bumping patch version" || cp -r docflow-mapping-starter "$MOD_DIR"
mkdir -p "$MOD_DIR/in" "$MOD_DIR/out"
cp "$2" "$MOD_DIR/in/A_exemple.$(echo "$2" | sed 's/.*\.//')"
cp "$3" "$MOD_DIR/out/B_exemple.docx"
# second B, if given
[ -n "${4:-}" ] && [ -f "$4" ] && cp "$4" "$MOD_DIR/out/B_exemple_2.docx"
# additional source slots (--source role=path)
for arg in "$@"; do
  case "$arg" in --source=*|--source\ *)
    spec="${arg#--source }"; spec="${spec#--source=}"
    role="${spec%%=*}"; path="${spec#*=}"
    [ -f "$path" ] || { echo "source file not found: $path"; exit 2; }
    cp "$path" "$MOD_DIR/in/${role}_exemple.$(echo "$path" | sed 's/.*\.//')"
  esac
done
```
Rename the Java package from `com.example.mapping` → `io.docflow.mapping.<id>`
(strip dashes). Rename `MyMapping.java` → `<Id>Mapping.java` and set
`template()` to `templates/<id>.docx`. Register the class in
`META-INF/services/io.docflow.api.Mapping`.

**Multi-source modules** (one or more `--source` flags present) must also:
- Override `sources()` in the generated Mapping to declare every role.
  The primary A (`$2`) stays as role `"source"`; each `--source role=path`
  flag adds `new SourceRole("<role>", "<Label>", true)`.
- Override `read(Sources sources)` instead of `read(SourceDocument a)` —
  the default `read(SourceDocument)` becomes a stub that just throws
  `UnsupportedOperationException("multi-source: use read(Sources)")`.
- Each named slot is pulled from `sources.get("<role>").orElseThrow()`.
- `src/main/resources/module.properties` doesn't need any changes for
  multi-source — the roles are declared in Java, not in properties.

Example skeleton for a 2-source mapping:

```java
@Override
public List<SourceRole> sources() {
    return List.of(
        new SourceRole("source",  "CRA mensuel",  true),  // $2
        new SourceRole("contrat", "Contrat cadre", true)  // --source contrat=…
    );
}

@Override
public SourceDto read(Sources src) {
    var cra     = src.get("source").orElseThrow();
    var contrat = src.get("contrat").orElseThrow();
    // one .valueAfter(...) per slot — feed BOTH documents into the DTO.
    ...
}
```

### 2. Choose which values are variable

Rules (applied in order — the FIRST match wins):

1. **Two Bs given** → values that **differ** across them are variable; identical
   text is fixed and NEVER tagged. This is the strongest signal.
2. Otherwise, treat as variable:
   - IDs (`FAC-2026-006`, `INV-00042`, `n°` + digits);
   - Dates (`dd/MM/yyyy`, `jj/mm/aaaa`);
   - Month-year (`Novembre 2026`, `Décembre 2025`);
   - Quantities (bare integers with a label like `Nombre de …`, `Jours`);
   - Amounts (`57 000,00`, `€ 1 234.56`, `MAD …`, `… DH`);
   - Amounts in words (`soixante-huit mille quatre cents dirhams`);
   - Anything that can be derived from the A document (client name, période,
     service description).
3. **NEVER tag** any of these — they stay fixed in the template:
   - Company identity (your sender's name, logo caption, slogan);
   - Postal / email addresses;
   - Fiscal IDs: `ICE`, `RC`, `IF`, `CNSS`, `TP`, `TVA` registration number;
   - Bank details (RIB, IBAN, BIC, agency);
   - Legal mentions, boilerplate, footer stamps.

### 3. Tag the template

Pick snake_case French names: `numero`, `date_facture`, `montant_ht`, `mois`,
`jours`, `taux`, `taux_tva`, `montant_en_lettres`, …. Then call:

```bash
./scripts/bin/docflow-template \
  "$MOD_DIR/out/B_exemple.docx" \
  "$MOD_DIR/src/main/resources/templates/$1.docx" \
  "value_1=tag_1" \
  "value_2=tag_2" \
  …
```

Rules:
- **Never** edit the DOCX XML directly — only through `docflow-template`.
- If `docflow-template` warns the value appears more than once, the CLI
  tags **all** occurrences with the same tag (usually correct — think
  table cell + totals line). If that is wrong, widen the match by including
  surrounding context, e.g. `"Total HT : 57 000,00=montant_ht"`.
- If `docflow-template` warns **value not found**, widen or shrink the match
  until POI finds it inside a single run sequence.

### 4. Compile → match → write `map()` → test

```bash
mvn -pl "$MOD_DIR" compile             # runs docflow:generate → <Id>Target.java
mvn -pl "$MOD_DIR" docflow-codegen:dump # (same output, no file writes)
mvn -pl "$MOD_DIR" docflow-codegen:match # tells you how to fill map() per tag
```

Open `<Id>Mapping.java` and:
- Fill `read(SourceDocument a)` (single-source) OR `read(Sources src)`
  (multi-source) — one `a.valueAfter("…")` / `src.get("<role>").orElseThrow()`
  per field pulled from the inputs.
- For multi-source modules, also override `sources()` with one
  `SourceRole(name, label, required)` per slot (see skeleton in step 1).
- Fill `map(SourceDto s, Inputs in)` — one assignment per tag the record requires.
  The record's canonical constructor **names** any field you forget at compile
  time; fix the compile error, don't change the record.
- Write `checks(t)` — the business rules the client validates. At least one
  per invariant (HT+TVA = TTC; jours in range; TVA among the allowed set; …).
- NEVER edit the test file, the generated `<Id>Target.java`, the template or B.

```bash
mvn -pl "$MOD_DIR" test
```
until `BUILD SUCCESS`.

### 5. Render page-1 diff

```bash
# Render by calling map() from a tiny Java one-liner (or re-use the test that
# writes target/reports/<id>-page1.png). Then compare against B.
mvn -pl "$MOD_DIR" test -Dtest="*#*pdf_page1*"
python3 - <<PY
from PIL import Image, ImageChops
a = Image.open("$MOD_DIR/target/reports/$1-page1.png").convert("L")
b = Image.open("$MOD_DIR/target/reports/B-page1.png").convert("L")
a = a.resize(b.size)
diff = ImageChops.difference(a, b).getbbox()
bbox = diff or (0,0,0,0)
import math
# Fraction of pixels that differ by more than threshold
import numpy as np
A = np.asarray(a); B = np.asarray(b); d = np.abs(A.astype(int) - B.astype(int))
frac = (d > 20).sum() / d.size
print(f"page1_diff_fraction={frac:.4f}")
PY
```

### 6. Final report (print to the chat, do NOT commit it)

Produce exactly this layout:

```
MODULE  : docflow-mapping-<id>
TEMPLATE: <N> tags, <M> unique
A FILE  : <path>  (<size> bytes)
B FILE  : <path>  (<size> bytes) [+ second B, if any]

TAGGED VALUES
  value                              → tag                 location           source
  ---                                   ---                   ---                 ---
  "FAC-2026-0001"                    → numero_facture      paragraph[1]       sequence
  "Atlas Conseil SARL"               → client              paragraph[2]       A: "Client"
  "Novembre 2026"                    → mois                paragraph[3]       A: "Mois"
  "19"                               → jours               table[0].row[1]    A: "Nombre de jours"
  "3 000,00"                         → taux                table[0].row[1]    A: "Taux journalier"
  "57 000,00"                        → montant_ht          totals paragraph   computed: jours * taux
  "20"                               → taux_tva            TVA line           input default = 20
  "11 400,00"                        → montant_tva         TVA line           computed: ht * taux_tva/100
  "68 400,00"                        → montant_ttc         totals paragraph   computed: ht + tva
  "soixante-huit…"                   → montant_en_lettres  lettres paragraph  computed: WordsFr(ttc)

FIXED VALUES (kept literal in the template)
  "SARL BELLATRIX"                   — company identity
  "14 rue Ibn Sina, Casablanca"      — address
  "ICE: 002315678000017"             — fiscal id
  "RIB: 230 780 ..."                 — bank details
  "Arrêtée la présente facture en toutes taxes comprises." — legal mention

TESTS      : <N>/<N>  (MappingTest green)
PAGE-1 DIFF: <X.XX> %  (< 2 % required for auto-package)
TO CONFIRM : <empty if nothing, else bullet list>

STATUS     : READY-TO-PACKAGE | WAITING-FOR-OK | BLOCKED
```

### 7. Package decision

Compute once:
```
auto = (MappingTest GREEN) AND (page1_diff_fraction < 0.02) AND (TO_CONFIRM is empty)
```

- If `auto` **and** a delivery flag was passed → package immediately (next step).
- If `auto` and NO delivery flag → print "READY-TO-PACKAGE — pass --local / --zip / --release to deliver" and stop.
- Else print the report with `STATUS: WAITING-FOR-OK` and stop. **Never**
  package without the operator's explicit "ok" or re-invocation.

### 8. Package (only when authorized)

Version policy — never overwrite a delivered version:
```bash
CUR=$(grep -oPm1 '(?<=<version>)[^<]+' "$MOD_DIR/pom.xml")
# If the module is new → keep CUR.
# If the module already existed before this run → bump the PATCH component.
```
Write / append `$MOD_DIR/CHANGELOG.md` from this run's report:

```md
## <version> — <today ISO>
- <one line per tagged value>, <one line per rule in checks()>.
- MappingTest: <N>/<N> green, page-1 diff <X.XX> %.
```

Build and zip:
```bash
mvn -pl "$MOD_DIR" package
ZIP_DIR="docflow-module-$1-$CUR"
mkdir -p "dist/$ZIP_DIR"
cp "$MOD_DIR/target/docflow-mapping-$1-$CUR.jar" "dist/$ZIP_DIR/"
cat > "dist/$ZIP_DIR/README_client.txt" <<EOF
docflow-module-$1-$CUR
----------------------
1. Déposez docflow-mapping-$1-$CUR.jar dans mappings\ de votre instance Docflow.
2. Dans la zone système, cliquez « Recharger les modules ».
3. Ouvrez http://localhost:8080 — la transformation apparaît dans la liste.
EOF
(cd dist && zip -rq "docflow-module-$1-$CUR.zip" "$ZIP_DIR")
```

### 9. Deliver

- `--local` →
   ```bash
   cp "$MOD_DIR/target/docflow-mapping-$1-$CUR.jar" docflow-engine/mappings/
   curl -sX POST http://127.0.0.1:8080/api/v1/reload
   # smoke-test: drop the example A, generate a doc, confirm /render returns 200
   ```
- `--zip` → leave the zip at `dist/docflow-module-$1-$CUR.zip`, print its path.
- `--release` → **require explicit `ok` before this one**. Then
  `gh release create "docflow-mapping-$1-v$CUR" "dist/docflow-module-$1-$CUR.zip" --title "…" --notes-file "$MOD_DIR/CHANGELOG.md"`.

Always refuse to overwrite an existing version tag or an existing release.
