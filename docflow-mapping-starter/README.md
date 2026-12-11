# docflow-mapping-starter

Template pour créer un module de transformation **docflow**. Le record cible
est **généré** à partir du Word : tu ne l'écris plus à la main.

## 4 étapes — du Word au module qui tourne

1. **Tag le Word.** Dans `out/template.docx` remplace chaque valeur variable par
   `{{nom_snake_case}}` — par exemple `Facture n° : {{numero_facture}}`,
   `Total HT : {{montant_ht}} DH`. Mets une copie remplie avec un vrai exemple
   dans `out/B_exemple.docx` : mêmes runs, mêmes styles, seules les valeurs
   diffèrent. Les étiquettes (texte avant la valeur), les types (`int`,
   `BigDecimal`, date, pourcentage, séquence…) et les formats (`#,##0.00`,
   `dd/MM/yyyy`, …) sont **inférés** depuis B. Corrige le rôle d'un tag dans
   `src/main/resources/module.properties` si l'inférence se trompe
   (p.ex. `taux_tva=input,20`).
2. **`mvn compile`.** Le plugin `docflow:generate` écrit
   `target/generated-sources/docflow/<package>/<Module>Target.java` — un record
   Java annoté, `@Label` + `@FromSource` / `@Input` / `@Computed` / `@Sequence`
   + `@Format`. **Ne modifie jamais ce fichier à la main** : il est regénéré
   à chaque build.
3. **Écris `map()`** dans `MyMapping.java`. Le constructeur canonique du record
   te force à fournir une valeur pour **chaque** tag — si tu en oublies un,
   c'est une erreur de compilation qui te nomme le champ manquant. Tu écris
   aussi `read(SourceDocument)` (ce que tu extrais de A), `checks(t)` (tes
   règles métier), et tu pointes `template()` vers `templates/<ton-template>.docx`.
4. **`mvn test`.** Le test par défaut exécute `map()` avec les inputs de B et
   compare le DOCX rendu à `B_exemple.docx` : s'il manque une valeur ou si un
   format diffère, le test échoue en nommant le champ. Quand tout passe, le
   jar sort dans `target/` — à déposer dans `mappings\` puis
   **Recharger les modules** dans la zone système Docflow.

## Rôles inférés

| Détection sur B                                     | Rôle appliqué |
| --------------------------------------------------- | --- |
| Valeur de forme `XXX-YYYY-NNNNN` (`FAC-2026-0001`)  | `@Sequence` (format auto) |
| Tag en `montant_*`, `total_*`, `*_ht`, `*_ttc`, `*_tva` (sauf `taux_tva`), `*_en_lettres` | `@Computed` |
| Tag `taux_tva` / `tva` / `pourcentage_*` + valeur en `%` | `@Input` (défaut depuis B) |
| Valeur date `dd/MM/yyyy`                            | `@Input(defaultValue="today")`, `@Format("dd/MM/yyyy")` |
| Sinon                                               | `@FromSource` (prérempli depuis A, éditable) |

Tout rôle peut être **écrasé** dans `module.properties` — voir le fichier
template dans ce dossier.

## Dépendances

- `io.docflow:docflow-api:1.0.0` (provided)
- `io.docflow:docflow-codegen-maven-plugin:1.0.0` (plugin, generate-sources)
