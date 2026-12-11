---
id: CR-2026-0001
client: atlas-sarl
title: Ajouter un mapping Devis → CRA-Facture pour le flux journalier
requester: "Mme Dupont, DAF Atlas Conseil"
createdAt: 2026-12-11
status: DELIVERED
validatedBy: "Mme Dupont, DAF Atlas Conseil (mail du 10/12)"
validatedOn: 2026-12-10
deliveredIn: v1.0.1
deliveredOn: 2026-12-11
---

## Description

Atlas Conseil souhaite émettre un CRA puis la facture associée en une seule
opération à partir du PV mensuel. Le flux actuel oblige à saisir deux fois
les mêmes informations (client, période, taux). La demande : enchaîner
automatiquement le mapping `cra-copy` → `cra-facture` dans le même écran
UI, avec un seul upload PDF.

## Impact

- Fonctionnel : nouveau bouton « Chaîner » dans l'UI, visible uniquement
  quand les deux mappings sont présents en licence.
- Données : un seul dossier dans la table `documents`, avec `inputs_json`
  qui mémorise la chaîne utilisée.
- Licence : réutilise les deux mappings déjà autorisés (`cra-copy`,
  `cra-facture`) ; pas de nouveau champ licence.
- Documentation : ajouter une capture d'écran dans `GUIDE.pdf` section 3.4.

## Effort

~4 h côté engine (enchaînement + UI), 1 h côté test, 30 min doc.
Pas de dépendance externe ; aucun risque régression — chaque mapping
reste utilisable séparément.

## Références

- Mail client du 10/12/2026 archivé dans `mails/CR-2026-0001.eml`.
- Release `v1.0.1` (pose du changelog + tag signé).
