package io.docflow.core.layout;

import io.docflow.core.document.DocumentText;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class LayoutIdentifierTest {

    private static DocumentText doc(String... lines) {
        return DocumentText.of(String.join("\n", lines),
                DocumentText.TextSource.TEXT_LAYER, 1);
    }

    @Test
    void ice_rule_finds_vendor_ice() {
        var id = new LayoutIdentifier("ice");
        // 15-digit number on a non-buyer line
        Optional<String> result = id.identify(doc(
            "Fournisseur: ACME",
            "ICE: 123456789000001",
            "Client: Buyer Corp",
            "ICE client: 111222333000011"
        ));
        assertThat(result).isPresent().hasValue("123456789000001");
    }

    @Test
    void ice_rule_skips_buyer_labeled_line() {
        var id = new LayoutIdentifier("ice");
        // Only buyer-labeled 15-digit numbers → no vendor ICE found
        Optional<String> result = id.identify(doc(
            "Client: Buyer Corp",
            "ICE client: 111222333000011"
        ));
        assertThat(result).isEmpty();
    }

    @Test
    void ice_rule_vendor_before_buyer_takes_first() {
        var id = new LayoutIdentifier("ice");
        Optional<String> result = id.identify(doc(
            "ICE: 123456789000001",
            "Acheteur: Corp",
            "ICE acheteur: 999999999999999"
        ));
        assertThat(result).isPresent().hasValue("123456789000001");
    }

    @Test
    void pattern_rule_applies_regex() {
        var id = new LayoutIdentifier("pattern:\\b(\\d{15})\\b");
        Optional<String> result = id.identify(doc("Code: 123456789000001 ref"));
        assertThat(result).isPresent().hasValue("123456789000001");
    }

    @Test
    void pattern_rule_returns_empty_when_no_match() {
        var id = new LayoutIdentifier("pattern:\\b(\\d{15})\\b");
        Optional<String> result = id.identify(doc("No fifteen-digit number here"));
        assertThat(result).isEmpty();
    }

    @Test
    void label_rule_extracts_value_after_label() {
        var id = new LayoutIdentifier("label:ICE:");
        Optional<String> result = id.identify(doc(
            "Fournisseur: ACME Corp",
            "ICE: 123456789000001",
            "Date: 15/01/2024"
        ));
        assertThat(result).isPresent().hasValue("123456789000001");
    }
}
