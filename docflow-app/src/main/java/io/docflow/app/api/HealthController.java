package io.docflow.app.api;

import io.docflow.app.gen.render.PdfConverterService;
import io.docflow.app.storage.repository.ApiCallLogRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.lang.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Admin", description = "Health and version endpoints")
public class HealthController {

    private static final String VERSION = "1.0.0-SNAPSHOT";

    private final ApiCallLogRepository apiCallLogRepository;
    private final PdfConverterService pdfConverterService;

    @Autowired(required = false)
    @Nullable
    private BuildProperties buildProperties;

    @Value("${git.commit.id.abbrev:unknown}")
    private String gitCommit;

    @Value("${git.dirty:false}")
    private String gitDirty;

    public HealthController(ApiCallLogRepository apiCallLogRepository,
                            PdfConverterService pdfConverterService) {
        this.apiCallLogRepository = apiCallLogRepository;
        this.pdfConverterService = pdfConverterService;
    }

    @GetMapping("/health")
    @Operation(summary = "Server health check")
    public Map<String, Object> health() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "UP");
        m.put("commit", "true".equals(gitDirty) ? gitCommit + "-dirty" : gitCommit);
        if (buildProperties != null) {
            m.put("builtAt", buildProperties.getTime() != null
                ? buildProperties.getTime().toString() : "unknown");
            m.put("version", buildProperties.getVersion());
        } else {
            m.put("builtAt", "unknown");
            m.put("version", VERSION);
        }
        m.put("pdf", pdfConverterService.isAvailable());
        m.put("timestamp", Instant.now().toString());
        return m;
    }

    @GetMapping("/version")
    @Operation(summary = "Server version")
    public Map<String, String> version() {
        return Map.of("version", VERSION);
    }

    @GetMapping("/api-cost")
    @Operation(summary = "Total accumulated API cost and token counts")
    @PreAuthorize("isAuthenticated()")
    public Map<String, Object> apiCost() {
        BigDecimal totalCost = apiCallLogRepository.sumCostUsd();
        long promptTokens = apiCallLogRepository.sumPromptTokens();
        long outputTokens = apiCallLogRepository.sumOutputTokens();
        return Map.of(
            "totalCostUsd", totalCost,
            "promptTokens", promptTokens,
            "outputTokens", outputTokens,
            "callCount", apiCallLogRepository.count()
        );
    }
}
