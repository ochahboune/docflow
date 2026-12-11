---
id: CR-YYYY-NNNN
client: client-slug
title: Phrase courte — ce que veut le client
requester: Nom contact client
createdAt: YYYY-MM-DD
status: DRAFT
# Remplir ces champs quand le statut change :
# validatedBy: "Nom, fonction"
# validatedOn: YYYY-MM-DD
# deliveredIn: vX.Y.Z
# deliveredOn: YYYY-MM-DD
# rejectedOn: YYYY-MM-DD
# rejectedReason: "motif court"
---

## Description

Ce que le client demande, avec exemples concrets si utile (extrait de doc,
règle métier, cas particulier).

## Impact

Ce qui change côté :
- fonctionnel (règle, UI, génération)
- données (nouveau champ, nouveau contrôle, migration)
- licence (nouveau mapping à autoriser via `add-mapping`)
- documentation (CHANGELOG-fr, FAQ, GUIDE.pdf)

## Effort

Estimation grossière (heures ou jours) + risques identifiés +
dépendances (autre CR, autre module, mise à jour runtime…).

<!--
Sections libres possibles après celles-ci :
## Discussion
## Décision
## Références
-->
