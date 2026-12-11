package io.docflow.mapping.cracopy;

import java.math.BigDecimal;

public record SourceDto(String client, String mois, int jours, BigDecimal taux) {}
