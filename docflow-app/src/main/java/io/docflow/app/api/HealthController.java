package io.docflow.app.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Admin", description = "Health and version endpoints")
public class HealthController {

    private static final String VERSION = "1.0.0-SNAPSHOT";

    @GetMapping("/health")
    @Operation(summary = "Server health check")
    public Map<String, Object> health() {
        return Map.of(
            "status", "UP",
            "timestamp", Instant.now().toString()
        );
    }

    @GetMapping("/version")
    @Operation(summary = "Server version")
    public Map<String, String> version() {
        return Map.of("version", VERSION);
    }
}
