package io.docflow.mapping.twosrc;

import io.docflow.api.*;
import io.docflow.api.doc.SourceDocument;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Minimal multi-source mapping used as a regression fixture.
 *
 * <ul>
 *   <li>{@code pv}      — PV mensuel (required)</li>
 *   <li>{@code contrat} — contrat cadre (required)</li>
 *   <li>{@code notes}   — notes libres (optional)</li>
 * </ul>
 */
public final class TwoSourceMapping implements Mapping<SourceDto, TwoSourceTarget> {

    @Override public String id()       { return "two-source"; }
    @Override public String name()     { return "Two-Source Test"; }
    @Override public String template() { return "templates/two-source.docx"; }

    @Override
    public List<SourceRole> sources() {
        return List.of(
            new SourceRole("pv",      "PV",      true),
            new SourceRole("contrat", "Contrat", true),
            new SourceRole("notes",   "Notes",   false)
        );
    }

    @Override
    public SourceDto read(Sources sources) {
        SourceDocument pv      = sources.get("pv").orElseThrow();
        SourceDocument contrat = sources.get("contrat").orElseThrow();
        String consultant     = pv.valueAfter("Consultant").orElse("").trim();
        String contratConsult = contrat.valueAfter("Consultant").orElse("").trim();
        int jours = pv.valueAfter("Jours").map(pv::numberIn)
            .map(BigDecimal::intValueExact).orElse(0);
        BigDecimal taux = contrat.valueAfter("Taux journalier")
            .map(contrat::numberIn).orElse(BigDecimal.ZERO);
        String client = contrat.valueAfter("Client").orElse("").trim();
        String notes = sources.get("notes")
            .flatMap(nd -> nd.valueAfter("Note")).orElse("");
        return new SourceDto(consultant, contratConsult, client, jours, taux, notes);
    }

    @Override
    public SourceDto read(SourceDocument a) {
        throw new UnsupportedOperationException(
            "two-source mapping: use read(Sources) — requires pv + contrat slots");
    }

    @Override
    public Map<String, String> fieldErrors(Sources sources) {
        Map<String, String> errs = new LinkedHashMap<>();
        var pv      = sources.get("pv");
        var contrat = sources.get("contrat");
        if (pv.isEmpty())
            errs.put("consultant", "Consultant : introuvable dans PV");
        else {
            String c = pv.get().valueAfter("Consultant").orElse("").trim();
            if (c.isEmpty()) errs.put("consultant", "Consultant : introuvable dans PV");
            if (pv.get().valueAfter("Jours").isEmpty())
                errs.put("jours", "Jours : introuvable dans PV");
        }
        if (contrat.isEmpty()) {
            errs.put("client", "Client : introuvable dans Contrat");
            errs.put("taux",   "Taux journalier : introuvable dans Contrat");
        } else {
            if (contrat.get().valueAfter("Client").map(String::trim).filter(s -> !s.isEmpty()).isEmpty())
                errs.put("client", "Client : introuvable dans Contrat");
            if (contrat.get().valueAfter("Taux journalier").isEmpty())
                errs.put("taux", "Taux journalier : introuvable dans Contrat");
        }
        return errs;
    }

    @Override
    public TwoSourceTarget map(SourceDto s, Inputs in) {
        BigDecimal ht = BigDecimal.valueOf(s.jours()).multiply(s.taux());
        // Cross-source consistency: PV and contract must name the SAME
        // consultant. If they disagree, blank the consultant field so
        // `checks()` trips loudly instead of silently producing a doc with
        // mismatched identity.
        String consultant = s.consultant();
        if (!s.consultantContrat().isBlank()
                && !normalise(s.consultant()).equals(normalise(s.consultantContrat()))) {
            consultant = "";    // trips "Consultant cohérent" check
        }
        return new TwoSourceTarget(
            in.getOrDefault("numero", ""),
            s.client(),
            consultant,
            s.jours(),
            s.taux(),
            ht,
            s.notes()
        );
    }

    private static String normalise(String s) {
        return s == null ? "" : s.trim().toLowerCase().replaceAll("\\s+", " ");
    }

    @Override
    public List<CheckResult> checks(TwoSourceTarget t) {
        return List.of(
            t.jours() > 0
                ? CheckResult.pass("Jours renseignés")
                : CheckResult.fail("Jours renseignés", "Aucun jour sur le PV"),
            t.taux() != null && t.taux().compareTo(BigDecimal.ZERO) > 0
                ? CheckResult.pass("Taux positif")
                : CheckResult.fail("Taux positif", "Taux absent du contrat"),
            t.client() != null && !t.client().isBlank()
                ? CheckResult.pass("Client renseigné")
                : CheckResult.fail("Client renseigné", "Client absent du contrat"),
            // Cross-source consistency: consultant on the PV must match the
            // consultant named in the contract. This is the key invariant of
            // a multi-source mapping — one slot contradicting another means
            // the paired documents don't belong to the same mission.
            consultantMatches(t)
                ? CheckResult.pass("Consultant cohérent PV ↔ Contrat")
                : CheckResult.fail("Consultant cohérent PV ↔ Contrat",
                    "Le nom du consultant diffère entre le PV et le contrat")
        );
    }

    private boolean consultantMatches(TwoSourceTarget t) {
        // The record only carries ONE consultant field (populated from PV in map()).
        // The contract's consultant is stashed on the DTO (consultantContrat).
        // Since checks() receives only the target, we rely on map() having
        // already enforced the match: when they differ, map() blanks `consultant`.
        // (See TwoSourceMapping.map(): consultant == pv.consultant only if
        // normalised equal to contract's consultant; else null-out so the check
        // trips alongside "Consultant renseigné".)
        return t.consultant() != null && !t.consultant().isBlank();
    }
}
