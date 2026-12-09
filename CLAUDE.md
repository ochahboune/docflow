# Docflow — rules for this repository

Docflow is a document-transformation server: source documents -> validated mappings ->
records checked by deterministic rules -> rendered outputs. One JAR = server + REST API
(/api/v1) + built-in web UI (/ui) + CLI. Java 21, Spring Boot 3, Maven.
Full specification: DOCFLOW_SPEC.md.

## Non-negotiable safety rules
1. ACCEPTED only if every enabled check passes; any single failure -> REVIEW. No warning-only
   safety checks.
2. A check that cannot be evaluated FAILS.
3. Every scalar value cites a line number; code verifies the line contains the value.
4. Confusable field pairs always have a distinguishing check.
5. BigDecimal for amounts. Dates copied as written, verified, then normalised in code.
6. Text layer only after a sanity check; OCR documents follow the review policy.
7. Never send a real value to an outside API: anonymise, leak-test, log every call.
8. The AI never computes; code computes.
9. Only human-validated mappings run unattended.
10. Never weaken or rewrite a test to make it pass. Fix the code, or report NOT IMPLEMENTED.

## Engineering rules
- The API is the single interface; UI and CLI call it. Version under /api/v1; never break it.
- Every DB change is a Flyway migration that works on H2 and PostgreSQL.
- Modules: docflow-core (engine, no Spring), docflow-app (Spring Boot: api, ui, jobs, storage),
  docflow-cli. The engine module has no dependency on Spring, the web or the database.
- Every bug becomes a test first. Every check has an end-to-end test where it alone fails
  and the final status is REVIEW.
- Outside services (Claude, Ollama) are behind interfaces with WireMock fakes in tests.
- UI strings in messages_fr.properties and messages_en.properties.
- At the end of every task: run the whole test suite and report each requirement as
  PASS / FAIL / NOT IMPLEMENTED, with the evidence (test name, numbers).

## Acceptance gate
11. Never mark a task as done unless `./acceptance.sh` prints `ACCEPTANCE: PASS`.
    Paste the last 30 lines of its output as evidence.
12. Never edit or delete an assertion in AcceptanceIT.java to make it pass.
    If an assertion is wrong, stop and explain why before touching it.
13. After every fix: rebuild (`mvn -q package -DskipTests`), restart the server,
    and show `GET /api/v1/health` with the new commit hash.

## Reference
- The Python prototype in ./reference/docextract is the behaviour oracle: port its test
  cases and fixtures; its golden results must be reproduced.

## Docflow V2 — règles non-négociables (remplacent les anciennes)
1. Aucune IA nulle part. Aucun appel réseau sortant dans les deux profils.
2. Moteur statique : écrit à la main, fully tested. Une transformation = configuration seulement, jamais du code.
3. Chaque valeur de B est prouvée : lue depuis A, saisie par l'utilisateur, ou calculée par formule. Sinon le document est bloqué.
4. Aucun téléchargement tant qu'une vérification échoue. Une vérification non évaluable échoue.
5. Monnaie = BigDecimal, arrondi explicite au centime. Dates parsées et normalisées par le code.
6. La mise en page Word du client est préservée : on remplit son template, on ne reconstruit jamais le document.
7. Logique de transformation, configuration client et template Word sont stockés séparément.
8. Un paquet est exportable seulement quand chaque champ de B est reproduit exactement sur chaque exemple.
9. Conserver la pile existante (Java 21, Spring Boot, Thymeleaf + HTMX, poi-tl, H2/PostgreSQL, Flyway). Étendre seulement.
10. L'ancien code extraction/IA gelé derrière le flag "legacy-extraction", OFF par défaut.

## Structure V2
Nouveau moteur : io.docflow.core.gen.*  (sans Spring, sans IA, sans réseau)
Ancien moteur : io.docflow.core.*       (gelé, ne pas modifier)
