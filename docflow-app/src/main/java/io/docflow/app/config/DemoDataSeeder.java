package io.docflow.app.config;

import io.docflow.app.storage.entity.ProjectEntity;
import io.docflow.app.storage.entity.TransformationEntity;
import io.docflow.app.storage.entity.WorkspaceEntity;
import io.docflow.app.storage.repository.ProjectRepository;
import io.docflow.app.storage.repository.TransformationRepository;
import io.docflow.app.storage.repository.WorkspaceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

/**
 * Seeds demo data when docflow.demo=true.
 * Creates a sample "Invoice Verification" project with the invoice-verification transformation.
 * Runs after DataSeeder (order 2).
 */
@Component
@Profile("!demo")
@Order(2)
public class DemoDataSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    @Value("${docflow.demo:false}")
    private boolean demoEnabled;

    private final WorkspaceRepository workspaceRepository;
    private final ProjectRepository projectRepository;
    private final TransformationRepository transformationRepository;
    private final ResourceLoader resourceLoader;

    public DemoDataSeeder(WorkspaceRepository workspaceRepository,
                          ProjectRepository projectRepository,
                          TransformationRepository transformationRepository,
                          ResourceLoader resourceLoader) {
        this.workspaceRepository = workspaceRepository;
        this.projectRepository = projectRepository;
        this.transformationRepository = transformationRepository;
        this.resourceLoader = resourceLoader;
    }

    @Override
    @Transactional
    public void run(String... args) throws Exception {
        if (!demoEnabled) return;

        WorkspaceEntity workspace = workspaceRepository.findAll().stream()
            .findFirst().orElse(null);
        if (workspace == null) {
            log.warn("Demo seeder: no workspace found, skipping");
            return;
        }

        // Create demo project if it doesn't exist
        boolean exists = projectRepository.findAll().stream()
            .anyMatch(p -> "Demo — Invoice Verification".equals(p.getName()));
        if (exists) return;

        ProjectEntity project = new ProjectEntity();
        project.setWorkspace(workspace);
        project.setName("Demo — Invoice Verification");
        project.setCloudPolicy("local");
        project.setCreatedAt(LocalDateTime.now());
        project.setUpdatedAt(LocalDateTime.now());
        project = projectRepository.save(project);

        String templateYaml = loadResource("classpath:demo/invoice-verification.yaml");

        TransformationEntity transformation = new TransformationEntity();
        transformation.setProject(project);
        transformation.setName("Invoice Verification");
        transformation.setDescription("Verifies Moroccan supplier invoices (HT, TVA, TTC + ICE)");
        transformation.setDefinition(templateYaml);
        transformation.setReviewPolicy("review");
        transformation.setCreatedAt(LocalDateTime.now());
        transformation.setUpdatedAt(LocalDateTime.now());
        transformationRepository.save(transformation);

        log.info("Demo project created: 'Demo — Invoice Verification' (id={})", project.getId());
    }

    private String loadResource(String path) throws IOException {
        Resource resource = resourceLoader.getResource(path);
        return resource.getContentAsString(StandardCharsets.UTF_8);
    }
}
