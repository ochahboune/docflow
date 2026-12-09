package io.docflow.app.legacy.api;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import io.docflow.app.storage.entity.ProjectEntity;
import io.docflow.app.storage.entity.RecordEntity;
import io.docflow.app.storage.entity.TransformationEntity;
import io.docflow.app.storage.repository.ProjectRepository;
import io.docflow.app.storage.repository.RecordRepository;
import io.docflow.app.storage.repository.TransformationRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@ConditionalOnProperty(name = "docflow.legacy.enabled", havingValue = "true")
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Package", description = "Export and import .dfpkg project packages")
public class PackageController {

    private static final String ACCEPTED = "ACCEPTED";

    private final ProjectRepository projectRepository;
    private final TransformationRepository transformationRepository;
    private final RecordRepository recordRepository;
    private final ObjectMapper jsonMapper;
    private final YAMLMapper yamlMapper;

    public PackageController(ProjectRepository projectRepository,
                             TransformationRepository transformationRepository,
                             RecordRepository recordRepository,
                             ObjectMapper jsonMapper) {
        this.projectRepository = projectRepository;
        this.transformationRepository = transformationRepository;
        this.recordRepository = recordRepository;
        this.jsonMapper = jsonMapper;
        this.yamlMapper = new YAMLMapper(new YAMLFactory());
    }

    @GetMapping("/projects/{id}/package")
    @Operation(summary = "Download a .dfpkg ZIP archive for a project")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<byte[]> exportPackage(@PathVariable Long id) {
        Optional<ProjectEntity> projectOpt = projectRepository.findById(id);
        if (projectOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        ProjectEntity project = projectOpt.get();

        try {
            byte[] zip = buildPackage(project);
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.parseMediaType("application/zip"));
            headers.setContentDispositionFormData("attachment",
                    sanitizeFileName(project.getName()) + ".dfpkg");
            return ResponseEntity.ok().headers(headers).body(zip);
        } catch (IOException e) {
            return ResponseEntity.internalServerError().build();
        }
    }

    @PostMapping(value = "/projects/{id}/package", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Import a .dfpkg ZIP archive into a project")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> importPackage(
            @PathVariable Long id,
            @RequestParam("file") MultipartFile file) {

        Optional<ProjectEntity> projectOpt = projectRepository.findById(id);
        if (projectOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        ProjectEntity project = projectOpt.get();

        try {
            int imported = importFromZip(project, file.getBytes());
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("imported", imported);
            return ResponseEntity.ok(result);
        } catch (IOException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private byte[] buildPackage(ProjectEntity project) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {

            // manifest.json
            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("id", project.getId());
            manifest.put("name", project.getName());
            manifest.put("cloudPolicy", project.getCloudPolicy());
            manifest.put("exportedAt", LocalDateTime.now().toString());
            writeZipEntry(zos, "manifest.json", jsonMapper.writeValueAsBytes(manifest));

            // transformations/*.yaml
            List<TransformationEntity> transformations =
                    transformationRepository.findByProjectId(project.getId());
            for (TransformationEntity t : transformations) {
                Map<String, Object> tMap = new LinkedHashMap<>();
                tMap.put("name", t.getName());
                tMap.put("description", t.getDescription());
                tMap.put("definition", t.getDefinition());
                tMap.put("reviewPolicy", t.getReviewPolicy());
                tMap.put("version", t.getVersion());
                String entryName = "transformations/" + sanitizeFileName(t.getName()) + "_" + t.getId() + ".yaml";
                writeZipEntry(zos, entryName, yamlMapper.writeValueAsBytes(tMap));
            }

            // records/*.json  (ACCEPTED only)
            List<RecordEntity> records =
                    recordRepository.findByDocumentProjectIdAndStatus(project.getId(), ACCEPTED);
            for (RecordEntity r : records) {
                Map<String, Object> rMap = new LinkedHashMap<>();
                rMap.put("id", r.getId());
                rMap.put("documentId", r.getDocument().getId());
                rMap.put("status", r.getStatus());
                rMap.put("dataJson", r.getDataJson());
                rMap.put("createdAt", r.getCreatedAt() != null ? r.getCreatedAt().toString() : null);
                String entryName = "records/record_" + r.getId() + ".json";
                writeZipEntry(zos, entryName, jsonMapper.writeValueAsBytes(rMap));
            }
        }
        return baos.toByteArray();
    }

    private int importFromZip(ProjectEntity project, byte[] zipBytes) throws IOException {
        int count = 0;
        try (ZipInputStream zis = new ZipInputStream(
                new java.io.ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (name.startsWith("transformations/") && name.endsWith(".yaml")) {
                    byte[] content = zis.readAllBytes();
                    Map<String, Object> tMap = yamlMapper.readValue(content,
                            new TypeReference<Map<String, Object>>() {});
                    TransformationEntity t = new TransformationEntity();
                    t.setProject(project);
                    t.setName(Objects.toString(tMap.get("name"), "imported"));
                    t.setDescription(Objects.toString(tMap.getOrDefault("description", ""), ""));
                    t.setDefinition(tMap.containsKey("definition") ? Objects.toString(tMap.get("definition")) : null);
                    t.setReviewPolicy(Objects.toString(tMap.getOrDefault("reviewPolicy", "review"), "review"));
                    Object ver = tMap.get("version");
                    t.setVersion(ver instanceof Number n ? n.intValue() : 1);
                    t.setCreatedAt(LocalDateTime.now());
                    t.setUpdatedAt(LocalDateTime.now());
                    transformationRepository.save(t);
                    count++;
                }
                zis.closeEntry();
            }
        }
        return count;
    }

    private void writeZipEntry(ZipOutputStream zos, String name, byte[] data) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        zos.putNextEntry(entry);
        zos.write(data);
        zos.closeEntry();
    }

    private String sanitizeFileName(String name) {
        if (name == null) return "unknown";
        return name.replaceAll("[^a-zA-Z0-9_\\-]", "_");
    }
}
