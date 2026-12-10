package io.docflow.mapping.chain;

import io.docflow.api.*;
import io.docflow.api.doc.SourceDocument;
import io.docflow.api.fx.NextMonth;
import io.docflow.api.parse.Dates;
import io.docflow.api.parse.Numbers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Previous invoice → next-month invoice (same amounts, +1 month, incremented number).
 */
public final class InvoiceChainMapping implements Mapping<InvoiceChainMapping.Src, InvoiceChainMapping.Tgt> {

    @Override public String id()       { return "invoice-chain"; }
    @Override public String name()     { return "Facture → facture du mois suivant"; }
    @Override public String template() { return "templates/facture.docx"; }

    public record Src(String numero, LocalDate date, String client, BigDecimal ht, BigDecimal ttc) {}

    public record Tgt(
        @Label("Numéro précédent") @FromSource          String numero_precedent,
        @Label("Date précédente")  @FromSource          String date_precedente,
        @Label("Client")           @FromSource          String client,
        @Label("Nouveau numéro")   @Sequence(format = "FAC-{yyyy}-{seq:4}") String numero_facture,
        @Label("Nouvelle date")    @Computed            String date_facture,
        @Label("Montant HT")       @FromSource @Format("#,##0.00 DH") BigDecimal montant_ht,
        @Label("Montant TTC")      @FromSource @Format("#,##0.00 DH") BigDecimal montant_ttc
    ) {}

    @Override
    public Src read(SourceDocument a) {
        String numero = a.valueAfter("Numéro").or(() -> a.valueAfter("Facture"))
            .orElseThrow(() -> new IllegalArgumentException("Numéro de facture : introuvable dans le document A"));
        LocalDate date = a.valueAfter("Date").flatMap(s -> Dates.parse(s.trim(), Locale.forLanguageTag("fr-MA")))
            .orElseThrow(() -> new IllegalArgumentException("Date : introuvable dans le document A"));
        String client = a.valueAfter("Client").orElse("");
        BigDecimal ht  = a.valueAfter("Montant HT").map(a::numberIn).orElse(BigDecimal.ZERO);
        BigDecimal ttc = a.valueAfter("Montant TTC").map(a::numberIn).orElse(BigDecimal.ZERO);
        return new Src(numero.trim(), date, client.trim(), ht, ttc);
    }

    @Override
    public Tgt map(Src s, Inputs in) {
        LocalDate nextDate = NextMonth.of(s.date());
        return new Tgt(
            s.numero(),
            s.date().format(DateTimeFormatter.ofPattern("dd/MM/yyyy")),
            s.client(),
            in.getOrDefault("numero_facture", ""),
            nextDate.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")),
            s.ht(),
            s.ttc()
        );
    }

    @Override
    public List<CheckResult> checks(Tgt t) {
        return List.of(
            t.montant_ht() != null && t.montant_ttc() != null
                && t.montant_ht().compareTo(BigDecimal.ZERO) > 0
                ? CheckResult.pass("montants_presents")
                : CheckResult.fail("montants_presents", "HT/TTC manquants dans la facture précédente")
        );
    }
}
