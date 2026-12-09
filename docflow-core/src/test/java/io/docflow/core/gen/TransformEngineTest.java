package io.docflow.core.gen;

import io.docflow.core.gen.calendar.MoroccanCalendar;
import io.docflow.core.gen.engine.TransformEngine;
import io.docflow.core.gen.model.EvalResult;
import io.docflow.core.gen.model.TransformLogic;
import io.docflow.core.gen.words.WordsFr;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class TransformEngineTest {

    // ---- 1. reference values ------------------------------------------------

    @Test
    void referenceValues_19jours_taux3000_tva20() {
        TransformLogic logic = TransformLogic.parse(CRA_FACTURE_YAML);
        TransformEngine engine = TransformEngine.load(logic);

        Map<String, Object> provided = Map.of(
            "jours", new BigDecimal("19"),
            "taux_journalier", new BigDecimal("3000.00"),
            "tva_taux", new BigDecimal("20")
        );
        EvalResult result = engine.evaluate(provided, Map.of());

        assertThat(result.errors()).isEmpty();
        assertThat(result.value("montant_ht")).isEqualTo(new BigDecimal("57000.00"));
        assertThat(result.value("montant_tva")).isEqualTo(new BigDecimal("11400.00"));
        assertThat(result.value("montant_ttc")).isEqualTo(new BigDecimal("68400.00"));
    }

    // ---- 2. words_fr -------------------------------------------------------

    @Test
    void wordsFr_entier_sanscentimes() {
        assertThat(WordsFr.convert(new BigDecimal("68400.00")))
            .isEqualTo("soixante-huit mille quatre cents dirhams");
    }

    @Test
    void wordsFr_avecCentimes() {
        assertThat(WordsFr.convert(new BigDecimal("1234.56")))
            .isEqualTo("mille deux cent trente-quatre dirhams et cinquante-six centimes");
    }

    // ---- 3. increment ------------------------------------------------------

    @Test
    void increment_padded() {
        TransformLogic logic = TransformLogic.parse(INCREMENT_YAML);
        TransformEngine engine = TransformEngine.load(logic);
        EvalResult result = engine.evaluate(Map.of("facture_prec", "FAC-2026-011"), Map.of());
        assertThat(result.value("numero_facture")).isEqualTo("FAC-2026-012");
    }

    // ---- 4. next_month -----------------------------------------------------

    @Test
    void nextMonth_movesToFirstOfNextMonth() {
        TransformLogic logic = TransformLogic.parse(NEXTMONTH_YAML);
        TransformEngine engine = TransformEngine.load(logic);
        EvalResult result = engine.evaluate(Map.of("date_cra", "2026-11-15"), Map.of());
        assertThat(result.value("date_facture").toString()).isEqualTo("2026-12-01");
    }

    // ---- 5. cycle detection ------------------------------------------------

    @Test
    void cycleDetected_throwsWithFrenchMessage() {
        assertThatThrownBy(() -> TransformEngine.load(TransformLogic.parse(CYCLE_YAML)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("cycle");
    }

    // ---- 6. working days ---------------------------------------------------

    @Test
    void workingDays_january2026_withHoliday() {
        // Jan 2026: 31 days − 5 Saturdays − 4 Sundays − 1 holiday (Jan 1 = Thursday) = 21
        // Jan 11 (Manifeste de l'indépendance) falls on a Sunday → already weekend, no extra deduction
        MoroccanCalendar cal = new MoroccanCalendar();
        assertThat(cal.workingDays(YearMonth.of(2026, 1))).isEqualTo(21);
    }

    @Test
    void lastWorkingDay_january2026() {
        // Jan 31 = Saturday → last working day = Jan 30 (Friday)
        MoroccanCalendar cal = new MoroccanCalendar();
        assertThat(cal.lastWorkingDay(YearMonth.of(2026, 1)))
            .isEqualTo(LocalDate.of(2026, 1, 30));
    }

    // ---- 7. collection sum check -------------------------------------------

    @Test
    void collection_sumCheck_passesOnCorrectData() {
        TransformLogic logic = TransformLogic.parse(COLLECTION_YAML);
        TransformEngine engine = TransformEngine.load(logic);

        // 10×500 + 5×400 + 3×300 = 5000 + 2000 + 900 = 7900
        List<Map<String, Object>> lignes = List.of(
            Map.of("description", "Dev",   "quantite", new BigDecimal("10"), "prix_unitaire", new BigDecimal("500.00")),
            Map.of("description", "Tests", "quantite", new BigDecimal("5"),  "prix_unitaire", new BigDecimal("400.00")),
            Map.of("description", "Docs",  "quantite", new BigDecimal("3"),  "prix_unitaire", new BigDecimal("300.00"))
        );
        EvalResult result = engine.evaluate(
            Map.of("tva_taux", new BigDecimal("20")),
            Map.of("lignes", lignes)
        );

        assertThat(result.errors()).isEmpty();
        assertThat(result.value("montant_ht")).isEqualTo(new BigDecimal("7900.00"));
    }

    // ---- 8. range check on collection row ----------------------------------

    @Test
    void rangeCheck_zeroQuantity_failsCheck() {
        TransformLogic logic = TransformLogic.parse(COLLECTION_YAML);
        TransformEngine engine = TransformEngine.load(logic);

        List<Map<String, Object>> lignes = List.of(
            Map.of("description", "Dev", "quantite", new BigDecimal("0"), "prix_unitaire", new BigDecimal("500.00"))
        );
        EvalResult result = engine.evaluate(
            Map.of("tva_taux", new BigDecimal("20")),
            Map.of("lignes", lignes)
        );

        assertThat(result.errors()).isNotEmpty();
        assertThat(result.errors()).anyMatch(e -> e.fieldName().contains("quantite"));
    }

    // ---- YAML fixtures -------------------------------------------------------

    static final String CRA_FACTURE_YAML = """
        version: "1"
        name: "CRA → Facture"
        fields:
          - name: jours
            type: number
            source: from_a
          - name: taux_journalier
            type: amount
            source: from_a
          - name: tva_taux
            type: percent
            source: input
            default: "20"
          - name: montant_ht
            type: amount
            source: formula
            formula: "jours * taux_journalier"
          - name: montant_tva
            type: amount
            source: formula
            formula: "round(montant_ht * tva_taux / 100, 2)"
          - name: montant_ttc
            type: amount
            source: formula
            formula: "montant_ht + montant_tva"
          - name: montant_en_lettres
            type: text
            source: formula
            formula: "words_fr(montant_ttc)"
        checks:
          - type: required
            fields: [montant_ht, montant_tva, montant_ttc]
          - type: allowed_values
            field: tva_taux
            values: [0, 7, 10, 14, 20]
          - type: range
            field: jours
            min: 1
            max: 23
        """;

    static final String INCREMENT_YAML = """
        version: "1"
        name: "Incrément"
        fields:
          - name: facture_prec
            type: id
            source: from_a
          - name: numero_facture
            type: id
            source: formula
            formula: "increment(facture_prec)"
        checks: []
        """;

    static final String NEXTMONTH_YAML = """
        version: "1"
        name: "Date facture"
        fields:
          - name: date_cra
            type: date
            source: from_a
          - name: date_facture
            type: date
            source: formula
            formula: "next_month(date_cra)"
        checks: []
        """;

    static final String CYCLE_YAML = """
        version: "1"
        name: "Cycle"
        fields:
          - name: a
            type: amount
            source: formula
            formula: "b + 1"
          - name: b
            type: amount
            source: formula
            formula: "a + 1"
        checks: []
        """;

    static final String COLLECTION_YAML = """
        version: "1"
        name: "Collection"
        fields:
          - name: tva_taux
            type: percent
            source: input
            default: "20"
          - name: montant_ht
            type: amount
            source: formula
            formula: "sum(lignes.total_ligne)"
          - name: montant_tva
            type: amount
            source: formula
            formula: "round(montant_ht * tva_taux / 100, 2)"
          - name: montant_ttc
            type: amount
            source: formula
            formula: "montant_ht + montant_tva"
          - name: lignes
            type: collection
            fields:
              - name: description
                type: text
                source: from_a
              - name: quantite
                type: number
                source: input
              - name: prix_unitaire
                type: amount
                source: input
              - name: total_ligne
                type: amount
                source: formula
                formula: "quantite * prix_unitaire"
        checks:
          - type: sum_collection
            collection: lignes
            field: total_ligne
            total: montant_ht
          - type: range
            collection: lignes
            field: quantite
            min: 1
            max: 1000
        """;
}
