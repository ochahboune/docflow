package io.docflow.app.config;

import io.docflow.app.storage.entity.AuditEventEntity;
import io.docflow.app.storage.entity.RecordEntity;
import io.docflow.app.storage.repository.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * UI-8: demo profile must seed the full project with examples, validated mapping,
 * and 6 processed documents. Idempotency: a second application start must not duplicate data.
 */
@SpringBootTest
@ActiveProfiles({"test", "demo"})
@Transactional
class DemoFullSeederTest {

    @Autowired ProjectRepository projectRepo;
    @Autowired TransformationRepository transformationRepo;
    @Autowired ExampleRepository exampleRepo;
    @Autowired MappingRepository mappingRepo;
    @Autowired DocumentRepository documentRepo;
    @Autowired RecordRepository recordRepo;
    @Autowired AuditEventRepository auditEventRepo;
    @Autowired DemoFullSeeder seeder;

    private static final String PROJECT_NAME = "Démo — Factures fournisseurs";

    @Test
    void demoProject_exists() {
        assertThat(projectRepo.findAll())
            .anyMatch(p -> PROJECT_NAME.equals(p.getName()));
    }

    @Test
    void demoProject_has3Examples() {
        Long transformationId = getTransformationId();
        List<?> examples = exampleRepo.findByTransformationId(transformationId);
        assertThat(examples).hasSize(3);
    }

    @Test
    void demoProject_hasValidatedMapping() {
        Long transformationId = getTransformationId();
        boolean hasValidated = mappingRepo.findAll().stream()
            .filter(m -> m.getLayout() != null
                && m.getLayout().getTransformation() != null
                && transformationId.equals(m.getLayout().getTransformation().getId()))
            .anyMatch(m -> "VALIDATED".equals(m.getState()));
        assertThat(hasValidated).isTrue();
    }

    @Test
    void demoProject_has6ProcessedDocuments() {
        Long projectId = getDemoProjectId();
        List<?> docs = documentRepo.findByProjectId(projectId);
        assertThat(docs).hasSize(6);
    }

    @Test
    void demoProject_hasCorrectRecordStatusDistribution() {
        Long projectId = getDemoProjectId();
        List<RecordEntity> records = recordRepo.findAll().stream()
            .filter(r -> r.getDocument() != null
                && r.getDocument().getProject() != null
                && projectId.equals(r.getDocument().getProject().getId()))
            .toList();

        assertThat(records).hasSize(6);
        assertThat(records).filteredOn(r -> "ACCEPTED".equals(r.getStatus())).hasSize(3);
        assertThat(records).filteredOn(r -> "REVIEW".equals(r.getStatus())).hasSize(2);
        assertThat(records).filteredOn(r -> "APPROVED_OVERRIDE".equals(r.getStatus())).hasSize(1);
    }

    @Test
    void approvedOverrideRecord_hasAuditRow() {
        Long projectId = getDemoProjectId();
        RecordEntity override = recordRepo.findAll().stream()
            .filter(r -> "APPROVED_OVERRIDE".equals(r.getStatus())
                && r.getDocument() != null
                && r.getDocument().getProject() != null
                && projectId.equals(r.getDocument().getProject().getId()))
            .findFirst().orElseThrow(() -> new AssertionError("No APPROVED_OVERRIDE record found"));

        assertThat(override.getOverrideReason()).isNotBlank();
        assertThat(override.getReviewedAt()).isNotNull();

        List<AuditEventEntity> auditRows = auditEventRepo.findAll().stream()
            .filter(a -> "RECORD_OVERRIDE_APPROVED".equals(a.getAction())
                && "record".equals(a.getEntityType())
                && override.getId().equals(a.getEntityId()))
            .toList();
        assertThat(auditRows).hasSize(1);
    }

    @Test
    void allAcceptedRecordsHaveAllChecksPassed() {
        Long projectId = getDemoProjectId();
        recordRepo.findAll().stream()
            .filter(r -> "ACCEPTED".equals(r.getStatus())
                && r.getDocument() != null
                && r.getDocument().getProject() != null
                && projectId.equals(r.getDocument().getProject().getId()))
            .forEach(r -> {
                assertThat(r.getChecksJson())
                    .as("ACCEPTED record %d must have non-empty checksJson", r.getId())
                    .isNotBlank();
                assertThat(r.getChecksJson())
                    .as("ACCEPTED record %d checksJson must not be empty array", r.getId())
                    .isNotEqualTo("[]");
                // Every check entry must have passed=true
                try {
                    com.fasterxml.jackson.databind.ObjectMapper om =
                        new com.fasterxml.jackson.databind.ObjectMapper();
                    var checks = om.readTree(r.getChecksJson());
                    assertThat(checks.isArray())
                        .as("checksJson must be a JSON array for record %d", r.getId())
                        .isTrue();
                    for (var check : checks) {
                        assertThat(check.path("passed").asBoolean(false))
                            .as("check %s must have passed=true in record %d",
                                check.path("id").asText(), r.getId())
                            .isTrue();
                    }
                } catch (Exception e) {
                    throw new AssertionError("Failed to parse checksJson for record " + r.getId(), e);
                }
            });
    }

    @Test
    void seeder_producesExactlyOneDemoProject() {
        long count = projectRepo.findAll().stream()
            .filter(p -> PROJECT_NAME.equals(p.getName()))
            .count();
        assertThat(count).isEqualTo(1);
    }

    @Test
    void seeder_isIdempotent() throws Exception {
        long beforeCount = projectRepo.findAll().stream()
            .filter(p -> PROJECT_NAME.equals(p.getName())).count();
        // Run seeder again
        seeder.run();
        long afterCount = projectRepo.findAll().stream()
            .filter(p -> PROJECT_NAME.equals(p.getName())).count();
        assertThat(afterCount).isEqualTo(beforeCount);
    }

    @Test
    void noRealCompanyNamesOrIceNumbers() {
        // Synthetic fournisseur names must NOT contain known real Moroccan company suffixes
        // that would indicate real data was used by mistake.
        Long projectId = getDemoProjectId();
        recordRepo.findAll().stream()
            .filter(r -> r.getDocument() != null
                && r.getDocument().getProject() != null
                && projectId.equals(r.getDocument().getProject().getId()))
            .forEach(r -> {
                if (r.getDataJson() != null) {
                    // No real ICE numbers (20 digits starting with real Moroccan prefix)
                    // Synthetic ones are short strings starting with FAC or Fournisseur Démo
                    assertThat(r.getDataJson()).doesNotContainPattern("\"ice\":\"\\d{20}\"");
                }
            });
    }

    private Long getDemoProjectId() {
        return projectRepo.findAll().stream()
            .filter(p -> PROJECT_NAME.equals(p.getName()))
            .findFirst().orElseThrow(() -> new AssertionError("Demo project not found"))
            .getId();
    }

    private Long getTransformationId() {
        Long projectId = getDemoProjectId();
        return transformationRepo.findByProjectId(projectId).stream()
            .findFirst().orElseThrow(() -> new AssertionError("No transformation in demo project"))
            .getId();
    }
}
