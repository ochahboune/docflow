package io.docflow.app.legacy.api;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.app.storage.entity.RecordEntity;
import io.docflow.app.storage.repository.DocumentRepository;
import io.docflow.app.storage.repository.ProjectRepository;
import io.docflow.app.storage.repository.RecordRepository;
import io.docflow.app.storage.repository.TransformationRepository;
import io.docflow.core.render.RecordRenderer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@ConditionalOnProperty(name = "docflow.legacy.enabled", havingValue = "true")
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Export", description = "Export accepted records in various formats")
public class ExportController {

    private static final List<String> EXPORT_STATUSES = List.of("ACCEPTED", "APPROVED_OVERRIDE");

    private final ProjectRepository projectRepository;
    private final TransformationRepository transformationRepository;
    private final DocumentRepository documentRepository;
    private final RecordRepository recordRepository;
    private final ObjectMapper objectMapper;
    private final List<RecordRenderer> renderers;

    public ExportController(ProjectRepository projectRepository,
                            TransformationRepository transformationRepository,
                            DocumentRepository documentRepository,
                            RecordRepository recordRepository,
                            ObjectMapper objectMapper,
                            List<RecordRenderer> renderers) {
        this.projectRepository = projectRepository;
        this.transformationRepository = transformationRepository;
        this.documentRepository = documentRepository;
        this.recordRepository = recordRepository;
        this.objectMapper = objectMapper;
        this.renderers = renderers;
    }

    @GetMapping("/projects/{id}/export")
    @Operation(summary = "Export all accepted records for a project (ACCEPTED and APPROVED_OVERRIDE)")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<byte[]> exportProject(
            @PathVariable Long id,
            @RequestParam(defaultValue = "json") String format) {

        if (!projectRepository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }

        List<RecordEntity> entities = recordRepository.findByDocumentProjectIdAndStatusIn(id, EXPORT_STATUSES);
        return buildResponse(entities, format);
    }

    @GetMapping("/transformations/{id}/export")
    @Operation(summary = "Export all accepted records for a transformation (ACCEPTED and APPROVED_OVERRIDE)")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<byte[]> exportTransformation(
            @PathVariable Long id,
            @RequestParam(defaultValue = "json") String format) {

        if (!transformationRepository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }

        List<RecordEntity> entities = recordRepository.findByDocumentTransformationIdAndStatusIn(id, EXPORT_STATUSES);
        return buildResponse(entities, format);
    }

    private ResponseEntity<byte[]> buildResponse(List<RecordEntity> entities, String format) {
        RecordRenderer renderer = resolveRenderer(format);
        if (renderer == null) {
            return ResponseEntity.badRequest().build();
        }

        List<Map<String, Object>> records = entities.stream()
                .map(this::toExportMap)
                .collect(Collectors.toList());

        try {
            byte[] bytes = renderer.render(records);
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.parseMediaType(renderer.contentType()));
            headers.setContentDispositionFormData("attachment",
                    "export." + renderer.fileExtension());
            return ResponseEntity.ok().headers(headers).body(bytes);
        } catch (RecordRenderer.RenderException e) {
            return ResponseEntity.internalServerError().build();
        }
    }

    private RecordRenderer resolveRenderer(String format) {
        return renderers.stream()
                .filter(r -> r.format().equalsIgnoreCase(format))
                .findFirst()
                .orElse(null);
    }

    private Map<String, Object> toExportMap(RecordEntity entity) {
        Map<String, Object> data = parseDataJson(entity);
        // Add the _overridden flag so consumers can distinguish override-approved rows
        boolean overridden = "APPROVED_OVERRIDE".equals(entity.getStatus());
        Map<String, Object> result = new LinkedHashMap<>(data);
        result.put("_overridden", overridden);
        return result;
    }

    private Map<String, Object> parseDataJson(RecordEntity entity) {
        String json = entity.getDataJson();
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }
}
