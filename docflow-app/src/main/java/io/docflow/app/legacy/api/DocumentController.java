package io.docflow.app.legacy.api;

import io.docflow.app.storage.entity.DocumentEntity;
import io.docflow.app.storage.entity.ProjectEntity;
import io.docflow.app.storage.entity.RecordEntity;
import io.docflow.app.storage.repository.DocumentRepository;
import io.docflow.app.storage.repository.ProjectRepository;
import io.docflow.app.storage.service.DocumentProcessingService;
import io.docflow.core.document.DocumentText;
import io.docflow.core.document.PdfTextExtractor;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@ConditionalOnProperty(name = "docflow.legacy.enabled", havingValue = "true")
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Documents", description = "Document upload and retrieval")
public class DocumentController {

    private final DocumentRepository documentRepository;
    private final ProjectRepository projectRepository;
    private final DocumentProcessingService processingService;

    public DocumentController(DocumentRepository documentRepository,
                               ProjectRepository projectRepository,
                               DocumentProcessingService processingService) {
        this.documentRepository = documentRepository;
        this.projectRepository = projectRepository;
        this.processingService = processingService;
    }

    @PostMapping("/projects/{id}/documents")
    @Operation(summary = "Upload a document to a project")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> uploadDocument(@PathVariable Long id,
                                                               @RequestParam("file") MultipartFile file) {
        ProjectEntity project = projectRepository.findById(id).orElse(null);
        if (project == null) {
            return ResponseEntity.notFound().build();
        }

        String fileHash;
        try {
            byte[] bytes = file.getBytes();
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(bytes);
            fileHash = HexFormat.of().formatHex(hashBytes);
        } catch (Exception e) {
            fileHash = String.valueOf(System.currentTimeMillis());
        }

        String textContent = null;
        String textSource = null;
        try {
            byte[] bytes = file.getBytes();
            String ct = file.getContentType();
            if ("application/pdf".equalsIgnoreCase(ct)
                    || (file.getOriginalFilename() != null
                        && file.getOriginalFilename().toLowerCase().endsWith(".pdf"))) {
                DocumentText dt = PdfTextExtractor.extract(bytes);
                if (dt != null) {
                    textContent = dt.fullText();
                    textSource = "TEXT_LAYER";
                }
            } else if (ct == null || ct.startsWith("text/") || ct.equals("application/json")) {
                textContent = new String(bytes, StandardCharsets.UTF_8);
                textSource = "TEXT_LAYER";
            }
        } catch (Exception ignored) {}

        DocumentEntity entity = new DocumentEntity();
        entity.setProject(project);
        entity.setFileHash(fileHash);
        entity.setFileName(file.getOriginalFilename());
        entity.setTextContent(textContent);
        entity.setTextSource(textSource);
        entity.setStatus("PENDING");
        entity.setCreatedAt(LocalDateTime.now());

        DocumentEntity saved = documentRepository.save(entity);
        return ResponseEntity.status(HttpStatus.CREATED).body(toMap(saved));
    }

    @GetMapping("/projects/{id}/documents")
    @Operation(summary = "List documents for a project")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<Map<String, Object>>> listDocuments(@PathVariable Long id) {
        if (!projectRepository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        List<Map<String, Object>> docs = documentRepository.findByProjectId(id)
            .stream()
            .map(this::toMap)
            .toList();
        return ResponseEntity.ok(docs);
    }

    @PostMapping("/documents/{id}/process")
    @Operation(summary = "Run the extraction + check pipeline for a document")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> processDocument(
            @PathVariable Long id,
            @RequestParam("transformationId") Long transformationId) {
        try {
            RecordEntity record = processingService.process(id, transformationId);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("recordId", record.getId());
            m.put("status", record.getStatus());
            m.put("dataJson", record.getDataJson());
            m.put("checksJson", record.getChecksJson());
            m.put("path", record.getPath());
            return ResponseEntity.ok(m);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/documents/{id}")
    @Operation(summary = "Get a document by ID")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> getDocument(@PathVariable Long id) {
        return documentRepository.findById(id)
            .map(d -> ResponseEntity.ok(toMap(d)))
            .orElse(ResponseEntity.notFound().build());
    }

    private Map<String, Object> toMap(DocumentEntity d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", d.getId());
        m.put("projectId", d.getProject().getId());
        m.put("fileName", d.getFileName());
        m.put("fileHash", d.getFileHash());
        m.put("textSource", d.getTextSource());
        m.put("pageCount", d.getPageCount());
        m.put("status", d.getStatus());
        m.put("createdAt", d.getCreatedAt());
        return m;
    }
}
