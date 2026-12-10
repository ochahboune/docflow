package io.docflow.mapping.cra;

import io.docflow.api.CheckResult;
import io.docflow.api.Inputs;
import io.docflow.api.Mapping;
import io.docflow.api.doc.SourceDocument;
import io.docflow.api.fx.Round2;
import io.docflow.api.fx.WordsFr;
import io.docflow.api.parse.Numbers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** CRA → Facture. Reference mapping for docflow. */
public final class CraFactureMapping implements Mapping<SourceDto, TargetDto> {

    private static final Locale FR_MA = Locale.forLanguageTag("fr-MA");
    private static final DateTimeFormatter FR_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    @Override public String id()       { return "cra-facture"; }
    @Override public String name()     { return "CRA → Facture"; }
    @Override public String template() { return "templates/facture.docx"; }

    @Override
    public SourceDto read(SourceDocument a) {
        String client = a.valueAfter("Client").orElseThrow(() ->
            new IllegalArgumentException("Client : introuvable dans le document A"));
        String mois = a.valueAfter("Mois").orElseThrow(() ->
            new IllegalArgumentException("Mois : introuvable dans le document A"));
        BigDecimal jours = a.numberIn(a.valueAfter("Nombre de jours")
            .orElseThrow(() -> new IllegalArgumentException("Nombre de jours : introuvable dans le document A")));
        BigDecimal taux  = a.numberIn(a.valueAfter("Taux journalier")
            .orElseThrow(() -> new IllegalArgumentException("Taux journalier : introuvable dans le document A")));
        return new SourceDto(client.trim(), mois.trim(), jours.intValueExact(), taux);
    }

    @Override
    public TargetDto map(SourceDto s, Inputs in) {
        BigDecimal tauxTva = Numbers.parse(in.getOrDefault("taux_tva", "20"), FR_MA);
        if (tauxTva == null) tauxTva = new BigDecimal("20");
        BigDecimal jours = BigDecimal.valueOf(s.jours());
        BigDecimal ht    = Round2.apply(jours.multiply(s.taux()));
        BigDecimal tva   = Round2.apply(ht.multiply(tauxTva).divide(new BigDecimal("100"), 10, java.math.RoundingMode.HALF_UP));
        BigDecimal ttc   = Round2.apply(ht.add(tva));

        String date = in.getOrDefault("date_facture", "");
        if (date == null || date.isBlank()) date = LocalDate.now().format(FR_DATE);

        return new TargetDto(
            in.getOrDefault("numero_facture", ""),
            date,
            s.client(),
            s.mois(),
            s.jours(),
            s.taux(),
            tauxTva, ht, tva, ttc,
            WordsFr.convert(ttc)
        );
    }

    @Override
    public List<CheckResult> checks(TargetDto t) {
        return List.of(
            t.montant_ht().add(t.montant_tva()).compareTo(t.montant_ttc()) == 0
                ? CheckResult.pass("Total cohérent")
                : CheckResult.fail("Total cohérent", "HT + TVA doit égaler TTC"),
            t.jours() >= 1 && t.jours() <= 23
                ? CheckResult.pass("Jours valides")
                : CheckResult.fail("Jours valides", "Nombre de jours hors de l'intervalle [1, 23]"),
            Set.of(new BigDecimal("0"), new BigDecimal("7"), new BigDecimal("10"),
                   new BigDecimal("14"), new BigDecimal("20"))
                .stream().anyMatch(v -> v.compareTo(t.taux_tva()) == 0)
                ? CheckResult.pass("TVA autorisée")
                : CheckResult.fail("TVA autorisée", "Taux de TVA non autorisé"),
            t.client() != null && !t.client().isBlank() && t.taux() != null
                ? CheckResult.pass("Client présent")
                : CheckResult.fail("Client présent", "Client requis"),
            t.date_facture() != null && !t.date_facture().isBlank()
                ? CheckResult.pass("Date de facturation")
                : CheckResult.fail("Date de facturation", "Date de facturation : requise")
        );
    }
}
