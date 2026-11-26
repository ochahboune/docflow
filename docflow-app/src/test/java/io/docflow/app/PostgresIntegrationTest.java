package io.docflow.app;

import io.docflow.app.storage.entity.ProjectEntity;
import io.docflow.app.storage.entity.WorkspaceEntity;
import io.docflow.app.storage.repository.ProjectRepository;
import io.docflow.app.storage.repository.WorkspaceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class PostgresIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres =
        new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform",
            () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.h2.console.enabled", () -> "false");
    }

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
