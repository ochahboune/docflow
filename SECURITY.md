# Politique de sécurité — Docflow

## Signaler une vulnérabilité

Merci de nous aider à garder Docflow sûr pour nos clients.

Envoyez un message chiffré à **security@aryamind.ma** (clé PGP disponible à
`https://aryamind.ma/.well-known/pgp-key.asc`). Décrivez le problème avec
le maximum de détails reproductibles, la version concernée et, si possible,
un PoC minimal. **Ne publiez rien sur un dépôt public ni sur GitHub Issues**
tant que nous n'avons pas confirmé qu'un correctif est disponible.

Nous accusons réception sous **48 heures**.

## Notre engagement

| Gravité (CVSS v3.1) | Patch publié sous |
|:-------------------:|:-----------------:|
| Critique (≥ 9.0)    | **72 heures**     |
| Haute (7.0–8.9)     | 14 jours          |
| Moyenne (4.0–6.9)   | Prochaine version mineure |
| Faible (< 4.0)      | Meilleur effort   |

Un correctif pour une vulnérabilité **critique** suit le circuit "release
sécurité" : version patch immédiate, contourne la fenêtre de gel de fin de
mois (voir `UpdateCheckService`), le fichier `latest.json` marque l'entrée
avec `security: true` pour que la bannière soit visible aux clients qui
ont activé la vérification de mise à jour.

## Versions supportées

Nous publions des correctifs de sécurité pour :

- la **version mineure courante** ;
- la **version mineure précédente** pendant 6 mois après la sortie de la
  nouvelle mineure.

Les versions plus anciennes doivent être mises à niveau — l'installateur
Windows préserve les données et la numérotation.

## Divulgation

Nous publions les correctifs dans les notes de version (`CHANGELOG-fr.md`)
avec **ce qui a été corrigé et les versions affectées**, mais sans détails
d'exploitation tant qu'une majorité significative de clients n'a pas
installé le correctif (en général 30 jours après publication).

Nous créditons le chercheur dans la note de version si vous le souhaitez
(nom + lien).

## Dépendances tierces

Docflow surveille activement :

- **ses dépendances Maven** via OWASP Dependency-Check + Trivy, lancés
  à chaque commit et toutes les nuits (voir `.github/workflows/security-scan.yml`) ;
- **le JRE embarqué et LibreOffice** via un job nocturne qui compare la
  version empaquetée à la dernière mise à jour de maintenance (voir
  `.github/workflows/runtime-check.yml`) et ouvre une GitHub issue
  automatiquement si Docflow est en retard.

Toute suppression d'alerte CVE vit uniquement dans
`scripts/security/suppressions.xml`, avec une raison explicite et une date
d'expiration ; les suppressions expirées **cassent la CI**.
