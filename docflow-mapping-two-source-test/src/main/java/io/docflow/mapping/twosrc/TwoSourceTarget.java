package io.docflow.mapping.twosrc;

import io.docflow.api.*;
import java.math.BigDecimal;

/** Hand-written target record (no codegen for this tiny test module). */
public record TwoSourceTarget(
    @Label("Numéro") @Sequence(format = "TS-{yyyy}-{seq:3}") String numero,
    @Label("Client")     @FromSource                           String client,
    @Label("Consultant") @FromSource                           String consultant,
    @Label("Jours")      @FromSource                           int jours,
    @Label("Taux")       @FromSource                           BigDecimal taux,
    @Label("Montant HT") @Computed                             BigDecimal montant_ht,
    @Label("Notes")      @FromSource                           String notes
) {}
