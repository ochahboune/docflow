package io.docflow.app.legacy.api;

import io.docflow.app.legacy.api.dto.TransformationRequest;
import io.docflow.app.storage.entity.LayoutEntity;
import io.docflow.app.storage.entity.MappingEntity;
import io.docflow.app.storage.entity.ProjectEntity;
import io.docflow.app.storage.entity.TransformationEntity;
import io.docflow.app.storage.repository.LayoutRepository;
import io.docflow.app.storage.repository.MappingRepository;
import io.docflow.app.storage.repository.ProjectRepository;
import io.docflow.app.storage.repository.TransformationRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@ConditionalOnProperty(name = "docflow.legacy.enabled", havingValue = "true")
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Transformations", description = "Transformation management")
public class TransformationController {

    private static final Map<String, Integer> STATE_PRIORITY = Map.of(
        "VALIDATED", 4,
        "NEEDS_AI",  3,
        "DRAFT",     2,
        "STALE",     1
    );

    private final TransformationRepository transformationRepository;
    private final ProjectRepository projectRepository;
    private final LayoutRepository layoutRepository;
    private final MappingRepository mappingRepository;

    public TransformationController(TransformationRepository transformationRepository,
                                     ProjectRepository projectRepository,
                                     LayoutRepository layoutRepository,
                                     MappingRepository mappingRepository) {
        this.transformationRepository = transformationRepository;
        this.projectRepository = projectRepository;
        this.layoutRepository = layoutRepository;
        this.mappingRepository = mappingRepository;
    }

    @GetMapping("/projects/{id}/transformations")
    @Operation(summary = "List transformations for a project")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<Map<String, Object>>> listTransformations(@PathVariable Long id) {
        if (!projectRepository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        List<Map<String, Object>> list = transformationRepository.findByProjectId(id)
            .stream()
            .map(this::toMap)
            .toList();
        return ResponseEntity.ok(list);
    }

    @PostMapping("/projects/{id}/transformations")
    @Operation(summary = "Create a transformation for a project")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> createTransformation(@PathVariable Long id,
                                                                     @Valid @RequestBody TransformationRequest req) {
        ProjectEntity project = projectRepository.findById(id).orElse(null);
        if (project == null) {
            return ResponseEntity.notFound().build();
        }

        TransformationEntity entity = new TransformationEntity();
        entity.setProject(project);
        entity.setName(req.getName());
        entity.setDescription(req.getDescription());
        entity.setDefinition(req.getDefinition());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());

        TransformationEntity saved = transformationRepository.save(entity);
        return ResponseEntity.status(HttpStatus.CREATED).body(toMap(saved));
    }

    @GetMapping("/transformations/{id}")
    @Operation(summary = "Get a transformation by ID")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> getTransformation(@PathVariable Long id) {
        return transformationRepository.findById(id)
            .map(t -> ResponseEntity.ok(toMap(t)))
            .orElse(ResponseEntity.notFound().build());
    }

    @PatchMapping("/transformations/{id}")
    @Operation(summary = "Update a transformation")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> updateTransformation(@PathVariable Long id,
                                                                     @RequestBody TransformationRequest req) {
        return transformationRepository.findById(id).map(t -> {
            if (req.getName() != null) t.setName(req.getName());
            if (req.getDescription() != null) t.setDescription(req.getDescription());
            if (req.getDefinition() != null) t.setDefinition(req.getDefinition());
            t.setUpdatedAt(LocalDateTime.now());
            return ResponseEntity.ok(toMap(transformationRepository.save(t)));
        }).orElse(ResponseEntity.notFound().build());
    }

    private Map<String, Object> toMap(TransformationEntity t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId());
        m.put("projectId", t.getProject().getId());
        m.put("name", t.getName());
        m.put("description", t.getDescription());
        m.put("definition", t.getDefinition());
        m.put("reviewPolicy", t.getReviewPolicy());
        m.put("version", t.getVersion());
        m.put("mappingState", bestMappingState(t.getId()));
        m.put("createdAt", t.getCreatedAt());
        m.put("updatedAt", t.getUpdatedAt());
        return m;
    }

    private String bestMappingState(Long transformationId) {
        List<LayoutEntity> layouts = layoutRepository.findByTransformationId(transformationId);
        String best = null;
        int bestPriority = -1;
        for (LayoutEntity layout : layouts) {
            for (MappingEntity mapping : mappingRepository.findByLayoutId(layout.getId())) {
                String state = mapping.getState();
                int priority = STATE_PRIORITY.getOrDefault(state, 0);
                if (priority > bestPriority) {
                    best = state;
                    bestPriority = priority;
                }
            }
        }
        return best != null ? best : "NONE";
    }
}
