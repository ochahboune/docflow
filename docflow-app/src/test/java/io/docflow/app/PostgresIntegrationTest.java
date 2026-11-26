package io.docflow.app;

import io.docflow.app.storage.entity.ProjectEntity;
import io.docflow.app.storage.entity.WorkspaceEntity;
import io.docflow.app.storage.repository.ProjectRepository;
import io.docflow.app.storage.repository.WorkspaceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs only in the postgres CI job where SPRING_DATASOURCE_URL points at the
 * postgres:16 service container. Uses that live database instead of Testcontainers
 * so Docker API version negotiation (which fails on GitHub Actions Docker ≥26 with
 * the shaded docker-java 3.3.x included in TC ≤1.21.4) is never attempted.
 *
 * To run locally: set SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/docflow_test
 * and start a local postgres with the credentials from ci.yml.
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "SPRING_DATASOURCE_URL", matches = "jdbc:postgresql.*")
class PostgresIntegrationTest {

    @Autowired WorkspaceRepository workspaceRepository;
    @Autowired ProjectRepository projectRepository;

    @Test
    void flyway_migrations_run_and_workspace_seeded() {
        // DataSeeder creates the default workspace on startup
        assertThat(workspaceRepository.count()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void project_crud_on_postgres() {
        WorkspaceEntity ws = workspaceRepository.findAll().get(0);

        ProjectEntity project = new ProjectEntity();
        project.setWorkspace(ws);
        project.setName("Postgres Test Project");
        project.setCloudPolicy("local");
        project.setCreatedAt(LocalDateTime.now());
        project.setUpdatedAt(LocalDateTime.now());

        ProjectEntity saved = projectRepository.save(project);
        assertThat(saved.getId()).isNotNull();

        ProjectEntity found = projectRepository.findById(saved.getId()).orElseThrow();
        assertThat(found.getName()).isEqualTo("Postgres Test Project");

        projectRepository.deleteById(saved.getId());
        assertThat(projectRepository.existsById(saved.getId())).isFalse();
    }
}
