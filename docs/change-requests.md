# Docflow — Demandes de changement client

Processus officiel pour tracer toute demande de modification émise par un
client (ajout de mapping, règle métier, mise en page, règle de contrôle…),
depuis l'ouverture jusqu'à la livraison.

Un *change request* (CR) est un fichier markdown versionné sous
`change-requests/<client-slug>/<yyyy-mm-dd>-<slug>.md`. L'absence de CR pour
une modification livrée est une violation du processus : **aucune
modification ne part en production sans CR validé par le client**.

## Cycle de vie

```
DRAFT ─────▶ PROPOSED ─────▶ VALIDATED ─────▶ DELIVERED
                │                 │
                ▼                 ▼
             REJECTED         (abandon rare — préférer DELIVERED + CR
                              correctif que de revenir en arrière)
```

| Statut      | Qui le pose            | Sens                                                                                    |
|-------------|------------------------|-----------------------------------------------------------------------------------------|
| `DRAFT`     | Opérateur Aryamind     | Brouillon interne ; pas encore envoyé au client.                                        |
| `PROPOSED`  | Opérateur              | Envoyé au client pour validation (titre, description, impact, effort).                  |
| `VALIDATED` | Opérateur sur accord   | Le client a validé explicitement (mail, commentaire signé, PV de réunion).              |
| `REJECTED`  | Opérateur sur refus    | Le client a refusé. On garde la trace avec motif + date.                                |
| `DELIVERED` | Opérateur à la release | La modification est en production chez le client. On note la release (`deliveredIn`).   |

## Champs obligatoires (YAML frontmatter)

Chaque CR commence par un bloc `---` qui liste au minimum :

- `id` — identifiant unique au format `CR-YYYY-NNNN`.
- `client` — slug client, identique au nom du dossier parent.
- `title` — phrase courte décrivant la demande.
- `requester` — nom du demandeur (contact client, ou opérateur si demande interne).
- `createdAt` — date d'ouverture, format `YYYY-MM-DD`.
- `status` — un des statuts ci-dessus.

Champs conditionnels :

- `status: VALIDATED` ou `DELIVERED` → `validatedBy` + `validatedOn` sont obligatoires.
- `status: DELIVERED` → en plus, `deliveredIn` (tag de release) + `deliveredOn`.
- `status: REJECTED` → `rejectedOn` + `rejectedReason`.

## Corps obligatoire

Trois sections markdown obligatoires, dans cet ordre :

- `## Description` — ce que le client veut, avec les exemples concrets si nécessaire.
- `## Impact` — ce qui change côté métier, données, interface, licences.
- `## Effort` — estimation grossière (heures / jours) + risques identifiés.

Tout CR peut ajouter des sections libres (`## Discussion`, `## Décision`,
`## Références`…) après ces trois-là.

## Validation par le client

La validation se fait **par écrit**. Trois formats acceptés, par ordre de
préférence :

1. Un mail du client disant « je valide le CR *<id>* du *<date>* » — archivé
   dans `change-requests/<client>/mails/<id>.eml` (ou en PJ sur le CR).
2. Un commentaire signé sur la PR correspondante.
3. Une mention dans un PV de réunion signé (PDF archivé à côté du CR).

Dans tous les cas, le CR est mis à jour par l'opérateur :

```yaml
status: VALIDATED
validatedBy: "Mme Exemple, DAF Acme Démo SARL"
validatedOn: 2026-12-11
```

## Livraison

À la release qui livre le CR :

```yaml
status: DELIVERED
deliveredIn: v1.0.3
deliveredOn: 2026-12-18
```

La ligne « Delivered » apparaît alors dans le `CHANGELOG-fr.md` du module
concerné, référencée par son `id`.

## Script de validation

`scripts/change-requests/validate.sh` vérifie tous les CR du dépôt. Il
tourne dans le CI sur chaque push + PR ; une erreur bloque le merge.

```bash
# Valider localement avant de pousser :
./scripts/change-requests/validate.sh

# Tester l'outil lui-même (fixtures RED → GREEN) :
./scripts/change-requests/validate.sh --self-test
```

## Ouvrir un CR

Le slash command `/change-request <client-slug> <titre…>` scaffold un
nouveau fichier avec le bon chemin, l'id suivant et le template rempli.
Voir `.claude/commands/change-request.md`.
