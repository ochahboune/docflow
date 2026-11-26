package io.docflow.app.api;

import io.docflow.app.storage.entity.ExampleEntity;
import io.docflow.app.storage.entity.TransformationEntity;
import io.docflow.app.storage.repository.ExampleRepository;
import io.docflow.app.storage.repository.TransformationRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Examples", description = "Transformation example management")
public class ExampleController {

    private final ExampleRepository exampleRepository;
    private final TransformationRepository transformationRepository;

    public ExampleController(ExampleRepository exampleRepository,
                             TransformationRepository transformationRepository) {
        this.exampleRepository = exampleRepository;
        this.transformationRepository = transformationRepository;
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
                                                              @RequestBody Map<String, String> req) {
        TransformationEntity transformation = transformationRepository.findById(id).orElse(null);
        if (transformation == null) return ResponseEntity.notFound().build();

        ExampleEntity entity = new ExampleEntity();
        entity.setTransformation(transformation);
        entity.setDocumentPath(req.getOrDefault("documentPath", ""));
        entity.setExpectedJson(req.getOrDefault("expectedJson", "{}"));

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
                                                              @RequestBody Map<String, String> req) {
        return exampleRepository.findById(id).map(e -> {
            if (req.containsKey("documentPath")) e.setDocumentPath(req.get("documentPath"));
            if (req.containsKey("expectedJson")) e.setExpectedJson(req.get("expectedJson"));
            return ResponseEntity.ok(toMap(exampleRepository.save(e)));
        }).orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/examples/{id}")
    @Operation(summary = "Delete an example")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Void> deleteExample(@PathVariable Long id) {
        if (!exampleRepository.existsById(id)) return ResponseEntity.notFound().build();
        exampleRepository.deleteById(id);
        return ResponseEntity.noContent().build();
    }

    private Map<String, Object> toMap(ExampleEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("transformationId", e.getTransformation().getId());
        m.put("documentPath", e.getDocumentPath());
        m.put("expectedJson", e.getExpectedJson());
        m.put("createdAt", e.getCreatedAt());
        return m;
    }
}
