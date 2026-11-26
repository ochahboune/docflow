#!/usr/bin/env python3
"""
docextract — extraction by example, 100% local.

Two independent paths (dual mode) or one path (single mode, default):
  Path A: GLM-OCR (or PDF text layer) -> Qwen3.5 extracts fields from text
  Path B: Qwen3.5 vision reads the image directly (dual only)
A document is ACCEPTED only when all checks pass.  Anything else goes to REVIEW.
Goal: never accept a wrong value silently.

Commands:
  python docextract.py setup <examples_dir> <template.json>
  python docextract.py run   <template.json> <doc> [more docs...] [--dual]
  python docextract.py eval  <template.json> <test_dir>              [--dual]

Env vars (all optional):
  OLLAMA_URL       http://localhost:11434
  OCR_MODEL        glm-ocr
  LLM_MODEL        qwen3.5:2b   (path-A extraction)
  PATH_B_MODEL     qwen3.5:4b   (path-B vision; benchmark qwen3.5:2b vs :4b)
  OCR_PROMPT       "Text Recognition:"
  OLLAMA_TIMEOUT   600  (seconds)
  MODE             single | dual   (default single)
  MAX_SHOTS        3    (examples included in prompt)
  RENDER_SCALE     1.5  (PDF rasterisation scale; 1.5 ≈ 108 dpi)
  MAX_SIDE         1600 (longest side of images sent to vision model, px)
  DATE_FORMAT_OUT  %%d/%%m/%%Y  (canonical date format written to output)
"""
import argparse, base64, hashlib, io, itertools, json, os, re, sys, time, urllib.request
from pathlib import Path

# ------------------------------------------------------------------ constants
OLLAMA        = os.environ.get("OLLAMA_URL",       "http://localhost:11434")
OCR_MODEL     = os.environ.get("OCR_MODEL",        "glm-ocr")
LLM_MODEL     = os.environ.get("LLM_MODEL",        "qwen3.5:4b")
PATH_B_MODEL  = os.environ.get("PATH_B_MODEL",     LLM_MODEL)
OCR_PROMPT    = os.environ.get("OCR_PROMPT",        "Text Recognition:")
TIMEOUT       = int(os.environ.get("OLLAMA_TIMEOUT", "600"))
KEEP_ALIVE    = "30m"
NUM_TOL       = 0.01
MAX_SHOTS     = int(os.environ.get("MAX_SHOTS",    "3"))
RENDER_SCALE  = float(os.environ.get("RENDER_SCALE", "1.5"))
MAX_SIDE      = int(os.environ.get("MAX_SIDE",     "1600"))
DATE_FMT_OUT  = os.environ.get("DATE_FORMAT_OUT",  "%d/%m/%Y")
MODE          = os.environ.get("MODE",             "single")
MIN_TEXT_LAYER = 200   # chars before we trust a PDF text layer
# SCAN_POLICY = "review": OCR documents are never auto-accepted (pre-filled for human review).
# SCAN_POLICY = "auto":   OCR documents follow the same ACCEPTED/REVIEW rules as text-layer.
SCAN_POLICY   = os.environ.get("SCAN_POLICY",      "review")

IMAGE_EXT = {".png", ".jpg", ".jpeg", ".webp", ".bmp", ".tif", ".tiff"}

# Fields that belong to the SELLER party; their evidence lines must not contain buyer labels.
SELLER_ROLE_FIELDS = frozenset({"vendor", "vendor_ice", "vendor_if", "vendor_rc", "vendor_tp"})
# Fields that belong to the BUYER party; their evidence lines must be in a buyer block.
BUYER_ROLE_FIELDS  = frozenset({"client_ice", "bill_to", "client"})

BUYER_ROLE_RE = re.compile(
    r'\b(?:client|acheteur|destinataire|factur[eé]\s*[aà]|livr[eé]\s*[aà]'
    r'|bill\s+to|customer|ship\s+to|purchaser'
    r'|المشتري|المستلم|العميل)\b',
    re.IGNORECASE)

SELLER_ROLE_RE = re.compile(
    r'\b(?:fournisseur|vendeur|[eé]metteur|seller|supplier|issuer)\b',
    re.IGNORECASE)

INSTRUCTION_VARIANTS = [
    'Extract the fields from the document. Document lines are numbered L1, L2, … .\n'
    'Output compact minified JSON {"data":{<extracted fields — plain values>},'
    '"lines":{<top-level scalar field>:<line number where value appears, 0 if absent>}}. '
    'No spaces or newlines outside string values. Never invent or compute a value.',

    'Extract the fields from the document. Document lines are numbered L1, L2, … .\n'
    'Output compact minified JSON {"data":{<extracted fields — plain values>},'
    '"lines":{<top-level scalar field>:<line number where value appears, 0 if absent>}}. '
    'No spaces or newlines outside string values. Never invent or compute a value.\n'
    'Numbers: digits only with a dot as decimal separator, no spaces, no currency. '
    'Dates: copy the date exactly as it appears in the document.',

    'You are a meticulous accounting assistant. Document lines are numbered L1, L2, … .\n'
    'Output compact minified JSON with three keys:\n'
    '  "data": {<extracted fields — plain values>}\n'
    '  "lines": {<top-level scalar field>: <line number where value appears, 0 if absent>}\n'
    '  "item_lines": [<line number for each entry in data.lines[], 0 if absent>]\n'
    'No spaces or newlines outside string values. '
    'Read the whole document before answering. Never invent or compute.\n'
    'Numbers: digits only with a dot as decimal separator, no spaces, no currency. '
    'Dates: copy exactly as written.\n'
    'PARTY ROLES — read carefully:\n'
    '  vendor / vendor_ice = the company that ISSUES this invoice (the seller/supplier).\n'
    '  client / client_ice / bill_to = the company being billed (the buyer/customer).\n'
    'These are always two DIFFERENT companies with DIFFERENT ICE numbers.\n'
    'vendor_ice must come from the seller block (FOURNISSEUR / ICE section at the top).\n'
    'client_ice must come from the buyer block (CLIENT / DESTINATAIRE / ACHETEUR section).\n'
    'Never assign a buyer-block ICE to vendor_ice or a seller-block ICE to client_ice.',
]


# ------------------------------------------------------------------ ollama
def ollama_chat(model, prompt, images=None, schema=None, num_ctx=None, num_thread=None):
    """Call Ollama; return (content, timing_dict)."""
    msg = {"role": "user", "content": prompt}
    if images:
        msg["images"] = images
    opts = {"temperature": 0}
    if num_ctx:
        opts["num_ctx"] = num_ctx
    if num_thread:
        opts["num_thread"] = num_thread
    body = {"model": model, "messages": [msg], "stream": False,
            "think": False, "keep_alive": KEEP_ALIVE, "options": opts}
    if schema is not None:
        body["format"] = schema
    data = json.dumps(body).encode()
    req  = urllib.request.Request(f"{OLLAMA}/api/chat", data=data,
                                  headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT) as r:
            resp = json.loads(r.read())
    except urllib.error.HTTPError as e:
        sys.exit(f"Ollama error {e.code} for '{model}': {e.read().decode()[:300]}\n"
                 f"Did you run: ollama pull {model} ?")
    except urllib.error.URLError as e:
        sys.exit(f"Cannot reach Ollama at {OLLAMA} ({e.reason}). Is 'ollama serve' running?")

    content = resp["message"]["content"]
    content = _strip_think(content)
    timing = {
        "load_s":        resp.get("load_duration",        0) / 1e9,
        "prompt_tokens": resp.get("prompt_eval_count",    0),
        "prompt_s":      resp.get("prompt_eval_duration", 0) / 1e9,
        "output_tokens": resp.get("eval_count",           0),
        "output_s":      resp.get("eval_duration",        0) / 1e9,
    }
    return content, timing


def _strip_think(text):
    cleaned = re.sub(r"<think>.*?</think>", "", text, flags=re.DOTALL).strip()
    if cleaned != text.strip():
        print("  [warn] <think> block stripped", file=sys.stderr)
    return cleaned


def parse_json(text):
    text = text.strip()
    text = re.sub(r"^```(?:json)?|```$", "", text, flags=re.M).strip()
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        m = re.search(r"\{.*\}", text, re.S)
        return json.loads(m.group(0)) if m else {}


def _ctx(prompt):
    tokens = len(prompt) // 3 + 512
    for size in [4096, 8192, 16384, 32768]:
        if tokens <= size:
            return size
    return 32768


def number_lines(text):
    """Prefix each line with 'L1: ', 'L2: ', … for model grounding."""
    return "\n".join(f"L{i+1}: {line}" for i, line in enumerate(text.splitlines()))


# ------------------------------------------------------------------ documents
def _pdfium():
    try:
        import pypdfium2 as p
        return p
    except ImportError:
        sys.exit("PDF support needs: pip install pypdfium2")


_ICE_RE    = re.compile(r"\b\d{15}\b")
_FIN_KW_RE = re.compile(r"\b(total|ttc|ht|tva|montant|subtotal|amount)\b", re.I)
_AMOUNT_RE = re.compile(r"\d[\d\s,.]*\d")


def _text_layer_sane(text):
    """True if the PDF text layer looks like a real financial document."""
    if len(text) < MIN_TEXT_LAYER:
        return False
    if _ICE_RE.search(text):
        return True
    for m in _FIN_KW_RE.finditer(text):
        window = text[max(0, m.start() - 60):m.end() + 60]
        if _AMOUNT_RE.search(window):
            return True
    return False


def pdf_text_layer(path):
    """Return text from PDF text layer if it passes sanity check, else None."""
    try:
        pdfium = _pdfium()
        doc = pdfium.PdfDocument(str(path))
        texts = []
        for page in doc:
            tp = page.get_textpage()
            texts.append(tp.get_text_range())
        full = "\n\n".join(texts).strip()
        if _text_layer_sane(full):
            return full
        return None
    except Exception:
        return None


def _resize_b64(b64, max_side=MAX_SIDE):
    """Downscale an image (base64 PNG/JPEG) if its longest side exceeds max_side."""
    try:
        from PIL import Image
        data = base64.b64decode(b64)
        img  = Image.open(io.BytesIO(data))
        w, h = img.size
        if max(w, h) <= max_side:
            return b64
        scale = max_side / max(w, h)
        img   = img.resize((int(w * scale), int(h * scale)), Image.LANCZOS)
        buf   = io.BytesIO()
        img.save(buf, format="PNG")
        return base64.b64encode(buf.getvalue()).decode()
    except Exception:
        return b64   # PIL unavailable or error → return unchanged


def load_pages(path, scale=RENDER_SCALE):
    """Return list of base64 PNG pages (resized to MAX_SIDE)."""
    path = Path(path)
    if path.suffix.lower() == ".pdf":
        pdfium = _pdfium()
        pages  = []
        for page in pdfium.PdfDocument(str(path)):
            img = page.render(scale=scale).to_pil()
            buf = io.BytesIO()
            img.save(buf, format="PNG")
            b64 = base64.b64encode(buf.getvalue()).decode()
            pages.append(_resize_b64(b64))
        return pages
    if path.suffix.lower() in IMAGE_EXT:
        return [_resize_b64(base64.b64encode(path.read_bytes()).decode())]
    sys.exit(f"Unsupported file type: {path}")


def _ocr_cache_key(path, model):
    h = hashlib.sha256(Path(path).read_bytes()).hexdigest()[:20]
    return f"{h}_{model.replace(':', '_')}.ocr.txt"


def ocr_pages(path, cache_dir=None, model=None):
    """OCR a document; return (text, timing_list). Result is cached by content hash."""
    model = model or OCR_MODEL
    if cache_dir:
        key   = _ocr_cache_key(path, model)
        cache = Path(cache_dir) / key
        if cache.exists():
            return cache.read_text(encoding="utf-8"), []
    pages   = load_pages(path)
    timings = []
    parts   = []
    for b64 in pages:
        content, t = ollama_chat(model, OCR_PROMPT, images=[b64])
        parts.append(content)
        timings.append(t)
    text = "\n\n".join(parts)
    if cache_dir:
        Path(cache_dir).mkdir(parents=True, exist_ok=True)
        (Path(cache_dir) / key).write_text(text, encoding="utf-8")
    return text, timings


def get_text(path, cache_dir=None, model=None):
    """Return (text, source) where source is 'text_layer' or 'ocr', plus OCR timings."""
    path = Path(path)
    if path.suffix.lower() == ".pdf":
        layer = pdf_text_layer(path)
        if layer is not None:
            return layer, "text_layer", []
    text, timings = ocr_pages(path, cache_dir, model)
    return text, "ocr", timings


def pairs(folder):
    out = []
    for doc in sorted(Path(folder).iterdir()):
        if doc.suffix.lower() in IMAGE_EXT | {".pdf"}:
            exp = doc.with_suffix(".json")
            if exp.exists():
                out.append((doc, json.loads(exp.read_text(encoding="utf-8"))))
    return out


# ------------------------------------------------------------------ schema
def infer_schema(values):
    non_null = [v for v in values if v is not None]
    nullable = len(non_null) < len(values)
    if not non_null:
        return {"type": ["string", "null"]}
    if all(isinstance(v, bool) for v in non_null):
        t = {"type": "boolean"}
    elif all(isinstance(v, (int, float)) and not isinstance(v, bool) for v in non_null):
        t = {"type": "number"}
    elif all(isinstance(v, dict) for v in non_null):
        keys = list(dict.fromkeys(k for v in non_null for k in v))
        t = {"type": "object",
             "properties": {k: infer_schema([v.get(k) for v in non_null]) for k in keys},
             "required": keys}
    elif all(isinstance(v, list) for v in non_null):
        items = [i for v in non_null for i in v]
        t = {"type": "array", "items": infer_schema(items) if items else {}}
    else:
        t = {"type": "string"}
    if nullable:
        t = dict(t, type=[t["type"], "null"])
    return t


# ------------------------------------------------------------------ rules
DATE_REGEXES = [r"^\d{2}/\d{2}/\d{4}$", r"^\d{4}-\d{2}-\d{2}$",
                r"^\d{2}-\d{2}-\d{4}$", r"^\d{2}\.\d{2}\.\d{4}$"]


def _try_parse_date(val):
    try:
        import dateparser
        return dateparser.parse(str(val), languages=["fr", "en", "ar"],
                                settings={"RETURN_AS_TIMEZONE_AWARE": False,
                                          "PREFER_DAY_OF_MONTH": "first",
                                          "DATE_ORDER": "DMY"})
    except ImportError:
        return None


def detect_date_fields(examples):
    """Fields where every non-null example value is parseable as a date."""
    result = []
    for k in examples[0]:
        vals = [e.get(k) for e in examples if e.get(k) is not None]
        if not vals or not all(isinstance(v, str) for v in vals):
            continue
        if all(_try_parse_date(v) is not None for v in vals):
            result.append(k)
    return result


def discover_rules(examples, date_fields=()):
    rules = []
    top   = examples[0].keys()

    for k in top:
        if k in date_fields:
            continue   # date fields: normalization handles the check
        vals = [e.get(k) for e in examples if e.get(k) is not None]
        if not vals or not all(isinstance(v, str) for v in vals):
            continue
        if all(re.fullmatch(r"\d+", v) for v in vals) and len({len(v) for v in vals}) == 1:
            rules.append({"type": "pattern", "field": k, "regex": rf"^\d{{{len(vals[0])}}}$"})
            continue
        for fmt in DATE_REGEXES:
            if all(re.fullmatch(fmt, v) for v in vals):
                rules.append({"type": "pattern", "field": k, "regex": fmt})
                break

    nums = [k for k in top if all(isinstance(e.get(k), (int, float)) and
                                   not isinstance(e.get(k), bool) for e in examples)]
    for a, b in itertools.combinations(nums, 2):
        for c in nums:
            if c in (a, b):
                continue
            if all(abs(e[a] + e[b] - e[c]) <= NUM_TOL for e in examples):
                rules.append({"type": "sum", "fields": [a, b], "equals": c})

    lists = [k for k in top if all(isinstance(e.get(k), list) and e.get(k) for e in examples)]
    for lk in lists:
        sub = [k for k in examples[0][lk][0].keys()
               if all(isinstance(i.get(k), (int, float)) for e in examples for i in e[lk])]
        for sk in sub:
            for c in nums:
                if all(abs(sum(i[sk] for i in e[lk]) - e[c]) <= NUM_TOL for e in examples):
                    rules.append({"type": "list_sum", "list": lk, "field": sk, "equals": c})
    return rules


def check_rules(data, rules):
    errors = []
    for r in rules:
        try:
            if r["type"] == "pattern":
                v = data.get(r["field"])
                if v is not None and not re.fullmatch(r["regex"], str(v)):
                    errors.append(f"{r['field']}='{v}' does not match {r['regex']}")
            elif r["type"] == "sum":
                a, b = (to_num(data.get(f)) for f in r["fields"])
                c    = to_num(data.get(r["equals"]))
                if None not in (a, b, c) and abs(a + b - c) > NUM_TOL:
                    errors.append(f"{r['fields'][0]}+{r['fields'][1]}={a+b:.2f} "
                                  f"≠ {r['equals']}={c}")
            elif r["type"] == "list_sum":
                items = data.get(r["list"]) or []
                total = sum(to_num(i.get(r["field"])) or 0 for i in items)
                c     = to_num(data.get(r["equals"]))
                if c is not None and abs(total - c) > NUM_TOL:
                    errors.append(f"sum({r['list']}[].{r['field']})={total:.2f} "
                                  f"≠ {r['equals']}={c}")
            elif r["type"] == "line_product":
                lst   = r.get("list", "lines")
                q_f   = r.get("qty",    "qty")
                p_f   = r.get("price",  "unit_price")
                a_f   = r.get("amount", "amount")
                for i, item in enumerate(data.get(lst) or []):
                    if not isinstance(item, dict):
                        continue
                    q = to_num(item.get(q_f))
                    p = to_num(item.get(p_f))
                    a = to_num(item.get(a_f))
                    if q is not None and p is not None and a is not None:
                        if abs(q * p - a) > NUM_TOL:
                            errors.append(
                                f"{lst}[{i}]: {q}×{p}={q*p:.4f} ≠ {a_f}={a}")
        except Exception as e:
            errors.append(f"rule {r} could not be checked: {e}")
    return errors


# ------------------------------------------------------------------ dates
def normalize_dates(data, date_fields, fmt=DATE_FMT_OUT):
    """
    Normalize date fields to fmt using dateparser.
    Returns (data_copy, errors).
    Raw values are preserved as <field>_raw in data_copy.
    """
    result = dict(data)
    errors = []
    for field in date_fields:
        val = data.get(field)
        if val is None:
            continue
        parsed = _try_parse_date(val)
        if parsed is None:
            errors.append(f"{field}='{val}' cannot be parsed as a date")
        else:
            result[f"{field}_raw"] = val
            result[field]          = parsed.strftime(fmt)
    return result, errors


# ------------------------------------------------------------------ comparison
def to_num(v):
    if isinstance(v, bool) or v is None:
        return None
    if isinstance(v, (int, float)):
        return float(v)
    s = re.sub(r"[^\d,.\-]", "", str(v))
    if "," in s and "." in s:
        s = (s.replace(".", "").replace(",", ".") if s.rfind(",") > s.rfind(".")
             else s.replace(",", ""))
    elif "," in s:
        s = s.replace(",", ".")
    try:
        return float(s)
    except ValueError:
        return None


def norm_str(v):
    return re.sub(r"\s+", " ", str(v)).strip().casefold()


def diff(a, b, path=""):
    if isinstance(a, dict) or isinstance(b, dict):
        a, b = a if isinstance(a, dict) else {}, b if isinstance(b, dict) else {}
        # skip *_raw keys introduced by date normalization
        keys = [k for k in dict.fromkeys(list(a) + list(b)) if not k.endswith("_raw")]
        return [d for k in keys for d in diff(a.get(k), b.get(k),
                                               f"{path}.{k}" if path else k)]
    if isinstance(a, list) or isinstance(b, list):
        a, b = a if isinstance(a, list) else [], b if isinstance(b, list) else []
        if len(a) != len(b):
            return [f"{path} (count {len(a)} vs {len(b)})"]
        return [d for i, (x, y) in enumerate(zip(a, b)) for d in diff(x, y, f"{path}[{i}]")]
    if a is None and b is None:
        return []
    if a is None or b is None:
        return [path]
    na, nb = to_num(a), to_num(b)
    if isinstance(a, (int, float)) or isinstance(b, (int, float)):
        return [] if na is not None and nb is not None and abs(na - nb) <= NUM_TOL else [path]
    return [] if norm_str(a) == norm_str(b) else [path]


def count_fields(x):
    if isinstance(x, dict):
        return sum(count_fields(v) for k, v in x.items() if not k.endswith("_raw"))
    if isinstance(x, list):
        return max(1, sum(count_fields(v) for v in x))
    return 1


def evidence_check(data, text):
    """Return warnings for fields whose values don't appear in source text."""
    warnings = []
    text_low = text.lower()

    def check(key, val):
        if val is None or isinstance(val, bool):
            return
        s = str(int(val)) if isinstance(val, float) and val == int(val) else str(val)
        if len(s) < 3:
            return
        if s.lower() not in text_low:
            warnings.append(f"evidence missing: {key}='{s}' not found in OCR text")

    for k, v in data.items():
        if k.endswith("_raw"):
            continue
        if isinstance(v, list):
            for i, item in enumerate(v):
                if isinstance(item, dict):
                    for sk, sv in item.items():
                        check(f"{k}[{i}].{sk}", sv)
        elif not isinstance(v, (dict, list)):
            check(k, v)

    return warnings


# ------------------------------------------------------------------ prompts
def evidence_lines(text, expected, context=1):
    """Return only lines containing expected values ±context lines.

    Handles both plain text and already-numbered text ('L{n}: …').
    When lines have L-prefixes the prefix is stripped for matching but
    kept in the output so original line numbers are preserved.
    """
    lines = text.splitlines()
    if not lines:
        return text

    leaf_vals = []
    def collect(x):
        if isinstance(x, dict):
            for v in x.values(): collect(v)
        elif isinstance(x, list):
            for v in x: collect(v)
        elif x is not None and not isinstance(x, bool):
            s = str(int(x)) if isinstance(x, float) and x == int(x) else str(x)
            if len(s) >= 3:
                leaf_vals.append(s.lower())
    collect(expected)

    hits = set()
    for i, line in enumerate(lines):
        content = re.sub(r"^L\d+:\s*", "", line)
        if any(v in content.lower() for v in leaf_vals):
            for j in range(max(0, i - context), min(len(lines), i + context + 1)):
                hits.add(j)

    if not hits:
        return text   # fallback: full text
    return "\n".join(lines[i] for i in sorted(hits))


# ------------------------------------------------------------------ line evidence
def _scalar_fields(schema):
    """Names of top-level scalar (non-array, non-object) properties."""
    result = []
    for k, v in schema.get("properties", {}).items():
        t = v.get("type")
        types = t if isinstance(t, list) else [t] if t else []
        if "array" not in types and "object" not in types:
            result.append(k)
    return result


def output_schema(base_schema):
    """Build {data, lines, item_lines} output schema."""
    scalars = _scalar_fields(base_schema)
    has_array = any(
        "array" in (v.get("type", []) if isinstance(v.get("type"), list) else [v.get("type")])
        for v in base_schema.get("properties", {}).values()
    )
    props = {
        "data": base_schema,
        "lines": {
            "type": "object",
            "properties": {k: {"type": "integer"} for k in scalars},
        },
    }
    if has_array:
        props["item_lines"] = {
            "type": "array",
            "items": {"type": "integer"},
            "description": "Line number in document for each entry in data.lines[]",
        }
    return {
        "type": "object",
        "properties": props,
        "required": ["data", "lines"],
    }


def wrap_shot_output(expected, numbered_text):
    """Wrap shot expected as {data: expected, lines: {field: line_no}}.

    Searches numbered_text ('L{n}: …') to find each top-level scalar's line.
    """
    line_map = {}
    for line in numbered_text.splitlines():
        m = re.match(r"L(\d+):\s*(.*)", line)
        if m:
            line_map[m.group(2).lower()] = int(m.group(1))

    def _find(val):
        if val is None:
            return 0
        s = str(int(val)) if isinstance(val, float) and val == int(val) else str(val)
        if len(s) < 2:
            return 0
        s_low = s.lower()
        for content, ln in line_map.items():
            if s_low in content:
                return ln
        return 0

    lines = {k: _find(v) for k, v in expected.items()
             if not isinstance(v, (dict, list)) and not k.endswith("_raw")}
    return {"data": expected, "lines": lines}


def unwrap_output(raw):
    """Split {data, lines} model response into (plain_data, lines_dict).

    Gracefully handles plain dicts returned by old-style mocks/models.
    """
    if not isinstance(raw, dict) or "data" not in raw:
        return raw, {}
    return raw.get("data") or {}, raw.get("lines") or {}


def extract_item_lines(raw):
    """Extract item_lines list from model response (may be absent → empty list)."""
    if not isinstance(raw, dict):
        return []
    return raw.get("item_lines") or []


def check_line_evidence(data, lines, text_lines):
    """Verify each scalar field: lines[field] must contain data[field].

    Returns warning strings; callers treat these as REVIEW triggers.
    """
    warnings = []
    for field, line_no in lines.items():
        if not isinstance(line_no, int) or line_no == 0:
            continue
        val = data.get(field)
        if val is None or isinstance(val, bool):
            continue
        s = str(int(val)) if isinstance(val, float) and val == int(val) else str(val)
        if len(s) < 2:
            continue
        if line_no < 1 or line_no > len(text_lines):
            warnings.append(f"evidence line {line_no} out of range for {field}='{s}'")
            continue
        if s.lower() not in text_lines[line_no - 1].lower():
            warnings.append(f"evidence mismatch: {field}='{s}' claimed L{line_no} "
                            f"but not found there")
    return warnings


def check_array_evidence(data, text):
    """Check that array-item values exist anywhere in text (no line claim)."""
    warnings = []
    text_low = text.lower()
    for field, val in data.items():
        if not isinstance(val, list):
            continue
        for i, item in enumerate(val):
            if not isinstance(item, dict):
                continue
            for sk, sv in item.items():
                if sv is None or isinstance(sv, bool):
                    continue
                s = str(int(sv)) if isinstance(sv, float) and sv == int(sv) else str(sv)
                if len(s) >= 3 and s.lower() not in text_low:
                    warnings.append(
                        f"evidence missing: {field}[{i}].{sk}='{s}' not in text")
    return warnings


def _in_buyer_block(line_no: int, text_lines: list) -> bool:
    """Return True if line_no is inside a buyer-role section."""
    if line_no < 1 or line_no > len(text_lines):
        return False
    line_text = text_lines[line_no - 1]
    if BUYER_ROLE_RE.search(line_text):
        return True
    for look_back in range(1, 7):
        prev_no = line_no - look_back
        if prev_no < 1:
            break
        prev = text_lines[prev_no - 1]
        if not prev.strip():
            break
        if BUYER_ROLE_RE.search(prev):
            return True
        if SELLER_ROLE_RE.search(prev):
            break
    return False


def check_role_evidence(data, lines, text_lines):
    """
    Strict role-evidence check — every failure causes REVIEW.

    Buyer fields (client_ice, bill_to, client):
      - If no line is cited (line_no = 0 or absent): FAIL — unverifiable.
      - If cited line has no buyer-role context: FAIL — possible ICE swap.
    Seller fields (vendor_ice, etc.):
      - If cited line contains a buyer-role word: FAIL — possible ICE swap.
    """
    warnings = []
    for field in BUYER_ROLE_FIELDS:
        val = data.get(field)
        if val is None or isinstance(val, bool):
            continue
        s = str(int(val)) if isinstance(val, float) and val == int(val) else str(val)
        if len(s) < 2:
            continue
        line_no = lines.get(field)
        if not isinstance(line_no, int) or line_no == 0:
            warnings.append(
                f"party-role unverifiable: buyer field '{field}'='{s}' has no cited "
                "line — cannot confirm it comes from the buyer section")
            continue
        if not _in_buyer_block(line_no, text_lines):
            lt = text_lines[line_no - 1].strip()[:70] if line_no <= len(text_lines) else "?"
            warnings.append(
                f"party-role mismatch: buyer field '{field}' cited on L{line_no} "
                f"'{lt}' — no buyer-role context found (possible ICE swap)")

    for field in SELLER_ROLE_FIELDS:
        line_no = lines.get(field)
        if not isinstance(line_no, int) or line_no < 1 or line_no > len(text_lines):
            continue
        line_text = text_lines[line_no - 1]
        if BUYER_ROLE_RE.search(line_text):
            warnings.append(
                f"party-role mismatch: seller field '{field}' cited on buyer-role "
                f"line L{line_no} '{line_text.strip()[:70]}' — possible ICE swap")

    return warnings


def check_line_items(data):
    """
    For each line item: qty × unit_price must equal amount (tolerance NUM_TOL).
    Returns list of error strings; each one is a REVIEW trigger.
    """
    errors = []
    for i, item in enumerate(data.get("lines") or []):
        if not isinstance(item, dict):
            continue
        qty   = to_num(item.get("qty"))
        price = to_num(item.get("unit_price"))
        amt   = to_num(item.get("amount"))
        if qty is not None and price is not None and amt is not None:
            if abs(qty * price - amt) > NUM_TOL:
                errors.append(
                    f"line_item[{i}]: {qty}×{price}={qty*price:.4f} ≠ amount={amt} "
                    "(qty × unit_price must equal amount)")
    return errors


def check_item_line_evidence(data, item_lines, text_lines):
    """
    For each line item that cites a line number: all values (description, qty,
    unit_price, amount) must appear on that line or the next (wrapped designation).

    Returns warning strings; callers treat these as REVIEW triggers.
    """
    warnings = []
    items = data.get("lines") or []
    if not item_lines:
        return warnings
    for i, item in enumerate(items):
        if i >= len(item_lines):
            break
        line_no = item_lines[i]
        if not isinstance(line_no, int) or line_no == 0:
            if isinstance(item, dict) and any(
                    item.get(f) for f in ["description", "qty", "unit_price", "amount"]):
                warnings.append(f"line_item[{i}] has no cited line — cannot verify values")
            continue
        if line_no < 1 or line_no > len(text_lines):
            warnings.append(
                f"line_item[{i}] cited L{line_no} out of range (doc has {len(text_lines)} lines)")
            continue
        line_text = text_lines[line_no - 1]
        next_text = text_lines[line_no] if line_no < len(text_lines) else ""
        both = (line_text + " " + next_text).lower()
        for field, value in item.items():
            if value is None:
                continue
            s = str(int(value)) if isinstance(value, float) and value == int(value) else str(value)
            if len(s) < 2:
                continue
            if s.lower() not in both:
                warnings.append(
                    f"line_item[{i}].{field}='{s}' not found on L{line_no}"
                    + (f" or L{line_no+1}" if next_text else ""))
    return warnings


def check_party_rules(data, client_ice=None, supplier_db=None):
    """
    Rule 2: vendor_ice != client_ice, always.
    Rule 1: if client_ice is provided, data['client_ice'] must match and
            data['vendor_ice'] must NOT match.
    Rule 4: if supplier_db provided, vendor ICE must map to the same issuer name.

    Returns list of error strings (each one alone is a REVIEW trigger).
    """
    errors = []
    v_ice = str(data.get("vendor_ice") or "").strip()
    c_ice = str(data.get("client_ice") or "").strip()

    # Rule 2: always
    if v_ice and c_ice and v_ice == c_ice:
        errors.append(
            f"vendor_ice == client_ice ({v_ice}) — party identity error; "
            "supplier and client ICE swapped?")

    # Rule 1: known client context
    if client_ice:
        client_ice = str(client_ice).strip()
        if c_ice and c_ice != client_ice:
            errors.append(
                f"client_ice='{c_ice}' does not match known client ICE '{client_ice}'")
        if v_ice and v_ice == client_ice:
            errors.append(
                f"vendor_ice='{v_ice}' matches known client ICE '{client_ice}' — "
                "supplier and client ICE swapped?")

    # Rule 4: supplier register
    if supplier_db is not None and v_ice:
        try:
            err = supplier_db.check_name_ice(v_ice, data.get("vendor"))
            if err:
                errors.append(err)
        except Exception:
            pass

    return errors


def build_prompt(instruction, schema, shots, field_hints=None, field_descs=None):
    p = [instruction, "",
         "Output a single JSON object matching this schema:",
         json.dumps(schema, ensure_ascii=False)]
    if field_descs:
        p += ["", "Field definitions:"]
        p += [f"- {k}: {v}" for k, v in field_descs.items()]
    if field_hints:
        p += ["", "Example values per field (format reference — do not copy these):"]
        p += [f"- {k}: {', '.join(map(str, v))}" for k, v in field_hints.items()]
    for i, (text, expected) in enumerate(shots, 1):
        p += ["", f"### Example {i}", "DOCUMENT:", text.strip(),
              "OUTPUT:", json.dumps(expected, ensure_ascii=False)]
    return "\n".join(p)


def hints_from(examples):
    h = {}
    for k in examples[0]:
        vals = [e.get(k) for e in examples if isinstance(e.get(k), (str, int, float))]
        if vals:
            h[k] = vals[:2]
    return h


def template_prompt(t, shots=None):
    hints       = t["field_hints"] if t["variant"] == 2 else None
    descs       = t.get("field_descs") or None
    base_schema = t["schema"]
    out_sch     = output_schema(base_schema)

    all_shots = shots if shots is not None else t["shots"]
    wrapped   = [(st, wrap_shot_output(exp, st)) for st, exp in all_shots]

    return build_prompt(INSTRUCTION_VARIANTS[t["variant"]], out_sch,
                        wrapped, hints, descs)


# ------------------------------------------------------------------ extract
def extract_from_text(prompt_head, text, schema, model=None, num_thread=None):
    model    = model or LLM_MODEL
    numbered = number_lines(text)
    prompt   = prompt_head + "\n\n### New document\nDOCUMENT:\n" + numbered + "\nOUTPUT:"
    ctx      = _ctx(prompt)
    raw, t   = ollama_chat(model, prompt, schema=schema, num_ctx=ctx, num_thread=num_thread)
    return parse_json(raw), t


def extract_from_image(prompt_head, pages, schema, model=None):
    model  = model or PATH_B_MODEL
    prompt = prompt_head + "\n\n### New document (see attached image)\nOUTPUT:"
    ctx    = _ctx(prompt)
    raw, t = ollama_chat(model, prompt, images=pages, schema=schema, num_ctx=ctx)
    return parse_json(raw), t


def _get(d, path):
    try:
        for part in re.findall(r"[^.\[\]]+", path.split(" (")[0]):
            d = d[int(part)] if isinstance(d, list) else d.get(part)
        return d
    except Exception:
        return None


# ------------------------------------------------------------------ compliance
def check_compliance(text: str, data: dict) -> list[str]:
    """
    Check that an invoice mentions all legally required Moroccan fields.
    Returns list of missing/non-compliant field names.
    """
    issues = []
    text_low = text.lower()

    # Vendor ICE: 15-digit number present in text (and not on client label line)
    _ice_re = re.compile(r"\b\d{15}\b")
    _client_lbl = re.compile(r"\b(?:client|destinataire|buyer|acheteur|purchaser)\b", re.I)
    vendor_ice_in_text = False
    for m in _ice_re.finditer(text):
        line_start = text.rfind("\n", 0, m.start()) + 1
        label_part = text[line_start:m.start()]
        if not _client_lbl.search(label_part):
            vendor_ice_in_text = True
            break
    if not vendor_ice_in_text:
        # Also check data
        v_ice = data.get("vendor_ice") or data.get("supplier_ice")
        if not v_ice or not re.fullmatch(r"\d{15}", str(v_ice)):
            issues.append("vendor_ice missing")

    # Client ICE: 15-digit number after a client/buyer label line
    client_ice_found = False
    for m in _ice_re.finditer(text):
        line_start = text.rfind("\n", 0, m.start()) + 1
        label_part = text[line_start:m.start()]
        if _client_lbl.search(label_part):
            client_ice_found = True
            break
    if not client_ice_found:
        # Also check data
        c_ice = data.get("client_ice")
        if c_ice and re.fullmatch(r"\d{15}", str(c_ice)):
            client_ice_found = True
    if not client_ice_found:
        issues.append("client_ice missing")

    # IF (Identifiant fiscal)
    if not re.search(r"\b(?:if|identifiant\s+fiscal)\b", text_low):
        issues.append("vendor_if missing")

    # RC (Registre de commerce)
    if not re.search(r"\b(?:r\.?c\.?|registre\s+(?:de\s+)?commerce)\b", text_low):
        issues.append("vendor_rc missing")

    # TP (Taxe professionnelle / Patente)
    if not re.search(r"\b(?:t\.?p\.?|taxe\s+professionnelle|patente)\b", text_low):
        issues.append("vendor_tp missing")

    # Invoice number present in data
    if not data.get("invoice_number"):
        issues.append("invoice_number missing")

    # Date present in data
    if not data.get("date"):
        issues.append("date missing")

    return issues


# ------------------------------------------------------------------ process
def process(template, doc, mode=None, cache_dir=None, supplier_db=None,
            num_thread=None, client_ice=None):
    mode        = mode or template.get("mode", MODE)
    head        = template_prompt(template)
    schema      = template["schema"]
    rules       = template["rules"]
    date_fields = template.get("date_fields", [])
    date_fmt    = template.get("date_format",  DATE_FMT_OUT)
    ocr_model   = template.get("ocr_model",   OCR_MODEL)
    llm_model   = template.get("llm_model",   LLM_MODEL)
    b_model     = template.get("path_b_model", PATH_B_MODEL)

    timing = {}

    # ---- path A: get text -------------------------------------------------
    t0 = time.monotonic()
    text, text_src, ocr_timings = get_text(doc, cache_dir, ocr_model)
    timing["ocr_s"]    = round(time.monotonic() - t0, 2)
    timing["text_src"] = text_src
    if ocr_timings:
        timing["ocr_prompt_tokens"] = sum(t["prompt_tokens"] for t in ocr_timings)
        timing["ocr_output_tokens"] = sum(t["output_tokens"] for t in ocr_timings)

    # ---- template bypass (validated supplier skips LLM entirely) -----------
    if supplier_db is not None:
        try:
            from suppliers import find_ice, extract_with_template_checked
            _ice = find_ice(text)
            if _ice and supplier_db._index.get(_ice, {}).get("state") == "validated":
                _stmpl = supplier_db.get(_ice)
                if _stmpl is not None:
                    # Verify issuer name appears in document to prevent wrong-supplier match
                    # when a known supplier appears as the CLIENT without issuer label.
                    _issuer = (_stmpl.get("issuer") or "").strip()
                    _issuer_first = next(
                        (w for w in _issuer.split() if len(w) >= 4), "")
                    _do_bypass = True
                    if _issuer_first and _issuer_first.lower() not in text.lower():
                        timing["path"] = "LLM"
                        _do_bypass = False
                    if _do_bypass:
                        # Only check scalar fields — invoice2data can't extract arrays
                        _expected = [k for k, v in schema.get("properties", {}).items()
                                     if v.get("type") != "array"]
                        _t = time.monotonic()
                        _a_raw, _missing, _notes = extract_with_template_checked(
                            _stmpl, text, _expected)
                        timing["extract_a_s"]     = round(time.monotonic() - _t, 2)
                        timing["a_prompt_tokens"] = 0
                        timing["a_output_tokens"] = 0
                        timing["a_prompt_s"]      = 0.0
                        timing["a_output_s"]      = 0.0
                        timing["path"]            = "template"
                        if _a_raw is not None and not _missing:
                            _a, _de = normalize_dates(_a_raw, date_fields, date_fmt)
                            # Skip list-based rules — templates don't extract array fields
                            _list_rules   = [r for r in rules
                                             if r.get("type") == "list_sum" or "list" in r]
                            _scalar_rules = [r for r in rules if r not in _list_rules]
                            _re = check_rules(_a, _scalar_rules) + _de
                            _re += check_party_rules(_a, client_ice, supplier_db)
                            _ew = check_array_evidence(_a_raw, text)
                            if _list_rules:
                                _notes.append(
                                    "line items not extracted by template; "
                                    f"{len(_list_rules)} list_sum rule(s) skipped")
                            _compliance_issues = check_compliance(text, _a)
                            _compliance_status = "COMPLIANT" if not _compliance_issues else "NON_COMPLIANT"
                            _st = "ACCEPTED" if not _re and not _ew else "REVIEW"
                            if SCAN_POLICY == "review" and timing.get("text_src") == "ocr" and _st == "ACCEPTED":
                                _st = "REVIEW"
                                _notes.append("scan_policy=review: OCR path never auto-accepted")
                            return {
                                "document":          str(doc),
                                "status":            _st,
                                "mode":              "template",
                                "data":              _a,
                                "disagreements":     [],
                                "rule_errors":       _re,
                                "evidence_warnings": _ew,
                                "supplier_notes":    _notes,
                                "compliance_status": _compliance_status,
                                "compliance_issues": _compliance_issues,
                                "timing":            timing,
                            }
        except ImportError:
            pass

    # ---- path A: extract with line-number evidence ------------------------
    out_sch = output_schema(schema)
    t1 = time.monotonic()
    a_raw, t_a = extract_from_text(head, text, out_sch, llm_model, num_thread=num_thread)
    timing["extract_a_s"]     = round(time.monotonic() - t1, 2)
    timing["a_prompt_tokens"] = t_a["prompt_tokens"]
    timing["a_output_tokens"] = t_a["output_tokens"]
    timing["a_prompt_s"]      = round(t_a["prompt_s"],  3)
    timing["a_output_s"]      = round(t_a["output_s"],  3)

    # ---- unwrap {data, lines} and check line grounding --------------------
    a_flat, lines_a  = unwrap_output(a_raw)
    text_lines       = text.splitlines()
    item_lines_a     = extract_item_lines(a_raw)
    ev_warnings      = check_line_evidence(a_flat, lines_a, text_lines)
    ev_warnings     += check_array_evidence(a_flat, text)
    ev_warnings     += check_role_evidence(a_flat, lines_a, text_lines)
    ev_warnings     += check_line_items(a_flat)
    ev_warnings     += check_item_line_evidence(a_flat, item_lines_a, text_lines)

    # ---- date normalization -----------------------------------------------
    a, date_errors = normalize_dates(a_flat, date_fields, date_fmt)

    # ---- rule checks (on normalized data) ---------------------------------
    rule_errors  = check_rules(a, rules) + date_errors
    rule_errors += check_party_rules(a, client_ice, supplier_db)

    # ---- path B (dual only) — plain schema; vision has no line numbers ----
    disagree = []
    if mode == "dual":
        pages = load_pages(doc)
        t2 = time.monotonic()
        b_raw, t_b = extract_from_image(head, pages, schema, b_model)
        timing["extract_b_s"]     = round(time.monotonic() - t2, 2)
        timing["b_prompt_tokens"] = t_b["prompt_tokens"]
        timing["b_output_tokens"] = t_b["output_tokens"]

        b, _ = normalize_dates(b_raw, date_fields, date_fmt)
        disagree_paths = diff(a, b)
        rule_errors_b  = check_rules(b, rules)
        rule_errors    = list(dict.fromkeys(rule_errors + rule_errors_b))
        disagree = [{"field": f, "path_a": _get(a, f), "path_b": _get(b, f)}
                    for f in disagree_paths]

    # ---- supplier cascade (optional) -------------------------------------
    supplier_notes = []
    if supplier_db is not None:
        try:
            from suppliers import find_ice, cascade
            ice = find_ice(text)
            if ice:
                a, supplier_notes = cascade(template, doc, text, a,
                                            supplier_db, ice, lines_data=lines_a)
                # Rule 4: supplier register name-ICE consistency
                try:
                    name_err = supplier_db.check_name_ice(ice, a.get("vendor"))
                    if name_err:
                        rule_errors.append(name_err)
                except Exception:
                    pass
        except ImportError:
            pass

    # ---- final status (after all checks) ---------------------------------
    status = "ACCEPTED" if not disagree and not rule_errors and not ev_warnings else "REVIEW"
    if SCAN_POLICY == "review" and timing.get("text_src") == "ocr" and status == "ACCEPTED":
        status = "REVIEW"
        supplier_notes.append("scan_policy=review: OCR path never auto-accepted")

    compliance_issues = check_compliance(text, a)
    compliance_status = "COMPLIANT" if not compliance_issues else "NON_COMPLIANT"

    return {
        "document":          str(doc),
        "status":            status,
        "mode":              mode,
        "data":              a,
        "disagreements":     disagree,
        "rule_errors":       rule_errors,
        "evidence_warnings": ev_warnings,
        "supplier_notes":    supplier_notes,
        "compliance_status": compliance_status,
        "compliance_issues": compliance_issues,
        "timing":            timing,
    }


# ------------------------------------------------------------------ timing display
def _fmt_timing(t, label=""):
    ocr  = f"OCR {t.get('ocr_s', 0):.1f}s ({t.get('text_src','?')})"
    extr = f"extract {t.get('extract_a_s', 0):.1f}s"
    ptok = t.get("a_prompt_tokens", 0)
    otok = t.get("a_output_tokens", 0)
    b    = f" | B {t.get('extract_b_s', 0):.1f}s" if "extract_b_s" in t else ""
    return f"{label}{ocr} | {extr}{b} | {ptok}p/{otok}o tok"


def _timing_summary(all_timing):
    n = len(all_timing)
    if not n:
        return
    total_ocr  = sum(t.get("ocr_s", 0)      for t in all_timing)
    total_extr = sum(t.get("extract_a_s", 0) for t in all_timing)
    avg_ptok   = sum(t.get("a_prompt_tokens", 0) for t in all_timing) // n
    avg_otok   = sum(t.get("a_output_tokens", 0) for t in all_timing) // n
    text_layer = sum(1 for t in all_timing if t.get("text_src") == "text_layer")
    print("\n======== TIMING SUMMARY ========")
    print(f"Documents            : {n}")
    print(f"Text-layer fast path : {text_layer}/{n}")
    print(f"Total OCR time       : {total_ocr:.1f}s")
    print(f"Total extract time   : {total_extr:.1f}s")
    print(f"Avg prompt tokens    : {avg_ptok}")
    print(f"Avg output tokens    : {avg_otok}")


# ------------------------------------------------------------------ setup
def _ask_field_descs(fields):
    if not sys.stdin.isatty():
        return {}
    print("\nOptional field descriptions (Enter to skip).")
    print("Example: bill_to -> 'customer company name only, no address'")
    descs = {}
    for f in fields:
        try:
            desc = input(f"  {f}: ").strip()
        except (EOFError, KeyboardInterrupt):
            print()
            break
        if desc:
            descs[f] = desc
    return descs


def cmd_setup(examples_dir, template_path):
    ex = pairs(examples_dir)
    if len(ex) < 2:
        sys.exit("Need at least 2 example pairs (doc + .json). 5+ recommended.")

    expected    = [e for _, e in ex]
    schema      = infer_schema(expected)
    date_fields = detect_date_fields(expected)
    rules       = discover_rules(expected, date_fields)

    print(f"{len(ex)} examples | {len(schema['properties'])} fields | "
          f"{len(rules)} rules | date fields: {date_fields}")
    for r in rules:
        print("   rule:", json.dumps(r, ensure_ascii=False))

    # Interactive field descriptions
    field_descs = _ask_field_descs(list(schema["properties"].keys()))

    # Normalize expected values for date fields (so shots/LOO use canonical dates)
    norm_expected = []
    for e in expected:
        ne, _ = normalize_dates(e, date_fields, DATE_FMT_OUT)
        norm_expected.append(ne)

    # OCR examples
    cache_dir = str(Path(template_path).with_suffix(".ocr_cache"))
    print(f"\nOCR of examples with {OCR_MODEL} ...")
    texts = []
    for doc, _ in ex:
        text, src, _ = get_text(doc, cache_dir, OCR_MODEL)
        print(f"  {doc.name} ({src})")
        texts.append(text)

    hints = hints_from(norm_expected)

    # Build numbered texts and compressed shots (evidence lines only, up to MAX_SHOTS)
    numbered_texts = [number_lines(t) for t in texts]
    shot_texts     = [evidence_lines(nt, e) for nt, e in zip(numbered_texts, norm_expected)]

    # Leave-one-out prompt selection
    out_sch = output_schema(schema)
    scores = []
    for v in range(len(INSTRUCTION_VARIANTS)):
        ok = total = 0
        for i, ((doc, _), text) in enumerate(zip(ex, texts)):
            n_shots = min(MAX_SHOTS, len(ex) - 1)
            idxs    = [j for j in range(len(ex)) if j != i][-n_shots:]
            shots   = [(shot_texts[j], norm_expected[j]) for j in idxs]
            tmpl    = {"variant": v, "schema": schema,
                       "field_hints": hints, "field_descs": field_descs}
            got_raw, _ = extract_from_text(template_prompt(tmpl, shots), text, out_sch)
            got, _     = unwrap_output(got_raw)
            got, _     = normalize_dates(got, date_fields, DATE_FMT_OUT)
            wrong      = diff(got, norm_expected[i])
            total  += count_fields(norm_expected[i])
            ok     += count_fields(norm_expected[i]) - len(wrong)
            if wrong:
                print(f"   v{v}/{doc.name}: wrong {wrong}")
        acc = ok / total if total else 0
        scores.append(acc)
        print(f"Prompt variant {v}: {acc:.1%} (leave-one-out)")

    best = max(range(len(scores)), key=lambda i: (scores[i], -i))

    # Build final shots with compressed texts (up to MAX_SHOTS)
    final_shots = list(zip(shot_texts[-MAX_SHOTS:], norm_expected[-MAX_SHOTS:]))

    template = {
        "created":      time.strftime("%Y-%m-%d %H:%M"),
        "ocr_model":    OCR_MODEL,
        "llm_model":    LLM_MODEL,
        "path_b_model": PATH_B_MODEL,
        "mode":         MODE,
        "date_fields":  date_fields,
        "date_format":  DATE_FMT_OUT,
        "variant":      best,
        "self_test_accuracy": scores[best],
        "schema":       schema,
        "rules":        rules,
        "field_hints":  hints,
        "field_descs":  field_descs,
        "shots":        [[t, e] for t, e in final_shots],
    }
    Path(template_path).write_text(
        json.dumps(template, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\nSaved {template_path}  (variant {best}, LOO {scores[best]:.1%})")
    if scores[best] < 0.95:
        print("Tip: accuracy is low — add more varied examples.")


# ------------------------------------------------------------------ run
def cmd_run(template_path, docs, mode=None, client_ice=None):
    t         = json.loads(Path(template_path).read_text(encoding="utf-8"))
    cache_dir = str(Path(template_path).with_suffix(".ocr_cache"))
    all_timing = []
    for doc in docs:
        r = process(t, doc, mode=mode, cache_dir=cache_dir, client_ice=client_ice)
        print(_fmt_timing(r["timing"], label=f"{Path(doc).name}: {r['status']} | "))
        if r["evidence_warnings"]:
            for w in r["evidence_warnings"]:
                print(f"  [evidence] {w}")
        if r["rule_errors"]:
            for e in r["rule_errors"]:
                print(f"  [rule] {e}")
        if r["disagreements"]:
            for d in r["disagreements"]:
                print(f"  [disagree] {d['field']}: A={d['path_a']!r} B={d['path_b']!r}")
        out = Path(doc).with_suffix(".result.json")
        out.write_text(json.dumps(r, ensure_ascii=False, indent=2), encoding="utf-8")
        all_timing.append(r["timing"])
    _timing_summary(all_timing)


# ------------------------------------------------------------------ eval
def cmd_eval(template_path, test_dir, mode=None, client_ice=None):
    t         = json.loads(Path(template_path).read_text(encoding="utf-8"))
    cache_dir = str(Path(template_path).with_suffix(".ocr_cache"))
    tests     = pairs(test_dir)
    if not tests:
        sys.exit("No test pairs found.")

    accepted = accepted_ok = review = review_needed = 0
    field_ok = field_total = 0
    all_timing = []
    all_results = []

    for doc, exp in tests:
        # Normalize ground truth dates for fair comparison
        exp_norm, _ = normalize_dates(exp, t.get("date_fields", []), t.get("date_format", DATE_FMT_OUT))
        r    = process(t, doc, mode=mode, cache_dir=cache_dir, client_ice=client_ice)
        wrong = diff(r["data"], exp_norm)
        field_total += count_fields(exp_norm)
        field_ok    += count_fields(exp_norm) - len(wrong)
        all_timing.append(r["timing"])

        if r["status"] == "ACCEPTED":
            accepted    += 1
            accepted_ok += not wrong
            flag = "OK" if not wrong else f"!! ACCEPTED BUT WRONG: {wrong}"
        else:
            review         += 1
            review_needed  += bool(wrong)
            flag = f"REVIEW ({'errors' if wrong else 'correct'})"

        line = f"{doc.name}: {r['status']} — {flag}"
        print(line)
        print("  " + _fmt_timing(r["timing"]))

        # Write per-document result
        out = Path(test_dir) / (doc.stem + ".result.json")
        out.write_text(json.dumps(r, ensure_ascii=False, indent=2), encoding="utf-8")
        all_results.append({"file": doc.name, "status": r["status"], "wrong_fields": wrong,
                             "timing": r["timing"]})

    n = len(tests)
    print("\n================ RESULTS ================")
    print(f"Documents            : {n}")
    print(f"Field accuracy       : {field_ok / field_total:.1%}")
    print(f"Auto-accepted        : {accepted}/{n} ({accepted/n:.0%})  <- time saved")
    if accepted:
        print(f"Correct among accepted: {accepted_ok}/{accepted} "
              f"({accepted_ok/accepted:.1%})  <- must be 100%")
    print(f"Sent to review       : {review} ({review_needed} had real errors)")
    _timing_summary(all_timing)

    # eval_report.json
    report = {
        "template":              template_path,
        "timestamp":             time.strftime("%Y-%m-%d %H:%M"),
        "mode":                  mode or t.get("mode", MODE),
        "documents":             n,
        "field_accuracy":        round(field_ok / field_total, 4) if field_total else 0,
        "auto_accepted":         accepted,
        "correct_among_accepted": accepted_ok,
        "sent_to_review":        review,
        "review_had_errors":     review_needed,
        "results":               all_results,
    }
    report_path = Path(test_dir) / "eval_report.json"
    report_path.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\nReport written to {report_path}")


# ------------------------------------------------------------------ bench helpers
def _cpu_info():
    """Return (model_name, physical_cores) from /proc/cpuinfo."""
    model = "unknown"
    phys  = set()
    try:
        content = open("/proc/cpuinfo").read()
        for line in content.splitlines():
            if line.startswith("model name") and model == "unknown":
                model = line.split(":", 1)[1].strip()
        pid = cid = None
        for line in content.splitlines():
            if line.startswith("physical id"):
                pid = line.split(":", 1)[1].strip()
            elif line.startswith("core id"):
                cid = line.split(":", 1)[1].strip()
            elif not line.strip() and pid is not None and cid is not None:
                phys.add((pid, cid))
                pid = cid = None
    except Exception:
        pass
    return model, len(phys) or 0


def _run_cmd(cmd):
    """Run a shell command; return stdout (best-effort)."""
    import subprocess
    try:
        return subprocess.check_output(cmd, shell=True, text=True,
                                       stderr=subprocess.STDOUT).strip()
    except Exception as e:
        return str(e).strip()


# ------------------------------------------------------------------ bench
def _bench_one_pass(t_cfg, tests, cache_dir, nt):
    """Single pass over all docs; returns list of per-doc metric dicts."""
    doc_results = []
    for doc, exp in tests:
        exp_norm, _ = normalize_dates(exp, t_cfg.get("date_fields", []),
                                      t_cfg.get("date_format", DATE_FMT_OUT))
        r  = process(t_cfg, doc, mode="single", cache_dir=cache_dir, num_thread=nt)
        ti = r["timing"]
        doc_results.append({
            "doc":    Path(doc).name,
            "pt":     ti.get("a_prompt_tokens", 0),
            "ot":     ti.get("a_output_tokens", 0),
            "ps":     ti.get("a_prompt_s",      0.0),
            "es":     ti.get("a_output_s",      0.0),
            "wrong":  len(diff(r["data"], exp_norm)),
            "fields": count_fields(exp_norm),
        })
    return doc_results


def _bench_agg(doc_list):
    pt = sum(d["pt"] for d in doc_list)
    ot = sum(d["ot"] for d in doc_list)
    ps = sum(d["ps"] for d in doc_list)
    es = sum(d["es"] for d in doc_list)
    return {"pt": pt, "ot": ot, "ps": ps, "es": es,
            "fok":   sum(d["fields"] - d["wrong"] for d in doc_list),
            "ftot":  sum(d["fields"] for d in doc_list),
            "pt_s":  pt / ps if ps else 0.0,
            "ot_s":  ot / es if es else 0.0}


def cmd_bench(template_path, test_dir, models=None, num_thread=None, thread_sweep=False):
    """
    Multi-doc benchmark: 1 warm-up + RUNS timed passes per model.
    Models are unloaded between variants.  Per-document and aggregate metrics reported.
    Optional --thread-sweep runs num_thread in {2,4,8,10,12} with the first model.
    """
    if models is None:
        models = ["qwen3.5:2b", "qwen3.5:4b"]
    t_base    = json.loads(Path(template_path).read_text(encoding="utf-8"))
    cache_dir = str(Path(template_path).with_suffix(".ocr_cache"))
    tests     = pairs(test_dir)
    if not tests:
        sys.exit("No test pairs found.")
    if len(tests) < 5:
        print(f"WARNING: only {len(tests)} documents; recommend ≥5 for a valid benchmark\n")

    RUNS      = 3
    cpu_model, phys_cores = _cpu_info()
    n_thread  = num_thread if num_thread is not None else (phys_cores or 4)

    print("===== MACHINE INFO =====")
    print(f"CPU        : {cpu_model}")
    print(f"Phys cores : {phys_cores}")
    print(f"num_thread : {n_thread}")
    print(_run_cmd("lscpu"))
    print(_run_cmd("free -h"))

    n = len(tests)
    print(f"\nBenchmarking {len(models)} model(s) × {n} doc(s) × {RUNS} runs "
          f"(+ 1 warm-up discarded)\n")
    if os.environ.get("OLLAMA_MAX_LOADED_MODELS", "") != "1":
        print("TIP: set OLLAMA_MAX_LOADED_MODELS=1 to prevent two models from co-existing\n")

    rows = []
    for idx, model in enumerate(models):
        # Unload all previously-run models so only one is in memory at a time
        if idx > 0:
            for prev in models[:idx]:
                _run_cmd(f"ollama stop {prev}")
            time.sleep(1)

        print(f"\n{'='*55}")
        print(f"Model: {model}")
        print(f"num_thread: {n_thread}")
        print(_run_cmd("ollama ps"))

        t_cfg = dict(t_base)
        t_cfg["llm_model"] = model

        print("  warm-up ...", end=" ", flush=True)
        _bench_one_pass(t_cfg, tests, cache_dir, n_thread)
        print("done")

        run_data = []
        for run in range(1, RUNS + 1):
            print(f"  run {run}/{RUNS} ...", end=" ", flush=True)
            docs = _bench_one_pass(t_cfg, tests, cache_dir, n_thread)
            agg  = _bench_agg(docs)
            run_data.append({"docs": docs, **agg})
            print(f"done  (prompt_s={agg['ps']:.2f}  eval_s={agg['es']:.2f}  "
                  f"out_tok={agg['ot']:.0f})")

        def _mean(k): return sum(r[k] for r in run_data) / RUNS
        def _min(k):  return min(r[k] for r in run_data)

        fa = _mean("fok") / _mean("ftot") if _mean("ftot") else 0.0

        # Per-document breakdown
        print(f"\n  Per-document mean ({RUNS} runs) — {model}:")
        print(f"  {'Document':<32} {'prompt_s':>9} {'eval_s':>8} {'out_tok':>8} {'accuracy':>10}")
        print(f"  {'-'*70}")
        for di, (doc, _) in enumerate(tests):
            dname = Path(doc).name
            d_ps  = sum(r["docs"][di]["ps"] for r in run_data) / RUNS
            d_es  = sum(r["docs"][di]["es"] for r in run_data) / RUNS
            d_ot  = sum(r["docs"][di]["ot"] for r in run_data) / RUNS
            d_ok  = sum(r["docs"][di]["fields"] - r["docs"][di]["wrong"] for r in run_data) / RUNS
            d_tot = run_data[0]["docs"][di]["fields"]
            d_acc = d_ok / d_tot if d_tot else 0.0
            print(f"  {dname:<32} {d_ps:>9.2f} {d_es:>8.2f} {d_ot:>8.0f} {d_acc:>10.1%}")

        print(f"\n  Totals ({RUNS} runs) — {model}:")
        print(f"  {'metric':<24} {'mean':>10} {'min':>10}")
        print(f"  {'-'*46}")
        for label, key in [
            ("prompt_eval_s",  "ps"),
            ("eval_s",         "es"),
            ("prompt_tokens",  "pt"),
            ("output_tokens",  "ot"),
            ("prompt_tok/s",   "pt_s"),
            ("output_tok/s",   "ot_s"),
        ]:
            print(f"  {label:<24} {_mean(key):>10.1f} {_min(key):>10.1f}")
        print(f"  {'field_accuracy':<24} {fa:>10.1%}")

        rows.append({
            "model":          model,
            "num_thread":     n_thread,
            "field_accuracy": round(fa, 4),
            "prompt_eval_s":  {"mean": round(_mean("ps"),  3), "min": round(_min("ps"),  3)},
            "eval_s":         {"mean": round(_mean("es"),  3), "min": round(_min("es"),  3)},
            "prompt_tokens":  {"mean": round(_mean("pt"),  1), "min": round(_min("pt"),  1)},
            "output_tokens":  {"mean": round(_mean("ot"),  1), "min": round(_min("ot"),  1)},
            "prompt_tok_s":   {"mean": round(_mean("pt_s"),1), "min": round(_min("pt_s"),1)},
            "output_tok_s":   {"mean": round(_mean("ot_s"),1), "min": round(_min("ot_s"),1)},
        })

    # ---- num_thread sweep (first model, 1 warm-up + 1 timed run per count) -
    sweep_rows = []
    if thread_sweep:
        sweep_model = models[0]
        for m in models[1:]:
            _run_cmd(f"ollama stop {m}")
        time.sleep(1)

        t_cfg = dict(t_base)
        t_cfg["llm_model"] = sweep_model

        print(f"\n{'='*55}")
        print(f"num_thread sweep — {sweep_model}  (1 warm-up + 1 timed run each)")
        print(f"{'num_thread':>12} {'output_tok/s':>15}")
        print(f"  {'-'*28}")
        for nt in [2, 4, 8, 10, 12]:
            # Unload to force model reload with new thread count
            _run_cmd(f"ollama stop {sweep_model}")
            time.sleep(0.5)
            print(f"  nt={nt:>2}  warm-up ...", end=" ", flush=True)
            _bench_one_pass(t_cfg, tests, cache_dir, nt)
            print("timed ...", end=" ", flush=True)
            docs = _bench_one_pass(t_cfg, tests, cache_dir, nt)
            agg  = _bench_agg(docs)
            ots  = agg["ot_s"]
            sweep_rows.append({"num_thread": nt, "output_tok_s": round(ots, 2)})
            print(f"done  output_tok/s = {ots:.1f}")
            print(f"  {nt:>12} {ots:>15.1f}")

    print("\n===== RAM AFTER =====")
    print(_run_cmd("free -h"))

    report = {
        "template":     template_path,
        "timestamp":    time.strftime("%Y-%m-%d %H:%M"),
        "test_dir":     str(test_dir),
        "cpu":          cpu_model,
        "phys_cores":   phys_cores,
        "default_num_thread": n_thread,
        "runs":         RUNS,
        "documents":    n,
        "models":       rows,
        "thread_sweep": sweep_rows,
    }
    rp = Path(test_dir) / "bench_report.json"
    rp.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\nReport → {rp}")


# ------------------------------------------------------------------ main
def main():
    ap  = argparse.ArgumentParser(description=__doc__,
                                  formatter_class=argparse.RawDescriptionHelpFormatter)
    sp  = ap.add_subparsers(dest="cmd", required=True)

    s = sp.add_parser("setup")
    s.add_argument("examples_dir")
    s.add_argument("template")

    r = sp.add_parser("run")
    r.add_argument("template")
    r.add_argument("documents", nargs="+")
    r.add_argument("--dual", action="store_true")
    r.add_argument("--client", default=None, metavar="ICE",
                   help="Known buyer ICE — enables rule 1 / swap detection")

    e = sp.add_parser("eval")
    e.add_argument("template")
    e.add_argument("test_dir")
    e.add_argument("--dual", action="store_true")
    e.add_argument("--client", default=None, metavar="ICE",
                   help="Known buyer ICE — enables rule 1 / swap detection")

    b = sp.add_parser("bench")
    b.add_argument("template")
    b.add_argument("test_dir")
    b.add_argument("--models", nargs="+", default=None,
                   metavar="MODEL", help="Models to compare (default: qwen3.5:2b qwen3.5:4b)")
    b.add_argument("--num-thread", type=int, default=None,
                   metavar="N", help="num_thread for Ollama (default: physical cores)")
    b.add_argument("--thread-sweep", action="store_true",
                   help="Sweep num_thread {2,4,8,10,12} with the first model")

    a = ap.parse_args()
    if a.cmd == "setup":
        cmd_setup(a.examples_dir, a.template)
    elif a.cmd == "run":
        cmd_run(a.template, a.documents, mode="dual" if a.dual else None,
                client_ice=a.client)
    elif a.cmd == "eval":
        cmd_eval(a.template, a.test_dir, mode="dual" if a.dual else None,
                 client_ice=a.client)
    else:
        cmd_bench(a.template, a.test_dir, models=a.models,
                  num_thread=a.num_thread, thread_sweep=a.thread_sweep)


if __name__ == "__main__":
    main()
