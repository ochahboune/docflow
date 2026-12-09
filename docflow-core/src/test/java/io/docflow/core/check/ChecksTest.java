package io.docflow.core.check;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;
import io.docflow.core.model.ProcessingPath;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for all check types.
 * Safety rule: every check has a test where it alone fails -> REVIEW.
 */
class ChecksTest {

    // ---- helpers -------------------------------------------------------------

    private static DocumentText textOf(String... lines) {
        return DocumentText.of(String.join("\n", lines),
                DocumentText.TextSource.TEXT_LAYER, 1);
    }

    private static ExtractionResult extraction(FieldValue... fields) {
        var map = new java.util.LinkedHashMap<String, FieldValue>();
        for (var f : fields) map.put(f.name(), f);
        return new ExtractionResult(map, List.of(), ProcessingPath.AI);
    }

    private static FieldValue fv(String name, Object value, int lineNo) {
        return new FieldValue(name, value, value != null ? value.toString() : null, lineNo);
    }

    private static FieldValue fvNum(String name, String v, int lineNo) {
        return new FieldValue(name, new BigDecimal(v), v, lineNo);
    }

    // ---- SumCheck (oracle: TestE_Compliance.test_E1_wrong_total) -------------

    @Test
    void sumCheck_passes_when_correct() {
        var check = new SumCheck("sum", List.of("subtotal", "tax"), "total");
        var ext = extraction(
            fvNum("subtotal", "1000.00", 5),
            fvNum("tax",      "200.00",  5),
            fvNum("total",    "1200.00", 5)
        );
        assertThat(check.evaluate(ext, textOf("line1", "line2", "line3",
            "line4", "Subtotal 1000.00 Tax 200.00 Total 1200.00")).passed()).isTrue();
    }

    @Test
    void sumCheck_fails_when_wrong_total() {
        var check = new SumCheck("sum", List.of("subtotal", "tax"), "total");
        var ext = extraction(
            fvNum("subtotal", "1000.00", 1),
            fvNum("tax",      "200.00",  1),
            fvNum("total",    "1500.00", 1)
        );
        CheckResult r = check.evaluate(ext, textOf("1000 200 1500"));
        assertThat(r.passed()).isFalse();
        assertThat(r.message()).contains("1200").contains("1500");
    }

    @Test
    void sumCheck_fails_when_field_missing() {
        var check = new SumCheck("sum", List.of("subtotal", "tax"), "total");
        var ext = extraction(fvNum("subtotal", "1000", 1));
        assertThat(check.evaluate(ext, textOf("1000")).passed()).isFalse();
    }

    // ---- PatternCheck (oracle: TestE_Compliance.test_E1_bad_ice_format) ------

    @Test
    void patternCheck_passes_valid_ice() {
        var check = new PatternCheck("ice_pattern", "vendor_ice", "\\d{15}");
        var ext = extraction(fv("vendor_ice", "123456789000001", 1));
        assertThat(check.evaluate(ext, textOf("ICE: 123456789000001")).passed()).isTrue();
    }

    @Test
    void patternCheck_fails_invalid_ice() {
        var check = new PatternCheck("ice_pattern", "vendor_ice", "\\d{15}");
        var ext = extraction(fv("vendor_ice", "BAD-ICE", 1));
        assertThat(check.evaluate(ext, textOf("ICE: BAD-ICE")).passed()).isFalse();
    }

    @Test
    void patternCheck_skips_null_field() {
        var check = new PatternCheck("ice_pattern", "vendor_ice", "\\d{15}");
        var ext = extraction(fv("vendor_ice", null, 0));
        assertThat(check.evaluate(ext, textOf("no ice here")).passed()).isTrue();
    }

    // ---- ListSumCheck (oracle: TestE_Compliance.test_E1_list_sum_mismatch) ---

    @Test
    void listSumCheck_passes_correct() {
        var item1 = new FieldValue("line_item", List.of(
            fvNum("amount", "600", 11)
        ), null, 11);
        var item2 = new FieldValue("line_item", List.of(
            fvNum("amount", "400", 12)
        ), null, 12);
        var linesFv = new FieldValue("lines",
            List.of(item1, item2), null, 0);

        var check = new ListSumCheck("list_sum", "lines", "amount", "subtotal");
        var ext = extraction(linesFv, fvNum("subtotal", "1000", 13));
        assertThat(check.evaluate(ext, textOf("600", "400", "1000")).passed()).isTrue();
    }

    @Test
    void listSumCheck_fails_mismatch() {
        var item1 = new FieldValue("line_item", List.of(fvNum("amount","600",11)),null,11);
        var item2 = new FieldValue("line_item", List.of(fvNum("amount","300",12)),null,12);
        var linesFv = new FieldValue("lines", List.of(item1, item2), null, 0);

        var check = new ListSumCheck("list_sum", "lines", "amount", "subtotal");
        var ext = extraction(linesFv, fvNum("subtotal", "1000", 13));
        CheckResult r = check.evaluate(ext, textOf("600", "300", "1000"));
        assertThat(r.passed()).isFalse();
        assertThat(r.message()).contains("900").contains("1000");
    }

    // ---- LineProductCheck ---------------------------------------------------

    @Test
    void lineProductCheck_passes_correct() {
        var subs = List.of(
            fvNum("qty", "2", 11),
            fvNum("unit_price", "300", 11),
            fvNum("amount", "600", 11)
        );
        var item = new FieldValue("line_item", subs, null, 11);
        var linesFv = new FieldValue("lines", List.of(item), null, 0);
        var check = new LineProductCheck("line_product","lines","qty","unit_price","amount");
        var ext = extraction(linesFv);
        assertThat(check.evaluate(ext, textOf("2 x 300 = 600")).passed()).isTrue();
    }

    @Test
    void lineProductCheck_fails_mismatch() {
        var subs = List.of(
            fvNum("qty", "2", 11),
            fvNum("unit_price", "300", 11),
            fvNum("amount", "999", 11)
        );
        var item = new FieldValue("line_item", subs, null, 11);
        var linesFv = new FieldValue("lines", List.of(item), null, 0);
        var check = new LineProductCheck("line_product","lines","qty","unit_price","amount");
        var ext = extraction(linesFv);
        assertThat(check.evaluate(ext, textOf("2 x 300 = 999")).passed()).isFalse();
    }

    // ---- LineItemsCheck (qty×price=amount, unconditional) -------------------

    @Test
    void lineItemsCheck_passes() {
        var subs = List.of(
            fvNum("qty", "5", 10), fvNum("unit_price","200",10), fvNum("amount","1000",10)
        );
        var item = new FieldValue("li", subs, null, 10);
        var linesFv = new FieldValue("lines", List.of(item), null, 0);
        var check = new LineItemsCheck("line_items","lines","qty","unit_price","amount");
        assertThat(check.evaluate(extraction(linesFv), textOf("5 x 200 = 1000")).passed()).isTrue();
    }

    @Test
    void lineItemsCheck_fails_when_mismatch() {
        var subs = List.of(
            fvNum("qty","2",11), fvNum("unit_price","300",11), fvNum("amount","999",11)
        );
        var item = new FieldValue("li", subs, null, 11);
        var linesFv = new FieldValue("lines", List.of(item), null, 0);
        var check = new LineItemsCheck("line_items","lines","qty","unit_price","amount");
        assertThat(check.evaluate(extraction(linesFv), textOf("2 x 300 = 999")).passed()).isFalse();
    }

    // A3: missing qty sub-field → FAIL (not skip)
    @Test
    void lineItemsCheck_fails_when_qty_missing() {
        // Item has unit_price and amount but no qty → check cannot be evaluated → FAIL
        var subs = List.of(fvNum("unit_price","300",11), fvNum("amount","600",11));
        var item = new FieldValue("li", subs, null, 11);
        var linesFv = new FieldValue("lines", List.of(item), null, 0);
        var check = new LineItemsCheck("line_items","lines","qty","unit_price","amount");
        CheckResult r = check.evaluate(extraction(linesFv), textOf("300 600"));
        assertThat(r.passed()).isFalse();
        assertThat(r.message()).contains("qty");
    }

    // A3: missing unit_price sub-field → FAIL
    @Test
    void lineItemsCheck_fails_when_unit_price_missing() {
        var subs = List.of(fvNum("qty","2",11), fvNum("amount","600",11));
        var item = new FieldValue("li", subs, null, 11);
        var linesFv = new FieldValue("lines", List.of(item), null, 0);
        var check = new LineItemsCheck("line_items","lines","qty","unit_price","amount");
        CheckResult r = check.evaluate(extraction(linesFv), textOf("2 600"));
        assertThat(r.passed()).isFalse();
        assertThat(r.message()).contains("unit_price");
    }

    // A3: missing amount sub-field → FAIL
    @Test
    void lineItemsCheck_fails_when_amount_missing() {
        var subs = List.of(fvNum("qty","2",11), fvNum("unit_price","300",11));
        var item = new FieldValue("li", subs, null, 11);
        var linesFv = new FieldValue("lines", List.of(item), null, 0);
        var check = new LineItemsCheck("line_items","lines","qty","unit_price","amount");
        CheckResult r = check.evaluate(extraction(linesFv), textOf("2 300"));
        assertThat(r.passed()).isFalse();
        assertThat(r.message()).contains("amount");
    }

    // ---- DateCheck (oracle: TestSafetyChecksAlone.test_date_alone_review) ----

    @Test
    void dateCheck_passes_valid_date() {
        var check = new DateCheck("date_check", "date");
        var ext = extraction(fv("date", "15/05/2024", 3));
        assertThat(check.evaluate(ext, textOf("a","b","15/05/2024")).passed()).isTrue();
    }

    @Test
    void dateCheck_fails_unparseable_date() {
        var check = new DateCheck("date_check", "date");
        var ext = extraction(fv("date", "NOTADATE", 3));
        assertThat(check.evaluate(ext, textOf("a","b","NOTADATE")).passed()).isFalse();
    }

    @Test
    void dateCheck_skips_null() {
        var check = new DateCheck("date_check", "date");
        var ext = extraction(fv("date", null, 0));
        assertThat(check.evaluate(ext, textOf("no date here")).passed()).isTrue();
    }

    // ---- RoleBlockCheck (oracle: TestPartyRules.test_rule2_*) ----------------

    @Test
    void roleBlockCheck_fails_when_vendor_ice_equals_client_ice() {
        var check = new RoleBlockCheck("role");
        var text = textOf("ICE: 123456789000001", "Client ICE: 123456789000001");
        var ext = extraction(
            fv("vendor_ice", "123456789000001", 1),
            fv("client_ice", "123456789000001", 2)
        );
        CheckResult r = check.evaluate(ext, text);
        assertThat(r.passed()).isFalse();
        assertThat(r.message()).contains("identical");
    }

    @Test
    void roleBlockCheck_fails_when_client_ice_no_buyer_context() {
        var check = new RoleBlockCheck("role");
        var text = textOf(
            "Fournisseur: ACME",
            "ICE: 123456789000001",
            "Réf interne: 111222333000011"
        );
        var ext = extraction(
            fv("vendor_ice", "123456789000001", 2),
            fv("client_ice", "111222333000011", 3)
        );
        CheckResult r = check.evaluate(ext, text);
        assertThat(r.passed()).isFalse();
    }

    @Test
    void roleBlockCheck_passes_client_ice_in_buyer_block() {
        var check = new RoleBlockCheck("role");
        var text = textOf(
            "Fournisseur: ACME",
            "ICE: 123456789000001",
            "",
            "Client: Buyer Corp",
            "ICE client: 111222333000011"
        );
        var ext = extraction(
            fv("vendor_ice", "123456789000001", 2),
            fv("client_ice", "111222333000011", 5)
        );
        assertThat(check.evaluate(ext, text).passed()).isTrue();
    }

    // ---- ScanPolicyCheck (oracle: TestScanPolicyAndLineItems.*) --------------

    @Test
    void scanPolicyCheck_fails_ocr_when_policy_review() {
        var check = new ScanPolicyCheck("scan_policy", "review");
        var ocrDoc = DocumentText.of("some text", DocumentText.TextSource.OCR, 1);
        var ext = extraction(fv("vendor", "ACME", 1));
        assertThat(check.evaluate(ext, ocrDoc).passed()).isFalse();
    }

    @Test
    void scanPolicyCheck_passes_text_layer() {
        var check = new ScanPolicyCheck("scan_policy", "review");
        var textDoc = DocumentText.of("some text", DocumentText.TextSource.TEXT_LAYER, 1);
        var ext = extraction(fv("vendor", "ACME", 1));
        assertThat(check.evaluate(ext, textDoc).passed()).isTrue();
    }

    @Test
    void scanPolicyCheck_passes_ocr_when_policy_auto() {
        var check = new ScanPolicyCheck("scan_policy", "auto");
        var ocrDoc = DocumentText.of("some text", DocumentText.TextSource.OCR, 1);
        var ext = extraction(fv("vendor", "ACME", 1));
        assertThat(check.evaluate(ext, ocrDoc).passed()).isTrue();
    }

    // ---- RequiredCheck -------------------------------------------------------

    @Test
    void requiredCheck_fails_null() {
        var check = new RequiredCheck("req", "vendor");
        var ext = extraction(fv("vendor", null, 0));
        assertThat(check.evaluate(ext, textOf("")).passed()).isFalse();
    }

    @Test
    void requiredCheck_fails_blank() {
        var check = new RequiredCheck("req", "vendor");
        var ext = extraction(fv("vendor", "", 1));
        assertThat(check.evaluate(ext, textOf("")).passed()).isFalse();
    }

    @Test
    void requiredCheck_passes() {
        var check = new RequiredCheck("req", "vendor");
        var ext = extraction(fv("vendor", "ACME Corp", 1));
        assertThat(check.evaluate(ext, textOf("ACME Corp")).passed()).isTrue();
    }

    // ---- EvidenceCheck (oracle: CLAUDE.md Rule 3) ----------------------------

    @Test
    void evidenceCheck_passes_when_value_on_line() {
        var check = new EvidenceCheck();
        var ext = extraction(fv("vendor_ice", "123456789000001", 2));
        var doc = textOf("line1", "ICE: 123456789000001");
        assertThat(check.evaluate(ext, doc).passed()).isTrue();
    }

    @Test
    void evidenceCheck_fails_when_value_not_on_line() {
        var check = new EvidenceCheck();
        var ext = extraction(fv("vendor_ice", "123456789000001", 2));
        var doc = textOf("line1", "DIFFERENT TEXT ONLY");
        CheckResult r = check.evaluate(ext, doc);
        assertThat(r.passed()).isFalse();
        assertThat(r.message()).contains("vendor_ice");
    }

    // A1: removed evidenceCheck_skips_lineno_zero — lineNo=0 must FAIL (Rule 2)
    @Test
    void evidenceCheck_lineno_zero_fails() {
        var check = new EvidenceCheck();
        // lineNo=0 means value was extracted without grounding — cannot verify → FAIL
        var ext = extraction(fv("vendor_ice", "123456789000001", 0));
        var doc = textOf("no match here");
        CheckResult r = check.evaluate(ext, doc);
        assertThat(r.passed()).isFalse();
        assertThat(r.message()).contains("vendor_ice");
    }

    // A1: substring fallback must be gone — "CORP" must not match "CORPORATE HOLDINGS LTD"
    @Test
    void evidenceCheck_substring_match_fails() {
        var check = new EvidenceCheck();
        var ext = extraction(fv("vendor", "CORP", 1));
        var doc = textOf("CORPORATE HOLDINGS LTD");
        assertThat(check.evaluate(ext, doc).passed()).isFalse();
    }

    // A1: Unicode/accented values must still match on word boundary
    @Test
    void evidenceCheck_accented_value_passes() {
        var check = new EvidenceCheck();
        var ext = extraction(fv("vendor", "Société", 1));
        var doc = textOf("Société ACME");
        assertThat(check.evaluate(ext, doc).passed()).isTrue();
    }

    // A2: an amount that is part of a reference number token must NOT match
    @Test
    void evidenceCheck_amount_in_reference_token_fails() {
        var check = new EvidenceCheck();
        // 500.00 cited on line containing "Reference: 500/2024" — the "500" is a ref, not an amount
        var ext = extraction(fvNum("total", "500.00", 1));
        var doc = textOf("Reference: 500/2024");
        CheckResult r = check.evaluate(ext, doc);
        assertThat(r.passed()).isFalse();
        assertThat(r.message()).contains("total");
    }

    // A2: "500" preceded by letters must NOT match (e.g. INV-500 or F500)
    @Test
    void evidenceCheck_amount_adjacent_to_hyphen_fails() {
        var check = new EvidenceCheck();
        var ext = extraction(fvNum("total", "500.00", 1));
        var doc = textOf("INV-500 some text");
        assertThat(check.evaluate(ext, doc).passed()).isFalse();
    }

    // A2: amounts with space thousand-separator must still match (European format)
    @Test
    void evidenceCheck_amount_space_separator_passes() {
        var check = new EvidenceCheck();
        var ext = extraction(fvNum("total", "1500.00", 1));
        var doc = textOf("Total due: 1 500,00 DH");
        assertThat(check.evaluate(ext, doc).passed()).isTrue();
    }

    // A2: European dot-thousands + comma-decimal (e.g. "4.053,67") must match amount 4053.67
    @Test
    void evidenceCheck_amount_european_dot_thousands_passes() {
        var check = new EvidenceCheck();
        var ext = extraction(fvNum("total_ht", "4053.67", 1));
        var doc = textOf("Exclusief BTW € 4.053,67 Subtotaal € 4.904,94");
        assertThat(check.evaluate(ext, doc).passed()).isTrue();
    }

    // ---- DistinctFieldsCheck (CLAUDE.md Rule 4) ------------------------------

    @Test
    void distinctFieldsCheck_fails_when_equal() {
        var check = new DistinctFieldsCheck("distinct", List.of("vendor_ice", "client_ice"));
        var ext = extraction(
            fv("vendor_ice", "123456789000001", 1),
            fv("client_ice", "123456789000001", 2)
        );
        assertThat(check.evaluate(ext, textOf("x", "y")).passed()).isFalse();
    }

    @Test
    void distinctFieldsCheck_passes_when_different() {
        var check = new DistinctFieldsCheck("distinct", List.of("vendor_ice", "client_ice"));
        var ext = extraction(
            fv("vendor_ice", "123456789000001", 1),
            fv("client_ice", "111222333000011", 2)
        );
        assertThat(check.evaluate(ext, textOf("x", "y")).passed()).isTrue();
    }

    // A4: null field in confusable pair → FAIL (cannot evaluate the distinctness check)
    @Test
    void distinctFieldsCheck_fails_when_field_null() {
        var check = new DistinctFieldsCheck("distinct", List.of("vendor_ice", "client_ice"));
        // client_ice is missing entirely → check cannot be evaluated → FAIL
        var ext = extraction(fv("vendor_ice", "123456789000001", 1));
        CheckResult r = check.evaluate(ext, textOf("x"));
        assertThat(r.passed()).isFalse();
        assertThat(r.message()).contains("client_ice");
    }

    // A4: null value (field present but no value) in confusable pair → FAIL
    @Test
    void distinctFieldsCheck_fails_when_field_value_null() {
        var check = new DistinctFieldsCheck("distinct", List.of("vendor_ice", "client_ice"));
        var ext = extraction(
            fv("vendor_ice", "123456789000001", 1),
            fv("client_ice", null, 0)
        );
        CheckResult r = check.evaluate(ext, textOf("x", "y"));
        assertThat(r.passed()).isFalse();
    }

    // B: RoleBlockCheck lineNo=0 for a buyer-role field → FAIL (Rule 2: cannot evaluate)
    @Test
    void roleBlockCheck_fails_when_client_ice_lineno_zero() {
        var check = new RoleBlockCheck("role");
        var text = textOf("Client: Buyer Corp", "ICE client: missing");
        // client_ice has lineNo=0 → not grounded → party-role unverifiable → FAIL
        var ext = extraction(
            fv("vendor_ice", "123456789000001", 1),
            fv("client_ice", "111222333000011", 0)
        );
        CheckResult r = check.evaluate(ext, text);
        assertThat(r.passed()).isFalse();
        assertThat(r.message()).contains("citation");
    }

    // B: PatternCheck on null REQUIRED field → FAIL
    @Test
    void patternCheck_fails_null_required_field() {
        var check = new PatternCheck("ice_pattern", "vendor_ice", "\\d{15}", true);
        var ext = extraction(fv("vendor_ice", null, 0));
        CheckResult r = check.evaluate(ext, textOf("no ice here"));
        assertThat(r.passed()).isFalse();
        assertThat(r.message()).contains("vendor_ice");
    }

    // B: PatternCheck on null OPTIONAL field → still passes (skipped)
    @Test
    void patternCheck_skips_null_optional_field() {
        var check = new PatternCheck("ice_pattern", "vendor_ice", "\\d{15}", false);
        var ext = extraction(fv("vendor_ice", null, 0));
        assertThat(check.evaluate(ext, textOf("no ice here")).passed()).isTrue();
    }

    // B: DateCheck on null REQUIRED field → FAIL
    @Test
    void dateCheck_fails_null_required_field() {
        var check = new DateCheck("date_check", "date", null, true);
        var ext = extraction(fv("date", null, 0));
        CheckResult r = check.evaluate(ext, textOf("no date"));
        assertThat(r.passed()).isFalse();
        assertThat(r.message()).contains("date");
    }

    // B: DateCheck on null OPTIONAL field → still passes
    @Test
    void dateCheck_skips_null_optional_field() {
        var check = new DateCheck("date_check", "date", null, false);
        var ext = extraction(fv("date", null, 0));
        assertThat(check.evaluate(ext, textOf("no date")).passed()).isTrue();
    }

    // ---- ReferenceLookupCheck ------------------------------------------------

    @Test
    void referenceLookupCheck_passes_known_value() {
        java.util.Set<String> known = java.util.Set.of("PROD_A", "PROD_B");
        var check = new ReferenceLookupCheck("ref", "product", () -> known, true);
        var ext = extraction(fv("product", "PROD_A", 1));
        assertThat(check.evaluate(ext, textOf("PROD_A")).passed()).isTrue();
    }

    @Test
    void referenceLookupCheck_fails_unknown_value() {
        java.util.Set<String> known = java.util.Set.of("PROD_A", "PROD_B");
        var check = new ReferenceLookupCheck("ref", "product", () -> known, true);
        var ext = extraction(fv("product", "UNKNOWN", 1));
        CheckResult r = check.evaluate(ext, textOf("UNKNOWN"));
        assertThat(r.passed()).isFalse();
        assertThat(r.message()).contains("UNKNOWN");
    }

    // ---- RatioInSetCheck (VAT rate validation) --------------------------------

    @Test
    void ratioInSetCheck_passes_valid_rate() {
        var rates = java.util.Set.of(new java.math.BigDecimal("0.07"), new java.math.BigDecimal("0.20"));
        var check = new RatioInSetCheck("vat", "tax", "subtotal", rates, new java.math.BigDecimal("0.001"));
        var ext = extraction(fvNum("tax", "140", 1), fvNum("subtotal", "2000", 1));
        // 140/2000 = 0.07
        assertThat(check.evaluate(ext, textOf("140 2000")).passed()).isTrue();
    }

    @Test
    void ratioInSetCheck_fails_invalid_rate() {
        var rates = java.util.Set.of(new java.math.BigDecimal("0.07"), new java.math.BigDecimal("0.20"));
        var check = new RatioInSetCheck("vat", "tax", "subtotal", rates, new java.math.BigDecimal("0.001"));
        var ext = extraction(fvNum("tax", "50", 1), fvNum("subtotal", "1000", 1));
        // 50/1000 = 0.05 — not in {0.07, 0.20}
        CheckResult r = check.evaluate(ext, textOf("50 1000"));
        assertThat(r.passed()).isFalse();
        assertThat(r.message()).contains("0.05");
    }

    // B5: Rule 2 — unevaluable checks must FAIL (not silently pass)

    @Test
    void ratioInSetCheck_fails_when_numerator_missing() {
        var rates = java.util.Set.of(new java.math.BigDecimal("0.20"));
        var check = new RatioInSetCheck("vat", "tax", "subtotal", rates, new java.math.BigDecimal("0.001"));
        // tax field absent — ratio cannot be computed → FAIL
        var ext = extraction(fvNum("subtotal", "1000", 1));
        CheckResult r = check.evaluate(ext, textOf("1000"));
        assertThat(r.passed()).as("missing numerator must FAIL (Rule 2)").isFalse();
    }

    @Test
    void ratioInSetCheck_fails_when_denominator_missing() {
        var rates = java.util.Set.of(new java.math.BigDecimal("0.20"));
        var check = new RatioInSetCheck("vat", "tax", "subtotal", rates, new java.math.BigDecimal("0.001"));
        // subtotal absent — ratio cannot be computed → FAIL
        var ext = extraction(fvNum("tax", "200", 1));
        CheckResult r = check.evaluate(ext, textOf("200"));
        assertThat(r.passed()).as("missing denominator must FAIL (Rule 2)").isFalse();
    }

    @Test
    void referenceLookupCheck_fails_when_field_missing() {
        java.util.Set<String> known = java.util.Set.of("PROD_A", "PROD_B");
        var check = new ReferenceLookupCheck("ref", "product", () -> known, true);
        // product field absent — cannot verify it is in reference → FAIL
        var ext = extraction(fv("other", "X", 1));
        CheckResult r = check.evaluate(ext, textOf("X"));
        assertThat(r.passed()).as("missing reference field must FAIL (Rule 2)").isFalse();
    }

    // A2 (complete): letter-prefix token must not match amount (F500 ≠ 500.00)
    @Test
    void evidenceCheck_amount_letter_prefix_fails() {
        // "F500" on the line — the '5','0','0' digits follow a letter; must NOT match 500.00
        var check = new EvidenceCheck();
        var ext = extraction(fvNum("total", "500.00", 1));
        DocumentText doc = textOf("F500 ref document number");
        CheckResult r = check.evaluate(ext, doc);
        assertThat(r.passed()).as("F500 must not be accepted as evidence for amount 500.00").isFalse();
    }

    // AR7: null value with lineNo > 0 → FAIL (citation exists but nothing was extracted)
    @Test
    void evidenceCheck_fails_null_value_with_grounded_line() {
        var check = new EvidenceCheck();
        var ext = extraction(fv("total", null, 2));
        var doc = textOf("Invoice", "Total: ???");
        CheckResult r = check.evaluate(ext, doc);
        assertThat(r.passed())
                .as("lineNo > 0 but null value must FAIL — cannot verify evidence (AR7)")
                .isFalse();
        assertThat(r.message()).contains("total");
    }

    // AR7: null value with lineNo == 0 → pass (no citation → nothing to verify)
    @Test
    void evidenceCheck_passes_null_value_with_no_citation() {
        var check = new EvidenceCheck();
        var ext = extraction(fv("optional_field", null, 0));
        var doc = textOf("Invoice line");
        assertThat(check.evaluate(ext, doc).passed()).isTrue();
    }

    // AR6: list field items with values absent from the cited line → FAIL
    @Test
    void evidenceCheck_fails_list_field_values_absent_from_cited_line() {
        var check = new EvidenceCheck();
        var doc = textOf("Invoice", "Widget 2 pcs @ 5.00 = 10.00");
        // Fabricated sub-field values that do NOT appear on line 2
        FieldValue fakeQty   = new FieldValue("qty",        new java.math.BigDecimal("99"), "99",   2);
        FieldValue fakePrice = new FieldValue("unit_price", new java.math.BigDecimal("0.01"), "0.01", 2);
        FieldValue fakeItem  = new FieldValue("item_0", List.of(fakeQty, fakePrice), null, 2);
        var ext = extraction(new FieldValue("lines", List.of(fakeItem), null, 0));
        CheckResult r = check.evaluate(ext, doc);
        assertThat(r.passed())
                .as("list field items absent from cited line must FAIL (AR6)")
                .isFalse();
    }
}
