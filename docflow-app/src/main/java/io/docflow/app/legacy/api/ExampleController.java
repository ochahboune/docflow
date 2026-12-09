package io.docflow.app.legacy.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.app.storage.entity.ExampleEntity;
import io.docflow.app.storage.entity.LayoutEntity;
import io.docflow.app.storage.entity.MappingEntity;
import io.docflow.app.storage.entity.TransformationEntity;
import io.docflow.app.storage.repository.ExampleRepository;
import io.docflow.app.storage.repository.LayoutRepository;
import io.docflow.app.storage.repository.MappingRepository;
import io.docflow.app.storage.repository.TransformationRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@ConditionalOnProperty(name = "docflow.legacy.enabled", havingValue = "true")
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Examples", description = "Transformation example management")
public class ExampleController {

    private static final Set<String> STALEABLE_STATES = Set.of("DRAFT", "NEEDS_AI");

    private final ExampleRepository exampleRepository;
    private final TransformationRepository transformationRepository;
    private final LayoutRepository layoutRepository;
    private final MappingRepository mappingRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ExampleController(ExampleRepository exampleRepository,
                             TransformationRepository transformationRepository,
                             LayoutRepository layoutRepository,
                             MappingRepository mappingRepository) {
        this.exampleRepository = exampleRepository;
        this.transformationRepository = transformationRepository;
        this.layoutRepository = layoutRepository;
        this.mappingRepository = mappingRepository;
    }

    @GetMapping("/transformations/{id}/examples")
    @Operation(summary = "List examples for a transformation")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<Map<String, Object>>> listExamples(@PathVariable Long id) {
        if (!transformationRepository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(
            exampleRepository.findByTransformationId(id)
                .stream().map(this::toMap).toList()
        );
    }

    @PostMapping("/transformations/{id}/examples")
    @Operation(summary = "Add an example to a transformation")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> createExample(@PathVariable Long id,
                                                              @RequestBody Map<String, Object> req) {
        TransformationEntity transformation = transformationRepository.findById(id).orElse(null);
        if (transformation == null) return ResponseEntity.notFound().build();

        ExampleEntity entity = new ExampleEntity();
        entity.setTransformation(transformation);
        entity.setDocumentPath(str(req, "documentPath", ""));
        entity.setExpectedJson(str(req, "expectedJson", "{}"));

        // New fields: sourceTexts (List), resultText, sourceFileNames (List), resultFileName
        Object sourceTexts = req.get("sourceTexts");
        if (sourceTexts instanceof List) {
            try {
                entity.setSourceTextsJson(objectMapper.writeValueAsString(sourceTexts));
            } catch (Exception ignored) {}
        }
        Object sourceFileNames = req.get("sourceFileNames");
        if (sourceFileNames instanceof List) {
            try {
                entity.setSourceFileNamesJson(objectMapper.writeValueAsString(sourceFileNames));
            } catch (Exception ignored) {}
        }
        if (req.containsKey("resultText")) entity.setResultText(str(req, "resultText", null));
        if (req.containsKey("resultFileName")) entity.setResultFileName(str(req, "resultFileName", null));

        return ResponseEntity.status(HttpStatus.CREATED).body(toMap(exampleRepository.save(entity)));
    }

    @GetMapping("/examples/{id}")
    @Operation(summary = "Get an example by ID")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> getExample(@PathVariable Long id) {
        return exampleRepository.findById(id)
            .map(e -> ResponseEntity.ok(toMap(e)))
            .orElse(ResponseEntity.notFound().build());
    }

    @PatchMapping("/examples/{id}")
    @Operation(summary = "Update an example")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> updateExample(@PathVariable Long id,
                                                              @RequestBody Map<String, Object> req) {
        return exampleRepository.findById(id).map(e -> {
            if (req.containsKey("documentPath")) e.setDocumentPath(str(req, "documentPath", ""));
            if (req.containsKey("expectedJson"))  e.setExpectedJson(str(req, "expectedJson", "{}"));
            if (req.containsKey("resultText"))    e.setResultText(str(req, "resultText", null));
            if (req.containsKey("resultFileName")) e.setResultFileName(str(req, "resultFileName", null));
            Object sourceTexts = req.get("sourceTexts");
            if (sourceTexts instanceof List) {
                try { e.setSourceTextsJson(objectMapper.writeValueAsString(sourceTexts)); }
                catch (Exception ignored) {}
            }
            return ResponseEntity.ok(toMap(exampleRepository.save(e)));
        }).orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/examples/{id}")
    @Operation(summary = "Delete an example")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Void> deleteExample(@PathVariable Long id) {
        ExampleEntity example = exampleRepository.findById(id).orElse(null);
        if (example == null) return ResponseEntity.notFound().build();

        Long transformationId = example.getTransformation().getId();
        exampleRepository.deleteById(id);

        // If no examples remain, mark DRAFT/NEEDS_AI mappings as STALE
        if (exampleRepository.countByTransformationId(transformationId) == 0) {
            for (LayoutEntity layout : layoutRepository.findByTransformationId(transformationId)) {
                for (MappingEntity mapping : mappingRepository.findByLayoutId(layout.getId())) {
                    if (STALEABLE_STATES.contains(mapping.getState())) {
                        mapping.setState("STALE");
                        mappingRepository.save(mapping);
                    }
                }
            }
        }

        return ResponseEntity.noContent().build();
    }

    private Map<String, Object> toMap(ExampleEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("transformationId", e.getTransformation().getId());
        m.put("documentPath", e.getDocumentPath());
        m.put("expectedJson", e.getExpectedJson());
        m.put("sourceTextsJson", e.getSourceTextsJson());
        m.put("resultText", e.getResultText());
        m.put("sourceFileNamesJson", e.getSourceFileNamesJson());
        m.put("resultFileName", e.getResultFileName());
        m.put("createdAt", e.getCreatedAt());
        return m;
    }

    private static String str(Map<String, Object> req, String key, String def) {
        Object v = req.get(key);
        return v != null ? v.toString() : def;
    }
}
