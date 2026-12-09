package io.docflow.app.storage.entity;

import io.docflow.app.storage.repository.DocumentRepository;
import io.docflow.app.storage.repository.ProjectRepository;
import io.docflow.app.storage.repository.RecordRepository;
import io.docflow.app.storage.repository.WorkspaceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * D-1: ACCEPTED status requires all checks to have passed=true.
 * Any violation must throw from the @PrePersist/@PreUpdate callback.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class RecordInvariantTest {

    @Autowired WorkspaceRepository workspaceRepo;
    @Autowired ProjectRepository projectRepo;
    @Autowired DocumentRepository documentRepo;
    @Autowired RecordRepository recordRepo;

    private DocumentEntity doc;

    @BeforeEach
    void setUp() {
        var ws = workspaceRepo.findAll().get(0);
        var project = new ProjectEntity();
        project.setWorkspace(ws);
        project.setName("InvariantTest-" + System.nanoTime());
        project.setCloudPolicy("local");
        project.setCreatedAt(LocalDateTime.now());
        project.setUpdatedAt(LocalDateTime.now());
        project = projectRepo.save(project);

        doc = new DocumentEntity();
        doc.setProject(project);
        doc.setFileHash("inv-test-hash-" + System.nanoTime());
        doc.setStatus("PROCESSED");
        doc.setCreatedAt(LocalDateTime.now());
        doc = documentRepo.save(doc);
    }

    @Test
    void accepted_with_all_checks_passed_saves_ok() {
        RecordEntity r = new RecordEntity();
        r.setDocument(doc);
        r.setStatus("ACCEPTED");
        r.setChecksJson("[{\"id\":\"sum\",\"passed\":true,\"message\":\"\"},"
                      + "{\"id\":\"pattern\",\"passed\":true,\"message\":\"\"}]");
        r.setCreatedAt(LocalDateTime.now());
        // must not throw
        recordRepo.save(r);
    }

    @Test
    void accepted_with_one_failed_check_throws() {
        RecordEntity r = new RecordEntity();
        r.setDocument(doc);
        r.setStatus("ACCEPTED");
        // second check has passed=false — invariant must reject this
        r.setChecksJson("[{\"id\":\"sum\",\"passed\":true,\"message\":\"\"},"
                      + "{\"id\":\"pattern\",\"passed\":false,\"message\":\"mismatch\"}]");
        r.setCreatedAt(LocalDateTime.now());

        assertThatThrownBy(() -> recordRepo.saveAndFlush(r))
            .hasMessageContaining("passed=false");
    }

    @Test
    void accepted_with_empty_checks_json_throws() {
        RecordEntity r = new RecordEntity();
        r.setDocument(doc);
        r.setStatus("ACCEPTED");
        r.setChecksJson("[]");
        r.setCreatedAt(LocalDateTime.now());

        assertThatThrownBy(() -> recordRepo.saveAndFlush(r))
            .hasMessageContaining("checksJson");
    }

    @Test
    void approved_override_without_reason_throws() {
        RecordEntity r = new RecordEntity();
        r.setDocument(doc);
        r.setStatus("APPROVED_OVERRIDE");
        r.setChecksJson("[{\"id\":\"sum\",\"passed\":false,\"message\":\"off by 1\"}]");
        r.setCreatedAt(LocalDateTime.now());
        // no overrideReason set

        assertThatThrownBy(() -> recordRepo.saveAndFlush(r))
            .hasMessageContaining("overrideReason");
    }

    @Test
    void review_with_failed_check_saves_ok() {
        RecordEntity r = new RecordEntity();
        r.setDocument(doc);
        r.setStatus("REVIEW");
        r.setChecksJson("[{\"id\":\"sum\",\"passed\":false,\"message\":\"off by 1\"}]");
        r.setCreatedAt(LocalDateTime.now());
        // REVIEW is allowed to have failed checks
        recordRepo.save(r);
    }
}
