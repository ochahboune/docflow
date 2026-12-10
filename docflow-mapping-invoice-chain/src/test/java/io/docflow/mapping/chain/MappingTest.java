package io.docflow.mapping.chain;

import io.docflow.api.Inputs;
import io.docflow.api.doc.DocumentImpl;
import io.docflow.api.doc.SourceDocument;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MappingTest {

    @Test void previousInvoice_producesNextMonthDate_andKeepsAmounts() {
        SourceDocument a = new DocumentImpl(List.of(
            "Facture : FAC-2026-0010",
            "Date : 30/11/2026",
            "Client : Atlas Conseil SARL",
            "Montant HT : 57 000,00",
            "Montant TTC : 68 400,00"
        ), List.of(), Locale.forLanguageTag("fr-MA"));
        InvoiceChainMapping m = new InvoiceChainMapping();
        InvoiceChainMapping.Src s = m.read(a);
        InvoiceChainMapping.Tgt t = m.map(s, Inputs.of(Map.of("numero_facture", "FAC-2026-0011")));
        assertThat(t.numero_precedent()).isEqualTo("FAC-2026-0010");
        assertThat(t.date_precedente()).isEqualTo("30/11/2026");
        assertThat(t.date_facture()).isEqualTo("01/12/2026");
        assertThat(t.numero_facture()).isEqualTo("FAC-2026-0011");
        assertThat(t.montant_ttc()).isEqualByComparingTo("68400.00");
    }
}
