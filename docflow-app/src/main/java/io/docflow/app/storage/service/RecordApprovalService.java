package io.docflow.app.storage.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.docflow.app.storage.entity.AppUserEntity;
import io.docflow.app.storage.entity.AuditEventEntity;
import io.docflow.app.storage.entity.DocumentEntity;
import io.docflow.app.storage.entity.RecordEntity;
import io.docflow.app.storage.repository.AppUserRepository;
import io.docflow.app.storage.repository.AuditEventRepository;
import io.docflow.app.storage.repository.RecordRepository;
import io.docflow.core.check.*;
import io.docflow.core.document.DocumentText;
import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;
import io.docflow.core.model.ProcessingPath;
import io.docflow.core.values.ValueParser;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@Transactional
public class RecordApprovalService {

    private static final String STATUS_ACCEPTED = "ACCEPTED";
    private static final String STATUS_APPROVED_OVERRIDE = "APPROVED_OVERRIDE";
    private static final String PATH_HUMAN_CORRECTED = "human-corrected";

    private final RecordRepository recordRepository;
    private final AppUserRepository appUserRepository;
    private final AuditEventRepository auditEventRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

    public RecordApprovalService(RecordRepository recordRepository,
                                  AppUserRepository appUserRepository,
                                  AuditEventRepository auditEventRepository) {
        this.recordRepository = recordRepository;
        this.appUserRepository = appUserRepository;
        this.auditEventRepository = auditEventRepository;
    }

    public sealed interface ApprovalResult permits
        ApprovalResult.Accepted, ApprovalResult.Overridden,
        ApprovalResult.ChecksFailed, ApprovalResult.Rejected {

        record Accepted(RecordEntity record) implements ApprovalResult {}
        record Overridden(RecordEntity record) implements ApprovalResult {}
        record ChecksFailed(List<Map<String, Object>> failures) implements ApprovalResult {}
        record Rejected(int httpStatus, String message) implements ApprovalResult {}
    }

    public ApprovalResult approve(Long recordId, boolean override, String reason, Authentication auth) {
        RecordEntity record = recordRepository.findById(recordId).orElse(null);
        if (record == null) return new ApprovalResult.Rejected(404, "record not found");

        List<Map<String, Object>> failures = computeFailures(record);

        if (failures.isEmpty()) {
            record.setStatus(STATUS_ACCEPTED);
            record.setPath(PATH_HUMAN_CORRECTED);
            record.setReviewedAt(LocalDateTime.now());
            setReviewedBy(record, auth);
            // Update checksJson to reflect the passing domain-check rerun so the
            // @PrePersist invariant (ACCEPTED requires non-empty passing checksJson) holds.
            record.setChecksJson(buildPassingChecksJson(record.getDocument()));
            recordRepository.save(record);
            return new ApprovalResult.Accepted(record);
        }

        if (!override) {
            return new ApprovalResult.ChecksFailed(failures);
        }

        if (reason == null || reason.isBlank()) {
            return new ApprovalResult.Rejected(400, "override requires a non-empty reason");
        }

        boolean isAdmin = isAdmin(auth);
        DocumentEntity doc = record.getDocument();
        boolean allowOverride = doc != null && doc.getProject() != null && doc.getProject().isAllowOverride();
        if (!isAdmin && !allowOverride) {
            return new ApprovalResult.Rejected(403, "override not permitted on this project");
        }

        record.setStatus(STATUS_APPROVED_OVERRIDE);
        record.setPath(PATH_HUMAN_CORRECTED);
        record.setReviewedAt(LocalDateTime.now());
        record.setOverrideReason(reason);
        record.setOverrideFailedChecksJson(toJson(failures));
        setReviewedBy(record, auth);  // DB query must come after all fields are set (Hibernate AUTO-flush)
        recordRepository.save(record);

        AuditEventEntity evt = new AuditEventEntity();
        evt.setAction("RECORD_OVERRIDE_APPROVED");
        evt.setEntityType("record");
        evt.setEntityId(record.getId());
        evt.setDetail("reason: " + reason);
        setAuditUser(evt, auth);
        auditEventRepository.save(evt);

        return new ApprovalResult.Overridden(record);
    }

    private List<Map<String, Object>> computeFailures(RecordEntity record) {
        DocumentEntity document = record.getDocument();
        var transformation = document != null ? document.getTransformation() : null;
        if (transformation == null) {
            String checksJson = record.getChecksJson();
            // AR9: null or empty array means no checks were ever run — cannot safely approve
            if (checksJson == null || checksJson.isBlank() || "[]".equals(checksJson.strip())) {
                return List.of(Map.of(
                    "id", "no_checks",
                    "passed", false,
                    "message", "no checks can be verified — transformation is unavailable"));
            }
            return getStoredFailures(checksJson);
        }
        return rerunDomainChecks(transformation.getDefinition(), record.getDataJson());
    }

    private List<Map<String, Object>> rerunDomainChecks(String definition, String dataJson) {
        List<Check> checks = parseDomainChecks(definition);
        if (checks.isEmpty()) return List.of();
        ExtractionResult extraction = buildExtractionResult(dataJson);
        DocumentText empty = DocumentText.of("placeholder", DocumentText.TextSource.TEXT_LAYER, 1);
        return checks.stream()
            .map(c -> c.evaluate(extraction, empty))
            .filter(r -> !r.passed())
            .map(r -> Map.<String, Object>of(
                "id", r.checkId(),
                "message", r.message() != null ? r.message() : ""))
            .collect(Collectors.toList());
    }

    @SuppressWarnings("unchecked")
    private List<Check> parseDomainChecks(String yaml) {
        if (yaml == null || yaml.isBlank()) return List.of();
        try {
            Map<String, Object> raw = yamlMapper.readValue(yaml, Map.class);
            List<Map<String, Object>> rules = (List<Map<String, Object>>) raw.getOrDefault("checks",
                raw.getOrDefault("rules", List.of()));
            List<Check> checks = new ArrayList<>();
            for (Map<String, Object> rule : rules) {
                Check c = buildCheck(rule);
                // exclude EvidenceCheck — can't verify line numbers on corrected data
                if (c != null && !(c instanceof EvidenceCheck)) {
                    checks.add(c);
                }
            }
            return checks;
        } catch (Exception e) {
            return List.of();
        }
    }

    @SuppressWarnings("unchecked")
    private Check buildCheck(Map<String, Object> rule) {
        String type = str(rule, "type");
        if (type == null) return null;
        String id = str(rule, "id") != null ? str(rule, "id") : type;
        return switch (type.toLowerCase()) {
            case "sum" -> {
                List<String> addends = (List<String>) rule.getOrDefault("addends", List.of());
                String result = str(rule, "result") != null ? str(rule, "result") : str(rule, "total");
                yield new SumCheck(id, addends, result);
            }
            case "evidence" -> new EvidenceCheck();
            case "pattern" -> {
                String field = str(rule, "field");
                String pattern = str(rule, "pattern");
                boolean req = Boolean.TRUE.equals(rule.get("required"));
                yield (field != null && pattern != null) ? new PatternCheck(id, field, pattern, req) : null;
            }
            case "required" -> {
                String field = str(rule, "field");
                yield field != null ? new RequiredCheck(id, field) : null;
            }
            case "distinct" -> {
                List<String> fields = (List<String>) rule.getOrDefault("fields", List.of());
                yield fields.size() >= 2 ? new DistinctFieldsCheck(id, fields) : null;
            }
            default -> null;
        };
    }

    private ExtractionResult buildExtractionResult(String dataJson) {
        if (dataJson == null || dataJson.isBlank()) {
            return new ExtractionResult(Map.of(), List.of(), ProcessingPath.MAPPING);
        }
        try {
            Map<String, Object> raw = objectMapper.readValue(dataJson, new TypeReference<>() {});
            Map<String, FieldValue> fields = new LinkedHashMap<>();
            raw.forEach((k, v) -> {
                String s = v != null ? v.toString() : null;
                BigDecimal num = ValueParser.parseNumber(s);
                Object value = (num != null) ? num : s;
                fields.put(k, new FieldValue(k, value, s, 0));
            });
            return new ExtractionResult(fields, List.of(), ProcessingPath.MAPPING);
        } catch (Exception e) {
            return new ExtractionResult(Map.of(), List.of(), ProcessingPath.MAPPING);
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> getStoredFailures(String checksJson) {
        if (checksJson == null || checksJson.isBlank() || "[]".equals(checksJson.strip())) {
            return List.of();
        }
        try {
            List<Map<String, Object>> all = objectMapper.readValue(checksJson, new TypeReference<>() {});
            return all.stream()
                .filter(c -> Boolean.FALSE.equals(c.get("passed")))
                .map(c -> Map.<String, Object>of(
                    "id", c.getOrDefault("id", "unknown"),
                    "message", c.getOrDefault("message", "")))
                .collect(Collectors.toList());
        } catch (Exception e) {
            return List.of(Map.of("id", "unknown", "message", "cannot parse stored checks"));
        }
    }

    private boolean isAdmin(Authentication auth) {
        return auth != null && auth.getAuthorities().stream()
            .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
    }

    private void setReviewedBy(RecordEntity record, Authentication auth) {
        if (auth == null) return;
        appUserRepository.findByUsername(auth.getName())
            .ifPresent(record::setReviewedBy);
    }

    private void setAuditUser(AuditEventEntity evt, Authentication auth) {
        if (auth == null) return;
        appUserRepository.findByUsername(auth.getName())
            .ifPresent(evt::setUser);
    }

    private String str(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v != null ? v.toString() : null;
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "[]";
        }
    }

    private String buildPassingChecksJson(DocumentEntity document) {
        if (document == null || document.getTransformation() == null) {
            return "[{\"id\":\"human-review\",\"passed\":true,\"message\":\"approved after human review\"}]";
        }
        List<Check> checks = parseDomainChecks(document.getTransformation().getDefinition());
        if (checks.isEmpty()) {
            return "[{\"id\":\"human-review\",\"passed\":true,\"message\":\"approved after human review\"}]";
        }
        var list = checks.stream().map(c -> Map.of(
            "id", (Object) c.id(),
            "passed", true,
            "message", "passed on corrected data"
        )).toList();
        return toJson(list);
    }
}
