package io.docflow.api;

import io.docflow.api.doc.*;
import io.docflow.api.fx.*;
import io.docflow.api.parse.YearMonths;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 1 — docflow-api contract.
 * <p>Every new API surface the engine depends on is pinned here. These tests
 * are designed to fail before the implementation lands and stay as the
 * contract tripwire for later refactors.</p>
 */
class Phase1ApiContractTest {

    // ── SourceDocument.valueAfter(label, Where) ──────────────────────────────

    @Test void valueAfter_sameLine_default() {
        SourceDocument d = doc(List.of("Nombre de jours : 19", "Taux : 3000"));
        assertThat(d.valueAfter("Nombre de jours")).contains("19");
        assertThat(d.valueAfter("Nombre de jours", Where.SAME_LINE)).contains("19");
    }

    @Test void valueAfter_below_returnsNextNonEmptyLine() {
        SourceDocument d = doc(List.of("Client", "", "Atlas Conseil SARL", "Mois : Novembre 2026"));
        assertThat(d.valueAfter("Client", Where.BELOW)).contains("Atlas Conseil SARL");
    }

    @Test void valueAfter_below_fallbackWhenSameLineEmpty() {
        // Label line has nothing after it → SAME_LINE should fall through to BELOW.
        SourceDocument d = doc(List.of("Observations :", "RAS."));
        assertThat(d.valueAfter("Observations")).contains("RAS.");
    }

    // ── SourceDocument.cell by (row, col) and by (rowLabel, colLabel) ───────

    @Test void cell_byIndex() {
        Table t = new Table(List.of(
            List.of("Numéro", "Date", "Montant"),
            List.of("FAC-001", "30/11/2026", "68 400,00")
        ));
        SourceDocument d = new DocumentImpl(List.of(), List.of(t), Locale.forLanguageTag("fr-MA"));
        assertThat(d.cell(0, 1, 2)).contains("68 400,00");
    }

    @Test void cell_byLabel_intersection() {
        Table t = new Table(List.of(
            List.of("Désignation", "Quantité", "Prix", "Total"),
            List.of("Prestation Nov", "19",      "3000", "57000"),
            List.of("TVA",           "",         "20%",  "11400")
        ));
        SourceDocument d = new DocumentImpl(List.of(), List.of(t), Locale.forLanguageTag("fr-MA"));
        assertThat(d.cell(0, "Prestation", "Total")).contains("57000");
        assertThat(d.cell(0, "TVA", "Prix")).contains("20%");
    }

    @Test void cell_byLabel_unknownRow_returnsEmpty() {
        Table t = new Table(List.of(List.of("A", "B"), List.of("x", "y")));
        SourceDocument d = new DocumentImpl(List.of(), List.of(t), Locale.forLanguageTag("fr-MA"));
        assertThat(d.cell(0, "nope", "A")).isEmpty();
    }

    // ── SourceDocument.yearMonthIn ───────────────────────────────────────────

    @Test void yearMonthIn_french() {
        SourceDocument d = doc(List.of("Mois : Novembre 2026"));
        assertThat(d.yearMonthIn(d.valueAfter("Mois").orElseThrow()))
            .contains(YearMonth.of(2026, 11));
    }

    @Test void yearMonthIn_englishAndNumeric() {
        assertThat(YearMonths.parse("November 2026", Locale.ENGLISH)).contains(YearMonth.of(2026, 11));
        assertThat(YearMonths.parse("11/2026",      Locale.FRENCH)).contains(YearMonth.of(2026, 11));
        assertThat(YearMonths.parse("2026-11",      Locale.FRENCH)).contains(YearMonth.of(2026, 11));
    }

    // ── fx: Round2, NextMonth, WorkingDays, WordsEn ─────────────────────────

    @Test void round2_halfUp() {
        assertThat(Round2.apply(new BigDecimal("1.235"))).isEqualByComparingTo("1.24");
    }

    @Test void nextMonth_returnsFirstOfNextMonth() {
        assertThat(NextMonth.of(LocalDate.of(2026, 11, 15))).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(NextMonth.of(YearMonth.of(2026, 12))).isEqualTo(YearMonth.of(2027, 1));
    }

    @Test void workingDays_november2026_withMarocHolidays() {
        Set<LocalDate> holidays = Set.of(LocalDate.of(2026, 11, 6), LocalDate.of(2026, 11, 18));
        int d = WorkingDays.of(YearMonth.of(2026, 11), holidays);
        // November 2026: 30 days, 9 weekends (Sat 7,8/14,15/21,22/28,29 = 8 days + Sun 1 = 9),
        // minus 2 observed holidays → approx 19.
        assertThat(d).isBetween(18, 20);
    }

    @Test void wordsEn_integerAndDecimal() {
        assertThat(WordsEn.convert(new BigDecimal("68400")))
            .contains("sixty-eight thousand four hundred");
        assertThat(WordsEn.convert(new BigDecimal("68400.50")))
            .contains("and fifty");
    }

    // ── Holidays loader (yaml-lite) ─────────────────────────────────────────

    @Test void holidays_loadsClasspathDefault() {
        Set<LocalDate> s = Holidays.loadClasspath("/holidays-ma-default.yaml");
        assertThat(s).contains(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 7, 30));
    }

    @Test void holidays_parsesEachDate_ignoringCommentsAndLabels() {
        String yaml = """
            # un commentaire
            - 2026-01-01    # Jour de l'An
            - 2026-05-01: Fête du Travail
            2026-11-06 Marche Verte
            """;
        assertThat(Holidays.parse(yaml))
            .contains(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 5, 1), LocalDate.of(2026, 11, 6));
    }

    // ── Mapping contract (id, name, template present) ────────────────────────

    @Test void mapping_contractHasIdNameTemplate() throws Exception {
        List<String> names = java.util.Arrays.stream(Mapping.class.getMethods())
            .map(java.lang.reflect.Method::getName).toList();
        assertThat(names).contains("id", "name", "template", "read", "map", "checks");
    }

    @Test void checkResult_passAndFailFactories() {
        CheckResult p = CheckResult.pass("x");
        CheckResult f = CheckResult.fail("y", "nope");
        assertThat(p.passed()).isTrue();
        assertThat(f.passed()).isFalse();
        assertThat(f.message()).isEqualTo("nope");
    }

    // ── Annotations present with the right targets ──────────────────────────

    @Test void annotations_presentOnRecordComponents() throws Exception {
        for (Class<? extends Annotation> a : List.of(
                Label.class, Input.class, FromSource.class,
                Computed.class, Hidden.class, Sequence.class, Format.class)) {
            assertThat(a.getAnnotation(java.lang.annotation.Retention.class).value())
                .as(a.getSimpleName() + " runtime-retained").isEqualTo(java.lang.annotation.RetentionPolicy.RUNTIME);
            java.lang.annotation.Target target = a.getAnnotation(java.lang.annotation.Target.class);
            assertThat(target.value())
                .as(a.getSimpleName() + " targets record component")
                .contains(java.lang.annotation.ElementType.RECORD_COMPONENT);
        }
    }

    @Test void sampleTarget_withAllAnnotations_canBeReflectedByEngine() {
        // Smoke-test: a record uses every annotation; the engine's reflection
        // (modelled below) can see role + label + format on each component.
        for (RecordComponent rc : SampleTarget.class.getRecordComponents()) {
            Label lb = rc.getAnnotation(Label.class);
            assertThat(lb).as(rc.getName() + " has @Label").isNotNull();
            long roles = java.util.stream.Stream.of(
                rc.getAnnotation(Input.class),
                rc.getAnnotation(FromSource.class),
                rc.getAnnotation(Computed.class),
                rc.getAnnotation(Hidden.class),
                rc.getAnnotation(Sequence.class)
            ).filter(a -> a != null).count();
            assertThat(roles).as(rc.getName() + " has exactly one role").isEqualTo(1);
        }
    }

    // Sample target used by the reflection test above.
    public record SampleTarget(
        @Label("Numéro") @Sequence(format = "FAC-{yyyy}-{seq:4}") String numero,
        @Label("Date")   @Input(defaultValue = "today") String date,
        @Label("Client") @FromSource String client,
        @Label("Total")  @Computed @Format("#,##0.00 DH") BigDecimal total,
        @Label("hidden") @Hidden String internal
    ) {}

    // ── helper ───────────────────────────────────────────────────────────────

    private static SourceDocument doc(List<String> lines) {
        return new DocumentImpl(lines, List.of(), Locale.forLanguageTag("fr-MA"));
    }
}
