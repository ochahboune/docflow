package io.docflow.app.storage.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.docflow.app.storage.entity.DocumentEntity;
import io.docflow.app.storage.entity.RecordEntity;
import io.docflow.app.storage.entity.TransformationEntity;
import io.docflow.app.storage.repository.DocumentRepository;
import io.docflow.app.storage.repository.LayoutRepository;
import io.docflow.app.storage.repository.MappingRepository;
import io.docflow.app.storage.repository.RecordRepository;
import io.docflow.app.storage.repository.TransformationRepository;
import io.docflow.core.check.*;
import io.docflow.core.document.DocumentText;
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

import java.time.LocalDateTime;
import java.util.*;

@Service
public class DocumentProcessingService {

    private final DocumentRepository documentRepository;
    private final TransformationRepository transformationRepository;
    private final LayoutRepository layoutRepository;
    private final MappingRepository mappingRepository;
    private final RecordRepository recordRepository;
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

    public DocumentProcessingService(DocumentRepository documentRepository,
                                     TransformationRepository transformationRepository,
                                     LayoutRepository layoutRepository,
                                     MappingRepository mappingRepository,
                                     RecordRepository recordRepository) {
        this.documentRepository = documentRepository;
        this.transformationRepository = transformationRepository;
        this.layoutRepository = layoutRepository;
        this.mappingRepository = mappingRepository;
        this.recordRepository = recordRepository;
    }

    @Transactional
    public RecordEntity process(Long documentId, Long transformationId) {
        DocumentEntity doc = documentRepository.findById(documentId)
            .orElseThrow(() -> new IllegalArgumentException("Document not found: " + documentId));

        if (doc.getTextContent() == null || doc.getTextContent().isBlank()) {
            throw new IllegalStateException("Document " + documentId + " has no text content to process");
        }

        TransformationEntity transformation = transformationRepository.findById(transformationId)
            .orElseThrow(() -> new IllegalArgumentException("Transformation not found: " + transformationId));

        // Build DocumentText from stored text content
        DocumentText documentText = DocumentText.of(doc.getTextContent(),
                DocumentText.TextSource.TEXT_LAYER, 1);

        // Find validated mapping for this transformation
        MappingDefinition mappingDef = loadValidatedMapping(transformationId);

        // Extract fields using mapping
        ExtractionResult extraction;
        if (mappingDef != null) {
            extraction = new MappingExtractor().extract(mappingDef, documentText);
        } else {
            extraction = new ExtractionResult(Map.of(), List.of("no_validated_mapping"), ProcessingPath.MAPPING);
        }

        // Build checks from transformation definition YAML
        List<Check> checks = parseChecks(transformation.getDefinition());

        // Run checks and produce record
        RecordResult result = new RecordBuilder(checks).build(extraction, documentText, extraction.path());

        // Persist
        RecordEntity record = new RecordEntity();
        record.setDocument(doc);
        record.setStatus(result.status().name());
        record.setDataJson(serializeFields(extraction));
        record.setChecksJson(serializeChecks(result));
        record.setPath(result.path() != null ? result.path().name() : "MAPPING");
        record.setCreatedAt(LocalDateTime.now());
        RecordEntity saved = recordRepository.save(record);

        doc.setTransformation(transformation);
        doc.setStatus("PROCESSED");
        documentRepository.save(doc);

        return saved;
    }

    private MappingDefinition loadValidatedMapping(Long transformationId) {
        return layoutRepository.findByTransformationId(transformationId).stream()
            .flatMap(layout -> mappingRepository.findByLayoutId(layout.getId()).stream())
            .filter(m -> "VALIDATED".equals(m.getState()))
            .findFirst()
            .map(m -> parseMappingDefinition(m.getDefinition()))
            .orElse(null);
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
                            "no domain checks defined — transformation cannot safely accept documents");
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
}
