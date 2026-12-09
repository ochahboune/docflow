package io.docflow.app.acceptance;

import io.docflow.app.gen.client.ClientRunResult;
import io.docflow.app.gen.client.ClientRunService;
import io.docflow.app.gen.client.RenderResult;
import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.app.gen.signing.SigningService;
import io.docflow.core.gen.engine.TransformEngine;
import io.docflow.core.gen.model.EvalResult;
import io.docflow.core.gen.model.TransformLogic;
import io.docflow.core.gen.pkg.DfpkgContents;
import io.docflow.core.gen.pkg.DfpkgWriter;
import io.docflow.core.gen.pkg.ExamplePair;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@WithMockUser
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class GenAcceptanceIT {

    @Autowired PackageStore packageStore;
    @Autowired SigningService signingService;
    @Autowired ClientRunService clientRunService;

    private static final String CRA_LOGIC_YAML = """
        version: "1"
        name: "CRA → Facture mensuelle"
        fields:
          - name: jours
            type: number
            source: from_a
          - name: taux
            type: amount
            source: from_a
          - name: taux_tva
            type: number
            source: input
            default: "20"
          - name: numero_facture
            type: id
            source: input
          - name: date_facture
            type: text
            source: input
          - name: montant_ht
            type: amount
            source: formula
            formula: "jours * taux"
          - name: montant_tva
            type: amount
            source: formula
            formula: "round(montant_ht * taux_tva / 100, 2)"
          - name: montant_ttc
            type: amount
            source: formula
            formula: "montant_ht + montant_tva"
          - name: montant_en_lettres
            type: text
            source: formula
            formula: "words_fr(montant_ttc)"
        checks: []
        """;

    private static final String CRA_CUSTOMER_YAML = """
        version: "1"
        readers:
          - field: jours
            label: "Nombre de jours"
            where: same_line
            type: number
          - field: taux
            label: "Taux journalier"
            where: same_line
            type: amount
        collection_readers: []
        """;

    // ── 1. CRA → Invoice: reference values via pure engine ───────────────────

    @Test
    @Order(1)
    void craToInvoice_referenceValues() throws Exception {
        TransformLogic logic = TransformLogic.parse(CRA_LOGIC_YAML);
        TransformEngine engine = TransformEngine.load(logic);

        Map<String, Object> inputs = Map.of(
            "jours",          "19",
            "taux",           "3000",
            "taux_tva",       "20",
            "numero_facture", "FAC-2026-001",
            "date_facture",   "2026-01-31"
        );

        EvalResult result = engine.evaluate(inputs, Map.of());

        assertThat(result.errors()).as("Aucune erreur de formule").isEmpty();

        BigDecimal montantHt  = new BigDecimal(result.values().get("montant_ht").toString());
        BigDecimal montantTva = new BigDecimal(result.values().get("montant_tva").toString());
        BigDecimal montantTtc = new BigDecimal(result.values().get("montant_ttc").toString());

        assertThat(montantHt).isEqualByComparingTo("57000.00");
        assertThat(montantTva).isEqualByComparingTo("11400.00");
        assertThat(montantTtc).isEqualByComparingTo("68400.00");
        assertThat(result.values().get("montant_en_lettres").toString())
            .isEqualTo("soixante-huit mille quatre cents dirhams");
    }

    // ── 2. Full round-trip: package export → import → generate ───────────────

    @Test
    @Order(2)
    void fullRoundTrip_atelierExportClientImport() throws Exception {
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        Map<String, Object> expectedValues = Map.of(
            "montant_ht",  "57000.00",
            "montant_tva", "11400.00",
            "montant_ttc", "68400.00"
        );
        DfpkgContents contents = new DfpkgContents(
            CRA_LOGIC_YAML, CRA_CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", expectedValues)));
        byte[] pkg = DfpkgWriter.write(contents, "CRA → Facture", "1.0.0",
            signingService.privateKey(), signingService.publicKeyBase64());

        String pkgId = packageStore.importPackage(pkg);

        Map<String, String> inputs = Map.of(
            "jours",          "19",
            "taux",           "3000.00",
            "taux_tva",       "20",
            "numero_facture", "FAC-2026-001",
            "date_facture",   "2026-01-31"
        );
        ClientRunResult result = clientRunService.generate(pkgId, inputs);

        assertThat(result.allPassed()).as("allPassed").isTrue();
        assertThat(result.errors()).as("errors").isEmpty();
        assertThat(result.computedValues().get("montant_ht")).isEqualTo("57 000,00");
        assertThat(result.computedValues().get("montant_tva")).isEqualTo("11 400,00");
        assertThat(result.computedValues().get("montant_ttc")).isEqualTo("68 400,00");
        assertThat(result.computedValues().get("montant_en_lettres"))
            .isEqualTo("soixante-huit mille quatre cents dirhams");

        // renderAndAllocate commits sequence and writes history
        RenderResult rr = clientRunService.renderAndAllocate(pkgId, inputs);
        assertThat(rr.sequence()).as("sequence > 0").isGreaterThan(0);
    }

    // ── 3. Invoice → next invoice: increment(numero) works correctly ──────────

    @Test
    @Order(3)
    void invoiceToNextInvoice_incrementsNumber() throws Exception {
        String incrementLogic = """
            version: "1"
            name: "Facture → Facture suivante"
            fields:
              - name: numero_facture
                type: id
                source: input
              - name: numero_suivant
                type: id
                source: formula
                formula: "increment(numero_facture)"
            checks: []
            """;
        TransformLogic logic = TransformLogic.parse(incrementLogic);
        TransformEngine engine = TransformEngine.load(logic);

        EvalResult r1 = engine.evaluate(Map.of("numero_facture", "FAC-2026-001"), Map.of());
        assertThat(r1.errors()).isEmpty();
        assertThat(r1.values().get("numero_suivant").toString()).isEqualTo("FAC-2026-002");

        EvalResult r2 = engine.evaluate(Map.of("numero_facture", "FAC-2026-099"), Map.of());
        assertThat(r2.values().get("numero_suivant").toString()).isEqualTo("FAC-2026-100");
    }

    // ── Helper ───────────────────────────────────────────────────────────────

    private byte[] buildDocx(String... lines) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String line : lines) doc.createParagraph().createRun().setText(line);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
}
