package io.docflow.app.gen.client;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FieldNameHumanizerTest {

    @Test void montant_ht_becomesMontantHT() {
        assertThat(FieldNameHumanizer.humanize("montant_ht")).isEqualTo("Montant HT");
    }

    @Test void montant_tva_becomesMontantTVA() {
        assertThat(FieldNameHumanizer.humanize("montant_tva")).isEqualTo("Montant TVA");
    }

    @Test void montant_ttc_becomesMontantTTC() {
        assertThat(FieldNameHumanizer.humanize("montant_ttc")).isEqualTo("Montant TTC");
    }

    @Test void numero_facture_becomesNumeroFacture() {
        assertThat(FieldNameHumanizer.humanize("numero_facture")).isEqualTo("Numero facture");
    }

    @Test void ice_fournisseur_keepsICEUppercase() {
        assertThat(FieldNameHumanizer.humanize("ice_fournisseur")).isEqualTo("ICE fournisseur");
    }

    @Test void singleWord_isCapitalized() {
        assertThat(FieldNameHumanizer.humanize("jours")).isEqualTo("Jours");
    }

    @Test void nullOrBlank_returnsEmpty() {
        assertThat(FieldNameHumanizer.humanize(null)).isEqualTo("");
        assertThat(FieldNameHumanizer.humanize("")).isEqualTo("");
    }
}
