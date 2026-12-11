package io.docflow.mapping.twosrc;

import java.math.BigDecimal;

public record SourceDto(
    String consultant,           // from PV
    String consultantContrat,    // from contract (checked against consultant)
    String client,
    int jours,
    BigDecimal taux,
    String notes                 // from optional notes slot
) {}
