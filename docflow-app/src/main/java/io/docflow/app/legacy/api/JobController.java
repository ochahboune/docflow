package io.docflow.app.legacy.api;

import io.docflow.app.storage.entity.JobEntity;
import io.docflow.app.storage.repository.JobRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@ConditionalOnProperty(name = "docflow.legacy.enabled", havingValue = "true")
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Jobs", description = "Background job status")
public class JobController {

    private final JobRepository jobRepository;

    public JobController(JobRepository jobRepository) {
        this.jobRepository = jobRepository;
    }

    @GetMapping("/jobs")
    @Operation(summary = "List all jobs")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<Map<String, Object>>> listJobs() {
        List<Map<String, Object>> jobs = jobRepository.findAll()
            .stream()
            .map(this::toMap)
            .toList();
        return ResponseEntity.ok(jobs);
    }

    @GetMapping("/jobs/{id}")
    @Operation(summary = "Get a job by ID")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> getJob(@PathVariable Long id) {
        return jobRepository.findById(id)
            .map(j -> ResponseEntity.ok(toMap(j)))
            .orElse(ResponseEntity.notFound().build());
    }

    private Map<String, Object> toMap(JobEntity j) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", j.getId());
        m.put("type", j.getType());
        m.put("state", j.getState());
        m.put("error", j.getError());
        m.put("createdAt", j.getCreatedAt());
        m.put("startedAt", j.getStartedAt());
        m.put("completedAt", j.getCompletedAt());
        return m;
    }
}
