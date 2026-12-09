package io.docflow.app.legacy.api;

import io.docflow.app.storage.entity.ApiCallLogEntity;
import io.docflow.app.storage.repository.ApiCallLogRepository;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@ConditionalOnProperty(name = "docflow.legacy.enabled", havingValue = "true")
@RestController
@RequestMapping("/api/v1/ai-calls")
@Tag(name = "AI Call Log", description = "Anonymised AI call log for audit")
public class AiCallController {

    private final ApiCallLogRepository repository;

    public AiCallController(ApiCallLogRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(defaultValue = "20") int limit) {
        int capped = Math.min(limit, 100);
        return repository.findAllByOrderByCalledAtDesc(PageRequest.of(0, capped))
            .stream().map(this::toMap).toList();
    }

    private Map<String, Object> toMap(ApiCallLogEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id",           e.getId());
        m.put("purpose",      e.getPurpose());
        m.put("service",      e.getService());
        m.put("model",        e.getModel());
        m.put("promptTokens", e.getPromptTokens());
        m.put("outputTokens", e.getOutputTokens());
        m.put("costUsd",      e.getCostUsd());
        m.put("calledAt",     e.getCalledAt() != null ? e.getCalledAt().toString() : null);
        m.put("payloadJson",  e.getPayloadJson());
        return m;
    }
}
