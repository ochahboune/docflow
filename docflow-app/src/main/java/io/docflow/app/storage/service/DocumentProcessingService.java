package io.docflow.app.storage.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.docflow.app.storage.entity.DocumentEntity;
import io.docflow.app.storage.entity.LayoutEntity;
import io.docflow.app.storage.entity.RecordEntity;
import io.docflow.app.storage.entity.TransformationEntity;
import io.docflow.app.storage.repository.DocumentRepository;
import io.docflow.app.storage.repository.LayoutRepository;
import io.docflow.app.storage.repository.MappingRepository;
import io.docflow.app.storage.repository.RecordRepository;
import io.docflow.app.storage.repository.TransformationRepository;
import io.docflow.core.check.*;
import io.docflow.core.document.PdfTextExtractor;
import io.docflow.core.document.DocumentText;
import io.docflow.core.layout.LabelFingerprint;
import io.docflow.core.layout.LayoutIdentifier;
import io.docflow.core.model.CheckResult;
import io.docflow.core.mapping.MappingDefinition;
import io.docflow.core.mapping.MappingExtractor;
import io.docflow.core.mapping.MappingField;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.ProcessingPath;
import io.docflow.core.record.RecordBuilder;
import io.docflow.core.record.RecordResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.util.*;
import java.util.Objects;

@Service
public class DocumentProcessingService {

    private final DocumentRepository documentRepository;
    private final TransformationRepository transformationRepository;
    private final LayoutRepository layoutRepository;
    private final MappingRepository mappingRepository;
    private final RecordRepository recordRepository;
    private final FileStorageService fileStorageService;
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

    public DocumentProcessingService(DocumentRepository documentRepository,
                                     TransformationRepository transformationRepository,
                                     LayoutRepository layoutRepository,
                                     MappingRepository mappingRepository,
                                     RecordRepository recordRepository,
                                     FileStorageService fileStorageService) {
        this.documentRepository = documentRepository;
        this.transformationRepository = transformationRepository;
        this.layoutRepository = layoutRepository;
        this.mappingRepository = mappingRepository;
        this.recordRepository = recordRepository;
        this.fileStorageService = fileStorageService;
    }

    @Transactional
    public RecordEntity process(Long documentId, Long transformationId) {
        DocumentEntity doc = documentRepository.findById(documentId)
            .orElseThrow(() -> new IllegalArgumentException("Document not found: " + documentId));

        if (doc.getTextContent() == null || doc.getTextContent().isBlank()) {
            // P-2: document was uploaded before text extraction was added — try re-extracting from stored file
            String reextracted = tryReextract(doc);
            if (reextracted == null || reextracted.isBlank()) {
                throw new IllegalStateException("Document " + documentId + " has no text content to process");
            }
            doc.setTextContent(reextracted);
            doc.setTextSource("TEXT_LAYER");
            documentRepository.save(doc);
        }

        TransformationEntity transformation = transformationRepository.findById(transformationId)
            .orElseThrow(() -> new IllegalArgumentException("Transformation not found: " + transformationId));

        // AR12: honour the document's actual text source (OCR vs TEXT_LAYER)
        DocumentText.TextSource textSource = "OCR".equalsIgnoreCase(doc.getTextSource())
                ? DocumentText.TextSource.OCR
                : DocumentText.TextSource.TEXT_LAYER;
        DocumentText documentText = DocumentText.of(doc.getTextContent(), textSource, 1);

        ExtractionResult extraction = selectByLayoutIdentity(
                transformationId, documentText, transformation.getDefinition());

        // Build checks from transformation definition YAML
        List<Check> checks = parseChecks(transformation.getDefinition());

        // Run checks and produce record
        RecordResult result = new RecordBuilder(checks).build(extraction, documentText, extraction.path());

        // Persist
        RecordEntity record = new RecordEntity();
        record.setDocument(doc);
        record.setStatus(result.status().name());
        record.setDataJson(serializeFields(extraction));
        String checksJson = serializeChecks(result);
        record.setChecksJson(checksJson);
        record.setPath(result.path() != null ? result.path().name() : "MAPPING");
        record.setCreatedAt(LocalDateTime.now());

        // Safety invariant: ACCEPTED requires all checks passed and at least one result.
        // This should always hold given RecordBuilder logic, but assert explicitly to
        // catch any future regression that bypasses the builder.
        if ("ACCEPTED".equals(record.getStatus())) {
            assertAllChecksPassed(checksJson);
        }

        RecordEntity saved = recordRepository.save(record);

        doc.setTransformation(transformation);
        doc.setStatus("PROCESSED");
        documentRepository.save(doc);

        return saved;
    }

    private String tryReextract(DocumentEntity doc) {
        byte[] bytes = fileStorageService.load(doc.getFileHash()).orElse(null);
        if (bytes == null) return null;
        String name = doc.getFileName() != null ? doc.getFileName().toLowerCase() : "";
        try {
            if (name.endsWith(".pdf")) {
                File tmp = File.createTempFile("docflow-reex-", ".pdf");
                try {
                    Files.write(tmp.toPath(), bytes);
                    return PdfTextExtractor.extractRaw(tmp);
                } finally { tmp.delete(); }
            } else if (name.endsWith(".docx")) {
                try (org.apache.poi.xwpf.usermodel.XWPFDocument xd =
                         new org.apache.poi.xwpf.usermodel.XWPFDocument(new java.io.ByteArrayInputStream(bytes));
                     org.apache.poi.xwpf.extractor.XWPFWordExtractor ex =
                         new org.apache.poi.xwpf.extractor.XWPFWordExtractor(xd)) {
                    return ex.getText();
                }
            } else {
                return new String(bytes, StandardCharsets.UTF_8);
            }
        } catch (Exception ignored) {}
        return null;
    }

    /**
     * Selects the validated layout whose identity matches the document, then extracts fields.
     *
     * <p>Layout selection rules (in priority order):
     * <ol>
     *   <li>If any layout has a non-null {@code identityKey}: run {@link LayoutIdentifier} with
     *       the transformation's {@code identity_rule} (default "ice") against the document and
     *       keep only layouts whose key equals the extracted value.
     *       0 matches → AI path; 2+ matches → REVIEW (ambiguous_identity).</li>
     *   <li>If all layouts have null identity keys: label-fingerprint fallback — compute the
     *       Jaccard similarity between the mapping's anchor labels and the document's label lines.
     *       Layouts whose similarity ≥ {@code identity_threshold} (default 0.8) are candidates.
     *       0 candidates → AI path; 1 candidate → extract; 2+ → REVIEW (ambiguous_fingerprint).</li>
     * </ol>
     */
    private ExtractionResult selectByLayoutIdentity(Long transformationId,
                                                     DocumentText documentText,
                                                     String transformDef) {
        List<LayoutEntity> allLayouts = layoutRepository.findByTransformationId(transformationId);

        List<LayoutEntity> withKey = allLayouts.stream()
                .filter(l -> l.getIdentityKey() != null)
                .filter(this::hasValidatedMapping)
                .toList();
        List<LayoutEntity> nullKey = allLayouts.stream()
                .filter(l -> l.getIdentityKey() == null)
                .filter(this::hasValidatedMapping)
                .toList();

        if (!withKey.isEmpty()) {
            String rule = parseIdentityRule(transformDef);
            String docKey = new LayoutIdentifier(rule).identify(documentText).orElse(null);
            List<LayoutEntity> matches = withKey.stream()
                    .filter(l -> l.getIdentityKey().equals(docKey))
                    .toList();
            if (matches.size() == 1) return extractFromLayout(matches.get(0), documentText);
            if (matches.size() > 1)
                return new ExtractionResult(Map.of(), List.of("ambiguous_identity"), ProcessingPath.MAPPING);
            return new ExtractionResult(Map.of(), List.of("no_identity_match"), ProcessingPath.AI);
        }

        // All layouts have null identity key — label-fingerprint fallback
        if (nullKey.isEmpty())
            return new ExtractionResult(Map.of(), List.of("no_validated_mapping"), ProcessingPath.MAPPING);

        Set<String> docLabels = LabelFingerprint.fromDocument(documentText);
        double threshold = parseIdentityThreshold(transformDef);

        List<LayoutEntity> fingerprintMatches = nullKey.stream()
                .filter(l -> LabelFingerprint.matches(layoutAnchorFingerprint(l), docLabels, threshold))
                .toList();

        if (fingerprintMatches.size() == 1) return extractFromLayout(fingerprintMatches.get(0), documentText);
        if (fingerprintMatches.size() > 1)
            return new ExtractionResult(Map.of(), List.of("ambiguous_fingerprint"), ProcessingPath.MAPPING);
        return new ExtractionResult(Map.of(), List.of("no_fingerprint_match"), ProcessingPath.AI);
    }

    private Set<String> layoutAnchorFingerprint(LayoutEntity layout) {
        return mappingRepository.findByLayoutId(layout.getId()).stream()
                .filter(m -> "VALIDATED".equals(m.getState()))
                .map(m -> parseMappingDefinition(m.getDefinition()))
                .filter(Objects::nonNull)
                .findFirst()
                .map(md -> LabelFingerprint.fromAnchors(md.getFields()))
                .orElse(Set.of());
    }

    private double parseIdentityThreshold(String yaml) {
        if (yaml == null || yaml.isBlank()) return LabelFingerprint.DEFAULT_THRESHOLD;
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = yamlMapper.readValue(yaml, Map.class);
            Object t = raw.get("identity_threshold");
            if (t instanceof Number n) return n.doubleValue();
        } catch (Exception ignored) {}
        return LabelFingerprint.DEFAULT_THRESHOLD;
    }

    private boolean hasValidatedMapping(LayoutEntity layout) {
        return mappingRepository.findByLayoutId(layout.getId()).stream()
                .anyMatch(m -> "VALIDATED".equals(m.getState()));
    }

    private ExtractionResult extractFromLayout(LayoutEntity layout, DocumentText documentText) {
        return mappingRepository.findByLayoutId(layout.getId()).stream()
                .filter(m -> "VALIDATED".equals(m.getState()))
                .map(m -> parseMappingDefinition(m.getDefinition()))
                .filter(Objects::nonNull)
                .map(md -> new MappingExtractor().extract(md, documentText))
                .findFirst()
                .orElse(new ExtractionResult(Map.of(), List.of("no_validated_mapping"),
                        ProcessingPath.MAPPING));
    }

    private String parseIdentityRule(String yaml) {
        if (yaml == null || yaml.isBlank()) return "ice";
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = yamlMapper.readValue(yaml, Map.class);
            Object rule = raw.get("identity_rule");
            return rule != null ? rule.toString() : "ice";
        } catch (Exception e) {
            return "ice";
        }
    }

    @SuppressWarnings("unchecked")
    private MappingDefinition parseMappingDefinition(String yaml) {
        if (yaml == null || yaml.isBlank()) return null;
        try {
            Map<String, Object> raw = yamlMapper.readValue(yaml, Map.class);
            List<Map<String, Object>> fieldMaps = (List<Map<String, Object>>) raw.getOrDefault("fields", List.of());
            List<MappingField> fields = fieldMaps.stream().map(fm -> new MappingField(
                str(fm, "name"),
                str(fm, "anchor"),
                parsePosition(str(fm, "position")),
                str(fm, "valuePattern"),
                str(fm, "valueType"),
                Boolean.TRUE.equals(fm.get("required"))
            )).toList();
            return new MappingDefinition(null, null, fields, raw);
        } catch (Exception e) {
            return null;
        }
    }

    private MappingField.PositionRule parsePosition(String s) {
        if (s == null) return MappingField.PositionRule.SAME_LINE;
        return switch (s.toUpperCase()) {
            case "NEXT_LINE" -> MappingField.PositionRule.NEXT_LINE;
            case "BLOCK" -> MappingField.PositionRule.BLOCK;
            default -> MappingField.PositionRule.SAME_LINE;
        };
    }

    @SuppressWarnings("unchecked")
    private List<Check> parseChecks(String yaml) {
        if (yaml == null || yaml.isBlank()) return List.of();
        try {
            Map<String, Object> raw = yamlMapper.readValue(yaml, Map.class);
            List<Map<String, Object>> rules = (List<Map<String, Object>>) raw.getOrDefault("checks",
                raw.getOrDefault("rules", List.of()));
            List<Check> checks = new ArrayList<>();
            for (Map<String, Object> rule : rules) {
                Check c = buildCheck(rule);
                if (c != null) checks.add(c);
            }
            boolean hasDomainChecks = checks.stream().anyMatch(c -> !(c instanceof EvidenceCheck));
            // AR4: a transformation with no domain checks cannot safely accept any document.
            // Add a system-fail check so RecordBuilder returns REVIEW, not ACCEPTED.
            if (!hasDomainChecks) {
                checks.add(0, new Check() {
                    @Override public String id() { return "system"; }
                    @Override public CheckResult evaluate(io.docflow.core.model.ExtractionResult extraction, io.docflow.core.document.DocumentText document) {
                        return CheckResult.fail("system",
                            "Aucune vérification définie — la transformation ne peut pas accepter de document en sécurité.");
                    }
                });
            }
            // Always include EvidenceCheck
            if (checks.stream().noneMatch(c -> c instanceof EvidenceCheck)) {
                checks.add(new EvidenceCheck());
            }
            return checks;
        } catch (Exception e) {
            return List.of(new EvidenceCheck());
        }
    }

    @SuppressWarnings("unchecked")
    private Check buildCheck(Map<String, Object> rule) {
        String type = str(rule, "type");
        if (type == null) return null;
        String id = str(rule, "id") != null ? str(rule, "id") : type;
        return switch (type.toLowerCase()) {
            case "sum" -> {
                List<String> addends = (List<String>) rule.getOrDefault("addends", List.of());
                String result = str(rule, "result") != null ? str(rule, "result") : str(rule, "total");
                yield new SumCheck(id, addends, result);
            }
            case "evidence" -> new EvidenceCheck();
            case "pattern" -> {
                String field = str(rule, "field");
                String pattern = str(rule, "pattern");
                boolean req = Boolean.TRUE.equals(rule.get("required"));
                yield (field != null && pattern != null) ? new PatternCheck(id, field, pattern, req) : null;
            }
            case "required" -> {
                String field = str(rule, "field");
                yield field != null ? new RequiredCheck(id, field) : null;
            }
            case "distinct" -> {
                List<String> fields = (List<String>) rule.getOrDefault("fields", List.of());
                yield fields.size() >= 2 ? new DistinctFieldsCheck(id, fields) : null;
            }
            case "scan_policy" -> {
                String policy = str(rule, "policy") != null ? str(rule, "policy") : "review";
                yield new ScanPolicyCheck(id, policy);
            }
            default -> null;
        };
    }

    private String str(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v != null ? v.toString() : null;
    }

    private String serializeFields(ExtractionResult extraction) {
        try {
            var data = new LinkedHashMap<String, Object>();
            extraction.fields().forEach((k, fv) -> {
                if (fv.value() != null) data.put(k, fv.value().toString());
            });
            return new ObjectMapper().writeValueAsString(data);
        } catch (Exception e) {
            return "{}";
        }
    }

    private String serializeChecks(RecordResult result) {
        try {
            var list = result.checkResults().stream().map(cr -> Map.of(
                "id", cr.checkId(),
                "passed", cr.passed(),
                "message", cr.message() != null ? cr.message() : ""
            )).toList();
            return new ObjectMapper().writeValueAsString(list);
        } catch (Exception e) {
            return "[]";
        }
    }

    private void assertAllChecksPassed(String checksJson) {
        if (checksJson == null || checksJson.isBlank() || "[]".equals(checksJson.strip())) {
            throw new IllegalStateException(
                "ACCEPTED status requires at least one check result — no checks were recorded");
        }
        try {
            var list = new ObjectMapper().readValue(checksJson, new com.fasterxml.jackson.core.type.TypeReference<List<Map<String, Object>>>() {});
            for (var c : list) {
                Object passed = c.get("passed");
                if (!Boolean.TRUE.equals(passed)) {
                    throw new IllegalStateException(
                        "ACCEPTED status requires all checks to have passed=true; check '"
                        + c.get("id") + "' has passed=" + passed);
                }
            }
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("ACCEPTED status: cannot parse checksJson to verify invariant", e);
        }
    }
}
