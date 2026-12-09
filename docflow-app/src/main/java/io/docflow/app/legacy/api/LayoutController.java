package io.docflow.app.legacy.api;

import io.docflow.app.storage.entity.LayoutEntity;
import io.docflow.app.storage.entity.TransformationEntity;
import io.docflow.app.storage.repository.LayoutRepository;
import io.docflow.app.storage.repository.TransformationRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@ConditionalOnProperty(name = "docflow.legacy.enabled", havingValue = "true")
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Layouts", description = "Document layout management")
public class LayoutController {

    private final LayoutRepository layoutRepository;
    private final TransformationRepository transformationRepository;

    public LayoutController(LayoutRepository layoutRepository,
                            TransformationRepository transformationRepository) {
        this.layoutRepository = layoutRepository;
        this.transformationRepository = transformationRepository;
    }

    @GetMapping("/transformations/{id}/layouts")
    @Operation(summary = "List layouts for a transformation")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<Map<String, Object>>> listLayouts(@PathVariable Long id) {
        if (!transformationRepository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(
            layoutRepository.findByTransformationId(id)
                .stream().map(this::toMap).toList()
        );
    }

    @PostMapping("/transformations/{id}/layouts")
    @Operation(summary = "Create a layout for a transformation")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> createLayout(@PathVariable Long id,
                                                             @RequestBody Map<String, String> req) {
        TransformationEntity transformation = transformationRepository.findById(id).orElse(null);
        if (transformation == null) return ResponseEntity.notFound().build();

        LayoutEntity entity = new LayoutEntity();
        entity.setTransformation(transformation);
        entity.setIdentityKey(req.get("identityKey"));
        entity.setState("DRAFT");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());

        return ResponseEntity.status(HttpStatus.CREATED).body(toMap(layoutRepository.save(entity)));
    }

    @GetMapping("/layouts/{id}")
    @Operation(summary = "Get a layout by ID")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> getLayout(@PathVariable Long id) {
        return layoutRepository.findById(id)
            .map(l -> ResponseEntity.ok(toMap(l)))
            .orElse(ResponseEntity.notFound().build());
    }

    private Map<String, Object> toMap(LayoutEntity l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", l.getId());
        m.put("transformationId", l.getTransformation().getId());
        m.put("identityKey", l.getIdentityKey());
        m.put("state", l.getState());
        m.put("seenCount", l.getSeenCount());
        m.put("createdAt", l.getCreatedAt());
        m.put("updatedAt", l.getUpdatedAt());
        return m;
    }
}
