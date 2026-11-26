package io.docflow.app.config;

import io.docflow.app.storage.repository.ProjectRepository;
import io.docflow.app.storage.repository.TransformationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = "docflow.demo=true")
class DemoDataSeederTest {

    @Autowired ProjectRepository projectRepository;
    @Autowired TransformationRepository transformationRepository;

    @Test
    void demo_project_created_when_demo_true() {
        boolean exists = projectRepository.findAll().stream()
            .anyMatch(p -> p.getName().contains("Invoice Verification"));
        assertThat(exists).isTrue();
    }

    @Test
    void demo_transformation_created_with_yaml_definition() {
        var transformation = transformationRepository.findAll().stream()
            .filter(t -> "Invoice Verification".equals(t.getName()))
            .findFirst();
        assertThat(transformation).isPresent();
        assertThat(transformation.get().getDefinition()).isNotBlank();
        // The YAML template should contain sum check rules
        assertThat(transformation.get().getDefinition()).contains("sum");
    }

    @Test
    void demo_seeder_is_idempotent() {
        // Running with demo=true should not create duplicates
        long count = projectRepository.findAll().stream()
            .filter(p -> p.getName().contains("Invoice Verification"))
            .count();
        assertThat(count).isEqualTo(1);
    }
}
