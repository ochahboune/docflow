package io.docflow.core.legacy.anonymise;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AnonymiserTest {

    @Test
    void replaces_ice_with_token() {
        var anon = new Anonymiser();
        var result = anon.anonymise("ICE fournisseur: 123456789000001");
        assertThat(result.text()).doesNotContain("123456789000001");
        assertThat(result.text()).contains("ID_1");
        assertThat(result.tokenMap()).containsEntry("ID_1", "123456789000001");
    }

    @Test
    void same_ice_gets_same_token() {
        var anon = new Anonymiser();
        var result = anon.anonymise("123456789000001 et encore 123456789000001");
        assertThat(result.tokenMap()).hasSize(1);
        assertThat(result.text()).contains("ID_1");
        assertThat(result.text()).doesNotContain("123456789000001");
    }

    @Test
    void two_different_ices_get_different_tokens() {
        var anon = new Anonymiser();
        var result = anon.anonymise("ICE1: 123456789000001 ICE2: 999888777000001");
        assertThat(result.tokenMap()).containsKey("ID_1");
        assertThat(result.tokenMap()).containsKey("ID_2");
    }

    @Test
    void replaces_amounts() {
        var anon = new Anonymiser();
        var result = anon.anonymise("Total: 12 300,00 DH");
        assertThat(result.text()).doesNotContain("12 300");
        assertThat(result.text()).contains("AMOUNT_");
    }

    @Test
    void replaces_dates() {
        var anon = new Anonymiser();
        var result = anon.anonymise("Date: 15/05/2024");
        assertThat(result.text()).doesNotContain("15/05/2024");
    }

    @Test
    void replaces_emails() {
        var anon = new Anonymiser();
        var result = anon.anonymise("contact@acme.com");
        assertThat(result.text()).doesNotContain("contact@acme.com");
        assertThat(result.text()).contains("EMAIL_");
    }

    @Test
    void known_names_replaced() {
        var anon = new Anonymiser(Set.of("ATLAS TRADING SARL"));
        var result = anon.anonymise("Fournisseur: ATLAS TRADING SARL");
        assertThat(result.text()).doesNotContain("ATLAS TRADING SARL");
        assertThat(result.text()).contains("NAME_");
    }

    @Test
    void leak_test_detects_ice() {
        assertThat(Anonymiser.hasLeak("ICE: 123456789000001", Set.of())).isTrue();
    }

    @Test
    void leak_test_passes_tokenised_text() {
        assertThat(Anonymiser.hasLeak("ICE: ID_1 Total: AMOUNT_1", Set.of())).isFalse();
    }

    @Test
    void leak_test_detects_known_value() {
        assertThat(Anonymiser.hasLeak("some text value=SECRET", Set.of("SECRET"))).isTrue();
    }

    @Test
    void restore_returns_original() {
        var anon = new Anonymiser();
        var result = anon.anonymise("ICE: 123456789000001");
        assertThat(result.restore("ID_1")).isEqualTo("123456789000001");
    }
}
