# change-requests/

Un dossier par client (slug kebab-case). Un fichier par demande, nommé
`<yyyy-mm-dd>-<slug-du-titre>.md`. Le template vit dans `_template.md`.
Le processus officiel est dans [`../docs/change-requests.md`](../docs/change-requests.md).

Pour en ouvrir un : `/change-request <client-slug> "<titre>"`.
Pour tout valider : `scripts/change-requests/validate.sh`.
