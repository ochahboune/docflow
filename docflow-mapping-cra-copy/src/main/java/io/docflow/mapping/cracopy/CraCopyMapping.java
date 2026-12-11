package io.docflow.mapping.cracopy;

import io.docflow.api.*;
import io.docflow.api.doc.SourceDocument;
import io.docflow.api.fx.Round2;
import io.docflow.api.fx.WordsFr;
import io.docflow.api.parse.Numbers;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;

public final class CraCopyMapping implements Mapping<SourceDto, CraCopyTarget> {

    private static final Locale FR_MA = Locale.forLanguageTag("fr-MA");

    @Override public String id()       { return "cra-copy"; }
    @Override public String name()     { return "CRA → Facture (copy)"; }
    @Override public String template() { return "templates/cra-copy.docx"; }

    @Override
    public SourceDto read(SourceDocument a) {
        String client = a.valueAfter("Client").orElse("");
        String mois   = a.valueAfter("Mois").orElse("");
        int jours = a.valueAfter("Nombre de jours")
            .map(a::numberIn).map(BigDecimal::intValueExact).orElse(0);
        BigDecimal taux = a.valueAfter("Taux journalier").map(a::numberIn).orElse(null);
        return new SourceDto(client.trim(), mois.trim(), jours, taux);
    }

    @Override
    public CraCopyTarget map(SourceDto s, Inputs in) {
        BigDecimal tauxTva = overrideAmount(in.get("taux_tva"), new BigDecimal("20"));
        BigDecimal joursBd = BigDecimal.valueOf(s.jours());
        BigDecimal ht  = s.taux() != null ? Round2.apply(joursBd.multiply(s.taux())) : null;
        BigDecimal tva = ht != null
            ? Round2.apply(ht.multiply(tauxTva).divide(new BigDecimal("100"), 10, RoundingMode.HALF_UP))
            : null;
        BigDecimal ttc = (ht != null && tva != null) ? Round2.apply(ht.add(tva)) : null;

        return new CraCopyTarget(
            in.getOrDefault("numero_facture", ""),
            s.client(),
            s.mois(),
            ht,
            tauxTva,
            tva,
            ttc,
            ttc != null ? WordsFr.convert(ttc) : "",
            s.jours(),
            s.taux()
        );
    }

    @Override
    public List<CheckResult> checks(CraCopyTarget t) {
        return List.of(
            t.montant_ht() != null && t.montant_tva() != null && t.montant_ttc() != null
                && t.montant_ht().add(t.montant_tva()).compareTo(t.montant_ttc()) == 0
                ? CheckResult.pass("Total cohérent")
                : CheckResult.fail("Total cohérent", "HT + TVA doit égaler TTC"),
            t.jours() >= 1 && t.jours() <= 23
                ? CheckResult.pass("Jours valides")
                : CheckResult.fail("Jours valides", "Nombre de jours hors de [1, 23]")
        );
    }

    private static BigDecimal overrideAmount(String userInput, BigDecimal fallback) {
        if (userInput != null && !userInput.isBlank()) {
            BigDecimal bd = Numbers.parse(userInput, FR_MA);
            if (bd != null) return bd;
        }
        return fallback;
    }
}
