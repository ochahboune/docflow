package io.docflow.app.legacy.api;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.docflow.app.storage.entity.ExampleEntity;
import io.docflow.app.storage.entity.LayoutEntity;
import io.docflow.app.storage.entity.MappingEntity;
import io.docflow.app.storage.entity.TransformationEntity;
import io.docflow.app.storage.repository.ExampleRepository;
import io.docflow.app.storage.repository.LayoutRepository;
import io.docflow.app.storage.repository.MappingRepository;
import io.docflow.app.storage.repository.TransformationRepository;
import io.docflow.core.legacy.ai.MappingWriter;
import io.docflow.core.legacy.anonymise.AnonymisedText;
import io.docflow.core.legacy.anonymise.WhitelistAnonymiser;
import io.docflow.core.document.DocumentText;
import io.docflow.core.mapping.MappingDefinition;
import io.docflow.core.mapping.MappingExtractor;
import io.docflow.core.mapping.MappingField;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;
import io.docflow.core.model.TransformationDefinition;
import io.docflow.core.values.ValueParser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.lang.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@ConditionalOnProperty(name = "docflow.legacy.enabled", havingValue = "true")
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Mappings", description = "Field mapping definition management")
public class MappingController {

    public static final int MAX_CORRECTION_ROUNDS = 2;

    private final MappingRepository mappingRepository;
    private final LayoutRepository layoutRepository;
    private final TransformationRepository transformationRepository;
    private final ExampleRepository exampleRepository;
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());
    private final ObjectMapper jsonMapper  = new ObjectMapper();

    @Nullable
    @Autowired(required = false)
    private MappingWriter mappingWriter;

    public MappingController(MappingRepository mappingRepository,
                             LayoutRepository layoutRepository,
                             TransformationRepository transformationRepository,
                             ExampleRepository exampleRepository) {
        this.mappingRepository = mappingRepository;
        this.layoutRepository = layoutRepository;
        this.transformationRepository = transformationRepository;
        this.exampleRepository = exampleRepository;
    }

    @GetMapping("/transformations/{id}/mappings")
    @Operation(summary = "List mappings for a transformation (across all layouts)")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<Map<String, Object>>> listMappings(@PathVariable Long id) {
        if (!transformationRepository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        List<Map<String, Object>> all = new ArrayList<>();
        for (LayoutEntity layout : layoutRepository.findByTransformationId(id)) {
            mappingRepository.findByLayoutId(layout.getId()).stream()
                .map(this::toMap).forEach(all::add);
        }
        return ResponseEntity.ok(all);
    }

    @PostMapping("/transformations/{id}/mappings")
    @Operation(summary = "Create a mapping for a transformation")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> createMapping(@PathVariable Long id,
                                                              @RequestBody Map<String, Object> req) {
        TransformationEntity transformation = transformationRepository.findById(id).orElse(null);
        if (transformation == null) return ResponseEntity.notFound().build();

        // Find or create a default layout for this transformation
        List<LayoutEntity> layouts = layoutRepository.findByTransformationId(id);
        LayoutEntity layout;
        if (layouts.isEmpty()) {
            layout = new LayoutEntity();
            layout.setTransformation(transformation);
            layout.setState("DRAFT");
            layout.setCreatedAt(LocalDateTime.now());
            layout.setUpdatedAt(LocalDateTime.now());
            layout = layoutRepository.save(layout);
        } else {
            layout = layouts.get(0);
        }

        MappingEntity entity = new MappingEntity();
        entity.setLayout(layout);
        entity.setDefinition((String) req.getOrDefault("definition", "{}"));
        entity.setState("DRAFT");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());

        return ResponseEntity.status(HttpStatus.CREATED).body(toMap(mappingRepository.save(entity)));
    }

    @GetMapping("/mappings/{id}")
    @Operation(summary = "Get a mapping by ID")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> getMapping(@PathVariable Long id) {
        return mappingRepository.findById(id)
            .map(m -> ResponseEntity.ok(toMap(m)))
            .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/mappings/{id}/submit")
    @Operation(summary = "Submit a mapping for validation (DRAFT → READY_FOR_VALIDATION)")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> submitMapping(@PathVariable Long id) {
        return mappingRepository.findById(id).map(m -> {
            if (!"DRAFT".equals(m.getState()) && !"NEEDS_UPDATE".equals(m.getState())) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                    .<Map<String, Object>>body(Map.of("error",
                        "Le mapping doit être à l'état Brouillon ou À mettre à jour pour être soumis ; état actuel : " + m.getState()));
            }
            String def = m.getDefinition();
            if (def == null || def.isBlank() || def.strip().equals("{}")) {
                return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .<Map<String, Object>>body(Map.of("error",
                        "La définition du mapping est vide — ajoutez des règles avant de soumettre"));
            }
            int fieldCount = countFieldsInDefinition(def);
            if (fieldCount == 0) {
                return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .<Map<String, Object>>body(Map.of("error",
                        "Le mapping ne contient aucun champ — ajoutez au moins une règle avant de soumettre"));
            }
            if (m.getFailingFields() != null && !m.getFailingFields().isBlank()) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                    .<Map<String, Object>>body(Map.of("error",
                        "Des champs sont en échec — tous les champs doivent passer les tests avant la soumission",
                        "failingFields", List.of(m.getFailingFields().split(","))));
            }
            m.setState("READY_FOR_VALIDATION");
            m.setUpdatedAt(LocalDateTime.now());
            return ResponseEntity.ok(toMap(mappingRepository.save(m)));
        }).orElse(ResponseEntity.notFound().build());
    }

    @SuppressWarnings("unchecked")
    private int countFieldsInDefinition(String yaml) {
        if (yaml == null || yaml.isBlank()) return 0;
        try {
            Map<String, Object> raw = yamlMapper.readValue(yaml, Map.class);
            List<?> fields = (List<?>) raw.getOrDefault("fields", List.of());
            return fields.size();
        } catch (Exception e) {
            return 0;
        }
    }

    @PostMapping("/mappings/{id}/validate")
    @Operation(summary = "Validate a mapping (READY_FOR_VALIDATION → VALIDATED)")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> validateMapping(@PathVariable Long id) {
        return mappingRepository.findById(id).map(m -> {
            if (!"READY_FOR_VALIDATION".equals(m.getState())) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                    .<Map<String, Object>>body(Map.of("error",
                        "Le mapping doit être à l'état À valider ; état actuel : " + m.getState()
                        + ". Appelez d'abord POST /mappings/{id}/submit."));
            }
            if (countFieldsInDefinition(m.getDefinition()) == 0) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                    .<Map<String, Object>>body(Map.of("error",
                        "Impossible de valider un mapping sans champs"));
            }
            m.setState("VALIDATED");
            m.setUpdatedAt(LocalDateTime.now());
            return ResponseEntity.ok(toMap(mappingRepository.save(m)));
        }).orElse(ResponseEntity.notFound().build());
    }

    /**
     * Generates a draft mapping from anonymised examples using Claude.
     *
     * <p>After generation, the mapping is compiled and tested against the real (unanonymised)
     * examples. If fields fail to match, up to {@value MAX_CORRECTION_ROUNDS} correction rounds
     * are attempted via {@link MappingWriter#refine}. If fields still fail after all rounds the
     * mapping is saved with state {@code NEEDS_AI} instead of {@code DRAFT}.
     *
     * <p>Request body: {@code {examples: [{text, expected}], fieldDescriptions: {field: desc}}}
     */
    @PostMapping("/transformations/{id}/generate-mapping")
    @Operation(summary = "Generate a draft mapping from examples using Claude AI")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> generateMapping(
            @PathVariable Long id,
            @RequestBody Map<String, Object> req) {

        TransformationEntity transformation = transformationRepository.findById(id).orElse(null);
        if (transformation == null) return ResponseEntity.notFound().build();

        // Validate inputs before checking cloud policy (empty examples is always a client error)
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rawExamples =
            (List<Map<String, Object>>) req.getOrDefault("examples", List.of());
        if (rawExamples.isEmpty()) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("error", "examples must not be empty"));
        }

        if (mappingWriter == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("error", "No AI mapping writer configured "
                    + "(set ANTHROPIC_API_KEY or configure Ollama)"));
        }

        @SuppressWarnings("unchecked")
        Map<String, String> extraDescs =
            (Map<String, String>) req.getOrDefault("fieldDescriptions", Map.of());

        TransformationDefinition transformDef = parseTransformDef(transformation.getDefinition(), extraDescs);

        List<String> allTexts = rawExamples.stream()
            .map(ex -> String.valueOf(ex.getOrDefault("text", "")))
            .collect(java.util.stream.Collectors.toList());
        WhitelistAnonymiser whitelistAnon = new WhitelistAnonymiser(allTexts);

        List<Map<String, Object>> anonExamples = new ArrayList<>();
        for (var ex : rawExamples) {
            String text = String.valueOf(ex.getOrDefault("text", ""));
            @SuppressWarnings("unchecked")
            Map<String, Object> expected = (Map<String, Object>) ex.getOrDefault("expected", Map.of());

            AnonymisedText anonText = whitelistAnon.anonymise(text);

            Map<String, Object> anonEx = new LinkedHashMap<>();
            anonEx.put("text", anonText.text());
            anonEx.put("expected", anonymiseExpected(expected, anonText.tokenMap(), whitelistAnon));
            anonExamples.add(anonEx);
        }

        String generator = "claude";

        MappingDefinition current;
        try {
            current = mappingWriter.generate(anonExamples, transformDef);
        } catch (MappingWriter.MappingGenerationException e) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("error", "AI generation failed: " + e.getMessage()));
        }

        // Compile and test on the real examples — up to MAX_CORRECTION_ROUNDS rounds
        ExtractionDebugResult debugResult = extractWithDebug(current, rawExamples, transformDef);
        List<String> failingFields = debugResult.failing();
        int round = 0;
        while (!failingFields.isEmpty() && round < MAX_CORRECTION_ROUNDS) {
            try {
                current = mappingWriter.refine(current, failingFields, anonExamples, transformDef);
                debugResult = extractWithDebug(current, rawExamples, transformDef);
                failingFields = debugResult.failing();
                round++;
            } catch (MappingWriter.MappingGenerationException e) {
                break;
            }
        }

        String state = failingFields.isEmpty() ? "DRAFT" : "NEEDS_AI";

        List<LayoutEntity> layouts = layoutRepository.findByTransformationId(id);
        LayoutEntity layout;
        if (layouts.isEmpty()) {
            layout = new LayoutEntity();
            layout.setTransformation(transformation);
            layout.setState("DRAFT");
            layout.setCreatedAt(LocalDateTime.now());
            layout.setUpdatedAt(LocalDateTime.now());
            layout = layoutRepository.save(layout);
        } else {
            layout = layouts.get(0);
        }

        MappingEntity entity = new MappingEntity();
        entity.setLayout(layout);
        entity.setDefinition(serializeToYaml(current));
        entity.setState(state);
        entity.setFailingFields(String.join(",", failingFields));
        entity.setCorrectionRounds(round);
        entity.setGenerator(generator);
        entity.setExtractionDebugJson(debugResult.debugJson());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());

        Map<String, Object> result = new LinkedHashMap<>(toMap(mappingRepository.save(entity)));
        result.put("generated", true);
        result.put("correctionRounds", round);
        result.put("failingFields", failingFields);
        result.put("generator", generator);
        result.put("extractionDebug", debugResult.debugJson());
        return ResponseEntity.status(HttpStatus.CREATED).body(result);
    }

    /**
     * Generates a mapping by comparing source documents against result documents.
     *
     * <p>Examples are loaded from the DB (POST /transformations/{id}/examples to register them).
     * For each stored pair, Claude deduces the {field: value} mapping by comparing source text(s)
     * against the result text, then generates extraction rules.
     */
    @PostMapping("/transformations/{id}/generate-mapping-from-docs")
    @Operation(summary = "Generate a mapping by comparing source and result documents with Claude")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> generateMappingFromDocs(
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, Object> req) {

        TransformationEntity transformation = transformationRepository.findById(id).orElse(null);
        if (transformation == null) return ResponseEntity.notFound().build();

        // Load examples from DB — UI persists them before clicking "Generate"
        List<ExampleEntity> storedExamples = exampleRepository.findByTransformationId(id);
        if (storedExamples.isEmpty()) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("error",
                    "Aucune paire d'exemples enregistrée pour cette transformation. "
                    + "Uploadez au moins une paire source/résultat."));
        }

        List<Map<String, Object>> rawPairs = new ArrayList<>();
        for (ExampleEntity ex : storedExamples) {
            if (ex.getSourceTextsJson() == null || ex.getResultText() == null
                    || ex.getResultText().isBlank()) continue;
            List<String> sourceTexts;
            try {
                sourceTexts = jsonMapper.readValue(ex.getSourceTextsJson(),
                    new TypeReference<List<String>>() {});
            } catch (Exception e) {
                continue;
            }
            if (sourceTexts.isEmpty()) continue;
            rawPairs.add(Map.of("sourceTexts", sourceTexts, "resultText", ex.getResultText()));
        }

        if (rawPairs.isEmpty()) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("error",
                    "Les paires enregistrées ne contiennent pas de texte extractible. "
                    + "Vérifiez que les fichiers ont été correctement uploadés."));
        }

        if (mappingWriter == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("error", "ANTHROPIC_API_KEY not configured"));
        }

        // Step 1: deduce {field: value} expected pairs from each source(s)/result doc pair
        List<Map<String, Object>> rawExamples = new ArrayList<>();
        for (var pair : rawPairs) {
            @SuppressWarnings("unchecked")
            List<String> sourceTexts = (List<String>) pair.get("sourceTexts");
            String resultText = String.valueOf(pair.get("resultText"));

            Map<String, Object> expected;
            try {
                expected = mappingWriter.deduceExpected(sourceTexts, resultText);
            } catch (MappingWriter.MappingGenerationException e) {
                return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(Map.of("error", "AI deduction failed: " + e.getMessage()));
            }
            if (expected.isEmpty()) {
                return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(Map.of("error",
                        "Claude could not find any matching fields between sources and result."));
            }
            String combinedSource = String.join("\n\n", sourceTexts);
            rawExamples.add(Map.of("text", combinedSource, "expected", expected));
        }

        // Step 2: run the standard generate-mapping logic with the deduced examples
        TransformationDefinition transformDef =
            parseTransformDef(transformation.getDefinition(), Map.of());

        List<String> allTexts2 = rawExamples.stream()
            .map(ex -> String.valueOf(ex.getOrDefault("text", "")))
            .collect(java.util.stream.Collectors.toList());
        WhitelistAnonymiser whitelistAnon2 = new WhitelistAnonymiser(allTexts2);

        List<Map<String, Object>> anonExamples = new ArrayList<>();
        for (var ex : rawExamples) {
            String text = String.valueOf(ex.getOrDefault("text", ""));
            @SuppressWarnings("unchecked")
            Map<String, Object> expected = (Map<String, Object>) ex.getOrDefault("expected", Map.of());

            AnonymisedText anonText = whitelistAnon2.anonymise(text);

            anonExamples.add(Map.of("text", anonText.text(),
                "expected", anonymiseExpected(expected, anonText.tokenMap(), whitelistAnon2)));
        }

        MappingDefinition current;
        try {
            current = mappingWriter.generate(anonExamples, transformDef);
        } catch (MappingWriter.MappingGenerationException e) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("error", "AI generation failed: " + e.getMessage()));
        }

        ExtractionDebugResult debugResult = extractWithDebug(current, rawExamples, transformDef);
        List<String> failingFields = debugResult.failing();
        int round = 0;
        while (!failingFields.isEmpty() && round < MAX_CORRECTION_ROUNDS) {
            try {
                current = mappingWriter.refine(current, failingFields, anonExamples, transformDef);
                debugResult = extractWithDebug(current, rawExamples, transformDef);
                failingFields = debugResult.failing();
                round++;
            } catch (MappingWriter.MappingGenerationException e) {
                break;
            }
        }

        String state = failingFields.isEmpty() ? "DRAFT" : "NEEDS_AI";

        List<LayoutEntity> layouts = layoutRepository.findByTransformationId(id);
        LayoutEntity layout;
        if (layouts.isEmpty()) {
            layout = new LayoutEntity();
            layout.setTransformation(transformation);
            layout.setState("DRAFT");
            layout.setCreatedAt(LocalDateTime.now());
            layout.setUpdatedAt(LocalDateTime.now());
            layout = layoutRepository.save(layout);
        } else {
            layout = layouts.get(0);
        }

        MappingEntity entity = new MappingEntity();
        entity.setLayout(layout);
        entity.setDefinition(serializeToYaml(current));
        entity.setState(state);
        entity.setFailingFields(String.join(",", failingFields));
        entity.setCorrectionRounds(round);
        entity.setGenerator("claude");
        entity.setExtractionDebugJson(debugResult.debugJson());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());

        Map<String, Object> result = new LinkedHashMap<>(toMap(mappingRepository.save(entity)));
        result.put("generated", true);
        result.put("correctionRounds", round);
        result.put("failingFields", failingFields);
        result.put("generator", "claude");
        result.put("extractionDebug", debugResult.debugJson());
        return ResponseEntity.status(HttpStatus.CREATED).body(result);
    }

    /**
     * Tests a mapping against the real (unanonymised) examples and returns all field names
     * that do not extract the expected value from at least one example.
     */
    List<String> extractFailingFields(MappingDefinition mapping,
                                       List<Map<String, Object>> rawExamples) {
        return extractWithDebug(mapping, rawExamples).failing();
    }

    public record ExtractionDebugResult(List<String> failing, String debugJson) {}

    public ExtractionDebugResult extractWithDebug(MappingDefinition mapping,
                                            List<Map<String, Object>> rawExamples) {
        return extractWithDebug(mapping, rawExamples, null);
    }

    /**
     * Score the mapping against rawExamples.
     * When transformDef is provided, every field declared in its schema that was not
     * included in any example's expected map is treated as "non mappé" (failing).
     * This ensures the score denominator is the full set of target fields, not just
     * the subset that Claude happened to deduce.
     */
    public ExtractionDebugResult extractWithDebug(MappingDefinition mapping,
                                            List<Map<String, Object>> rawExamples,
                                            @Nullable TransformationDefinition transformDef) {
        Set<String> failing = new LinkedHashSet<>();
        List<Map<String, Object>> pairResults = new ArrayList<>();
        MappingExtractor extractor = new MappingExtractor();

        // Collect all fields that appear in at least one example's expected map
        Set<String> expectedFields = new LinkedHashSet<>();

        int pairIdx = 0;
        for (var ex : rawExamples) {
            String text = String.valueOf(ex.getOrDefault("text", ""));
            @SuppressWarnings("unchecked")
            Map<String, Object> expected = (Map<String, Object>) ex.getOrDefault("expected", Map.of());

            DocumentText docText = DocumentText.of(text, DocumentText.TextSource.TEXT_LAYER, 1);
            ExtractionResult extraction = extractor.extract(mapping, docText);

            List<Map<String, Object>> fieldResults = new ArrayList<>();
            for (Map.Entry<String, Object> entry : expected.entrySet()) {
                String field = entry.getKey();
                expectedFields.add(field);
                String expectedVal = normalizeValue(String.valueOf(entry.getValue()));
                FieldValue fv = extraction.fields().get(field);
                String extractedRaw = (fv != null && fv.rawText() != null) ? fv.rawText() : null;
                String extractedNorm = extractedRaw != null ? normalizeValue(extractedRaw) : "";
                boolean passed = expectedVal.equals(extractedNorm);
                if (!passed) failing.add(field);

                String reason = null;
                if (!passed) {
                    if (extractedRaw == null) {
                        reason = "ancre introuvable dans le document";
                    } else if (!extractedNorm.isEmpty()) {
                        reason = "valeur différente";
                    } else {
                        reason = "motif de valeur sans correspondance";
                    }
                }

                Map<String, Object> fr = new LinkedHashMap<>();
                fr.put("name", field);
                fr.put("extracted", extractedRaw);
                fr.put("expected", entry.getValue());
                fr.put("passed", passed);
                fr.put("reason", reason);
                fieldResults.add(fr);
            }

            // Unmapped target fields (in schema but not in this example's expected):
            // add them as failing entries to this pair's debug output
            if (transformDef != null) {
                for (String targetField : transformDef.getSchemaProperties().keySet()) {
                    if (!expected.containsKey(targetField)) {
                        Map<String, Object> fr = new LinkedHashMap<>();
                        fr.put("name", targetField);
                        fr.put("extracted", null);
                        fr.put("expected", null);
                        fr.put("passed", false);
                        fr.put("reason", "non mappé");
                        fieldResults.add(fr);
                    }
                }
            }

            Map<String, Object> pair = new LinkedHashMap<>();
            pair.put("pairIndex", pairIdx++);
            pair.put("fields", fieldResults);
            pairResults.add(pair);
        }

        // Any target field absent from every example's expected → failing
        if (transformDef != null) {
            for (String targetField : transformDef.getSchemaProperties().keySet()) {
                if (!expectedFields.contains(targetField)) {
                    failing.add(targetField);
                }
            }
        }

        String debugJson;
        try {
            debugJson = new com.fasterxml.jackson.databind.ObjectMapper()
                .writeValueAsString(pairResults);
        } catch (Exception e) {
            debugJson = "[]";
        }

        return new ExtractionDebugResult(List.copyOf(failing), debugJson);
    }

    /**
     * Normalize a field value for comparison.
     * Uses ValueParser so that date and number representations that differ only in
     * format compare equal (e.g. "19 april 2014" == "2014-04-19", "593,36" == "593.36").
     * Plain text falls back to case-insensitive comparison without truncation.
     */
    public String normalizeValue(String s) {
        if (s == null) return "";
        s = s.trim();
        if (s.isEmpty()) return "";

        String asDate = ValueParser.normalizeDate(s);
        if (asDate != null) return asDate;

        java.math.BigDecimal asNum = ValueParser.parseNumber(s);
        if (asNum != null) return asNum.stripTrailingZeros().toPlainString();

        return s.toLowerCase(Locale.ROOT);
    }

    private TransformationDefinition parseTransformDef(String yaml,
                                                        Map<String, String> extraDescs) {
        TransformationDefinition def = new TransformationDefinition();
        if (yaml != null && !yaml.isBlank()) {
            try {
                def = yamlMapper.readValue(yaml, TransformationDefinition.class);
            } catch (Exception ignored) {}
        }
        if (!extraDescs.isEmpty()) {
            Map<String, String> merged = new LinkedHashMap<>(def.getFieldDescriptions());
            merged.putAll(extraDescs);
            def.setFieldDescriptions(merged);
        }
        return def;
    }

    private Map<String, Object> anonymiseExpected(Map<String, Object> expected,
                                                   Map<String, String> tokenMap,
                                                   WhitelistAnonymiser anon) {
        Map<String, String> originalToToken = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : tokenMap.entrySet()) {
            originalToToken.put(e.getValue(), e.getKey());
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : expected.entrySet()) {
            String valStr = String.valueOf(e.getValue());
            String token = originalToToken.get(valStr);
            if (token == null) {
                // Multi-word or value not in direct tokenMap — run through the shared session.
                // The session already has tokens for each word so this is deterministic.
                token = anon.anonymise(valStr).text();
            }
            result.put(e.getKey(), token);
        }
        return result;
    }

    private String serializeToYaml(MappingDefinition def) {
        List<Map<String, Object>> fieldMaps = new ArrayList<>();
        for (MappingField f : def.getFields()) {
            Map<String, Object> fm = new LinkedHashMap<>();
            fm.put("name", f.name());
            fm.put("anchor", f.anchor());
            fm.put("position", f.position() != null ? f.position().name() : "SAME_LINE");
            if (f.valuePattern() != null) fm.put("valuePattern", f.valuePattern());
            if (f.valueType() != null)    fm.put("valueType", f.valueType());
            fm.put("required", f.required());
            fieldMaps.add(fm);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("fields", fieldMaps);
        try {
            return yamlMapper.writeValueAsString(root);
        } catch (Exception e) {
            return "fields: []";
        }
    }

    @PostMapping("/transformations/{id}/rescore-mappings")
    @Operation(summary = "Re-score all non-validated mappings for a transformation against current example pairs")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<Map<String, Object>>> rescoreMappings(@PathVariable Long id) {
        TransformationEntity transformation = transformationRepository.findById(id).orElse(null);
        if (transformation == null) return ResponseEntity.notFound().build();

        List<ExampleEntity> storedExamples = exampleRepository.findByTransformationId(id);
        if (storedExamples.isEmpty()) {
            return ResponseEntity.ok(List.of());
        }

        // Build rawExamples from DB (same as generate-mapping-from-docs, but without AI deduction —
        // the examples must already have expectedJson stored)
        List<Map<String, Object>> rawExamples = new ArrayList<>();
        for (ExampleEntity ex : storedExamples) {
            if (ex.getSourceTextsJson() == null || ex.getResultText() == null) continue;
            List<String> sourceTexts;
            try {
                sourceTexts = jsonMapper.readValue(ex.getSourceTextsJson(),
                    new TypeReference<List<String>>() {});
            } catch (Exception e) { continue; }
            if (sourceTexts.isEmpty()) continue;

            Map<String, Object> expected = Map.of();
            if (ex.getExpectedJson() != null && !ex.getExpectedJson().isBlank()
                    && !ex.getExpectedJson().equals("{}")) {
                try {
                    expected = jsonMapper.readValue(ex.getExpectedJson(),
                        new TypeReference<Map<String, Object>>() {});
                } catch (Exception ignored) {}
            }
            String combinedSource = String.join("\n\n", sourceTexts);
            rawExamples.add(Map.of("text", combinedSource, "expected", expected));
        }

        TransformationDefinition transformDef = parseTransformDef(transformation.getDefinition(), Map.of());

        List<MappingEntity> mappings = new ArrayList<>();
        for (LayoutEntity layout : layoutRepository.findByTransformationId(id)) {
            mappings.addAll(mappingRepository.findByLayoutId(layout.getId()));
        }
        List<Map<String, Object>> updated = new ArrayList<>();

        for (MappingEntity mapping : mappings) {
            MappingDefinition def;
            try {
                def = yamlMapper.readValue(mapping.getDefinition(), MappingDefinition.class);
            } catch (Exception e) { continue; }

            ExtractionDebugResult result = extractWithDebug(def, rawExamples, transformDef);
            String failingCsv = String.join(",", result.failing());
            mapping.setFailingFields(failingCsv.isEmpty() ? null : failingCsv);
            mapping.setExtractionDebugJson(result.debugJson());
            mapping.setUpdatedAt(LocalDateTime.now());

            // VALIDATED mapping with newly-failing fields transitions to NEEDS_UPDATE
            if ("VALIDATED".equals(mapping.getState()) && !result.failing().isEmpty()) {
                mapping.setState("NEEDS_UPDATE");
            }

            mappingRepository.save(mapping);
            updated.add(toMap(mapping));
        }

        return ResponseEntity.ok(updated);
    }

    private Map<String, Object> toMap(MappingEntity m) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", m.getId());
        map.put("layoutId", m.getLayout() != null ? m.getLayout().getId() : null);
        map.put("definition", m.getDefinition());
        map.put("version", m.getVersion());
        map.put("state", m.getState());
        String ff = m.getFailingFields();
        map.put("failingFields", (ff == null || ff.isBlank())
            ? List.of()
            : List.of(ff.split(",")));
        map.put("correctionRounds", m.getCorrectionRounds());
        map.put("generator", m.getGenerator());
        map.put("extractionDebug", m.getExtractionDebugJson());
        map.put("createdAt", m.getCreatedAt());
        map.put("updatedAt", m.getUpdatedAt());
        return map;
    }
}
