package io.docflow.core.record;

import io.docflow.core.check.*;
import io.docflow.core.document.DocumentText;
import io.docflow.core.model.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for RecordBuilder: ACCEPTED only when ALL checks pass, ANY failure -> REVIEW.
 */
class RecordBuilderTest {

    private static DocumentText text(String... lines) {
        return DocumentText.of(String.join("\n", lines),
                DocumentText.TextSource.TEXT_LAYER, 1);
    }

    private static ExtractionResult ext(FieldValue... fields) {
        var map = new java.util.LinkedHashMap<String, FieldValue>();
        for (var f : fields) map.put(f.name(), f);
        return new ExtractionResult(map, List.of(), ProcessingPath.AI);
    }

    private static FieldValue fvNum(String name, String v, int line) {
        return new FieldValue(name, new BigDecimal(v), v, line);
    }

    private static FieldValue fvStr(String name, String v, int line) {
        return new FieldValue(name, v, v, line);
    }

    // A5: a transformation with no checks defined cannot safely accept — must REVIEW
    @Test
    void noChecks_means_review() {
        var builder = new RecordBuilder(List.of());
        var result  = builder.build(ext(), text(""), ProcessingPath.AI);
        assertThat(result.status()).isEqualTo(RecordStatus.REVIEW);
        assertThat(result.failures()).isNotEmpty();
        assertThat(result.failures().get(0).message()).containsIgnoringCase("no checks");
    }

    @Test
    void allCheckPass_means_accepted() {
        var check = new SumCheck("sum", List.of("subtotal","tax"), "total");
        var builder = new RecordBuilder(List.of(check));
        var extraction = ext(
            fvNum("subtotal","1000",1),
            fvNum("tax","200",1),
            fvNum("total","1200",1)
        );
        var result = builder.build(extraction, text("1000 200 1200"), ProcessingPath.AI);
        assertThat(result.status()).isEqualTo(RecordStatus.ACCEPTED);
        assertThat(result.failures()).isEmpty();
    }

    @Test
    void oneCheckFails_means_review() {
        var check = new SumCheck("sum", List.of("subtotal","tax"), "total");
        var builder = new RecordBuilder(List.of(check));
        var extraction = ext(
            fvNum("subtotal","1000",1),
            fvNum("tax","200",1),
            fvNum("total","9999",1)   // wrong
        );
        var result = builder.build(extraction, text("1000 200 9999"), ProcessingPath.AI);
        assertThat(result.status()).isEqualTo(RecordStatus.REVIEW);
        assertThat(result.failures()).hasSize(1);
    }

    @Test
    void checkThatThrows_counts_as_failure() {
        // A check that always throws
        var badCheck = new Check() {
            @Override public String id() { return "bad"; }
            @Override public CheckResult evaluate(ExtractionResult e, DocumentText d) {
                throw new RuntimeException("simulated error");
            }
        };
        var goodCheck = new SumCheck("sum", List.of("a","b"), "c");
        var builder   = new RecordBuilder(List.of(badCheck, goodCheck));
        var extraction = ext(fvNum("a","100",1), fvNum("b","20",1), fvNum("c","120",1));
        var result = builder.build(extraction, text("100 20 120"), ProcessingPath.AI);
        assertThat(result.status()).isEqualTo(RecordStatus.REVIEW);
    }

    @Test
    void textSrc_reported_correctly() {
        var builder = new RecordBuilder(List.of());
        var ocrDoc = DocumentText.of("text", DocumentText.TextSource.OCR, 1);
        var result = builder.build(ext(), ocrDoc, ProcessingPath.AI);
        assertThat(result.textSrc()).isEqualTo("ocr");
    }

    @Test
    void safetyChecksAlone_sum_rule_review() {
        // Oracle: TestSafetyChecksAlone.test_sum_rule_alone_review
        var check = new SumCheck("sum", List.of("subtotal","tax"), "total");
        var builder = new RecordBuilder(List.of(check));
        var extraction = ext(
            fvNum("subtotal","1000",1),
            fvNum("tax","200",1),
            fvNum("total","9999",1)   // alone defect
        );
        var result = builder.build(extraction, text("1000 200 9999"), ProcessingPath.AI);
        assertThat(result.status()).isEqualTo(RecordStatus.REVIEW);
    }

    @Test
    void safetyChecksAlone_scan_policy_review() {
        // Oracle: TestSafetyChecksAlone.test_scan_policy_alone_review
        var check   = new ScanPolicyCheck("scan_policy", "review");
        var builder = new RecordBuilder(List.of(check));
        var ocrDoc  = DocumentText.of("ICE: 123456789000001 Total 1000",
                DocumentText.TextSource.OCR, 1);
        var result  = builder.build(ext(), ocrDoc, ProcessingPath.AI);
        assertThat(result.status()).isEqualTo(RecordStatus.REVIEW);
    }

    @Test
    void safetyChecksAlone_date_alone_review() {
        // Oracle: TestSafetyChecksAlone.test_date_alone_review
        var check = new DateCheck("date_check", "date");
        var builder = new RecordBuilder(List.of(check));
        var extraction = ext(new FieldValue("date", "NOTADATE", "NOTADATE", 1));
        var result = builder.build(extraction, text("NOTADATE"), ProcessingPath.AI);
        assertThat(result.status()).isEqualTo(RecordStatus.REVIEW);
    }

    @Test
    void safetyChecksAlone_evidence_alone_review() {
        // Oracle: TestSafetyChecksAlone.test_evidence_alone_review
        var check = new io.docflow.core.check.EvidenceCheck();
        var builder = new RecordBuilder(List.of(check));
        // ICE on line 1 but document line 1 has wrong text
        var extraction = ext(fvStr("vendor_ice", "123456789000001", 1));
        var result = builder.build(extraction, text("WRONG LINE CONTENT"), ProcessingPath.AI);
        assertThat(result.status()).isEqualTo(RecordStatus.REVIEW);
    }

    @Test
    void safetyChecksAlone_role_alone_review() {
        // Oracle: TestSafetyChecksAlone.test_role_alone_review
        var check = new RoleBlockCheck("role");
        var builder = new RecordBuilder(List.of(check));
        // vendor_ice == client_ice → role check fails
        var extraction = ext(
            fvStr("vendor_ice", "123456789000001", 1),
            fvStr("client_ice", "123456789000001", 2)
        );
        var result = builder.build(extraction,
            text("ICE: 123456789000001", "ICE: 123456789000001"), ProcessingPath.AI);
        assertThat(result.status()).isEqualTo(RecordStatus.REVIEW);
    }

    @Test
    void safetyChecksAlone_list_sum_alone_review() {
        // Oracle: TestSafetyChecksAlone.test_list_sum_alone_review
        var item = new FieldValue("line_item", List.of(fvNum("amount", "600", 1)), null, 1);
        var linesFv = new FieldValue("lines", List.of(item), null, 0);
        var check = new ListSumCheck("list_sum", "lines", "amount", "subtotal");
        var builder = new RecordBuilder(List.of(check));
        var extraction = ext(linesFv, fvNum("subtotal", "9999", 2));
        var result = builder.build(extraction, text("600", "9999"), ProcessingPath.AI);
        assertThat(result.status()).isEqualTo(RecordStatus.REVIEW);
    }

    @Test
    void safetyChecksAlone_line_product_alone_review() {
        // Oracle: TestSafetyChecksAlone.test_line_product_alone_review
        var subs = List.of(
            fvNum("qty", "2", 1),
            fvNum("unit_price", "300", 1),
            fvNum("amount", "999", 1)   // should be 600
        );
        var item = new FieldValue("line_item", subs, null, 1);
        var linesFv = new FieldValue("lines", List.of(item), null, 0);
        var check = new LineProductCheck("line_product", "lines", "qty", "unit_price", "amount");
        var builder = new RecordBuilder(List.of(check));
        var result = builder.build(ext(linesFv), text("2 x 300 = 999"), ProcessingPath.AI);
        assertThat(result.status()).isEqualTo(RecordStatus.REVIEW);
    }

    @Test
    void safetyChecksAlone_line_items_alone_review() {
        // Oracle: TestSafetyChecksAlone.test_line_items_alone_review
        var subs = List.of(
            fvNum("qty", "3", 1),
            fvNum("unit_price", "100", 1),
            fvNum("amount", "500", 1)   // should be 300
        );
        var item = new FieldValue("li", subs, null, 1);
        var linesFv = new FieldValue("lines", List.of(item), null, 0);
        var check = new LineItemsCheck("line_items", "lines", "qty", "unit_price", "amount");
        var builder = new RecordBuilder(List.of(check));
        var result = builder.build(ext(linesFv), text("3 x 100 = 500"), ProcessingPath.AI);
        assertThat(result.status()).isEqualTo(RecordStatus.REVIEW);
    }
}
