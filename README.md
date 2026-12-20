# Docflow

Deterministic document-transformation server. Source documents in (PDF, DOCX,
images, structured data), validated mappings in the middle, filled Word +
PDF templates out — with strict safety checks and per-field provenance.

One jar = Spring Boot REST API (`/api/v1`) + web UI (`/ui`) + CLI. Java 21,
Spring Boot 3, Maven. French-first.

> **Status: portfolio / archived.** Docflow is not under active commercial
> development. It is preserved as a code sample of a deterministic (no-AI)
> document pipeline with Ed25519-signed per-customer licensing, ProGuard
> obfuscation, Windows installer (jpackage + Inno Setup), and offline
> verification. The licensing + signing infrastructure lives in the companion
> repo [`docflow-signing`](https://github.com/ochahboune/docflow-signing).

## What it does

- **Extract** fields from source documents, with each extracted scalar citing
  the exact line/page where it was found.
- **Map** source fields to target fields via per-customer modules (Maven
  jars, loaded at runtime from a `mappings/` directory).
- **Verify** every produced value with deterministic rules: BigDecimal
  arithmetic, exact-line citation checks, confusable-pair guards, template-
  preserving POI-based Word rendering.
- **Fail closed.** `ACCEPTED` only if every enabled check passes; any single
  failure → `REVIEW`. A check that cannot be evaluated FAILS.
- **Never computes via AI.** The AI, when used for extraction, proposes;
  code computes and verifies.

## Stack

- Java 21, Spring Boot 3, Thymeleaf + HTMX
- Apache POI (`poi-tl`) for template-preserving DOCX rendering
- H2 (dev) / PostgreSQL (prod), Flyway migrations
- Ed25519 licence signatures + per-customer module keys
- Windows installer: jpackage app-image + Inno Setup 6 + optional code signing
  (DigiCert KeyLocker / SSL.com eSigner)
- LibreOffice (headless, portable) for DOCX → PDF

## Modules

```
docflow-core         — engine (no Spring, no web, no DB)
docflow-app          — Spring Boot: api, ui, jobs, storage
docflow-cli          — thin CLI over the REST API
docflow-engine       — shipped fat jar (the Windows installer bundles this)
docflow-api          — shared DTOs for mapping modules
docflow-codegen-*    — Maven plugin that scaffolds a mapping module
docflow-mapping-*    — example mappings (CRA → Facture, invoice-chain)
docflow-licence-cli  — Ed25519 licence issuer + verifier (operator tool)
docflow-module-cli   — package / sign / verify `.dfmod` module bundles
installer/           — Inno Setup script + French user guide
```

## Safety rules (non-negotiable)

1. `ACCEPTED` only if every enabled check passes; any single failure → `REVIEW`.
2. A check that cannot be evaluated fails.
3. Every scalar cites a line number; code verifies the line contains the value.
4. Confusable field pairs always have a distinguishing check.
5. `BigDecimal` for amounts. Dates copied as written, verified, then normalised in code.
6. Text layer only after a sanity check; OCR documents follow the review policy.
7. The AI never computes; code computes.
8. Only human-validated mappings run unattended.
9. Never weaken or rewrite a test to make it pass.

## Licence

Proprietary. See `LICENCE.txt` in the engine resources. This public mirror is
for portfolio/reference only; commercial use requires a signed licence.
