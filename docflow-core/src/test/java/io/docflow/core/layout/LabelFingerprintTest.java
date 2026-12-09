package io.docflow.core.layout;

import io.docflow.core.document.DocumentText;
import io.docflow.core.mapping.MappingField;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class LabelFingerprintTest {

    private static DocumentText doc(String text) {
        return DocumentText.of(text, DocumentText.TextSource.TEXT_LAYER, 1);
    }

    private static MappingField field(String anchor) {
        return new MappingField("f", anchor, MappingField.PositionRule.SAME_LINE, null, "string", false);
    }

    // ---- fromDocument --------------------------------------------------------

    @Test
    void extracts_simple_labels_from_document() {
        Set<String> labels = LabelFingerprint.fromDocument(doc("Vendor: ACME\nAmount: 100\nDate: 01/01/2024\n"));
        assertThat(labels).containsExactlyInAnyOrder("vendor", "amount", "date");
    }

    @Test
    void skips_lines_without_colon() {
        Set<String> labels = LabelFingerprint.fromDocument(doc("No colon here\nVendor: ACME\n"));
        assertThat(labels).containsExactly("vendor");
    }

    @Test
    void skips_lines_starting_with_digit() {
        Set<String> labels = LabelFingerprint.fromDocument(doc("15/01/2024: value\nVendor: ACME\n"));
        assertThat(labels).containsExactly("vendor");
    }

    @Test
    void normalises_to_lowercase() {
        Set<String> labels = LabelFingerprint.fromDocument(doc("ICE Fournisseur: 123456789000001\n"));
        assertThat(labels).containsExactly("ice fournisseur");
    }

    // ---- fromAnchors ---------------------------------------------------------

    @Test
    void extracts_label_from_simple_anchor() {
        Set<String> labels = LabelFingerprint.fromAnchors(List.of(
            field("^X:"), field("^Y:"), field("^Z:")
        ));
        assertThat(labels).containsExactlyInAnyOrder("x", "y", "z");
    }

    @Test
    void extracts_multiword_label_from_anchor() {
        Set<String> labels = LabelFingerprint.fromAnchors(List.of(field("^ICE fournisseur:")));
        assertThat(labels).containsExactly("ice fournisseur");
    }

    @Test
    void skips_anchor_without_colon() {
        Set<String> labels = LabelFingerprint.fromAnchors(List.of(field("\\d{15}")));
        assertThat(labels).isEmpty();
    }

    // ---- jaccardSimilarity ---------------------------------------------------

    @Test
    void jaccard_identical_sets_is_one() {
        assertThat(LabelFingerprint.jaccardSimilarity(Set.of("a", "b"), Set.of("a", "b")))
            .isCloseTo(1.0, within(1e-9));
    }

    @Test
    void jaccard_disjoint_sets_is_zero() {
        assertThat(LabelFingerprint.jaccardSimilarity(Set.of("a", "b"), Set.of("c", "d")))
            .isCloseTo(0.0, within(1e-9));
    }

    @Test
    void jaccard_partial_overlap() {
        // |{x,y,z} ∩ {x,y,z,a,b,c}| / |{x,y,z} ∪ {x,y,z,a,b,c}| = 3/6 = 0.5
        assertThat(LabelFingerprint.jaccardSimilarity(
            Set.of("x", "y", "z"), Set.of("x", "y", "z", "a", "b", "c")))
            .isCloseTo(0.5, within(1e-9));
    }

    @Test
    void jaccard_one_overlapping_label_out_of_three() {
        // {x,y,z} vs {x,foo}: intersection={x}, union={x,y,z,foo} → 1/4 = 0.25
        assertThat(LabelFingerprint.jaccardSimilarity(Set.of("x", "y", "z"), Set.of("x", "foo")))
            .isCloseTo(0.25, within(1e-9));
    }

    @Test
    void jaccard_both_empty_is_one() {
        assertThat(LabelFingerprint.jaccardSimilarity(Set.of(), Set.of()))
            .isCloseTo(1.0, within(1e-9));
    }

    // ---- matches threshold ---------------------------------------------------

    @Test
    void matches_returns_true_above_threshold() {
        // Jaccard = 1.0
        assertThat(LabelFingerprint.matches(Set.of("x", "y"), Set.of("x", "y"), 0.8)).isTrue();
    }

    @Test
    void matches_returns_false_below_threshold() {
        // Jaccard = 0.5
        assertThat(LabelFingerprint.matches(
            Set.of("x", "y", "z"), Set.of("x", "y", "z", "a", "b", "c"), 0.8)).isFalse();
    }
}
