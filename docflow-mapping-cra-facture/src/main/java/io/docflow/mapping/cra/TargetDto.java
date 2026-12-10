package io.docflow.mapping.cra;

import io.docflow.api.*;

import java.math.BigDecimal;

public record TargetDto(
    @Label("Numéro facture") @Sequence(format = "FAC-{yyyy}-{seq:4}")
    String numero_facture,

    @Label("Date de facturation") @Input(defaultValue = "")
    String date_facture,

    @Label("Client") @FromSource
    String client,

    @Label("Période") @FromSource
    String mois,

    @Label("Nombre de jours") @FromSource @Format("#0")
    int jours,

    @Label("Taux journalier") @FromSource @Format("#,##0.00 DH")
    BigDecimal taux,

    @Label("TVA (%)") @Input(defaultValue = "20") @Format("#0")
    BigDecimal taux_tva,

    @Label("Montant HT") @Computed @Format("#,##0.00 DH")
    BigDecimal montant_ht,

    @Label("Montant TVA") @Computed @Format("#,##0.00 DH")
    BigDecimal montant_tva,

    @Label("Montant TTC") @Computed @Format("#,##0.00 DH")
    BigDecimal montant_ttc,

    @Label("Montant en lettres") @Computed
    String montant_en_lettres
) {}
