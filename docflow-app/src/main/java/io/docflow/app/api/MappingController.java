package io.docflow.app.api;

import io.docflow.app.storage.entity.LayoutEntity;
import io.docflow.app.storage.entity.MappingEntity;
import io.docflow.app.storage.entity.TransformationEntity;
import io.docflow.app.storage.repository.LayoutRepository;
import io.docflow.app.storage.repository.MappingRepository;
import io.docflow.app.storage.repository.TransformationRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Mappings", description = "Field mapping definition management")
public class MappingController {

    private final MappingRepository mappingRepository;
    private final LayoutRepository layoutRepository;
    private final TransformationRepository transformationRepository;

    public MappingController(MappingRepository mappingRepository,
                             LayoutRepository layoutRepository,
                             TransformationRepository transformationRepository) {
        this.mappingRepository = mappingRepository;
        this.layoutRepository = layoutRepository;
        this.transformationRepository = transformationRepository;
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
            if (!"DRAFT".equals(m.getState())) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                    .<Map<String, Object>>body(Map.of("error",
                        "mapping must be in DRAFT state to submit; current state: " + m.getState()));
            }
            String def = m.getDefinition();
            if (def == null || def.isBlank() || def.strip().equals("{}")) {
                return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .<Map<String, Object>>body(Map.of("error",
                        "mapping definition is empty — add field definitions before submitting"));
            }
            m.setState("READY_FOR_VALIDATION");
            m.setUpdatedAt(LocalDateTime.now());
            return ResponseEntity.ok(toMap(mappingRepository.save(m)));
        }).orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/mappings/{id}/validate")
    @Operation(summary = "Validate a mapping (READY_FOR_VALIDATION → VALIDATED)")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> validateMapping(@PathVariable Long id) {
        return mappingRepository.findById(id).map(m -> {
            // AR5: only READY_FOR_VALIDATION can transition to VALIDATED
            if (!"READY_FOR_VALIDATION".equals(m.getState())) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                    .<Map<String, Object>>body(Map.of("error",
                        "mapping must be in READY_FOR_VALIDATION state; current state: " + m.getState()
                        + ". Call POST /mappings/{id}/submit first."));
            }
            m.setState("VALIDATED");
            m.setUpdatedAt(LocalDateTime.now());
            return ResponseEntity.ok(toMap(mappingRepository.save(m)));
        }).orElse(ResponseEntity.notFound().build());
    }

    private Map<String, Object> toMap(MappingEntity m) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", m.getId());
        map.put("layoutId", m.getLayout().getId());
        map.put("definition", m.getDefinition());
        map.put("version", m.getVersion());
        map.put("state", m.getState());
        map.put("createdAt", m.getCreatedAt());
        map.put("updatedAt", m.getUpdatedAt());
        return map;
    }
}
