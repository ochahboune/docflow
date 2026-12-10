package io.docflow.engine.web;

import io.docflow.api.render.PdfConverter;
import io.docflow.engine.load.LoadedMapping;
import io.docflow.engine.load.MappingLoader;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class HealthController {

    private final MappingLoader loader;
    private final PdfConverter  pdf;

    public HealthController(MappingLoader loader, PdfConverter pdf) {
        this.loader = loader;
        this.pdf = pdf;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "UP");
        m.put("version", "1.0.0");
        m.put("pdf", pdf.isAvailable());
        List<Map<String, String>> mappings = loader.all().stream()
            .map(lm -> Map.of("id", lm.id(), "name", lm.mapping().name(), "jar", lm.jarName()))
            .toList();
        m.put("mappings", mappings);
        m.put("timestamp", Instant.now().toString());
        return m;
    }
}
