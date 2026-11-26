#!/usr/bin/env python3
"""
Supplier template module for docextract.

Manages per-supplier invoice2data YAML templates keyed by ICE (15-digit
Moroccan business identifier).  Provides a no-AI repeat path: once a
template is validated, extraction uses only invoice2data regex matching
(no LLM call).

Template states
---------------
  draft                – auto-generated, not yet human-verified
  ready_for_validation – seen on 2 invoices, looks stable; human should check
  validated            – human approved; LLM is bypassed for this supplier
  needs_update         – previously validated but layout changed; LLM fallback active

Cascade in process()
--------------------
  validated   → invoice2data only
  draft / ready_for_validation → invoice2data + LLM compare
  unknown supplier             → LLM only, then generate draft

Storage
-------
  <base_dir>/templates/suppliers/<ICE>.yml
  <base_dir>/templates/suppliers/index.json

CLI
---
  python suppliers.py list
  python suppliers.py show  <ICE>
  python suppliers.py validate <ICE>
  python suppliers.py reject   <ICE>
  python suppliers.py html-report <base_dir>
"""
import argparse, json, re, sys, time
from pathlib import Path

try:
    import yaml
except ImportError:
    yaml = None   # type: ignore[assignment]

_ICE_RE         = re.compile(r"\b(\d{15})\b")
_CLIENT_LABEL_RE = re.compile(
    r'\b(?:client|destinataire|buyer|acheteur|purchaser)\b', re.IGNORECASE)
_AMOUNT_RE = re.compile(r"\d[\d\s,.]*(?:[.,]\d{1,2})?")

STATES = ("draft", "ready_for_validation", "validated", "needs_update")


# ------------------------------------------------------------------ SupplierDB
class SupplierDB:
    """Persistent store for supplier invoice2data templates."""

    def __init__(self, base_dir: str):
        self.tmpl_dir  = Path(base_dir) / "templates" / "suppliers"
        self.index_path = self.tmpl_dir / "index.json"
        self.tmpl_dir.mkdir(parents=True, exist_ok=True)
        self._index: dict = json.loads(self.index_path.read_text(encoding="utf-8")) \
            if self.index_path.exists() else {}

    # ---- index management -------------------------------------------------
    def _save_index(self):
        self.index_path.write_text(
            json.dumps(self._index, ensure_ascii=False, indent=2), encoding="utf-8")

    def all_entries(self) -> dict:
        return dict(self._index)

    # ---- template CRUD ----------------------------------------------------
    def get(self, ice: str) -> dict | None:
        if ice not in self._index:
            return None
        path = self.tmpl_dir / f"{ice}.yml"
        if not path.exists():
            return None
        if yaml is None:
            raise ImportError("pip install pyyaml")
        return yaml.safe_load(path.read_text(encoding="utf-8"))

    def save(self, ice: str, tmpl: dict) -> None:
        if yaml is None:
            raise ImportError("pip install pyyaml")
        path = self.tmpl_dir / f"{ice}.yml"
        path.write_text(
            yaml.dump(tmpl, allow_unicode=True, default_flow_style=False, sort_keys=False),
            encoding="utf-8")
        self._index[ice] = {
            "state":   tmpl.get("state", "draft"),
            "issuer":  tmpl.get("issuer", ""),
            "file":    str(path),
            "updated": time.strftime("%Y-%m-%d %H:%M"),
            "seen":    tmpl.get("_seen", 1),
        }
        self._save_index()

    def set_state(self, ice: str, state: str) -> None:
        if state not in STATES:
            raise ValueError(f"Unknown state {state!r}; must be one of {STATES}")
        tmpl = self.get(ice)
        if tmpl is None:
            raise KeyError(f"No template for ICE {ice!r}")
        tmpl["state"] = state
        self.save(ice, tmpl)

    # ---- duplicate detection --------------------------------------------------
    def is_duplicate(self, ice: str, invoice_number: str) -> bool:
        key = f"{ice}::{invoice_number}"
        return key in self._index.get("_seen_invoices", {})

    def record_invoice(self, ice: str, invoice_number: str) -> None:
        key = f"{ice}::{invoice_number}"
        self._index.setdefault("_seen_invoices", {})[key] = time.strftime("%Y-%m-%d %H:%M")
        self._save_index()

    def increment_seen(self, ice: str) -> int:
        tmpl = self.get(ice)
        if tmpl is None:
            return 0
        tmpl["_seen"] = tmpl.get("_seen", 1) + 1
        if tmpl["state"] == "draft" and tmpl["_seen"] >= 2:
            tmpl["state"] = "ready_for_validation"
        self.save(ice, tmpl)
        return tmpl["_seen"]

    def check_name_ice(self, ice: str, name: str | None) -> str | None:
        """Return error string if the extracted vendor name contradicts the register."""
        if not ice or not name:
            return None
        entry = self._index.get(ice, {})
        known = (entry.get("issuer") or "").strip().lower()
        name_norm = name.strip().lower()
        if known and name_norm and known != name_norm:
            return (f"supplier register: ICE {ice} is known as "
                    f"'{entry.get('issuer')}' but document says '{name.strip()}'")
        return None


# ------------------------------------------------------------------ ICE lookup
def find_ice(text: str) -> str | None:
    """Return the vendor's ICE (first 15-digit number NOT on a client/buyer label line)."""
    for m in _ICE_RE.finditer(text):
        line_start = text.rfind("\n", 0, m.start()) + 1
        line_end   = text.find("\n", m.start())
        if line_end < 0:
            line_end = len(text)
        label_part = text[line_start: m.start()]   # text before the ICE on its line
        if _CLIENT_LABEL_RE.search(label_part):
            continue                                # skip client / buyer ICEs
        return m.group(1)
    return None


# ------------------------------------------------------------------ template generation
def _find_preceding_label(text: str, value_start: int) -> str:
    """Return the label text immediately before value_start on the same line."""
    line_start = text.rfind("\n", 0, value_start)
    line_start = line_start + 1 if line_start >= 0 else 0
    preceding  = text[line_start:value_start]
    label      = re.sub(r'[\s:\-]+$', '', preceding).strip()
    if not label:
        return ""
    words = label.split()
    return ' '.join(words[-4:])  # at most 4 words


def _value_pat(value) -> tuple:
    """Return (regex_pattern, type_or_None) for this value."""
    if isinstance(value, bool):
        return r'\S+', None
    if isinstance(value, (int, float)) and not isinstance(value, bool):
        return r'[\d]+\.[\d]{1,2}', "float"
    s = str(value)
    if re.fullmatch(r'\d{15}', s):
        return r'\d{15}', None
    if re.fullmatch(r'[A-Z][A-Z0-9\-/]+', s):
        return r'[A-Z][A-Z0-9\-/]+', None
    if re.fullmatch(r'\d{2}/\d{2}/\d{4}', s):
        return r'\d{2}/\d{2}/\d{4}', None
    if re.fullmatch(r'\d{2}-\d{2}-\d{4}', s):
        return r'\d{2}-\d{2}-\d{4}', None
    if re.fullmatch(r'\d{2}\.\d{2}\.\d{4}', s):
        return r'\d{2}\.\d{2}\.\d{4}', None
    if re.fullmatch(r'\d{1,2}\s+\w+\s+\d{4}', s):
        return r'\d{1,2}\s+\w+\s+\d{4}', None
    if re.fullmatch(r'\d{4}-\d{2}-\d{2}', s):
        return r'\d{4}-\d{2}-\d{2}', None
    return r'[^\r\n]+', None


def _build_regex(label: str, vpattern: str) -> str:
    """Build a label-anchored regex; anchored to start of line to prevent partial-word matches."""
    words    = label.split()
    escaped  = [re.escape(w) for w in words]
    label_re = r'[^\S\n]+'.join(escaped)          # spaces between label words, no newlines
    sep      = r'[^\S\n]*[:\-]?[^\S\n]*'          # colon/dash separator, no newlines
    # (?im): case-insensitive + multiline so ^ matches start of each line
    return rf'(?im)^{label_re}{sep}({vpattern})'


def _test_regex(regex: str, expected_str: str, text: str) -> bool:
    """Return True if regex extracts a value that matches expected_str."""
    try:
        m = re.search(regex, text)
        if not m:
            return False
        extracted = m.group(1).strip()
        try:  # numeric comparison
            if abs(float(extracted) - float(expected_str)) <= 0.01:
                return True
        except (ValueError, TypeError):
            pass
        return extracted.lower().strip() == expected_str.lower().strip()
    except re.error:
        return False


_DATE_PATS = [
    r'\d{1,2}\s+\w+\s+\d{4}',
    r'\d{4}-\d{2}-\d{2}',
    r'\d{2}[/\-.]\d{2}[/\-.]\d{4}',
]


def _find_equivalent_date(value: str, text: str,
                          hint_lines: list[str] | None = None) -> str | None:
    """
    If `value` is a normalized date (e.g. '15/05/2024') not found literally in
    `text`, scan for alternate date strings that parse to the same date.
    When hint_lines is provided, only those lines are searched.
    Returns the found text string, or None.
    """
    search_text = "\n".join(hint_lines) if hint_lines is not None else text
    try:
        import dateparser
        target = dateparser.parse(
            value,
            settings={"PREFER_DAY_OF_MONTH": "first", "RETURN_AS_TIMEZONE_AWARE": False},
        )
        if target is None:
            return None
        for pat in _DATE_PATS:
            for m in re.finditer(pat, search_text):
                candidate = dateparser.parse(
                    m.group(),
                    settings={
                        "PREFER_DAY_OF_MONTH": "first",
                        "RETURN_AS_TIMEZONE_AWARE": False,
                        "PREFER_LOCALE_DATE_ORDER": False,
                    },
                )
                if candidate and candidate.date() == target.date():
                    return m.group()
    except Exception:
        pass
    return None


def build_supplier_template(ice: str, text: str, data: dict,
                            lines_data: dict | None = None) -> dict:
    """
    Auto-generate an invoice2data template from an extracted invoice.

    Anchors each field regex on the LABEL before the value, not on the value
    itself, so the template works for future invoices with different values.

    lines_data: optional mapping of field_name → line_number from LLM evidence.
    When provided, date fallback search is restricted to that line only.
    """
    # Normalize text: collapse blank lines (makes label search simpler)
    text_norm  = '\n'.join(l for l in text.splitlines() if l.strip())
    text_lines = text_norm.splitlines()
    vendor     = data.get("vendor") or data.get("fournisseur", ice)

    fields: dict = {}
    for field, value in data.items():
        if value is None or isinstance(value, (dict, list)) or field.endswith("_raw"):
            continue
        if isinstance(value, bool):
            continue

        # Canonical string representation of the value
        if isinstance(value, float) and value == int(value):
            s = str(int(value))
        elif isinstance(value, float):
            s = f"{value:.2f}"
        else:
            s = str(value)
        if len(s) < 2:
            continue

        # Find where the value appears in text
        idx = text_norm.lower().find(s.lower())
        vpattern, ftype = _value_pat(value)   # derive from Python value (handles float type)

        if idx < 0:
            # Date fallback: normalized value (dd/mm/yyyy) might not appear in text
            # if the LLM converted a French/alternative format.
            hint_lines: list[str] | None = None
            if lines_data is not None:
                line_no = lines_data.get(field)
                if isinstance(line_no, int) and 1 <= line_no <= len(text_lines):
                    hint_lines = [text_lines[line_no - 1]]
            s_alt = _find_equivalent_date(s, text_norm, hint_lines=hint_lines)
            if s_alt is None:
                continue
            s        = s_alt
            idx      = text_norm.lower().find(s.lower())
            vpattern, ftype = _value_pat(s)   # re-derive from actual text format

        # Find label before the value
        label = _find_preceding_label(text_norm, idx)

        if label and len(label) >= 2:
            regex = _build_regex(label, vpattern)
            # If full label fails, retry with just the last word
            if not _test_regex(regex, s, text_norm):
                last = label.split()[-1]
                if len(last) >= 3:
                    regex = _build_regex(last, vpattern)
                    if not _test_regex(regex, s, text_norm):
                        continue
                else:
                    continue
        else:
            # No preceding label: anchor on the value itself at line start.
            # Only reliable for fields (like vendor) that are constant per supplier.
            escaped_val = re.escape(s)
            regex = rf'(?im)^({escaped_val})[^\S\n]*$'
            if not _test_regex(regex, s, text_norm):
                continue

        entry: dict = {"parser": "regex", "regex": regex}
        if ftype:
            entry["type"] = ftype
        fields[field] = entry

    return {
        "template_name":    ice,
        "issuer":           vendor,
        "keywords":         [ice],
        "exclude_keywords": [],
        "required_fields":  [],
        "state":            "draft",
        "_seen":            1,
        "fields":           fields,
        "options":          {
            "decimal_separator": ".",
            "remove_whitespace": False,
            "remove_accents":    False,
            "lowercase":         False,
        },
    }


# ------------------------------------------------------------------ extraction
def extract_with_template(tmpl_dict: dict, text: str) -> dict | None:
    """
    Try to extract fields from text using an invoice2data InvoiceTemplate.

    Returns the extracted dict on success, None if template doesn't match or
    invoice2data is not installed.
    """
    try:
        from invoice2data.extract.invoice_template import InvoiceTemplate
    except ImportError:
        return None
    try:
        tmpl = InvoiceTemplate(tmpl_dict)
        optimized = tmpl.prepare_input(text)
        if not tmpl.matches_input(optimized):
            return None
        result = tmpl.extract(optimized, "", None)
        return result or None
    except Exception:
        return None


def extract_with_template_checked(tmpl_dict: dict, text: str,
                                   expected_fields: list) -> tuple:
    """Extract with template; also return which expected fields are missing.

    Returns (data_or_None, missing_field_names, notes).
    """
    # Ensure invoice2data doesn't reject our templates for missing 'amount' etc.
    if "required_fields" not in tmpl_dict:
        tmpl_dict = dict(tmpl_dict)
        tmpl_dict["required_fields"] = []
    result = extract_with_template(tmpl_dict, text)
    ice    = tmpl_dict.get("template_name", "?")

    if result is None:
        return (None, list(expected_fields),
                [f"supplier:{ice} template failed completely"])

    _META = {"issuer", "template_name", "currency", "desc", "date_formats",
             "languages", "lines"}
    clean = {k: v for k, v in result.items()
             if not k.startswith("_") and k not in _META}

    missing = [f for f in expected_fields
               if f not in clean or clean[f] is None]

    n_ok = len(expected_fields) - len(missing)
    notes = [f"supplier:{ice} template extracted {n_ok}/{len(expected_fields)} fields"]
    if missing:
        notes.append(f"  missing: {missing}")

    return clean, missing, notes


def update_template_fields(ice: str, fields_values: dict,
                            text: str, db: "SupplierDB") -> None:
    """Regenerate regex patterns for the given field→value pairs and save."""
    tmpl = db.get(ice)
    if tmpl is None:
        return
    text_norm = '\n'.join(l for l in text.splitlines() if l.strip())
    updated   = False
    for field, value in fields_values.items():
        if value is None or isinstance(value, (dict, list)):
            continue
        if isinstance(value, float):
            s = f"{value:.2f}" if value != int(value) else str(int(value))
        else:
            s = str(value)
        idx = text_norm.lower().find(s.lower())
        if idx < 0:
            continue
        label = _find_preceding_label(text_norm, idx)
        if not label or len(label) < 2:
            continue
        vpattern, ftype = _value_pat(value)
        regex = _build_regex(label, vpattern)
        if not _test_regex(regex, s, text_norm):
            last = label.split()[-1]
            if len(last) >= 3:
                regex = _build_regex(last, vpattern)
                if not _test_regex(regex, s, text_norm):
                    continue
            else:
                continue
        entry: dict = {"parser": "regex", "regex": regex}
        if ftype:
            entry["type"] = ftype
        tmpl.setdefault("fields", {})[field] = entry
        updated = True
    if updated:
        db.save(ice, tmpl)


def diagnose_template(tmpl_dict: dict, text: str, expected: dict) -> None:
    """Print per-field diagnosis: regex, match result, expected value."""
    ice = tmpl_dict.get("template_name", "?")
    print(f"\n=== Template diagnosis: {ice} ===")
    for field, entry in tmpl_dict.get("fields", {}).items():
        regex = entry.get("regex", "")
        m = re.search(regex, text)
        exp = str(expected.get(field, "?"))
        if m:
            extracted = m.group(1).strip()
            ok = "OK" if extracted.lower() == exp.lower() else f"MISMATCH (exp={exp!r})"
            print(f"  {field:<22} → '{extracted}'  [{ok}]")
            print(f"    regex: {regex}")
        else:
            idx = text.lower().find(exp.lower())
            ctx = text[max(0,idx-30):idx+len(exp)+30] if idx >= 0 else "NOT IN TEXT"
            print(f"  {field:<22} → NO MATCH  (expected={exp!r})")
            print(f"    regex: {regex}")
            print(f"    context: {ctx!r}")


def _needs_update(tmpl_result: dict | None, llm_data: dict, threshold: int = 3) -> bool:
    """True if template result disagrees with LLM on more than threshold fields."""
    if tmpl_result is None:
        return True
    from docextract import diff
    wrong = diff(tmpl_result, llm_data)
    return len(wrong) >= threshold


# ------------------------------------------------------------------ cascade
def cascade(template: dict, doc, text: str, llm_data: dict,
            db: SupplierDB, ice: str,
            lines_data: dict | None = None) -> tuple[dict, list]:
    """
    Apply supplier cascade logic after LLM extraction.

    Returns (final_data, supplier_notes).
    lines_data: optional mapping of field_name → line_number from LLM evidence.
    """
    notes  = []
    state  = db._index.get(ice, {}).get("state", "draft")
    s_tmpl = db.get(ice)
    expected = [k for k, v in llm_data.items()
                if not isinstance(v, (dict, list)) and not k.endswith("_raw")]

    # Duplicate detection (supplier ICE + invoice number)
    inv_num = llm_data.get("invoice_number")
    if inv_num:
        if db.is_duplicate(ice, str(inv_num)):
            notes.append(f"supplier:{ice} DUPLICATE invoice {inv_num!r}")
        else:
            db.record_invoice(ice, str(inv_num))

    if state == "validated" and s_tmpl is not None:
        result, missing, check_notes = extract_with_template_checked(s_tmpl, text, expected)
        notes.extend(check_notes)
        if result is not None and not missing:
            notes.append(f"supplier:{ice} validated template: all fields matched")
            return result, notes
        if result is not None and missing:
            # Count how many of the template's OWN defined fields failed.
            # Fields that the template never defined are not layout failures.
            tmpl_defined = set(s_tmpl.get("fields", {}).keys())
            tmpl_failed  = [f for f in missing if f in tmpl_defined]
            if len(tmpl_failed) > max(1, len(tmpl_defined) // 2):
                # Major layout change: template can no longer extract most of what
                # it was built for — flag for human review and fall back to LLM.
                db.set_state(ice, "needs_update")
                notes.append(
                    f"supplier:{ice} template extracted "
                    f"{len(tmpl_defined) - len(tmpl_failed)}/{len(tmpl_defined)} "
                    "of its own fields → needs_update (layout changed), LLM used")
                return llm_data, notes
            # Partial success (minor change or template has fewer fields than schema):
            # merge template result with LLM data for missing fields.
            merged = {**llm_data, **{k: v for k, v in result.items() if k not in missing}}
            notes.append(f"supplier:{ice} template partial; LLM filled {missing}")
            # Update only the failing patterns; use _raw dates so text matches
            missing_vals = {f: llm_data.get(f"{f}_raw", llm_data.get(f)) for f in missing}
            update_template_fields(ice, missing_vals, text, db)
            return merged, notes
        # Complete failure
        db.set_state(ice, "needs_update")
        notes.append(f"supplier:{ice} validated template failed → needs_update, LLM used")
        return llm_data, notes

    if state in ("draft", "ready_for_validation") and s_tmpl is not None:
        result, _, check_notes = extract_with_template_checked(s_tmpl, text, expected)
        agrees = result is not None and not _needs_update(result, llm_data)
        if agrees:
            notes.append(f"supplier:{ice} template agrees with LLM ({state})")
        elif result is not None:
            notes.append(f"supplier:{ice} template disagrees with LLM — keeping LLM")
        db.increment_seen(ice)
        new_state = db._index.get(ice, {}).get("state", state)
        if new_state != state:
            notes.append(f"supplier:{ice} state: {state} → {new_state}")
        # Auto-validate: first agreement in ready_for_validation promotes to validated
        # so subsequent invoices from this supplier bypass LLM entirely.
        if new_state == "ready_for_validation" and agrees:
            db.set_state(ice, "validated")
            notes.append(f"supplier:{ice} state: ready_for_validation → validated (auto)")
        return llm_data, notes

    # Unknown supplier: generate draft.
    # Use _raw variants so template regexes match the original text format
    # (e.g. date "15 mai 2024" in text, not normalized "15/05/2024").
    tmpl_data = {k: llm_data.get(f"{k}_raw", v)
                 for k, v in llm_data.items() if not k.endswith("_raw")}
    new_tmpl = build_supplier_template(ice, text, tmpl_data, lines_data=lines_data)
    db.save(ice, new_tmpl)
    notes.append(f"supplier:{ice} new draft template generated")
    return llm_data, notes


# ------------------------------------------------------------------ subcommands
def _require_yaml():
    if yaml is None:
        sys.exit("pip install pyyaml")


def cmd_list(base_dir: str):
    _require_yaml()
    db = SupplierDB(base_dir)
    entries = db.all_entries()
    if not entries:
        print("No supplier templates found.")
        return
    fmt = f"{'ICE':<17} {'State':<24} {'Issuer':<30} {'Seen':>5} {'Updated'}"
    print(fmt)
    print("-" * len(fmt))
    for ice, meta in sorted(entries.items()):
        print(f"{ice:<17} {meta.get('state','?'):<24} "
              f"{meta.get('issuer','')[:29]:<30} "
              f"{meta.get('seen','-'):>5}  {meta.get('updated','')}")


def cmd_show(base_dir: str, ice: str, sample_text: str | None = None):
    """Print a human-readable report of the supplier template.

    If sample_text is provided, run each field's regex against it and show
    match status, matched value, and line context.  The raw regex is never
    printed.
    """
    _require_yaml()
    db   = SupplierDB(base_dir)
    meta = db._index.get(ice, {})
    tmpl = db.get(ice)
    if tmpl is None:
        sys.exit(f"No template for ICE {ice!r}")

    print(f"=== Supplier Template: {ice} ===")
    print(f"Issuer  : {tmpl.get('issuer', '')}")
    print(f"State   : {meta.get('state', tmpl.get('state', '?'))}")
    print(f"Seen    : {meta.get('seen', tmpl.get('_seen', '?'))}")
    print(f"Updated : {meta.get('updated', '?')}")
    print()
    print("Fields:")

    text_lines = sample_text.splitlines() if sample_text else []

    for field_name, entry in tmpl.get("fields", {}).items():
        regex = entry.get("regex", "")
        ftype = entry.get("type", "")
        if sample_text is None:
            # No sample: show field name and type only
            type_hint = f"  [{ftype}]" if ftype else ""
            print(f"  {field_name:<22}{type_hint}")
        else:
            try:
                m = re.search(regex, sample_text)
            except re.error:
                m = None
            if m:
                matched_val = m.group(1).strip() if m.lastindex else m.group(0).strip()
                # Find which line the match is on
                match_start = m.start()
                line_no = sample_text[:match_start].count("\n") + 1
                line_ctx = text_lines[line_no - 1].strip() if 0 < line_no <= len(text_lines) else ""
                print(f"  {field_name:<22} ✓  \"{matched_val}\"  (found on line {line_no})")
            else:
                print(f"  {field_name:<22} ✗  not matched")


def cmd_validate(base_dir: str, ice: str):
    _require_yaml()
    db = SupplierDB(base_dir)
    db.set_state(ice, "validated")
    print(f"ICE {ice} → validated")


def cmd_reject(base_dir: str, ice: str):
    _require_yaml()
    db   = SupplierDB(base_dir)
    tmpl = db.get(ice)
    if tmpl is None:
        sys.exit(f"No template for ICE {ice!r}")
    # Delete the template and remove from index
    path = db.tmpl_dir / f"{ice}.yml"
    if path.exists():
        path.unlink()
    db._index.pop(ice, None)
    db._save_index()
    print(f"ICE {ice} template deleted")


def cmd_html_report(base_dir: str, out_path: str | None = None):
    _require_yaml()
    db      = SupplierDB(base_dir)
    entries = db.all_entries()
    out     = out_path or str(Path(base_dir) / "suppliers_report.html")

    rows = ""
    state_colors = {
        "validated":            "#c8e6c9",
        "ready_for_validation": "#fff9c4",
        "draft":                "#e3f2fd",
        "needs_update":         "#ffccbc",
    }
    for ice, meta in sorted(entries.items()):
        color = state_colors.get(meta.get("state", ""), "#ffffff")
        rows += (f'<tr style="background:{color}">'
                 f'<td>{ice}</td>'
                 f'<td>{meta.get("issuer","")}</td>'
                 f'<td>{meta.get("state","")}</td>'
                 f'<td>{meta.get("seen","-")}</td>'
                 f'<td>{meta.get("updated","")}</td>'
                 f'<td><a href="suppliers/{ice}.yml">view</a></td>'
                 f'</tr>\n')

    html = f"""<!DOCTYPE html>
<html><head><meta charset="utf-8">
<title>Supplier Templates</title>
<style>
  body {{ font-family: sans-serif; padding: 1em; }}
  table {{ border-collapse: collapse; width: 100%; }}
  th, td {{ border: 1px solid #ccc; padding: 6px 10px; }}
  th {{ background: #eee; }}
</style>
</head><body>
<h1>Supplier Templates</h1>
<p>Generated {time.strftime("%Y-%m-%d %H:%M")} &mdash; {len(entries)} suppliers</p>
<table>
<tr><th>ICE</th><th>Issuer</th><th>State</th><th>Seen</th><th>Updated</th><th>File</th></tr>
{rows}</table>
<h2>Legend</h2>
<ul>
<li style="background:#c8e6c9;padding:2px 6px">validated — LLM bypassed, template used directly</li>
<li style="background:#fff9c4;padding:2px 6px">ready_for_validation — seen ≥2 invoices, needs human review</li>
<li style="background:#e3f2fd;padding:2px 6px">draft — auto-generated, not yet verified</li>
<li style="background:#ffccbc;padding:2px 6px">needs_update — validated template broke, LLM active again</li>
</ul>
</body></html>
"""
    Path(out).write_text(html, encoding="utf-8")
    print(f"Report written to {out}")


# ------------------------------------------------------------------ main
def main():
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--base-dir", default=".", metavar="DIR",
                    help="Project base directory (default: current dir)")
    sp = ap.add_subparsers(dest="cmd", required=True)

    sp.add_parser("list")

    sh = sp.add_parser("show")
    sh.add_argument("ice")

    va = sp.add_parser("validate")
    va.add_argument("ice")

    re_ = sp.add_parser("reject")
    re_.add_argument("ice")

    hr = sp.add_parser("html-report")
    hr.add_argument("--out", default=None, metavar="FILE")

    a = ap.parse_args()
    if a.cmd == "list":
        cmd_list(a.base_dir)
    elif a.cmd == "show":
        cmd_show(a.base_dir, a.ice)
    elif a.cmd == "validate":
        cmd_validate(a.base_dir, a.ice)
    elif a.cmd == "reject":
        cmd_reject(a.base_dir, a.ice)
    else:
        cmd_html_report(a.base_dir, a.out)


if __name__ == "__main__":
    main()
