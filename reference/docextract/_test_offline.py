"""Offline unit tests — no Ollama required."""
import json, sys
sys.path.insert(0, ".")
from docextract import (infer_schema, discover_rules, check_rules,
                        parse_json, to_num, diff, count_fields, _get)

EXAMPLES = [
    {"fournisseur": "Atlas SARL", "ice": "001234567000089", "date": "12/03/2026",
     "numero": "F-001", "total_ht": 1000.0, "tva": 200.0, "total_ttc": 1200.0,
     "lignes": [{"designation": "Ordinateur", "montant": 600.0},
                {"designation": "Souris",     "montant": 400.0}]},
    {"fournisseur": "Beta SAS",   "ice": "123456789012345", "date": "01/04/2026",
     "numero": "F-002", "total_ht": 500.0, "tva": 100.0, "total_ttc": 600.0,
     "lignes": [{"designation": "Clavier", "montant": 500.0}]},
]

# ---- infer_schema -----------------------------------------------------------
schema = infer_schema(EXAMPLES)
assert schema["type"] == "object"
props = schema["properties"]
assert props["total_ht"]["type"] == "number"
assert props["ice"]["type"]      == "string"
assert props["lignes"]["type"]   == "array"
assert props["lignes"]["items"]["type"] == "object"
print("infer_schema: OK")

# ---- discover_rules ---------------------------------------------------------
rules = discover_rules(EXAMPLES)
rule_types = {r["type"] for r in rules}
assert "pattern" in rule_types,  rules  # ice digits + date format
assert "sum"     in rule_types,  rules  # total_ht + tva = total_ttc
assert "list_sum" in rule_types, rules  # sum(lignes.montant) = total_ht

ice_rule = next(r for r in rules if r["type"] == "pattern" and r["field"] == "ice")
assert ice_rule["regex"] == r"^\d{15}$", ice_rule

sum_rule = next(r for r in rules if r["type"] == "sum")
assert set(sum_rule["fields"]) == {"total_ht", "tva"}, sum_rule
assert sum_rule["equals"] == "total_ttc", sum_rule

list_rule = next(r for r in rules if r["type"] == "list_sum")
assert list_rule["list"]   == "lignes",   list_rule
assert list_rule["field"]  == "montant",  list_rule
assert list_rule["equals"] == "total_ht", list_rule
print(f"discover_rules: OK — {[r['type'] for r in rules]}")

# ---- check_rules: clean -----------------------------------------------------
broken = check_rules(EXAMPLES[0], rules)
assert broken == [], broken
print("check_rules (clean): OK")

# ---- check_rules: broken arithmetic ----------------------------------------
bad = {**EXAMPLES[0], "total_ttc": 9999.0}
broken = check_rules(bad, rules)
assert any("total_ttc" in e for e in broken), broken
print("check_rules (broken arithmetic): OK")

# ---- check_rules: broken ICE pattern ----------------------------------------
bad2 = {**EXAMPLES[0], "ice": "123"}
broken = check_rules(bad2, rules)
assert any("ice" in e for e in broken), broken
print("check_rules (broken pattern): OK")

# ---- parse_json -------------------------------------------------------------
cases = [
    ('{"a": 1}',                         {"a": 1}),
    ('```json\n{"a": 1}\n```',           {"a": 1}),
    ('Here is the result: {"a": 1}.',    {"a": 1}),
    ('some text\n{"a": 1}\nmore text',   {"a": 1}),
]
for text, expected in cases:
    result = parse_json(text)
    assert result == expected, f"parse_json({text!r}) -> {result}"
print("parse_json: OK")

# ---- to_num -----------------------------------------------------------------
assert to_num(1200.5)    == 1200.5
assert to_num("1200.50") == 1200.5
assert to_num("1 200,50") == 1200.5   # French/Moroccan: space thousands, comma decimal
assert to_num("1.200,50") == 1200.5   # European: dot thousands, comma decimal
assert to_num("1,200.50") == 1200.5   # US: comma thousands, dot decimal
assert to_num(None)      is None
assert to_num(True)      is None
print("to_num: OK")

# ---- diff -------------------------------------------------------------------
# Numerically equal
assert diff({"x": 1.0},   {"x": 1.005}) == []   # within NUM_TOL=0.01
assert diff({"x": 1.0},   {"x": 1.02})  == ["x"] # outside tolerance

# Case-insensitive string match
assert diff({"y": "Atlas SARL"}, {"y": "atlas sarl"}) == []
assert diff({"y": "Atlas"},      {"y": "Beta"})        == ["y"]

# None handling
assert diff({"z": None}, {"z": None}) == []
assert diff({"z": None}, {"z": "x"})  == ["z"]

# Nested dict
assert diff({"a": {"b": 1.0}}, {"a": {"b": 1.0}}) == []
assert diff({"a": {"b": 1.0}}, {"a": {"b": 2.0}}) == ["a.b"]

# List length mismatch
result = diff({"l": [1, 2]}, {"l": [1]})
assert any("count" in r for r in result), result

# List item mismatch
assert diff({"l": [{"a": 1}]}, {"l": [{"a": 1}]}) == []
assert diff({"l": [{"a": 1}]}, {"l": [{"a": 2}]}) == ["l[0].a"]
print("diff: OK")

# ---- count_fields -----------------------------------------------------------
assert count_fields({"a": 1, "b": "x"})          == 2
assert count_fields({"a": {"b": 1, "c": 2}})     == 2
assert count_fields({"l": [{"a": 1}, {"a": 2}]}) == 2
print("count_fields: OK")

# ---- _get -------------------------------------------------------------------
doc = {"a": {"b": 1}, "l": [{"x": 10}, {"x": 20}]}
assert _get(doc, "a.b")   == 1
assert _get(doc, "l[0].x") == 10
assert _get(doc, "l[1].x") == 20
assert _get(doc, "missing") is None
print("_get: OK")

print("\nAll offline tests passed.")
