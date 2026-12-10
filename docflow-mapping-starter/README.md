# docflow-mapping-starter

Template pour créer un module de transformation **docflow**.

## 10 étapes — de 2 documents à un module qui tourne

1. Copie ce dossier sous un nouveau nom, p.ex. `docflow-mapping-ma-facture/`.
2. Dépose ton document source A dans `in/A_exemple.(docx|pdf)`.
3. Dépose ton modèle Word (avec `{{tags}}`) dans `out/template.docx` et une copie remplie dans `out/B_exemple.docx`.
4. Renomme le package Java : `com.example.mapping` → ton package.
5. Ouvre `SourceDto.java` et déclare les valeurs que tu lis dans A.
6. Ouvre `TargetDto.java` et déclare tes champs cibles, annotés avec
   `@Label`, `@Input` / `@FromSource` / `@Computed` / `@Hidden` / `@Sequence`,
   et optionnellement `@Format` (ex : `"#,##0.00 DH"`, `"dd/MM/yyyy"`).
7. Implémente `MyMapping.read(doc)` (extraction), `map(s, in)` (règles),
   `checks(t)` (vérifications métier), et pointe `template()` vers
   `templates/<ton-template>.docx`.
8. Mets ta classe dans `META-INF/services/io.docflow.api.Mapping`.
9. Dans `MappingTest.java`, lance `DocflowAssertions.assertMatches(t, B, tpl)`
   pour vérifier que le DOCX généré est identique à `B_exemple.docx` champ
   par champ.
10. `mvn package` → le jar sort dans `target/`, à déposer dans `mappings\`
    puis **Recharger les modules** dans la zone système Docflow.

## Dépendance

Ce module dépend uniquement de `io.docflow:docflow-api:1.0.0` (portée `provided`).
