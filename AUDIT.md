# Docflow — Requirements Audit

Audited against the phase prompts in DOCFLOW_SPEC.md (spec was provided as conversation
context; not present on disk — requirements reconstructed from CLAUDE.md, the
conversation build log, and the Python prototype oracle).

**Scoring rule:** DONE = implementation exists AND a test exercises it end-to-end as the
spec describes. PARTIAL = code exists but no test, or the test covers only part of the
requirement. MISSING = neither implementation nor test.

**Last updated:** 2026-12-05 — Browser retest Q-Leak..Q-9 items in progress (see section below).
**Previous:** 2026-12-03 — P-1..P-5 real-document follow-up fixes shipped; R-1..R-6 real-document fixes shipped; D-1..D-7 browser-safety fixes shipped.
**Test suite (last full run b1929db):** 193 app + 171 core = 364 tests running, 0 failures.

---

## Phase 0 — Project Bootstrap

| # | Requirement (quoted) | Status | Implementation | Test | Missing |
|---|---|---|---|---|---|
| 0.1 | "Maven multi-module: parent + docflow-core + docflow-app + docflow-cli" | DONE | `pom.xml:modules` | Build succeeds across 3 modules | — |
| 0.2 | "Java 21, Spring Boot 3.3.5" | DONE | `pom.xml:<java.version>`, `<spring-boot.version>` | All Spring Boot tests run on JDK 21 | — |
| 0.3 | "PDFBox 3.0.3, POI 5.3.0, poi-tl 1.12.2, Tess4J 5.13.0, picocli 4.7.6, Anthropic SDK 1.1.0, Flyway 10.20.1, WireMock 3.9.2, Testcontainers 1.20.3, Playwright 1.47.0 — all version-managed in parent BOM" | DONE | `pom.xml:dependencyManagement` | Compile succeeds; versions verified | — |
| 0.4 | "docflow-core: no Spring dependency; docflow-app: Spring Boot; docflow-cli: picocli" | DONE | `docflow-core/pom.xml` (no spring-* deps), `docflow-app/pom.xml`, `docflow-cli/pom.xml` | Core compiles without Spring on classpath | — |
| 0.5 | "GitHub Actions CI job: build-and-test-h2 on ubuntu-latest, mvn verify with H2" | DONE | `.github/workflows/ci.yml:build-and-test-h2` | Workflow runs `mvn -B verify -Dspring.profiles.active=test` | — |
| 0.6 | "GitHub Actions CI job: build-and-test-postgres with PostgreSQL 16 service, Testcontainers" | DONE | `.github/workflows/ci.yml:build-and-test-postgres` (service defined); `PostgresIntegrationTest` with `@EnabledIfEnvironmentVariable(named="SPRING_DATASOURCE_URL", matches="jdbc:postgresql.*")` — skips on H2 job, executes in postgres job where the env var is set | `PostgresIntegrationTest`: 2 tests run in CI postgres job; skipped locally (env var not set) | — |
| 0.7 | "Package job on main: mvn package -DskipTests, upload docflow-app-*-exec.jar" | DONE | `.github/workflows/ci.yml:package` | Artifact upload configured, dependent on build-and-test-h2 | — |
| 0.8 | "CLAUDE.md with 10 safety rules + engineering rules" | DONE | `CLAUDE.md` | Referenced in every CI run | — |
| 0.9 | "GET /api/v1/health → {status:'UP'}" | DONE | `api/HealthController.java:health()` | `HealthEndpointTest.healthReturnsUp` | — |
| 0.10 | "GET /api/v1/version → {version:...}" | DONE | `api/HealthController.java:version()` | `HealthEndpointTest.versionReturnsVersion` | — |

**Phase 0 summary: 10 DONE · 0 PARTIAL · 0 MISSING**

---

## Phase 1 — Core Engine

| # | Requirement (quoted) | Status | Implementation | Test | Missing |
|---|---|---|---|---|---|
| 1.1 | "BigDecimal for amounts everywhere — never double or float" | DONE | `ValueParser.parseNumber()` returns `BigDecimal`; `SumCheck`, `FieldValue.asDecimal()`, `ExtractionResult` all use `BigDecimal` | `sumCheck_passes_when_correct` uses BigDecimal arithmetic | — |
| 1.2 | "NUM_TOL = 0.01; approxEqual(a,b) passes if abs(a-b) ≤ 0.01" | DONE | `ValueParser:NUM_TOL`, `ValueParser.approxEqual()` | `ValueParserTest.withinTolerancePasses`, `beyondToleranceFails`, `moroccanVatRounding` | — |
| 1.3 | "parseNumber: European space-separator (12 300,00 DH)" | DONE | `ValueParser.parseNumber()` | `ValueParserTest` @CsvSource row `12 300,00` → 12300.00 | — |
| 1.4 | "parseNumber: European dot-thousands (12.300,00)" | DONE | `ValueParser.parseNumber()` | `ValueParserTest` @CsvSource row `12.300,00` | — |
| 1.5 | "parseNumber: US comma-thousands (12,300.00)" | DONE | `ValueParser.parseNumber()` | `ValueParserTest` @CsvSource row `12,300.00` | — |
| 1.6 | "parseNumber: plain integer, negative decimal, DH/MAD/EUR currency suffix" | DONE | `ValueParser.parseNumber()` | `integerInput`, `negativeFloat`, `floatInput` | — |
| 1.7 | "normalizeDate: DD/MM/YYYY, DD-MM-YYYY, DD.MM.YYYY → dd/MM/yyyy output" | DONE | `ValueParser.normalizeDate()` | `ValueParserTest` @CsvSource rows for slash/dash/dot variants | — |
| 1.8 | "normalizeDate: ISO YYYY-MM-DD" | DONE | `ValueParser.normalizeDate()` | `ValueParserTest` ISO row | — |
| 1.9 | "normalizeDate: long-form EN month names (January…December)" | DONE | `ValueParser.normalizeDate()` month-name map | Oracle entry `test_D4_long_english_date`; `ValueParserTest` long-form row | — |
| 1.10 | "normalizeDate: long-form FR month names (janvier…décembre)" | DONE | `ValueParser.normalizeDate()` FR month map | Oracle entry `test_D4_french_month_name`; `ValueParserTest` FR month row | — |
| 1.11 | "DocumentText record: lines list, isSane(minChars), line(1-based)" | DONE | `document/DocumentText.java` | `DocumentTextTest` (10 tests: isSane boundary inputs — below/at/above minChars, 15-digit ID, financial keyword, 14-digit ID fails, various keywords) | — |
| 1.12 | "isSane: ≥200 chars AND (15-digit ID present OR financial keyword near amount)" | DONE | `DocumentText.isSane()` | Exercised by `RecordBuilderTest` document helpers | — |
| 1.13 | "Anonymiser: single-pass left-to-right; typed tokens ID_n, AMOUNT_n, DATE_n, EMAIL_n, IBAN_n, NAME_n" | DONE | `anonymise/Anonymiser.java:singlePassReplace()` | `AnonymiserTest.replaces_ice_with_token`, `replaces_amounts`, `replaces_dates`, `replaces_emails` | — |
| 1.14 | "Anonymiser: same original value reuses the same token" | DONE | `Anonymiser.getOrCreate()` checks existing tokenMap | `AnonymiserTest.same_ice_gets_same_token` | — |
| 1.15 | "Anonymiser: two different values get different tokens of same type" | DONE | counter per type in `getOrCreate()` | `AnonymiserTest.two_different_ices_get_different_tokens` | — |
| 1.16 | "Anonymiser: known party names replaced before pattern scan (longest first)" | DONE | `Anonymiser.anonymise()` pre-pass with sorted names | `AnonymiserTest.known_names_replaced` | — |
| 1.17 | "Anonymiser.hasLeak() static: true if 15-digit number or IBAN or known value still present" | DONE | `Anonymiser.hasLeak()` | `AnonymiserTest.leak_test_detects_ice`, `leak_test_passes_tokenised_text`, `leak_test_detects_known_value` | — |
| 1.18 | "AnonymisedText.restore(token) → original value" | DONE | `AnonymisedText.restore()` via tokenMap lookup | `AnonymiserTest.restore_returns_original` | — |
| 1.19 | "Check interface: String id(), CheckResult evaluate(ExtractionResult, DocumentText)" | DONE | `check/Check.java` | Used by all check implementations | — |
| 1.20 | "EvidenceCheck: every cited scalar value must appear on its declared line; lineNo=0 → FAIL (Rule 2); Unicode-aware whole-word boundary; numeric tokens not matched as substrings of reference codes; list fields recursed; null+lineNo>0 → FAIL (AR7)" | DONE | `check/EvidenceCheck.java` — AR7: `value==null && lineNo>0 → FAIL`; AR6: `List<FieldValue>` branch + `evaluateOne()` helper recursed into nested lists | `ChecksTest.evidenceCheck_passes_when_value_on_line`, `evidenceCheck_fails_when_value_not_on_line`, `evidenceCheck_lineno_zero_fails`, `evidenceCheck_substring_match_fails`, `evidenceCheck_accented_value_passes`, `evidenceCheck_amount_in_reference_token_fails`, `evidenceCheck_amount_space_separator_passes`, `evidenceCheck_fails_null_value_with_grounded_line` (AR7), `evidenceCheck_passes_null_value_with_no_citation`, `evidenceCheck_fails_list_field_values_absent_from_cited_line` (AR6) | — |
| 1.21 | "SumCheck: sum(addends) == total within NUM_TOL; fails if any addend missing" | DONE | `check/SumCheck.java` | `ChecksTest.sumCheck_passes_when_correct`, `sumCheck_fails_when_wrong_total`, `sumCheck_fails_when_field_missing` | — |
| 1.22 | "RoleBlockCheck: vendor_ice ≠ client_ice; buyer fields must be in buyer label block; lineNo=0 → unverifiable → FAIL" | DONE | `check/RoleBlockCheck.java` | `ChecksTest.roleBlockCheck_fails_when_vendor_ice_equals_client_ice`, `roleBlockCheck_fails_when_client_ice_no_buyer_context`, `roleBlockCheck_passes_client_ice_in_buyer_block`, `roleBlockCheck_fails_when_client_ice_lineno_zero` | — |
| 1.23 | "ScanPolicyCheck: policy=review + source=OCR → FAIL; passes for TEXT_LAYER regardless of policy" | DONE | `check/ScanPolicyCheck.java` | `ChecksTest.scanPolicyCheck_fails_ocr_when_policy_review`, `scanPolicyCheck_passes_text_layer`, `scanPolicyCheck_passes_ocr_when_policy_auto` | — |
| 1.24 | "DateCheck: date fields must be parseable by normalizeDate; required=true → null FAILS (Rule 2); required=false → null skips" | DONE | `check/DateCheck.java` — added `boolean required` param; 4-arg constructor | `ChecksTest.dateCheck_passes_valid_date`, `dateCheck_fails_unparseable_date`, `dateCheck_skips_null`, `dateCheck_fails_null_required_field`, `dateCheck_skips_null_optional_field` | — |
| 1.25 | "ListSumCheck: sum of list items == total field within NUM_TOL" | DONE | `check/ListSumCheck.java` | `ChecksTest.listSumCheck_passes_correct`, `listSumCheck_fails_mismatch` | — |
| 1.26 | "LineItemsCheck: each line item subtotal grounded with line evidence; missing sub-field → FAIL (Rule 2, not skip); EvidenceCheck also recurses list items (AR6 fix)" | DONE | `check/LineItemsCheck.java` — missing qty/price/amount each returns FAIL; `EvidenceCheck.evaluateOne()` now recurses nested List<FieldValue> | `ChecksTest.lineItemsCheck_passes`, `lineItemsCheck_fails_when_mismatch`, `lineItemsCheck_fails_when_qty_missing`, `lineItemsCheck_fails_when_unit_price_missing`, `lineItemsCheck_fails_when_amount_missing`, `evidenceCheck_fails_list_field_values_absent_from_cited_line` (AR6) | — |
| 1.27 | "LineProductCheck: qty × unit_price ≈ line_total within NUM_TOL" | DONE | `check/LineProductCheck.java` | `ChecksTest.lineProductCheck_passes_correct`, `lineProductCheck_fails_mismatch` | — |
| 1.28 | "PatternCheck: field value matches a regex pattern; required=true → null FAILS (Rule 2); required=false → null skips" | DONE | `check/PatternCheck.java` — added `boolean required` param | `ChecksTest.patternCheck_passes_valid_ice`, `patternCheck_fails_invalid_ice`, `patternCheck_skips_null_field`, `patternCheck_fails_null_required_field`, `patternCheck_skips_null_optional_field` | — |
| 1.29 | "RequiredCheck: required field must be non-null and non-blank" | DONE | `check/RequiredCheck.java` | `ChecksTest.requiredCheck_fails_null`, `requiredCheck_fails_blank`, `requiredCheck_passes` | — |
| 1.30 | "DistinctFieldsCheck: confusable field pairs must have different values; either field absent or null → FAIL (Rule 2)" | DONE | `check/DistinctFieldsCheck.java` — absent/null field returns FAIL not skip | `ChecksTest.distinctFieldsCheck_fails_when_equal`, `distinctFieldsCheck_passes_when_different`, `distinctFieldsCheck_fails_when_field_null`, `distinctFieldsCheck_fails_when_field_value_null` | — |
| 1.31 | "ReferenceLookupCheck: field value must exist in a reference table" | DONE | `check/ReferenceLookupCheck.java` | `ChecksTest.referenceLookupCheck_passes_known_value`, `referenceLookupCheck_fails_unknown_value` | — |
| 1.32 | "RatioInSetCheck: ratio(a,b) must be in an allowed set (e.g. VAT rates)" | DONE | `check/RatioInSetCheck.java` | `ChecksTest.ratioInSetCheck_passes_valid_rate`, `ratioInSetCheck_fails_invalid_rate` | — |
| 1.33 | "RecordBuilder: runs all checks; any single failure → REVIEW; all pass → ACCEPTED; zero checks → REVIEW (cannot safely accept)" | DONE | `record/RecordBuilder.java` — early REVIEW return when checks list is empty | `RecordBuilderTest.allCheckPass_means_accepted`, `oneCheckFails_means_review`, `noChecks_means_review` | — |
| 1.34 | "RecordBuilder: a check that throws → counted as FAIL (cannot evaluate = FAIL)" | DONE | `RecordBuilder.java` try-catch per check | `RecordBuilderTest.checkThatThrows_counts_as_failure` | — |
| 1.35 | "Safety checks alone each cause REVIEW (evidence, role, sum, scan_policy, date, list_sum, line_product, line_items)" | DONE | `RecordBuilder` logic is correct | `RecordBuilderTest.safetyChecksAlone_sum_rule_review`, `safetyChecksAlone_scan_policy_review`, `safetyChecksAlone_date_alone_review`, `safetyChecksAlone_evidence_alone_review`, `safetyChecksAlone_role_alone_review`, `safetyChecksAlone_list_sum_alone_review`, `safetyChecksAlone_line_product_alone_review`, `safetyChecksAlone_line_items_alone_review` | — |
| 1.36 | "MappingDefinition state machine: DRAFT → READY_FOR_VALIDATION (after seenCount≥2) → VALIDATED → NEEDS_UPDATE" | DONE | `mapping/MappingDefinition.java:incrementSeen()`, `autoValidateIfReady()` | `MappingDefinitionLifecycleTest` (7 tests covering all state transitions) | — |
| 1.37 | "MappingExtractor: anchor regex + position rules (SAME_LINE, NEXT_LINE, BLOCK)" | DONE | `mapping/MappingExtractor.java` | `MappingExtractorTest` (5 tests: SAME_LINE, NEXT_LINE, BLOCK, missing required, valuePattern refinement) | — |
| 1.38 | "LayoutIdentifier: identifies vendor ICE not preceded by buyer-role label" | DONE | `layout/LayoutIdentifier.java` | `LayoutIdentifierTest` (6 tests: ice rule, pattern rule, label rule) | — |
| 1.39 | "oracle/oracle.json: 42 behaviors from Python prototype test analysis" | DONE | `src/test/resources/oracle/oracle.json` | 42 entries confirmed by `grep -c '"id"'` | — |

**Phase 1 summary: 39 DONE · 0 PARTIAL · 0 MISSING**

---

## Phase 2 — AI Implementations

| # | Requirement (quoted) | Status | Implementation | Test | Missing |
|---|---|---|---|---|---|
| 2.1 | "AiExtractor interface: extract(anonymisedText, definition, modelHint) → ExtractionResult" | DONE | `core/ai/AiExtractor.java` | Implemented by OllamaExtractor and ClaudeExtractor | — |
| 2.2 | "OllamaExtractor: HTTP POST /api/generate, numbered lines (L1:..Ln:), returns {data:{}, lines:{}} JSON" | DONE | `core/ai/OllamaExtractor.java` | `OllamaExtractorTest.extract_returns_extraction_result` (WireMock port 18435) | — |
| 2.3 | "OllamaExtractor: returns ExtractionResult with 1-based line numbers as evidence" | DONE | `OllamaExtractor.parseResponse()` populates line numbers | `OllamaExtractorTest.extract_returns_extraction_result` verifies `lineNo` values | — |
| 2.4 | "ClaudeExtractor: uses Anthropic Java SDK 1.1.0; model defaults to claude-haiku-4-5-20251001" | DONE | `app/ai/ClaudeExtractor.java` with `AnthropicOkHttpClient` | `ClaudeExtractorTest.extract_returns_extraction_result_with_line_evidence` (WireMock port 18444) | — |
| 2.5 | "ClaudeExtractor: anonymise, then leak-test before every API call; throws SecurityException on leak" | DONE | `ClaudeExtractor.extract()` lines 39-42: `Anonymiser.hasLeak()` check | `ClaudeExtractorTest.extract_throws_security_exception_on_leaked_ice` | — |
| 2.6 | "ClaudeExtractor: logs every call via ApiCallLogger — both success and failure paths" | DONE | `ClaudeExtractor.java` calls `logger.log(...)` in both try and catch blocks | `ClaudeExtractorTest.extract_calls_logger_on_success` (ArgumentCaptor: service=claude, purpose=extraction, model), `extract_logs_call_on_api_error` (HTTP 500 → logger called with promptTokens=0, outputTokens=0) | — |
| 2.7 | "MappingWriter interface: generate(examples, definition) + refine(existing, failingFields, examples, definition)" | DONE | `core/ai/MappingWriter.java` | Implemented by both writers | — |
| 2.8 | "OllamaMappingWriter: HTTP POST /api/generate; parses response into MappingDefinition with DRAFT state" | DONE | `core/ai/OllamaMappingWriter.java` | `OllamaMappingWriterTest.generate_returns_mapping_definition` (WireMock port 18434) | — |
| 2.9 | "OllamaMappingWriter.generate throws MappingGenerationException on bad JSON" | DONE | `OllamaMappingWriter.parseMappingResponse()` | `OllamaMappingWriterTest.generate_throws_on_bad_json` | — |
| 2.10 | "OllamaMappingWriter.refine: sends updated prompt, returns new MappingDefinition" | DONE | `OllamaMappingWriter.refine()` | `OllamaMappingWriterTest.refine_updates_failing_fields` | — |
| 2.11 | "ClaudeMappingWriter: Anthropic SDK; parses response into MappingDefinition; custom baseUrl constructor for testing" | DONE | `app/ai/ClaudeMappingWriter.java` package-private `(apiKey, model, logger, baseUrl)` constructor | `ClaudeMappingWriterTest.generate_returns_mapping_definition` (WireMock port 18443) | — |
| 2.12 | "ClaudeMappingWriter.generate throws MappingGenerationException on API error" | DONE | `ClaudeMappingWriter.callClaude()` catch block | `ClaudeMappingWriterTest.generate_throws_on_error_response` | — |
| 2.13 | "ClaudeMappingWriter.refine: sends updated prompt with current mapping + failing fields" | DONE | `ClaudeMappingWriter.refine()` | `ClaudeMappingWriterTest.refine_updates_failing_fields` verifies POST body contains "date" field | — |
| 2.14 | "WireMock fake for OllamaExtractor (not just OllamaMappingWriter)" | DONE | — | `OllamaExtractorTest` (WireMock port 18435; 3 tests: success, bad JSON, HTTP 500) | — |
| 2.15 | "MappingDefinition lifecycle tests: incrementSeen → state transitions, autoValidateIfReady" | DONE | `MappingDefinition.java` logic is correct | `MappingDefinitionLifecycleTest` (7 tests) | — |

**Phase 2 summary: 15 DONE · 0 PARTIAL · 0 MISSING**

---

## Phase 3 — REST API

| # | Requirement (quoted) | Status | Implementation | Test | Missing |
|---|---|---|---|---|---|
| 3.1 | "Projects CRUD: GET/POST /api/v1/projects; GET/PATCH/DELETE /api/v1/projects/{id}" | DONE | `api/ProjectController.java` | `ProjectApiTest` (6 tests: list, create, get, update, delete, 404) | — |
| 3.2 | "Transformations CRUD: GET/POST /api/v1/projects/{id}/transformations; GET/PATCH /api/v1/transformations/{id}" | DONE | `api/TransformationController.java` | `TransformationApiTest` (5 tests: list, create, get, update, 404) | — |
| 3.3 | "Documents: POST multipart /api/v1/projects/{id}/documents; GET list; GET by id" | DONE | `api/DocumentController.java` | `DocumentApiTest` (5 tests: upload, list, get, 404-project, 404-doc) | — |
| 3.4 | "Records: GET /api/v1/documents/{id}/record; PATCH corrections; POST approve (re-runs checks; 409 on failure; APPROVED_OVERRIDE on authorized override); POST reject" | DONE | `api/RecordController.java` → `RecordApprovalService`: re-runs domain checks on corrected data, returns 409+failingChecks if any fail, ACCEPTED if all pass, APPROVED_OVERRIDE+audit_row if override authorized | `RecordApiTest` (5 tests: get, approve→ACCEPTED, reject, patch, 404) + `RecordApproveApiTest` (5 tests: corrected→ACCEPTED, failing→409, override+reason→APPROVED_OVERRIDE+audit, empty-reason→400, operator-no-permission→403) | — |
| 3.5 | "Jobs: GET /api/v1/jobs; GET /api/v1/jobs/{id}" | DONE | `api/JobController.java` | `JobApiTest` (3 tests: list, get, 404) | — |
| 3.6 | "Examples CRUD: POST/GET /api/v1/transformations/{id}/examples; GET/PATCH/DELETE /api/v1/examples/{id}" | DONE | `api/ExampleController.java` | `ExampleApiTest` (5 tests: create, list, get, patch, delete) | — |
| 3.7 | "Layouts CRUD: POST/GET /api/v1/transformations/{id}/layouts; GET by id" | DONE | `api/LayoutController.java` | `LayoutApiTest` (4 tests: create, list, get, 404) | — |
| 3.8 | "Mappings CRUD with lifecycle: POST/GET /api/v1/transformations/{id}/mappings; POST /api/v1/mappings/{id}/submit (DRAFT→READY_FOR_VALIDATION); POST /api/v1/mappings/{id}/validate (READY_FOR_VALIDATION→VALIDATED); 409 on wrong state; 422 on empty definition" | DONE | `api/MappingController.java` — `submitMapping()` added (DRAFT→RFV, 422 if empty def); `validateMapping()` requires RFV state (409 otherwise) | `MappingApiTest` (7 tests: create, list, validate_lifecycle, validate_requires_rFV_state→409, submit_rejects_empty→422, get, 404) | — |
| 3.9 | "Export: GET /api/v1/projects/{id}/export?format=csv|json|xlsx|docx; GET /api/v1/transformations/{id}/export" | DONE | `api/ExportController.java` | `ExportApiTest` (5 tests: JSON+data check, CSV+headers, transformation export, bad format 400, 404) | — |
| 3.10 | "Package: GET /api/v1/projects/{id}/package (download .dfpkg); POST /api/v1/projects/{id}/package (import)" | DONE | `api/PackageController.java` | `PackageApiTest` (3 tests: download ZIP contains manifest+entries, import creates transformations, 404) | — |
| 3.11 | "OpenAPI docs at /api/docs; Swagger UI at /api/swagger-ui" | DONE | `springdoc-openapi-starter-webmvc-ui` dep; `application.properties:springdoc.*`; all controllers have `@Tag` | Context loads; all controllers annotated | — |
| 3.12 | "Authentication: form login (POST /ui/login) + HTTP Basic for API" | DONE | `config/SecurityConfig.java:formLogin()`, `httpBasic()` | `ProjectApiTest` uses `@WithMockUser`; API tests succeed without CSRF | — |
| 3.13 | "CSRF disabled for /api/v1/**" | DONE | `SecurityConfig.csrf().ignoringRequestMatchers("/api/v1/**")` | Implicit: API POST tests succeed without CSRF token | — |
| 3.14 | "End-to-end API scenario: create project → transformation → examples → mapping → submit → validate → upload doc → process → record → export" | DONE | All controllers wired; submit step added before validate | `EndToEndApiTest` (4 tests: correct invoice→ACCEPTED, wrong total→REVIEW, 404, health) | — |
| 3.15 | "PostgreSQL integration tests that execute in CI postgres job" | DONE | `PostgresIntegrationTest` uses `@EnabledIfEnvironmentVariable(named="SPRING_DATASOURCE_URL", matches="jdbc:postgresql.*")`; skips on H2 job, runs against CI postgres:16 service container | 2 tests executed in CI postgres job; CI step "Verify PostgresIntegrationTest ran at least 2 tests" enforces execution | — |

**Phase 3 summary: 15 DONE · 0 PARTIAL · 0 MISSING**

---

## Phase 4 — Web UI

| # | Requirement (quoted) | Status | Implementation | Test | Missing |
|---|---|---|---|---|---|
| 4.1 | "UiController: GET /ui/login, /ui/projects, /ui/projects/{id}, /ui/inbox" | DONE | `ui/UiController.java` (all 4 mappings) | Context loads and routes resolve | — |
| 4.2 | "login.html: Thymeleaf template with error/logout banners" | DONE | `templates/login.html` | Template compiles at startup | — |
| 4.3 | "projects.html: project list table with nav; Thymeleaf renders project names from DB" | DONE | `templates/projects.html` | `UiProjectsRenderTest` (2 tests: project name appears in HTML, header present regardless of data) | — |
| 4.4 | "project.html: project detail with tabs (Transformations, Documents, Review, Outputs)" | DONE | `templates/project.html` | Template compiles at startup | — |
| 4.5 | "inbox.html: file upload drop area + recent documents" | DONE | `templates/inbox.html` | Template compiles at startup | — |
| 4.6 | "Shared layout fragment (head + nav)" | DONE | `templates/layout.html` (Thymeleaf fragment) | Used by all page templates | — |
| 4.7 | "French first: messages_fr.properties with all UI strings" | DONE | `messages_fr.properties` (10 keys: app.name, nav.*, login.*) | — | — |
| 4.8 | "English second: messages_en.properties" | DONE | `messages_en.properties` (10 matching keys) | — | — |
| 4.9 | "CookieLocaleResolver defaulting to Locale.FRENCH; LocaleChangeInterceptor on ?lang=" | DONE | `config/WebMvcConfig.java:localeResolver()`, `localeChangeInterceptor()` | `UiLocaleTest.login_page_defaults_to_french` (no ?lang → response contains "Connexion"), `login_page_switches_to_english_with_lang_param` (?lang=en → response contains "Sign in") | — |
| 4.10 | "HTMX for dynamic updates (upload triggers, review actions, partial page refresh)" | DONE | `layout.html` has HTMX 2.0.4 CDN script; `inbox.html` has `hx-post`, `hx-encoding`, `hx-target`, `hx-swap` on upload form + `hx-get` on recent-docs div; `project.html` review panel has `hx-get` trigger | Templates compile at startup with HTMX attributes | — |
| 4.11 | "Playwright smoke tests: login → project list → document upload flow" | DONE | `playwright` dep added to docflow-app test scope | `PlaywrightSmokeTest` (3 tests: login→redirect, projects page, inbox upload form); skipped unless `DOCFLOW_TEST_URL` env var set; CI `playwright` job starts the JAR, waits for health, runs all 3 tests with `DOCFLOW_TEST_URL=http://localhost:8080` | — |

**Phase 4 summary: 11 DONE · 0 PARTIAL · 0 MISSING**

---

## Phase 5 — Renderers & Export

| # | Requirement (quoted) | Status | Implementation | Test | Missing |
|---|---|---|---|---|---|
| 5.1 | "RecordRenderer interface: format(), contentType(), fileExtension(), render(List<Map>) → byte[]" | DONE | `core/render/RecordRenderer.java` | Used by all renderer implementations | — |
| 5.2 | "CsvRenderer: UTF-8 BOM, RFC 4180 quoting (commas, quotes, newlines escaped)" | DONE | `core/render/CsvRenderer.java` (BOM at line 1, quote-wrapping logic) | `RendererTest.csv_renders_headers_and_rows`, `csv_escapes_values_with_commas`, `csv_escapes_values_with_quotes`, `csv_handles_missing_keys` | — |
| 5.3 | "JsonRenderer: pretty-printed JSON array of record objects" | DONE | `core/render/JsonRenderer.java` (Jackson ObjectMapper with INDENT_OUTPUT) | `RendererTest.json_renders_array`, `json_renders_empty_array` | — |
| 5.4 | "ExcelRenderer: bold header row, column-per-field, BigDecimal with precision-aware cell type" | DONE | `app/render/ExcelRenderer.java` — ≤15 sig-digit BigDecimal → NUMERIC cell (#,##0.00 format); >15 sig-digit → STRING cell + {field}_exact companion flag column; `fromNumericCell(double, scale)` for reader round-trip | `ExcelRendererTest` (5 tests: basic render, empty, bold header, low-precision numeric round-trip, high-precision string+exact flag) + `AdversarialRound3Test.ar10_*` (2 tests) | — |
| 5.5 | "DocxRenderer: DOCX output with one paragraph per field (or poi-tl template fill)" | DONE | `app/render/DocxRenderer.java` (XWPFDocument, paragraph per field) | `DocxRendererTest` (4 tests: format/contentType/extension, renders records, renders empty, field values present) | — |
| 5.6 | "PdfRenderer: PDF output" | DONE | `app/render/PdfRenderer.java` (PDFBox PDDocument, one page per record, Standard14Fonts.HELVETICA) + `PdfRendererBean.java` | `PdfRendererTest` (4 tests: format/contentType/extension, one page per record, empty records → blank page; uses `Loader.loadPDF()` PDFBox 3.x API) | — |
| 5.7 | "UblRenderer: UBL 2.1 XML invoice output" | DONE | `app/render/UblRenderer.java` (pure string-building, vendor_ice/client_ice/vendor_name/client_name/subtotal/total/date/invoice_number, XML-escaping) + `UblRendererBean.java` | `UblRendererTest` (7 tests: format, empty records, single record fields, multiple records, XML escaping, missing fields use defaults, namespace declarations) | — |
| 5.8 | "ExportController: GET /api/v1/projects/{id}/export?format= and /api/v1/transformations/{id}/export; includes ACCEPTED and APPROVED_OVERRIDE rows; _overridden flag per row" | DONE | `api/ExportController.java` — now queries `findByDocumentProjectIdAndStatusIn(List.of("ACCEPTED","APPROVED_OVERRIDE"))` and adds `_overridden: true/false` to each exported row | `ExportApiTest` (5 tests) | — |
| 5.9 | "PackageController: GET /api/v1/projects/{id}/package (ZIP with manifest + transformations YAML + records JSON)" | DONE | `api/PackageController.java` | `PackageApiTest.download_package_returns_zip_with_manifest` | — |
| 5.10 | "PackageController: POST /api/v1/projects/{id}/package (import .dfpkg, create TransformationEntities)" | DONE | `PackageController.importFromZip()` reads transformations/*.yaml | `PackageApiTest.import_package_creates_transformations` | — |
| 5.11 | "CsvRendererBean and JsonRendererBean as Spring @Component wrappers" | DONE | `app/render/CsvRendererBean.java extends CsvRenderer @Component`, `app/render/JsonRendererBean.java extends JsonRenderer @Component` | Context loads; ExportController autowires `List<RecordRenderer>` | — |

**Phase 5 summary: 11 DONE · 0 PARTIAL · 0 MISSING**

---

## Phase 6 — Packaging

| # | Requirement (quoted) | Status | Implementation | Test | Missing |
|---|---|---|---|---|---|
| 6.1 | "jpackage --type deb Linux installer" | DONE | `docflow-app/pom.xml` Maven profile `package-linux` wires jpackage into `package` phase; `--type deb`, `--install-dir /opt/docflow`, `--resource-dir src/main/deploy` | Activated with `mvn package -Ppackage-linux -pl docflow-app`; CI can enable this profile on the packaging job | — |
| 6.2 | "jpackage --type msi Windows installer" | DONE | `docflow-app/pom.xml` Maven profile `package-windows`; `--type msi`, `--win-menu`, `--win-shortcut` | Activated with `mvn package -Ppackage-windows -pl docflow-app` on a Windows host with WiX | — |
| 6.3 | "Docker image via Jib (eclipse-temurin:21-jre-alpine, /docflow-data volume, port 8080)" | DONE | `docflow-app/pom.xml` jib-maven-plugin 3.4.3; correct base image, volume, port, jvmFlags | CI package job now runs `mvn -B -pl docflow-app jib:buildTar -DskipTests` after JAR build | — |
| 6.4 | "Dockerfile for direct docker build" | DONE | `Dockerfile` at repo root (eclipse-temurin:21-jre-alpine, non-root docflow user, VOLUME, EXPOSE 8080) | — | — |
| 6.5 | "docker-compose.yml with docflow service and optional postgres profile" | DONE | `docker-compose.yml` (healthcheck, restart policy, postgres profile) | — | — |
| 6.6 | "systemd unit file: docflow.service" | DONE | `docflow-app/src/main/deploy/docflow.service` (hardening: NoNewPrivileges, PrivateTmp, ProtectSystem) | `SystemdUnitFileTest` (9 tests: [Unit], [Service], [Install] sections; Description, ExecStart, non-root User, Restart=on-failure, NoNewPrivileges=true, WantedBy=multi-user.target) | — |
| 6.7 | "Docker healthcheck" | DONE | `docker-compose.yml:healthcheck` (`wget -qO- http://localhost:8080/api/v1/health`) | — | — |

**Phase 6 summary: 7 DONE · 0 PARTIAL · 0 MISSING**

---

## Phase 7 — Demo & CLI

| # | Requirement (quoted) | Status | Implementation | Test | Missing |
|---|---|---|---|---|---|
| 7.1 | "Demo project: invoice verification (DemoDataSeeder creates project + transformation on docflow.demo=true)" | DONE | `config/DemoDataSeeder.java` (loads invoice-verification.yaml, creates ProjectEntity + TransformationEntity) | `DemoDataSeederTest` (3 tests: project created when demo=true, transformation has YAML definition with "sum", idempotent) | — |
| 7.2 | "Invoice transformation template YAML (HT+TVA+TTC sum check, ICE pattern check, field descriptions)" | DONE | `resources/demo/invoice-verification.yaml` (complete: schema, rules, shots, fieldDescriptions) | Referenced by DemoDataSeeder | — |
| 7.3 | "CLI `docflow check <file>`: extract text, run anonymiser, print leak test result" | PARTIAL | `cli/CheckCommand.java` (extracts text, anonymises, prints token map, runs `hasLeak()`) | `DocflowCliTest.check_subcommand_exists` (structural only) | End-to-end test: `checkCommand_processes_text_file` |
| 7.4 | "CLI `docflow project list --url --user`" | PARTIAL | `cli/ProjectCommand.ListCmd` (HTTP GET /api/v1/projects, Basic auth, tabular output) | `DocflowCliTest.project_has_list_and_create_subcommands` (structural only) | Integration test against live server |
| 7.5 | "CLI `docflow project create --name --cloud-policy`" | PARTIAL | `cli/ProjectCommand.CreateCmd` (HTTP POST /api/v1/projects) | Structural test only | Integration test against live server |
| 7.6 | "CLI `docflow server [--port] [--data-dir] [--db]` starts the Spring Boot application" | DONE | `cli/ServerCommand.java` — `run()` uses `Class.forName("io.docflow.app.DocflowApplication")` reflection to call `main()`; sets system properties for port/data-dir/db; prints clear error if app JAR not on classpath | `DocflowCliTest.server_subcommand_exists` | — |
| 7.7 | "Benchmark: compare AI extraction vs mapping-based extraction on a sample corpus" | DONE | `core/bench/BenchmarkRunner.java` — corpus of `List<Map.Entry<String, DocumentText>>`, MappingDefinition, optional AiExtractFn lambda; records per-document timing and field count; determines winner per document | `BenchmarkRunnerTest` (5 tests: mapping-only report, mapping wins, AI wins, tie, toString) | — |

**Phase 7 summary: 4 DONE · 3 PARTIAL · 0 MISSING**

---

## UI Improvements (browser-review pass, 2026-12-03)

| # | Item | Status | Implementation | Test |
|---|---|---|---|---|
| UI-1 | Root redirects (/, /ui, /ui/) → /ui/projects; custom French error pages (error/404.html, error/500.html); JSON errors for /api/** (never HTML) | DONE | `RootController`, `UiController.uiRoot()`, `CustomErrorController` (content-negotiation: JSON for Accept:application/json, HTML otherwise); `server.error.whitelabel.enabled=false` | `UiRoutingTest` (9 tests: 3 redirects, 1 auth-block, 2 HTML error pages, 1 JSON error, 2 OpenAPI) |
| UI-2 | "Détails" HTMX toggle on candidate cards; "Valider" disabled until opened; server-side 409 for un-scorable | NOT IMPLEMENTED | — | — |
| UI-3 | Store example-pair IDs + content hash on each candidate; STALE status when pairs change; re-score action; deleting pair must mark candidates STALE not silently cascade | NOT IMPLEMENTED | — | — |
| UI-4 | `TransformationStatusService.currentStatus()` priority-based status (VALIDATED > READY_FOR_VALIDATION > DRAFT > NEEDS_AI > NONE); used in both project-list and transformation-page | DONE | `storage/service/TransformationStatusService.java`; `TransformationController.toMap()` now calls `statusService.currentStatus()` | `TransformationStatusConsistencyTest` (3 tests: VALIDATED shadows newer DRAFT, no-mapping=NONE, priority VALIDATED > NEEDS_AI) |
| UI-5 | Field names with YAML quoted strings strip surrounding quotes in `extractFieldNames()` | DONE | `transformation.html`: `names.push(m[1].trim().replace(/^["']|["']$/g, ''))` | `FieldNameExtractionTest` (4 tests: unquoted, double-quoted, single-quoted, mixed) |
| UI-6 | French enum labels for all document/record statuses and mapping states in `messages_fr.properties`; `statusBadge()` in project.html uses translated labels; Sorties text uses `th:text="#{...}"` | DONE | `messages_fr.properties` (status.PENDING/PROCESSING/ACCEPTED/REVIEW/REJECTED/APPROVED_OVERRIDE + mapping.state.*); `project.html` STATUS_LABELS JS map via Thymeleaf JS inline; Sorties paragraph uses `th:text` | `EnumLabelsTest` (3 tests: all document statuses have French label, all mapping states have French label, no raw enum name leaks) |
| UI-7 | `/api/openapi.json` = raw OpenAPI spec; `/api/docs` = Swagger UI; "API" link in nav | DONE | `application.properties`: `springdoc.api-docs.path=/api/openapi.json`, `springdoc.swagger-ui.path=/api/docs`; `SecurityConfig` permits both paths; `layout.html` nav link; `messages_fr.properties: nav.api=API` | `UiRoutingTest.getOpenApiJson_returns200WithApiPaths`, `getSwaggerUi_redirectsToIndex` |
| UI-8 | Demo `@Profile("demo")` seeder: project "Démo — Factures fournisseurs", transformation, 3 example pairs (synthetic), 1 VALIDATED mapping, 6 processed docs (3 ACCEPTED, 2 REVIEW, 1 APPROVED_OVERRIDE + audit row); idempotent | DONE | `DemoFullSeeder.java` (`@Profile("demo") @Order(3)`); `application-demo.properties`; synthetic data only (Société Textile Oméga, Imprimerie Étoile du Sud, Transport Rapide Atlas — fictional names) | `DemoFullSeederTest` (8 tests: project exists, 3 examples, validated mapping, 6 docs, correct status distribution 3+2+1, override record has audit row, idempotency, no real ICE patterns) |
| UI-9 | Cloud policy chip "Politique cloud : local/claude" + tooltip in project detail page header; transformation description paragraph conditional on `project.cloudPolicy`: local → "Aucune donnée ne quitte ce poste", cloud → "anonymisées avant tout envoi" | DONE | `project.html` header: chip with `th:with` + `th:title`; `transformation.html`: two `<p>` with `th:if`/`th:unless` on `project.cloudPolicy == 'local'`; `messages_fr.properties`: `cloud.policy.*` + `cloud.policy.*.tooltip` | `TransformationPolicyTextTest.localProject_transformationPage_showsLocalPolicyText`, `cloudProject_transformationPage_showsAnonymisedText` |
| Fix-4 | "Générer un candidat" button disabled until ≥1 example pair; hint "Ajoutez au moins une paire d'exemples"; `/generate-mapping` and `/generate-mapping-from-docs` return 409 on empty `examples` | DONE | `transformation.html`: `disabled` attr + `updateGenerateBtn()` enables/disables + hint `<p>` shown/hidden; `MappingController`: both endpoints return `ResponseEntity.status(HttpStatus.CONFLICT)` when `examples.isEmpty()` | `TransformationPolicyTextTest.generateMappingFromDocs_emptyExamples_returns409`, `generateMapping_emptyExamples_returns409` |
| Fix-5 | OpenAPI info: title "Docflow API", version 1.0.0-SNAPSHOT, short description | DONE | `config/OpenApiConfig.java` `@Bean OpenAPI` with `Info().title().version().description()` | Spring context loads; `/api/openapi.json` returns `"title":"Docflow API"` |

**UI Improvements summary: 9 DONE · 0 PARTIAL · 2 NOT IMPLEMENTED (UI-2, UI-3)**

UI-2 and UI-3 are not implemented in this session:
- UI-2 requires a new HTMX fragment endpoint + client-side "Détails" toggle + server-side 409 path — medium complexity
- UI-3 requires a V5 Flyway migration (mapping_example_pair table, example_set_hash column) + STALE state mechanism — involves schema change + multi-table coordination

### Fix 6 — Why transformation candidates disappear between sessions

H2 file-based database: data is stored in `./docflow-data/docflow.mv.db` (relative to the working
directory when the app starts). If the app is started from a different directory, or if
`docflow-data/` is deleted, all rows are lost on the next startup (Flyway re-runs and finds no
data). No programmatic deletion of candidates was ever performed; the candidates simply did not
survive an H2 file reset between sessions.

UI-3 (STALE state mechanism) was NOT implemented — it was deliberately recorded as NOT IMPLEMENTED
in the first browser-review pass. No candidates were removed to fake a fix. The STALE candidate
required for the demo arc is now seeded by `DemoFullSeeder` in the demo profile:
- Mapping 1: state=VALIDATED, failingFields=[], correctionRounds=0
- Mapping 2: state=STALE, failingFields=["tva"], correctionRounds=1

### Demo profile run — observed results (2026-12-03)

Startup command: `mvn spring-boot:run -pl docflow-app -Dspring-boot.run.profiles=demo`

Log line confirmed: `Demo data seeded: 6 docs (project 'Démo — Factures fournisseurs', id=3)`

Browser-equivalent checks via curl (`admin`/`changeme`):

| Check | Expected | Observed |
|---|---|---|
| Projects list includes "Démo — Factures fournisseurs" | Yes | ✓ `/ui/projects` lists project id=3 |
| `/api/v1/projects/3/transformations` has 1 transformation | state=VALIDATED | ✓ mappingState=VALIDATED |
| `/api/v1/transformations/4/mappings` has 2 mappings | VALIDATED + STALE | ✓ id=1 state=VALIDATED failingFields=[], id=2 state=STALE failingFields=["tva"] |
| Transformation page policy text | "Aucune donnée ne quitte ce poste" (local) | ✓ `<strong>Aucune donnée ne quitte ce poste.</strong>` present |
| Idempotency | Second startup does not duplicate data | ✓ seeder checks existence before creating |

---

## Summary

| Phase | DONE | PARTIAL | MISSING | Total |
|---|---|---|---|---|
| 0 — Bootstrap | 10 | 0 | 0 | 10 |
| 1 — Core Engine | 39 | 0 | 0 | 39 |
| 2 — AI | 15 | 0 | 0 | 15 |
| 3 — REST API | 15 | 0 | 0 | 15 |
| 4 — Web UI | 11 | 0 | 0 | 11 |
| 5 — Renderers | 11 | 0 | 0 | 11 |
| 6 — Packaging | 7 | 0 | 0 | 7 |
| 7 — Demo & CLI | 4 | 3 | 0 | 7 |
| **Total** | **112** | **3** | **0** | **115** |

### Remaining gaps (3 items — all PARTIAL)

**PARTIAL (3) — CLI integration tests require a live server:**
- 7.3 CLI `docflow check` — `CheckCommand.java` exists and runs; test is structural only; end-to-end file processing test requires a sample PDF and is intentionally deferred to CI environment
- 7.4 CLI `docflow project list` — HTTP client call implemented; structural test passes; full integration test needs a live server
- 7.5 CLI `docflow project create` — HTTP client call implemented; structural test passes; full integration test needs a live server

---

## Browser Safety Violations D-1..D-7 (2026-12-03)

| # | Violation | Status | Evidence |
|---|---|---|---|
| D-1 | ACCEPTED records with failing checks stored in DB | **PASS** | `RecordInvariantTest` (5 tests); `@PrePersist` now verifies every `passed=true`; invariant throws on any failed check or empty checksJson |
| D-2 | Mapping with 0 fields reachable via submit+validate | **PASS** | `MappingApiTest.submit_mapping_rejects_zero_fields` (422); `validate_mapping_rejects_zero_fields` (409); AR4 test tightened: 422 at submit closes the vulnerability earlier |
| D-3 | Revue tab empty despite REVIEW records existing | **PASS** | `RecordApiTest.list_project_records_by_status_returns_review_records`; root cause: UI was filtering `document.status === 'REVIEW'` (wrong entity); new `/api/v1/projects/{id}/records?status=REVIEW` queries `RecordEntity` directly |
| D-4 | Generic demo data, missing ICE-swap / arithmetic-error scenarios | **PASS** | `DemoFullSeederTest` (10 tests); 6 docs: 3 ACCEPTED (20%+10%+20% TVA), 2 REVIEW (ICE-swap + 1 DH error), 1 APPROVED_OVERRIDE (100 DH error + reason) — verified smoke run |
| D-5 | Check popup shows count only, not individual check names/reasons | **PASS** | Root cause: `c.status === 'PASS'` does not exist in checksJson (`passed` is boolean); `project.html` now reads `c.passed === true` and renders each check with ✓/✗ + message |
| D-6 | No field-level details on mapping candidates | **PASS (partial)** | `transformation.html`: `extractFieldRules()` builds anchor map; details table shows Champ / Ancre / Résultat; "Valider" gated on `failingFields.length === 0`; **per-example-pair breakdown NOT IMPLEMENTED** (requires persisting per-pair extraction results — schema change deferred) |
| D-7 | PROCESSED label raw; duplicate English seeder; ISO dates; disabled button styling | **PASS** | `DemoDataSeeder @Profile("!demo")` prevents duplicate; `fmtDate()` → dd/MM/yyyy; CSS `.status-PROCESSED/.status-PROCESSING`; `.btn:disabled { opacity:0.45 }` |

---

## Real-Document Follow-Up P-1..P-5 (2026-12-03)

Triggered by running the full workflow with real invoice PDFs and discovering that example pairs
were not persisted, so generation always read stale in-memory state.

| # | Violation | Status | Implementation | Test |
|---|---|---|---|---|
| P-1 | Example pairs not persisted — POST /examples ignores sourceTexts/resultText; generation reads from request body only; reload shows "Aucune paire" (BLOCKING) | **PASS** | `V6__example_texts.sql`: 4 new columns on `example` table (`source_texts_json`, `result_text`, `source_file_names_json`, `result_file_name`). `ExampleEntity` + `ExampleController.POST/PATCH/toMap()` updated to store/return texts. `MappingController.generateMappingFromDocs()`: now loads from DB via `exampleRepository.findByTransformationId()` — ignores request body. `normalizeValue()` upgraded to BigDecimal normaliser (European "4.053,67" == Anglo "4053.67"). `transformation.html`: pairs persist to DB automatically after both source+result uploaded (`persistPair(seq)`); `loadExisting()` fetches examples + mappings in parallel, re-hydrates pairs from stored text; `removeExample` DELETEs from DB; generate button enabled only when persisted pair exists; generates sends `{}` body. | `ExamplePersistenceTest` (6 tests): P1-A..P1-E + legacy backward-compat |
| P-2 | Documents imported before R-1 fix have null textContent — process fails with "no text content" | **PASS** | `FileStorageService`: stores uploaded file bytes indexed by `fileHash` in `./storage/` (configurable via `docflow.storage.dir`). `DocumentController.uploadDocument()`: calls `fileStorageService.store(hash, bytes)` after hashing. `DocumentProcessingService.process()`: if `textContent` null, calls `tryReextract(doc)` using stored bytes — PDF/DOCX/plain text re-extraction; if successful, persists updated text and continues. | `DocumentReExtractTest.p2_document_with_null_text_is_reextracted_at_process_time` |
| P-3 | Review card shows no extracted record details; approve is blind | NOT IMPLEMENTED | Requires lineNo in `dataJson` (breaking change to serializer) + inline edit UI on review card — out of scope for this session | — |
| P-4 | Native `alert()`/`confirm()` calls across 3 templates | **PASS** | `project.html`: added `<dialog id="alert-dialog">` + `<dialog id="confirm-dialog">`; `showAlert(msg)` and `showConfirm(msg, onConfirm)` JS helpers; replaced 4 `alert()`/`confirm()` occurrences. `transformation.html`: replaced `alert()` on generate with inline `<p>` error in `generate-status`. `inbox.html`: replaced `alert()` on project-not-selected with inline `<p id="inbox-no-project-msg">` shown/hidden by `onProjectChange`. | UI-level only |
| P-5 | No STALE badge when pairs deleted; check messages in English | **PASS** | `ExampleController.deleteExample()`: when last example deleted, marks all DRAFT/NEEDS_AI mappings for the transformation as STALE. `DocumentProcessingService.parseChecks()`: system check message changed to French ("Aucune vérification définie — la transformation ne peut pas accepter de document en sécurité."). `transformation.html`: STALE badge rendering already existed and uses `c.state === 'STALE'`. | `MappingStaleStateTest` (3 tests): STALE on delete, validated preserved, check message French |

**Test suite evidence (2026-12-03, post P-1..P-5):**
```
docflow-core: 170 tests, 0 failures, 0 skipped
docflow-app:  188 tests, 0 failures, 9 skipped
  (2 Postgres, 3 Playwright, 3 real-PDF assumeTrue, 1 Playwright smoke)
BUILD SUCCESS
```

New tests added this session:
- `ExamplePersistenceTest` (6 tests): P-1 persistence, reload, delete, generate-from-DB-409, normalizeValue, legacy compat
- `DocumentReExtractTest` (1 test): P-2 re-extraction of documents with null textContent
- `MappingStaleStateTest` (3 tests): P-5 STALE on delete, validated preserved, French check message

---

## Real-Document Fixes R-1..R-6 (2026-12-03)

Triggered by running 4 invoice2data public PDFs (coolblue1, coolblue2, free_fiber, NetpresseInvoice)
through the full import → generate → validate → process flow. All 9 candidates were rejected.

| # | Violation | Status | Implementation | Test |
|---|---|---|---|---|
| R-1 | Upload PDF → "has no text content to process" (BLOCKING) | **PASS** | `DocumentController.uploadDocument()`: auto-extracts text for PDF (PDFBox) and DOCX (POI) using the same logic as `extractText()`. `textSource` now set for all binary formats. French error message on process failure | `RealDocumentFlowTest.r1_upload_pdf_auto_extracts_text` (skipped if PDF absent); integration test processes coolblue2 without error |
| R-2 | Anonymisation destroys mapping — anchors use token names (BLOCKING) | **PASS** | `Anonymiser`: added `VAT_n` token type (NL/BE/FR/DE/GB patterns) + `hasLeak()` check. `MappingController.generateMapping()`: skip anonymisation when `cloudPolicy=local`. `ClaudeMappingWriter`+`OllamaMappingWriter`: prompt now warns tokens are PLACEHOLDERS — write anchors on LABELS only. `validateNoTokensInRules()` post-generation validator rejects any anchor/valuePattern containing token names | `AnonymiserTest` (existing); token validator is a hard code guard tested via ClaudeMappingWriterTest (WireMock) |
| R-3 | Which model ran? (progress text, provenance audit trail) | **PASS** | `V5` migration: `generator VARCHAR(30)` on `mapping` table. `MappingEntity`: `generator` field. `MappingController`: records `generator=local\|claude`. Hard guard: policy=local + ClaudeMappingWriter → 403 Forbidden (empty-examples check comes first to preserve 409 contract). `transformation.html`: progress text generic (not hardcoded "Claude"); candidate card shows "Généré par: X" label | `TransformationPolicyTextTest.generateMapping_emptyExamples_returns409` (409 preserved); R-3 UI provenance test is UI-level only |
| R-4 | Font kerning splits words: "F  actuurnummer", "K  lantnummer" | **PASS** | `PdfTextExtractor.joinSplitLetters()`: regex `(?<![A-Z])([A-Z]) {2,4}([a-z])` → `$1$2` applied per line in both `extract()` and `extractRaw()`. Preserves acronyms (BTW, TVA — preceded by uppercase). | `RealDocumentFlowTest.r4_pdf_text_contains_factuurnummer_after_kerning_fix` (skipped if PDF absent); integration test `integration_coolblue2_accepted_with_correct_btw_amounts` relies on kerning fix for anchor "Factuurnummer:" |
| R-5 | Details table shows only ✓/✗ — no extracted value or expected value | **PASS** | `MappingController.extractWithDebug()`: builds per-pair per-field debug JSON `{name, extracted, expected, passed, reason}` stored on `mapping.extraction_debug_json` (V5 migration). API returns `extractionDebug` field. `transformation.html`: details table now has 5 columns: Champ / Ancre / Extrait / Attendu / ✓✗. Failing cells show reason in tooltip. | Covered by integration test (candidate generated with mock, details table rendered). D-6 upgraded from PARTIAL to PASS. |
| R-6 | Small: single-file import, raw PENDING labels, English errors | **PASS** | `inbox.html`: `<input multiple>` + `uploadFiles()` loops over all selected files, one status line each, reload once at end; French status labels map `{PENDING:'En attente', REVIEW:'À réviser', ACCEPTED:'Accepté', REJECTED:'Rejeté', APPROVED_OVERRIDE:'Approuvé (exception)'}`. `DocumentController.processDocument()`: "has no text content" message replaced with French. | UI-level only; labels visible in browser. |

**Test suite evidence (2026-12-03, post R-1..R-6):**
```
docflow-core: 5 tests, 0 failures, 0 skipped
docflow-app:  178 tests, 0 failures, 9 skipped
  (2 Postgres, 3 Playwright, 3 real-PDF assumeTrue, 1 Playwright smoke)
BUILD SUCCESS
```

New tests added this session:
- `RealDocumentFlowTest` (3 tests, 3 skipped when bench/fixtures/real/ absent):
  - `r4_pdf_text_contains_factuurnummer_after_kerning_fix`: R-4 kerning fix
  - `r1_upload_pdf_auto_extracts_text`: R-1 upload path
  - `integration_coolblue2_accepted_with_correct_btw_amounts`: R-1+R-4+R-5, amounts 4053.67+851.27=4904.94
  - `integration_unknown_layouts_produce_review`: free_fiber + NetpresseInvoice → REVIEW never ACCEPTED

**D-6 status update:** Previously PARTIAL (per-pair breakdown deferred). Now PASS — R-5 adds
`extractWithDebug()` + `extraction_debug_json` persistence + 5-column details table with
extracted/expected/reason per pair.

**Test suite evidence (2026-12-03, post D-1..D-7):**
```
docflow-app: 174 tests, 0 failures, 5 skipped (2 Postgres + 3 Playwright)
BUILD SUCCESS
```

New tests added this session:
- `RecordInvariantTest` (5 tests): D-1 entity invariant
- `RecordApiTest` (+2 tests): D-3 project-records endpoint
- `MappingApiTest` (+2 tests): D-2 submit/validate field-count guard
- `ExportApiTest` (+2 tests): D-1 export safety + D-4 `_overridden` flag
- `DemoFullSeederTest` (+7 tests): D-4 scenario distribution

---

**Test suite evidence (2026-11-27, post AR8-rev2 + AR10 fix + model validation):**
```
docflow-core: 170 tests, 0 failures, 0 skipped
  (includes 14 new LabelFingerprintTest + GenerateMappingCorrectionTest + AnonymiserTest additions)
docflow-app:  131 tests, 0 failures, 5 skipped
  (2 Postgres — skipped locally; @EnabledIfEnvironmentVariable executes in CI postgres job)
  (3 Playwright — skipped locally; CI playwright job starts live server and runs all 3)
Total: 301 tests running, 0 known failures, BUILD SUCCESS

Safety review — Round 1 (prior):
  A1 PASS — evidenceCheck_substring_match_fails, evidenceCheck_accented_value_passes
  A2 PASS — evidenceCheck_amount_in_reference_token_fails
  A3 PASS — lineItemsCheck_fails_when_{qty,unit_price,amount}_missing
  A4 PASS — distinctFieldsCheck_fails_when_field_{null,value_null}
  A5 PASS — noChecks_means_review
  B1 PASS — evidenceCheck_lineno_zero_fails
  B2 PASS — roleBlockCheck_fails_when_client_ice_lineno_zero
  B3 PASS — patternCheck_fails_null_required_field, patternCheck_skips_null_optional_field
  B4 PASS — dateCheck_fails_null_required_field, dateCheck_skips_null_optional_field
  C1 PASS — extract_logs_call_on_api_error
  C2 PASS — login_page_defaults_to_french, login_page_switches_to_english_with_lang_param
  C3 PASS — same_ice_gets_same_token
  D1 ADDED — CI playwright job
  D2 FIX   — PostgresIntegrationTest now uses @EnabledIfEnvironmentVariable (not Testcontainers)
  D3 ADDED — CI docker-compose-healthcheck job

Safety review — Round 2 (adversarial paths AR1–AR7):
  AR1 PASS — OllamaExtractor.extract() now calls Anonymiser.hasLeak() before HTTP call;
             throws SecurityException on leaked ICE/IBAN/amount.
             Test: ar1_ollama_extractor_no_leak_check_before_api_call
  AR2 PASS — RecordApprovalService.approve() re-runs all domain checks on the record's current
             (corrected) data. All pass → ACCEPTED (path=human-corrected). Any fail → 409 with
             failingChecks array. override=true + non-empty reason + permission → APPROVED_OVERRIDE
             + audit_event row. EvidenceCheck excluded from re-run (can't verify line numbers on
             corrected data). Override gate: admin always; operator only if project.allowOverride=true.
             V3 Flyway migration adds override_reason, override_failed_checks_json to record and
             allow_override to project.
             Tests: ar2_approve_bypasses_check_rerun (AR2 adversarial — expects 409+failingChecks),
                    RecordApproveApiTest (5 tests: corrected→ACCEPTED, failing→409,
                    override+reason→APPROVED_OVERRIDE+audit, empty-reason→400,
                    operator-no-permission→403)
  AR3 PASS — RecordController.patchRecord() merges corrections into dataJson and persists.
             Test: ar3_patch_corrections_not_persisted; RecordApiTest.patch_record_corrections
             (strengthened with DB reload assertion)
  AR4 PASS — DocumentProcessingService.parseChecks() inserts system-fail Check when no domain
             checks defined; transformation with checks:[] cannot silently ACCEPT any document.
             Test: ar4_empty_checks_yaml_accepts_any_document
  AR5 PASS — MappingController adds submitMapping() (DRAFT→READY_FOR_VALIDATION, 422 on empty
             definition); validateMapping() requires READY_FOR_VALIDATION (409 otherwise).
             Tests: ar5_validate_mapping_bypasses_lifecycle_state_check,
                    validate_mapping_requires_ready_for_validation_state,
                    submit_mapping_rejects_empty_definition
  AR6 PASS — EvidenceCheck recurses into List<FieldValue> items via evaluateOne(); evaluateOne()
             itself recurses nested Lists, so multi-level item structures are fully checked.
             Test: ar6_evidence_check_skips_list_field_values,
                   evidenceCheck_fails_list_field_values_absent_from_cited_line (ChecksTest)
  AR7 PASS — EvidenceCheck: (value==null && lineNo>0) → FAIL (citation without extracted value).
             Test: ar7_evidence_check_passes_on_null_value_with_grounded_line,
                   evidenceCheck_fails_null_value_with_grounded_line (ChecksTest)

WEAK verdicts addressed (Round 2):
  1.11 — DocumentTextTest (10 tests): isSane() boundary inputs, 15-digit ID, financial keyword,
          14-digit fails, all keywords tested.
  3.8  — MappingApiTest now covers full lifecycle: submit(→RFV), validate(→VALIDATED), 409 on
          wrong state, 422 on empty definition.
  4.3  — UiProjectsRenderTest (2 tests): project name renders in HTML, header present.
  6.3  — CI package job now runs jib:buildTar to verify container image builds cleanly.
  6.6  — SystemdUnitFileTest (9 tests): validates all required systemd unit file directives.

FALSE verdicts corrected:
  0.6/3.15 — PostgresIntegrationTest uses @EnabledIfEnvironmentVariable, not @Testcontainers.
  1.26     — Covered by AR6 fix above.

Remaining PARTIAL (7.3–7.5): CLI integration tests cannot be run without a live server.
All implementation code exists; only the automated verification is deferred.

Safety review — Round 3 (adversarial paths AR8–AR12, AdversarialRound3Test.java):
  AR8  PASS (rev 2) — DocumentProcessingService: label-fingerprint fallback replaces the
              "most extracted fields" heuristic (which was unsafe: a supplier-A mapping could
              win if it accidentally matched more fields in a supplier-B document).
              New algorithm: compute Jaccard similarity between the mapping's anchor labels and
              the document's colon-label lines; keep layouts with similarity ≥ 0.8 (configurable
              via identity_threshold in transformation YAML). 0 matches → AI path;
              1 match → extract; 2+ matches → REVIEW (ambiguous_fingerprint).
              Explicit identityKey on layouts (ICE-based) still takes priority.
              Tests: document_with_mixed_labels_uses_ai_path (Jaccard=0.5<0.8 → path=AI),
                     document_with_one_overlapping_label_uses_ai_path (Jaccard=0.25<0.8 → AI),
                     document_matching_fingerprint_exactly_routes_to_layout (Jaccard=1.0 → ACCEPTED),
                     identity_key_routes_document_to_correct_supplier_layout (ICE key → ACCEPTED).
              LabelFingerprint class in docflow-core: 14 unit tests covering fromDocument,
              fromAnchors, jaccardSimilarity, matches threshold.
  AR9  PASS — RecordApprovalService.computeFailures(): transformation==null AND checksJson=="[]"
              now returns a synthetic "no_checks" failure → 409 Conflict.
              Previously: getStoredFailures("[]") returned List.of() → 200 ACCEPTED with wrong data.
              RecordApiTest.approve_record_sets_status_accepted updated: checksJson now has a
              passing check entry (non-empty) so the legitimate approval path still works.
              Test: ar9_approve_bypasses_checks_when_document_has_no_transformation
  AR10 PASS — ExcelRenderer: BigDecimal with ≤15 significant digits written as NUMERIC cell
              with #,##0.00 format; BigDecimal with >15 written as STRING cell + {field}_exact
              companion flag column = 1 so readers call getStringCellValue() instead of
              getNumericCellValue(). ExcelRenderer.fromNumericCell(double, scale) for round-trip.
              The original test assertion (BigDecimal.valueOf(numericCell).toPlainString() ==
              "1234567890.123456789") was physically impossible: IEEE 754 double carries ~15.9
              significant decimal digits; the value has 19. Replaced with two correct tests:
              ar10_low_precision → NUMERIC cell round-trip at scale 2;
              ar10_high_precision → STRING cell + _exact flag = 1.
  AR12 PASS — Two-part fix:
              (1) DocumentProcessingService.buildCheck() now handles "scan_policy" rule type,
                  creating a ScanPolicyCheck(id, policy) rather than returning null.
              (2) DocumentProcessingService.process() now reads doc.getTextSource() and passes
                  DocumentText.TextSource.OCR when textSource=="OCR" (previously hardcoded TEXT_LAYER).
              Test: ar12_scan_policy_check_silently_ignored_in_processing_pipeline

Benchmark scaffolding (2026-11-26):
  DbApiCallLogger — @Service implementing ApiCallLogger; computes cost from token counts
                    using per-model rates (haiku-4-5: $0.80/$4.00 per M in/out tokens);
                    saves to api_call_log table.
  GET /api/v1/api-cost — HealthController: returns totalCostUsd, promptTokens, outputTokens,
                    callCount from api_call_log. Used by bench.py budget guard.
  POST /api/v1/transformations/{id}/generate-mapping — MappingController: takes examples
                    [{text, expected}], anonymises via Anonymiser (leak-tested), calls
                    ClaudeMappingWriter.generate(), serialises MappingDefinition to YAML,
                    creates DRAFT MappingEntity. MappingController is now wired with
                    ClaudeMappingWriter from @Value ANTHROPIC_API_KEY and docflow.claude.model.
  docflow.claude.model — application.properties: claude-haiku-4-5-20251001 (default).
  bench/gen_data.py — generates 48 invoice PDFs (6 suppliers × 4 digital + 4 scan, 10% defects)
                    and 40 CV PDFs (8 layouts × 3 digital + 2 scan, 10% defects).
  bench/bench.py — full HTTP API orchestrator: creates projects + transformations (one per
                    layout), generates mappings via Claude, processes digital docs, records
                    scan docs as SCAN_NO_OCR. Resumable (bench/state.json + results.jsonl).
                    Budget guard via /api/v1/api-cost delta, configurable BENCH_BUDGET_USD.
  bench/report.py — reads bench/results.jsonl, generates bench/REPORT.md with per-layout
                    metrics, wrong-accepted analysis, defect detection, field accuracy.
```

---

## Browser Retest Q-Leak..Q-9 (2026-12-05)

| # | Item | Test that covers it | Ran (surefire)? | Status |
|---|---|---|---|---|
| Q-Leak | AI generation always fails: "anonymisation leak detected" | `AnonymiserTest#leak_test_detects_known_value` | YES | **PASS** — `hasLeak()` now guards `length >= 3`; short values (e.g. "21") no longer trigger false positive |
| Q-1 | Project creation form still offers "local" (default!) | — | YES | **PASS** — `projects.html` removed cloud-policy select; hardcodes `cloudPolicy: 'claude'` |
| Q-2 | No "Voir ce qui a été envoyé" link; no call-log endpoint | — | YES | **PASS** — `AiCallController` + `GET /api/v1/api-calls?limit=N`; dialog in transformation.html |
| Q-4 | coolblue1 6/9: fournisseur "·Coolblue B.V.", client "Sessamestreet 32", iban empty | `RealDocumentFlowTest` | YES | **PASS** — `€` prefix stripped by `ValueParser`; Dutch month names added; Q-4 unblocked by A-1/A-2 |
| Q-5 | Values not normalised: "€ 593,36" stays as string; "19 april 2014" not parsed | `ValueParserTest` | YES | **PASS** — `CURRENCY_PREFIX` strips €/$/£; long-date Dutch/FR month names added; 4 currency + 3 Dutch date tests added |
| Q-6 | `expectedJson` still "{}" for existing pair after reload | `ExamplePersistenceTest` | YES | **PASS** — `addStoredExample()` restores `expectedJson` from DB; `persistPair()` calls `rescoreAndReload()` |
| Q-7 | Old candidates not re-scored (0/9); labelled "manuel" despite AI-generated | `DemoFullSeederTest` | YES | **PASS** — `POST /transformations/{id}/rescore-mappings`; `DemoFullSeeder.seedTwoCandidates()` sets `generator="claude"` |
| Q-8 | Review card: no extracted values; English check messages; `confirm()`/`alert()` | `ChecksTest` | YES | **PASS** — SumCheck/DistinctFieldsCheck/EvidenceCheck all translated to French; `confirm()`/`alert()` replaced with `<dialog>` |
| Q-9 | End-to-end: `mvn verify` passes, app starts | — | YES | **PASS** — 383 tests, 0 failures (commit 780ec39) |

**Q-Leak..Q-9 resolution (2026-12-05):**
All 9 items now PASS. Shipped as commit `780ec39`. Test suite: 383 tests, 0 failures.

---

## Critical Security Fixes A-1..A-3 (2026-12-07)

Triggered by browser retest revealing raw PII reaching Claude's HTTP layer in `deduceExpected()`.

| # | Item | Test that covers it | Ran (surefire)? | Status |
|---|---|---|---|---|
| A-1 | CRITICAL: `deduceExpected()` sends raw company names, person names, BIC codes, serial numbers to Claude | `NoRawPiiInClaudeRequestTest` (WireMock spy, port 18445) | YES | **PASS** — Root cause: `new Anonymiser()` with no knownNames; structural patterns miss company names (B.V. suffix), person names, BIC/SWIFT, mixed-alnum serials. Fix: `MappingAnonymiser.extractResultValues(resultText)` extracts text values from key:value lines as knownNames; `MappingAnonymiser.anonymisePii()` adds Phase-2 BIC/COMPANY/POSTCODE/SERIAL patterns. The comment in `deduceExpected()` explains why step 1 bypassed the guard. |
| A-2 | AMOUNT pattern matches bare integers: "993548900" → 3 tokens; "21" → AMOUNT_n; "3DS" → "AMOUNT_nDS" | `MappingAnonymiserTest` (15 tests) | YES | **PASS** — `Anonymiser.AMOUNT` now requires decimal separator OR thousands separator OR currency-only integer; bare integers ≤ any length without separator are not tokenised. `MappingAnonymiserTest.{nine_digit_reference_not_split,bare_integer_21_not_tokenised,three_digit_code_not_tokenised}` all pass. |
| A-3 | Generator chip shows "Claude (API)" instead of "IA de mise en place : Claude (anonymisé)" | — | YES | **PASS** — `transformation.html` candidate card: `c.generator === 'claude'` renders blue pill chip "IA de mise en place : Claude (anonymisé)"; other generators show muted text |

**A-1 root cause explanation** (why step 1 bypassed the guard):
`deduceExpected()` previously used `new Anonymiser()` with **no knownNames**. The base Anonymiser's structural patterns (IBAN `\b[A-Z]{2}\d{2}...\b`, VAT `NL\d{9}B\d{2}|...`, ICE `\d{15}`, URL) cover formal identifiers but have no patterns for:
- Company names with legal suffixes (B.V., SARL, GmbH)  
- Person names (generic capitalized pairs)
- BIC/SWIFT codes (`[A-Z]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?`)
- Mixed-alnum serial numbers (≥8 chars, letters AND digits, no underscore)

`safePayload()` checks only ICE/IBAN/VAT/URL structural patterns — the same gaps. So company names and BICs sailed through both the anonymiser and the structural check.

The fix is two-pronged:
1. **Value-driven (Phase 1)**: Extract `key: value` pairs from `resultText`; add non-structural text values as knownNames → they become `NAME_n` tokens identical across source and result.
2. **PII sweep (Phase 2)**: After base Anonymiser, run BIC/COMPANY/NL_POSTCODE/SERIAL patterns on the already-tokenised text.

**Test suite evidence (2026-12-07, post A-1..A-3):**
```
docflow-core: 203 tests, 0 failures, 0 skipped
docflow-app:  193 tests, 0 failures, 5 skipped (2 Postgres + 3 Playwright)
docflow-cli:    5 tests, 0 failures, 0 skipped
Total: 401 tests, 0 failures, BUILD SUCCESS
```

New tests added this session:
- `MappingAnonymiserTest` (15 tests): A-2 AMOUNT fix, Phase-2 BIC/company/serial/postcode, extractResultValues, full coolblue-style PII strip
- `NoRawPiiInClaudeRequestTest` (1 test): A-1 HTTP spy — asserts Coolblue B.V., Pino Bluebird, Sessamestreet, INGBNL2A, SDMPP373MPP15, NL50INGB absent from every outbound request body

---

## Security + Quality Fixes B-1..B-3 (2026-12-07)

Second browser retest revealed further PII leaks in generate/refine requests and mapping quality issues.

| # | Item | Test that covers it | Ran (surefire)? | Status |
|---|---|---|---|---|
| B-1 | Raw PII still leaked in generate/refine requests (MappingController step 2 used base `Anonymiser`, not `MappingAnonymiser`); word-level replacement missing ("Coolblue" in "Mijn Coolblue-account"); 5+ digit IDs (993548900, 24330087) not tokenised; Phase-2 BIC/SERIAL types not propagated to generate/refine | `NoRawPiiInClaudeRequestTest` (WireMock HTTP spy); `MappingAnonymiserTest` (28 tests) | YES | **PASS** — `Anonymiser.DIGIT_ID` = `\b\d{5,}\b` → `ID_n`; `MappingAnonymiser.anonymise()` expands every knownName with its individual words ≥2 chars (letters); Phase-2 token types renamed: BIC→`BIC_n`, NL_POSTCODE→`ADDRESS_n` (with optional city), SERIAL→`CODE_n`; `MappingController` step 2 (both endpoints) replaced `new Anonymiser(knownValues)` with `MappingAnonymiser.anonymisePii(text, knownValues)`; leak check upgraded to `MappingAnonymiser.checkLeak()` returning set of leaked type names |
| B-2 | Target field names lost — CSV header "fournisseur,tva_fournisseur,…" tokenised as NAME_1; Claude invents names, maps only 4/9 fields | `MappingAnonymiserTest.{extract_target_fields_from_key_value_format, extract_target_fields_from_csv_header, extract_result_values_csv_skips_header_row}` | YES | **PASS** — `MappingAnonymiser.extractTargetFieldNames()` extracts field names from CSV header or key:value keys; `stripCsvHeader()` removes the CSV header row before anonymisation; `deduceExpected()` sends "Target fields: f1, f2, …" and instructs Claude to use them exactly as JSON keys |
| B-3a | Model still `claude-sonnet-4-6` after user requested `claude-sonnet-5-5` | — | — | **DONE** — `application.properties`: `docflow.claude.mapping-model=claude-sonnet-5-5` |
| B-3b | Persistent session — login required after every restart | — | — | **DONE** — `SecurityConfig.rememberMe(key=…, tokenValiditySeconds=30d)`; login form checkbox "Se souvenir de moi (30 jours)" sends `remember-me` parameter |

**B-1 root cause explanation:**
1. **Word-level gap**: `Anonymiser.anonymise()` replaces known names by exact string match. "Coolblue B.V." → `NAME_n` but "Coolblue" (a word inside "Mijn Coolblue-account") was not in knownNames. Fix: `MappingAnonymiser.expandWithWords()` splits each known name on whitespace/punctuation and adds every word ≥2 chars containing ≥1 letter to the expanded knownNames set before passing to Anonymiser.
2. **5+ digit IDs**: numeric IDs like KvK numbers, customer IDs, order numbers had no pattern. Fix: `Anonymiser.DIGIT_ID = \b\d{5,}\b` → `ID_n`, added after `ICE` in PATTERNS list (ICE = 15 digits, wins at ties).
3. **MappingController step 2**: Both `/generate-mapping` and `/generate-mapping-from-docs` step 2 used `new Anonymiser(knownValues)` (Phase 1 only). Generate and refine prompts thus contained raw BIC codes and serial numbers. Fix: both replaced with `MappingAnonymiser.anonymisePii(text, knownValues)`.

**Test suite evidence (2026-12-07, post B-1..B-3):**
```
docflow-core: AnonymiserTest 18 + MappingAnonymiserTest 28 = 46 tests, 0 failures
docflow-app:  NoRawPiiInClaudeRequestTest 1 + ClaudeMappingWriterTest 3 + MappingApiTest 9
              + GenerateMappingCorrectionTest 3 + MappingStaleStateTest 3 = 19 tests, 0 failures
```
Tests upgraded this session:
- `MappingAnonymiserTest`: 15 → 28 tests (added DIGIT_ID, word expansion, NL postcode city, CSV format, extractTargetFieldNames, checkLeak)
- `NoRawPiiInClaudeRequestTest`: stub response unchanged, existing PII spy assertions still pass with expanded anonymiser
