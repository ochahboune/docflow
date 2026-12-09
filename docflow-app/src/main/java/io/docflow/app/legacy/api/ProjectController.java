package io.docflow.app.legacy.api;

import io.docflow.app.legacy.api.dto.ProjectRequest;
import io.docflow.app.storage.entity.ProjectEntity;
import io.docflow.app.storage.entity.WorkspaceEntity;
import io.docflow.app.storage.repository.ProjectRepository;
import io.docflow.app.storage.repository.WorkspaceRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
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
@Tag(name = "Projects", description = "Project management")
public class ProjectController {

    private final ProjectRepository projectRepository;
    private final WorkspaceRepository workspaceRepository;

    public ProjectController(ProjectRepository projectRepository,
                             WorkspaceRepository workspaceRepository) {
        this.projectRepository = projectRepository;
        this.workspaceRepository = workspaceRepository;
    }

    @GetMapping("/projects")
    @Operation(summary = "List all projects")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<Map<String, Object>>> listProjects() {
        List<Map<String, Object>> projects = projectRepository.findAll()
            .stream()
            .map(this::toMap)
            .toList();
        return ResponseEntity.ok(projects);
    }

    @PostMapping("/projects")
    @Operation(summary = "Create a new project")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> createProject(@Valid @RequestBody ProjectRequest req) {
        WorkspaceEntity workspace = workspaceRepository.findAll().stream()
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("No workspace found"));

        ProjectEntity entity = new ProjectEntity();
        entity.setWorkspace(workspace);
        entity.setName(req.getName());
        entity.setCloudPolicy("claude");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());

        ProjectEntity saved = projectRepository.save(entity);
        return ResponseEntity.status(HttpStatus.CREATED).body(toMap(saved));
    }

    @GetMapping("/projects/{id}")
    @Operation(summary = "Get a project by ID")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> getProject(@PathVariable Long id) {
        return projectRepository.findById(id)
            .map(p -> ResponseEntity.ok(toMap(p)))
            .orElse(ResponseEntity.notFound().build());
    }

    @PatchMapping("/projects/{id}")
    @Operation(summary = "Update a project")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> updateProject(@PathVariable Long id,
                                                              @RequestBody ProjectRequest req) {
        return projectRepository.findById(id).map(p -> {
            if (req.getName() != null) p.setName(req.getName());
            if (req.getCloudPolicy() != null) p.setCloudPolicy(req.getCloudPolicy());
            p.setUpdatedAt(LocalDateTime.now());
            return ResponseEntity.ok(toMap(projectRepository.save(p)));
        }).orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/projects/{id}")
    @Operation(summary = "Delete a project")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Void> deleteProject(@PathVariable Long id) {
        if (!projectRepository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        projectRepository.deleteById(id);
        return ResponseEntity.noContent().build();
    }

    private Map<String, Object> toMap(ProjectEntity p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("name", p.getName());
        m.put("cloudPolicy", p.getCloudPolicy());
        m.put("createdAt", p.getCreatedAt());
        m.put("updatedAt", p.getUpdatedAt());
        return m;
    }
}
