package io.docflow.mapping.welinkcrafacture;

/** Valeurs lues depuis le PV de réception (A). */
public record SourceDto(
    String consultant,
    String client_final,
    String techno,
    String periode,
    int jours
) {}
